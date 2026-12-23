package com.novaai.app.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.novaai.app.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Short on-screen history of what the auto-reply feature did (kept in memory only). */
object NotificationStore {
    @Volatile var items: List<String> = emptyList()
    fun add(s: String) { items = (items + s).takeLast(30) }
}

object AutoReplyLog {
    val items = MutableStateFlow<List<String>>(emptyList())
    fun add(s: String) { items.value = (items.value + s).takeLast(40) }
}

/** Drafts waiting for your approval ("ask" mode): notification id -> (reply action, text). */
private object Pending {
    val map = ConcurrentHashMap<Int, Pair<Notification.Action, String>>()
    val ids = AtomicInteger(100)
}

private fun sendReply(ctx: Context, a: Notification.Action, text: String): Boolean {
    val inputs = a.remoteInputs ?: return false
    val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
    val b = Bundle()
    inputs.forEach { b.putCharSequence(it.resultKey, text) }
    RemoteInput.addResultsToIntent(inputs, intent, b)
    a.actionIntent.send(ctx, 0, intent)
    return true
}

/**
 * Reads incoming chat notifications from the apps you allow and replies through the notification's own
 * "Reply" action (no accessibility needed). Off by default. Skips group chats, code/password-looking
 * messages, and answers each sender at most once per 10 minutes.
 */
