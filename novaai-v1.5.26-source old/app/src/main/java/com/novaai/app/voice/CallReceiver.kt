package com.novaai.app.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import com.novaai.app.App
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * কল এলে কে কল করেছে জানায় (নোটিফিকেশন + মুখে) — Settings-এ বন্ধ করা যায়।
 * Maya-র driving mode: চালু থাকলে (সর্বোচ্চ ১ ঘণ্টা) কল reject করে SMS auto-reply,
 * আর কে কল করেছিল জানিয়ে দেয়।
 */
class CallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        if (state != TelephonyManager.EXTRA_STATE_RINGING) return
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
        val prefs = (ctx.applicationContext as? App)?.prefs
        val announce = prefs?.let { runCatching { runBlocking { it.callAnnounce.first() } }.getOrDefault(true) } ?: true
        val drivingUntil = prefs?.let { runCatching { runBlocking { it.drivingUntil.first() } }.getOrDefault(0L) } ?: 0L
        val driving = System.currentTimeMillis() < drivingUntil
        // Maya-র মতো caller-এর নাম: contacts থেকে খুঁজে নাম বলা, না পেলে নম্বর
        val callerName = if (number.isBlank()) "" else runCatching {
            val uri = android.net.Uri.withAppendedPath(
                android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                android.net.Uri.encode(number))
            ctx.contentResolver.query(uri, arrayOf(
                android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) ?: "" else "" } ?: ""
        }.getOrDefault("")
        val who = when {
            callerName.isNotBlank() -> "$callerName কল করছে"
            number.isBlank() -> "অজানা নম্বর থেকে কল আসছে"
            else -> "$number নম্বর থেকে কল আসছে"
        }
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel(
            "nova_call", "Nova call alert", android.app.NotificationManager.IMPORTANCE_HIGH))
        nm.notify(77, androidx.core.app.NotificationCompat.Builder(ctx, "nova_call")
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(if (driving) "Driving mode: কল reject করা হলো" else "কল আসছে")
            .setContentText(who).setAutoCancel(true).build())
        if (driving) {
            runCatching {
                ctx.getSystemService(TelecomManager::class.java)?.endCall()
            }
            if (number.isNotBlank() && prefs != null) {
                var reply = runCatching { runBlocking { prefs.drivingReply.first() } }
                    .getOrDefault("আমি এখন গাড়ি চালাচ্ছি, পরে কল করছি।")
                // Maya: {name} জায়গায় নিজের নাম
                val myName = runCatching { runBlocking { prefs.userName.first() } }.getOrDefault("")
                reply = reply.replace("{name}", myName.ifBlank { "আমি" })
                runCatching {
                    val sm = if (android.os.Build.VERSION.SDK_INT >= 31)
                        ctx.getSystemService(SmsManager::class.java)
                    else @Suppress("DEPRECATION") SmsManager.getDefault()
                    sm?.sendTextMessage(number, null, reply, null, null)
                }
            }
            runCatching { Speaker(ctx.applicationContext).speak("Driving mode-এ $who, কল reject করে মেসেজ পাঠালাম", "") }
        } else if (announce) {
            runCatching { Speaker(ctx.applicationContext).speak(who, "") }
        }
    }
}