class AutoReplyService : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastReply = HashMap<String, Long>()
    private val sensitive = Regex("(?i)(otp|verification|password|ওটিপি|পাসওয়ার্ড|ভেরিফিকেশন|\\b\\d{5,8}\\b)")

    data class ActiveChat(val pkg: String, val sender: String, val text: String, val key: String, val canReply: Boolean, val isGroup: Boolean)

    companion object { @Volatile var instance: AutoReplyService? = null }
    override fun onListenerConnected() { instance = this }
    override fun onListenerDisconnected() { if (instance === this) instance = null }

    /**
     * Archer-এর read_selected_notifications: এই মুহূর্তে সক্রিয় নোটিফিকেশন — শুধু ব্যবহারকারীর বেছে দেওয়া অ্যাপ
     * (Settings → Auto-reply apps) থেকে। লেখা অবিশ্বস্ত ডেটা; ডিস্কে রাখা হয় না। ব্লকিং: মূল থ্রেডে ডাকবেন না।
     */
    fun activeChats(limit: Int, appFilter: String?, senderFilter: String?): List<ActiveChat> {
        val allowed = runCatching { runBlocking { (application as App).prefs.autoApps.first() } }.getOrDefault("")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (allowed.isEmpty()) return emptyList()
        val pm = packageManager
        val all = runCatching { activeNotifications }.getOrNull() ?: return emptyList()
        return all.asSequence()
            .filter { it.packageName != packageName && it.packageName in allowed }
            .filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            .mapNotNull { sbn ->
                val ex = sbn.notification.extras
                val sender = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
                if (sender.isBlank() && text.isBlank()) null
                else ActiveChat(sbn.packageName, sender, text, sbn.key, findReplyAction(sbn.notification) != null,
                    ex.getBoolean("android.isGroupConversation", false))
            }
            .filter { c -> appFilter.isNullOrBlank() || c.pkg.contains(appFilter, true) ||
                runCatching { pm.getApplicationLabel(pm.getApplicationInfo(c.pkg, 0)).toString().contains(appFilter, true) }.getOrDefault(false) }
            .filter { c -> senderFilter.isNullOrBlank() || c.sender.contains(senderFilter, true) ||
                com.novaai.app.control.ContactMatcher.looseMatch(c.sender, senderFilter) }
            .take(limit.coerceIn(1, 10)).toList()
    }

    /** Archer-এর auto_reply: সক্রিয় নোটিফিকেশনের নিজস্ব Reply অ্যাকশন দিয়ে উত্তর (Accessibility লাগে না)। */
    fun replyTo(sender: String, text: String, pkg: String?, key: String?): String {
        val none = com.novaai.app.control.ContactMatcher.NOT_DONE
        val chats = activeChats(10, null, null)
        if (chats.isEmpty()) return "সক্রিয় নোটিফিকেশন নেই (অথবা Settings-এ Auto-reply অ্যাপ বাছা হয়নি)। $none।"
        if (sender.isBlank() && key.isNullOrBlank()) return "কাকে উত্তর দেব বলা হয়নি। $none।"
        val hits = chats.filter { c ->
            (key.isNullOrBlank() || c.key == key) && (pkg.isNullOrBlank() || c.pkg == pkg) &&
                (sender.isBlank() || c.sender.equals(sender, true) ||
                    com.novaai.app.control.ContactMatcher.sameName(c.sender, sender))
        }
        if (hits.isEmpty()) {
            val names = chats.map { it.sender }.filter { it.isNotBlank() }.distinct().take(5)
            return if (names.isEmpty()) "'$sender' নামে সক্রিয় নোটিফিকেশন পাইনি। $none।"
            else com.novaai.app.control.ContactMatcher.askMessage(sender, names, "নোটিফিকেশনে")
        }
        if (hits.map { it.key }.distinct().size > 1 && key.isNullOrBlank())
            return "'$sender' নামে একাধিক নোটিফিকেশন আছে (" + hits.joinToString("; ") { "${it.pkg}: ${it.text.take(30)}" } +
                "); কোনটার উত্তর? package বা notification_key দিয়ে আবার চালাও। $none।"
        val c = hits.first()
        if (c.isGroup) return "'${c.sender}' গ্রুপ চ্যাট; গ্রুপে নোটিফিকেশন-রিপ্লাই করি না। $none।"
        val sbn = runCatching { activeNotifications }.getOrNull()?.firstOrNull { it.key == c.key }
            ?: return "নোটিফিকেশনটা আর নেই (সরে গেছে)। $none।"
        val action = findReplyAction(sbn.notification) ?: return "এই নোটিফিকেশনে Reply অ্যাকশন নেই। $none।"
        return if (runCatching { sendReply(this, action, text) }.getOrDefault(false))
            "${c.sender}-কে নোটিফিকেশন-রিপ্লাই পাঠানোর অনুরোধ দিয়েছি: \"${text.take(80)}\" (Android ডেলিভারি নিশ্চিত করে না)"
        else "রিপ্লাই পাঠানো যায়নি (চ্যাট বন্ধ হয়ে গেছে?)। $none।"
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        runCatching {
            val ex = sbn.notification.extras
            val t = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val b = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            if (t.isNotBlank() && b.isNotBlank()) NotificationStore.add("$t: $b")
        }
        scope.launch { runCatching { handle(sbn) }.onFailure { AutoReplyLog.add("ত্রুটি: ${it.message}") } }
    }

    private fun findReplyAction(n: Notification): Notification.Action? {
        val all = (n.actions?.toList().orEmpty()) + Notification.WearableExtender(n).actions
        return all.firstOrNull { act -> act.remoteInputs?.any { it.allowFreeFormInput } == true }
    }

    private suspend fun handle(sbn: StatusBarNotification) {
        val app = application as App
        val mode = app.prefs.autoMode.first()
        if (mode == "off" || sbn.packageName == packageName) return
        if (sbn.packageName !in app.prefs.autoApps.first().split(",")) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras
        if (ex.getBoolean("android.isGroupConversation", false)) return
        val sender = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (sender.isBlank() || text.isBlank()) return
        if (sensitive.containsMatchIn(text)) { AutoReplyLog.add("⏭ $sender: সংবেদনশীল মনে হয়েছে, উত্তর দিইনি"); com.novaai.app.groupb.DecisionLog.add(this, "auto-reply", "$sender: সংবেদনশীল, উত্তর দিইনি"); return }
        val action = findReplyAction(n) ?: return
        val key = "${sbn.packageName}|$sender"
        val now = System.currentTimeMillis()
        synchronized(lastReply) {
            if (now - (lastReply[key] ?: 0L) < 10 * 60_000L) return
            lastReply[key] = now
        }

        val apiKey = app.prefs.apiKey.first()
        if (apiKey.isBlank()) { AutoReplyLog.add("API key নেই"); return }
        val en = app.prefs.lang.first() == "en"
        val owner = app.prefs.userName.first().ifBlank { "the phone owner" }
        val system = "You write a short auto-reply on behalf of $owner, who cannot answer right now. " +
            "Language: ${if (en) "English" else "Bengali (Bangla script)"}. One or two short polite sentences. " +
            "Do not make promises, share personal information, agree to payments or meetings, or pretend to be human if asked. " +
            "If it sounds urgent, say $owner will check soon. Reply with JSON only: {\"reply\":\"...\"}"
        val raw = app.gemini.generateJson(apiKey, app.prefs.model.first(), system, "From: $sender\nMessage: $text").getOrElse {
            AutoReplyLog.add("ত্রুটি: ${it.message}"); return
        }
        var reply = runCatching { JSONObject(raw.trim().removePrefix("```json").removeSuffix("```").trim()).optString("reply") }.getOrDefault("")
        if (reply.isBlank()) return
        if (app.prefs.autoSign.first()) reply += if (en) "\n— Nova (AI assistant)" else "\n— Nova (AI সহকারী)"

        // Archer-style: নিজে কখনো পাঠায় না — সবসময় খসড়া, অনুমতি দিলেই পাঠানো হয়।
        // পুরোনো "auto" সেভ থাকলেও খসড়া হিসেবেই চলবে।
        run {
            val id = Pending.ids.incrementAndGet()
            Pending.map[id] = action to reply
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("nova_autoreply", "Nova reply drafts", NotificationManager.IMPORTANCE_HIGH))
            fun pi(act: String, code: Int) = PendingIntent.getBroadcast(this, code,
                Intent(this, ReplyReceiver::class.java).setAction(act).putExtra("id", id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            nm.notify(id, NotificationCompat.Builder(this, "nova_autoreply")
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle("$sender: $text".take(60))
                .setContentText("Nova-র খসড়া: $reply")
                .setStyle(NotificationCompat.BigTextStyle().bigText("আপনার বার্তা: $text\n\nNova-র খসড়া উত্তর:\n$reply"))
                .addAction(0, "পাঠান", pi("SEND", id * 2))
                .addAction(0, "বাদ দিন", pi("DROP", id * 2 + 1))
                .setAutoCancel(true).build())
            AutoReplyLog.add("📝 $sender এর জন্য খসড়া তৈরি; নোটিফিকেশনে অনুমতি চাইছে")
            com.novaai.app.groupb.DecisionLog.add(this, "auto-reply", "$sender-এর খসড়া তৈরি, অনুমতি চাইছে")
        }
    }

    override fun onDestroy() { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel(); super.onDestroy() }
}

class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val id = i.getIntExtra("id", -1)
        val item = Pending.map.remove(id)
        ctx.getSystemService(NotificationManager::class.java).cancel(id)
        if (i.action == "SEND" && item != null) {
            if (runCatching { sendReply(ctx, item.first, item.second) }.getOrDefault(false)) AutoReplyLog.add("✅ খসড়া পাঠানো হয়েছে: ${item.second}")
            else AutoReplyLog.add("পাঠানো যায়নি (চ্যাট বন্ধ হয়ে গেছে?)")
        } else if (i.action == "SEND") AutoReplyLog.add("সময় পেরিয়ে গেছে, আবার বার্তা এলে খসড়া হবে")
        else AutoReplyLog.add("🗑 খসড়া বাদ দেওয়া হয়েছে")
    }
}
