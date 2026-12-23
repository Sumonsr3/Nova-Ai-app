package com.novaai.app.groupb

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.novaai.app.App
import com.novaai.app.data.Turn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Group B (Maya থেকে বেছে নেওয়া, clean-room নিজের কোড):
 * 9 Voice Guardian, 10 Awareness decision log, 12 Macros+Skills,
 * 13 Scheduled tasks + event triggers, 14 WhatsApp report + support mode,
 * 16 Sub-agent provider chain।
 * (11 Barge-in/echo guard LiveClient-এ।)
 */
object GroupB {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("nova_groupb", Context.MODE_PRIVATE)
    fun getBool(ctx: Context, k: String, d: Boolean = false) = sp(ctx).getBoolean(k, d)
    fun putBool(ctx: Context, k: String, v: Boolean) = sp(ctx).edit().putBoolean(k, v).apply()
    fun getStr(ctx: Context, k: String, d: String = "") = sp(ctx).getString(k, d) ?: d
    fun putStr(ctx: Context, k: String, v: String) = sp(ctx).edit().putString(k, v).apply()

    fun notify(ctx: Context, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("nova_groupb", "Nova alerts", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify((System.currentTimeMillis() % 100000).toInt(),
            NotificationCompat.Builder(ctx, "nova_groupb")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true).build())
    }
}

/** 10: Nova নিজে কী সিদ্ধান্ত নিল তার লগ (awareness/auto-reply/barge-in/trigger)। */
object DecisionLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "decision_log.txt")
    fun add(ctx: Context, kind: String, text: String) {
        runCatching {
            val ts = SimpleDateFormat("dd/MM HH:mm", Locale.ENGLISH).format(Date())
            val f = file(ctx)
            val lines = if (f.exists()) f.readLines() else emptyList()
            f.writeText((lines + "[$ts] $kind: $text").takeLast(200).joinToString("\n"))
        }
    }
    fun read(ctx: Context, n: Int = 30): String {
        val f = file(ctx)
        if (!f.exists()) return "Decision log খালি"
        val lines = f.readLines().takeLast(n)
        return if (lines.isEmpty()) "Decision log খালি" else lines.joinToString("\n")
    }
    fun clear(ctx: Context) { runCatching { file(ctx).delete() } }
}

/** 9: কণ্ঠের ছাপ — ২.৫ সেকেন্ড রেকর্ড করে band-energy feature, cosine মিল। */
object VoiceGuardian {
    fun enrolled(ctx: Context) = GroupB.getStr(ctx, "voice_template").isNotBlank()
    fun gateOn(ctx: Context) = GroupB.getBool(ctx, "voice_gate")

    /** শুধু কথা বলা অংশ রাখে (২০ms frame, শব্দ-মেঝের চেয়ে জোরে + আশপাশ ২ frame)। */
    private fun speechOnly(samples: ShortArray, got: Int): Pair<ShortArray, Int> {
        val frame = 320; val n = got / frame
        if (n == 0) return samples to 0
        val e = DoubleArray(n) { f ->
            var s = 0.0; for (i in 0 until frame) { val v = samples[f * frame + i].toDouble(); s += v * v }
            s / frame }
        val floor = e.sorted()[(n * 0.2).toInt().coerceAtMost(n - 1)]
        val thr = maxOf(floor * 4.0, 40000.0)
        val keep = BooleanArray(n) { e[it] >= thr }
        val ext = BooleanArray(n) { i -> (maxOf(0, i - 2)..minOf(n - 1, i + 2)).any { keep[it] } }
        val out = ShortArray(ext.count { it } * frame)
        var p = 0
        for (f in 0 until n) if (ext[f]) { System.arraycopy(samples, f * frame, out, p, frame); p += frame }
        return out to p
    }

    /** একটা phrase record (seconds সেকেন্ড): VAD দিয়ে কথা বেছে speaker মডেলের embedding। */
    @SuppressLint("MissingPermission")
    fun captureTake(ctx: Context, seconds: Int = 5): Pair<FloatArray?, String> {
        if (!SpeakerModel.present(ctx)) return null to "আগে Recognition model download করো"
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) return null to "মাইক অনুমতি দাও"
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6400))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { runCatching { rec.release() }; return null to "মাইক খোলা যায়নি" }
        val total = rate * seconds
        val samples = ShortArray(total)
        var got = 0
        rec.startRecording()
        while (got < total) {
            val n = rec.read(samples, got, total - got)
            if (n <= 0) break
            got += n
        }
        runCatching { rec.stop(); rec.release() }
        val (speech, len) = speechOnly(samples, got)
        if (len < rate) return null to "কথা ঠিকমতো শোনা যায়নি — একটু জোরে, পুরো বাক্য বলো"
        val emb = SpeakerModel.embedding(ctx, speech, len) ?: return null to "voiceprint বানানো যায়নি"
        return emb to ""
    }
    private fun recordFeatures(ctx: Context): FloatArray? = captureTake(ctx, 3).first

    private fun beep() { runCatching {
        android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 80)
            .startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 150) } }

    fun voices(ctx: Context): JSONObject {
        val o = runCatching { JSONObject(GroupB.getStr(ctx, "voices", "{}")) }.getOrDefault(JSONObject())
        val legacy = GroupB.getStr(ctx, "voice_template")
        if (legacy.isNotBlank() && !o.has("owner")) o.put("owner", legacy)
        return o
    }
    fun listVoices(ctx: Context): String {
        val o = voices(ctx)
        return if (o.length() == 0) "কোনো কণ্ঠ enroll করা নেই"
        else "Enroll করা কণ্ঠ: " + o.keys().asSequence().joinToString(", ") +
            "। ভুল চেষ্টা (strikes): " + GroupB.getStr(ctx, "voice_strikes", "0")
    }
    fun removeVoice(ctx: Context, name: String): String {
        val o = voices(ctx)
        return if (o.remove(name.lowercase().ifBlank { "owner" }) != null) {
            GroupB.putStr(ctx, "voices", o.toString())
            roles(ctx).also { it.remove(name.lowercase().ifBlank { "owner" }) }
                .let { GroupB.putStr(ctx, "voice_roles", it.toString()) }
            if (name.lowercase() in setOf("", "owner")) GroupB.putStr(ctx, "voice_template", "")
            "কণ্ঠ '$name' সরিয়ে ফেললাম"
        } else "কণ্ঠ '$name' পাওয়া যায়নি"
    }
    fun roles(ctx: Context): JSONObject =
        runCatching { JSONObject(GroupB.getStr(ctx, "voice_roles", "{}")) }.getOrDefault(JSONObject())

    /** একাধিক phrase-এর embedding থেকে গড় voiceprint + consistency % সেভ করে। */
    fun saveEnrollment(ctx: Context, name: String, role: String, feats: List<FloatArray>): String {
        if (feats.size < 3) return "রেকর্ড ঠিকমতো হয়নি (${feats.size}), শান্ত জায়গায় আবার চেষ্টা করো"
        val dim = feats[0].size
        val avg = FloatArray(dim) { i -> feats.sumOf { it[i].toDouble() }.toFloat() / feats.size }
        val norm = sqrt(avg.sumOf { (it * it).toDouble() }).toFloat()
        if (norm > 0) for (i in avg.indices) avg[i] /= norm
        var cons = 0.0
        for (f in feats) { var d = 0.0; for (i in f.indices) d += f[i] * avg[i]; cons += d }
        val pct = (cons / feats.size * 100).toInt()
        val key = name.lowercase().ifBlank { "owner" }
        val o = voices(ctx); o.put(key, avg.joinToString(","))
        GroupB.putStr(ctx, "voices", o.toString())
        if (key == "owner") GroupB.putStr(ctx, "voice_template", avg.joinToString(","))
        val r = roles(ctx); r.put(key, role.ifBlank { if (key == "owner") "boss" else "family" })
        GroupB.putStr(ctx, "voice_roles", r.toString())
        DecisionLog.add(ctx, "voice-guardian", "'$name' enroll ${feats.size} samples, consistency $pct%")
        return "'$name' save হয়ে গেছে · ${feats.size} voiceprints। Consistency: $pct% — " +
            if (pct >= 60) "মজবুত।" else "চলবে, তবে শান্ত ঘর সাহায্য করবে।"
    }
    /** (ExtraTools-এর voice tool) পরপর record করে enroll; মডেল না থাকলে আগে download করতে বলে। */
    fun enrollMulti(ctx: Context, name: String = "owner", takes: Int = 5): String {
        if (!SpeakerModel.present(ctx)) return "আগে Recognition model download করো (Settings → Voice Guardian)"
        val feats = mutableListOf<FloatArray>()
        repeat(takes) {
            beep(); captureTake(ctx, 5).first?.let { feats.add(it) }
            Thread.sleep(400)
        }
        return saveEnrollment(ctx, name, "", feats)
    }
    fun enroll(ctx: Context, name: String = "owner"): String {
        if (!SpeakerModel.present(ctx)) return "আগে Recognition model download করো (Settings → Voice Guardian)"
        val (f, err) = captureTake(ctx, 5)
        if (f == null) return err
        val key = name.lowercase().ifBlank { "owner" }
        val o = voices(ctx); o.put(key, f.joinToString(","))
        GroupB.putStr(ctx, "voices", o.toString())
        if (key == "owner") GroupB.putStr(ctx, "voice_template", f.joinToString(","))
        DecisionLog.add(ctx, "voice-guardian", "'$name' কণ্ঠ enroll করা হলো")
        return "'$name' কণ্ঠের ছাপ সেভ হলো। এবার verify করে দেখো।"
    }

    fun verify(ctx: Context): String {
        if (!SpeakerModel.present(ctx)) return "আগে Recognition model download করো (Settings → Voice Guardian)"
        val o = voices(ctx)
        if (o.length() == 0) return "আগে কণ্ঠ enroll করো"
        val (f, err) = captureTake(ctx, 4)
        if (f == null) return err
        var bestName = ""; var best = -1.0
        for (name in o.keys()) {
            val tpl = o.optString(name).split(",").mapNotNull { it.toFloatOrNull() }
            if (tpl.size != f.size) continue
            var dot = 0.0; for (i in tpl.indices) dot += tpl[i] * f[i]
            if (dot > best) { best = dot; bestName = name }
        }
        if (bestName.isEmpty()) return "পুরনো ছাপ এই মডেলের সাথে মেলে না — আবার enroll করো"
        val pct = (best * 100).toInt()
        val ok = best >= 0.35
        if (!ok) GroupB.putStr(ctx, "voice_strikes",
            ((GroupB.getStr(ctx, "voice_strikes", "0").toIntOrNull() ?: 0) + 1).toString())
        DecisionLog.add(ctx, "voice-guardian", "whose_voice: $bestName $pct%")
        return if (ok) "কণ্ঠ মিলেছে ($pct%) — এটা $bestName।"
        else "কণ্ঠ মেলেনি (সবচেয়ে কাছের $bestName $pct%) — অচেনা মনে হচ্ছে।"
    }
}

/** 10: Awareness — selective attention mode + follow-up window + decision dump (Maya)। */
object Awareness {
    fun mode(ctx: Context) = GroupB.getStr(ctx, "awareness_mode", "balanced")
    fun setMode(ctx: Context, m: String): String {
        if (m !in setOf("alert", "balanced", "ambient")) return "mode হবে alert/balanced/ambient"
        GroupB.putStr(ctx, "awareness_mode", m)
        DecisionLog.add(ctx, "awareness", "mode $m করা হলো")
        return "Awareness mode $m করলাম"
    }
    fun followupSec(ctx: Context) = GroupB.getStr(ctx, "awareness_followup", "30").toIntOrNull() ?: 30
    fun setFollowup(ctx: Context, sec: Int): String {
        val v = sec.coerceIn(5, 300)
        GroupB.putStr(ctx, "awareness_followup", v.toString())
        return "Follow-up window $v সেকেন্ড — এই সময়ে নাম না ডেকেও কথা চালানো যাবে"
    }
    fun directive(ctx: Context): String = when (mode(ctx)) {
        "alert" -> "AWARENESS (alert): Only respond when clearly addressed by name or an obvious command. Background talk, TV, other people: stay silent and log nothing. When unsure, do not answer."
        "ambient" -> "AWARENESS (ambient): You may notice surrounding context. If something seems missed or unclear, ask instead of guessing. Still never answer talk clearly meant for someone else."
        else -> "AWARENESS (balanced): Respond when addressed or clearly asked. Ignore background talk and other people's conversation. After your reply, the user may continue for ${followupSec(ctx)} seconds without saying your name."
    }
    fun dumpCsv(ctx: Context): String {
        val f = java.io.File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "nova_decisions.csv")
        val lines = DecisionLog.read(ctx).lines().filter { it.isNotBlank() }
        f.writeText("decision\n" + lines.joinToString("\n") { "\"" + it.replace("\"", "'") + "\"" })
        return "${lines.size}টা decision ${f.name}-এ dump হলো (${f.absolutePath})"
    }
}

/** 12a: Macro — নাম দিয়ে টুল-ধাপের তালিকা সেভ করে এক কথায় চালানো। */
object Macros {
    private fun all(ctx: Context): JSONObject =
        runCatching { JSONObject(GroupB.getStr(ctx, "macros", "{}")) }.getOrDefault(JSONObject())

    fun save(ctx: Context, name: String, stepsJson: String): String {
        val steps = runCatching { JSONArray(stepsJson) }.getOrNull()
            ?: return "steps JSON array হতে হবে: [{\"tool\":\"flashlight\",\"args\":{\"value\":\"on\"}}]"
        if (steps.length() == 0) return "কোনো ধাপ নেই"
        val o = all(ctx); o.put(name.lowercase(), steps)
        GroupB.putStr(ctx, "macros", o.toString())
        return "Macro '$name' সেভ হলো (${steps.length()} ধাপ)"
    }

    fun list(ctx: Context): String {
        val o = all(ctx)
        return (o.keys().asSequence().map { k ->
            "- $k (${o.optJSONArray(k)?.length() ?: 0} ধাপ)" } +
            BUILTIN.keys.map { "- $it (builtin)" }).joinToString("\n")
    }

    fun delete(ctx: Context, name: String): String {
        val o = all(ctx)
        return if (o.remove(name.lowercase()) != null) {
            GroupB.putStr(ctx, "macros", o.toString()); "Macro '$name' মুছে ফেললাম"
        } else "Macro '$name' পাওয়া যায়নি"
    }

    val BUILTIN = mapOf(
        "gemini_image" to "[{\"tool\":\"open_app\",\"args\":{\"target\":\"Gemini\"}},{\"tool\":\"wait_for_screen_text\",\"args\":{\"text\":\"Gemini\",\"value\":\"15\"}}]",
        "chatgpt_ask" to "[{\"tool\":\"open_app\",\"args\":{\"target\":\"ChatGPT\"}},{\"tool\":\"wait_for_screen_text\",\"args\":{\"text\":\"ChatGPT\",\"value\":\"15\"}}]",
    )
    fun show(ctx: Context, name: String): String {
        val steps = all(ctx).optJSONArray(name.lowercase())
            ?: BUILTIN[name.lowercase()]?.let { runCatching { JSONArray(it) }.getOrNull() }
            ?: return "Macro '$name' পাওয়া যায়নি"
        return "Macro '$name' ধাপ:\n" + (0 until steps.length()).joinToString("\n") { i ->
            val st = steps.optJSONObject(i)
            "${i + 1}. ${st?.optString("tool")} ${st?.optJSONObject("args") ?: ""}" }
    }
    fun run(ctx: Context, name: String, runner: (String, JSONObject) -> String): String {
        val steps = all(ctx).optJSONArray(name.lowercase())
            ?: BUILTIN[name.lowercase()]?.let { runCatching { JSONArray(it) }.getOrNull() }
            ?: return "Macro '$name' পাওয়া যায়নি। ${list(ctx)}"
        val out = StringBuilder()
        for (i in 0 until steps.length()) {
            val st = steps.optJSONObject(i) ?: continue
            val tool = st.optString("tool")
            if (tool.isBlank() || tool == "macro") continue
            val r = runCatching { runner(tool, st.optJSONObject("args") ?: JSONObject()) }
                .getOrElse { "ব্যর্থ: ${it.message}" }
            out.append("• $tool: ${r.take(200)}\n")
        }
        DecisionLog.add(ctx, "macro", "'$name' চালানো হলো (${steps.length()} ধাপ)")
        return "Macro '$name' শেষ:\n$out"
    }
}

/** 12b: Skill — চালু থাকলে system prompt-এ বিশেষ নির্দেশ যোগ হয়। */
object Skills {
    val CATALOG = linkedMapOf(
        "study" to "SKILL study: পড়াশোনায় সাহায্য করো ধাপে ধাপে, উদাহরণ দিয়ে, শেষে ছোট quiz নাও।",
        "business" to "SKILL business: ব্যবসার হিসাব, দাম, লাভ-ক্ষতি আর customer বার্তায় ব্যবহারিক পরামর্শ দাও; সংখ্যা যাচাই করে বলো।",
        "coding" to "SKILL coding: কোডের প্রশ্নে চলমান, পরীক্ষিত সমাধান দাও; ভুলের কারণ ব্যাখ্যা করো।",
        "health" to "SKILL health: স্বাস্থ্য পরামর্শে সাধারণ তথ্য দাও, রোগ নির্ণয় করো না, গুরুতর হলে ডাক্তার দেখাতে বলো।",
        "finance" to "SKILL finance: টাকা-পয়সার সিদ্ধান্তে হিসাব দেখিয়ে বলো, ঝুঁকি লুকিয়ো না, নিশ্চিত লাভের প্রতিশ্রুতি দিয়ো না।",
        "marketing" to "SKILL marketing: পণ্যের প্রচারে ছোট, আকর্ষণীয় বাংলা পোস্ট/ক্যাপশন লেখো, মিথ্যা দাবি করো না।",
        "travel" to "SKILL travel: ভ্রমণ পরিকল্পনায় রুট, খরচ আর সময় বাস্তবভাবে সাজাও।",
        "cooking" to "SKILL cooking: রান্নায় উপকরণের পরিমাণ আর ধাপ পরিষ্কার করে দাও, বিকল্প বলো।",
        "islamic" to "SKILL islamic: ধর্মীয় প্রশ্নে সম্মানজনক, সূত্রসহ উত্তর দাও, ফতোয়া দিয়ো না।",
        "english" to "SKILL english: ইংরেজি শেখাতে বাংলা অর্থসহ বাক্য বানিয়ে অনুশীলন করাও, ভুল ধরিয়ে দাও।",
    )
    fun storeList(ctx: Context): String {
        val on = active(ctx)
        return "Skill store (${on.size}/${CATALOG.size} ON):\n" + CATALOG.keys.joinToString("\n") {
            "- $it" + if (it in on) " [ON]" else "" } +
            "\nসব চালু করতে বলো: সব skill install করো"
    }
    fun installAll(ctx: Context): String {
        CATALOG.keys.forEach { set(ctx, it, true) }
        return "সব ${CATALOG.size}টা skill চালু করলাম"
    }
    fun custom(ctx: Context): Map<String, String> {
        val o = runCatching { JSONObject(GroupB.getStr(ctx, "custom_skills", "{}")) }
            .getOrDefault(JSONObject())
        return o.keys().asSequence().associateWith { o.optString(it) }
    }
    fun create(ctx: Context, name: String, prompt: String): String {
        if (name.isBlank() || prompt.isBlank()) return "skill-এর নাম আর নির্দেশ দুটোই লাগবে"
        val o = runCatching { JSONObject(GroupB.getStr(ctx, "custom_skills", "{}")) }
            .getOrDefault(JSONObject())
        o.put(name.lowercase(), "SKILL ${name.lowercase()}: $prompt")
        GroupB.putStr(ctx, "custom_skills", o.toString())
        return set(ctx, name.lowercase(), true) + " (নিজের বানানো skill)"
    }
    fun delete(ctx: Context, name: String): String {
        set(ctx, name, false)
        val o = runCatching { JSONObject(GroupB.getStr(ctx, "custom_skills", "{}")) }
            .getOrDefault(JSONObject())
        return if (o.remove(name.lowercase()) != null) {
            GroupB.putStr(ctx, "custom_skills", o.toString()); "Skill '$name' মুছে ফেললাম"
        } else "Skill '$name' নিজের বানানো নয়/পাওয়া যায়নি"
    }
    fun active(ctx: Context): Set<String> =
        GroupB.getStr(ctx, "skills").split(",").filter { it in CATALOG || it in custom(ctx) }.toSet()
    fun set(ctx: Context, name: String, on: Boolean): String {
        if (name !in CATALOG && name !in custom(ctx)) return "Skill হবে: ${(CATALOG.keys + custom(ctx).keys).joinToString(", ")}"
        val cur = active(ctx).toMutableSet()
        if (on) cur.add(name) else cur.remove(name)
        GroupB.putStr(ctx, "skills", cur.joinToString(","))
        return "Skill $name ${if (on) "চালু" else "বন্ধ"}। চালু আছে: ${cur.joinToString(", ").ifBlank { "কোনোটা না" }}"
    }
    fun prompt(ctx: Context): String {
        val a = active(ctx)
        return if (a.isEmpty()) "" else "\n" + a.joinToString("\n") { CATALOG[it] ?: custom(ctx)[it] ?: "" }
    }
}

/** 14b: Support mode — ব্যবসার তথ্য দিয়ে customer-ধাঁচের উত্তরের নির্দেশ। */
object SupportMode {
    fun on(ctx: Context) = GroupB.getBool(ctx, "support_on")
    fun allowBlock(ctx: Context): String {
        val allow = GroupB.getStr(ctx, "autoreply_allow")
        val block = GroupB.getStr(ctx, "autoreply_block")
        return (if (allow.isNotBlank()) " শুধু এই chat-গুলোতে auto-reply: $allow।" else "") +
            (if (block.isNotBlank()) " এই chat-গুলোতে কখনো নয়: $block।" else "")
    }
    fun prompt(ctx: Context): String {
        if (!on(ctx)) return ""
        val info = GroupB.getStr(ctx, "support_info")
        return "\nSUPPORT MODE: তুমি এখন ব্যবসার customer support হিসেবে উত্তর দিচ্ছ। " +
            "তথ্য: ${info.ifBlank { "(তথ্য দেওয়া নেই)" }}। দাম/সময় তথ্যে না থাকলে বানিয়ে বলো না; " +
            "অর্ডার/পেমেন্টের সিদ্ধান্ত নিজে নিও না, মালিকের অনুমতি লাগবে বলো। Group চ্যাটে support উত্তর কখনো নয়। উত্তরের শেষে signature দাও: — Nova (support সহকারী)。" +
            " OTP/bank code-এর উত্তর কখনো নয়; private কথা share নয়; টাকা/meeting সিদ্ধান্তে হ্যাঁ-না নয়।" +
            " পরপর মেসেজে এক reply, একই মানুষকে আবার জবাবের আগে ১ মিনিট বিরতি।" + allowBlock(ctx)
    }
}

/** 13: Event trigger — ব্যাটারি/চার্জার/Wi-Fi ঘটনায় জানানো। */
class EventReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val (key, msg) = when (intent.action) {
            Intent.ACTION_BATTERY_LOW -> "trigger_battery_low" to "ব্যাটারি কমে গেছে, চার্জে দাও"
            Intent.ACTION_POWER_CONNECTED -> "trigger_charger" to "চার্জার লাগানো হলো"
            Intent.ACTION_POWER_DISCONNECTED -> "trigger_charger" to "চার্জার খুলে ফেলা হলো"
            "android.net.wifi.STATE_CHANGE" -> "trigger_wifi" to "Wi-Fi অবস্থা বদলেছে"
            Intent.ACTION_AIRPLANE_MODE_CHANGED -> "trigger_airplane" to
                if (intent.getBooleanExtra("state", false)) "Airplane mode চালু হলো"
                else "Airplane mode বন্ধ হলো"
            Intent.ACTION_BATTERY_OKAY -> "trigger_battery_full" to "ব্যাটারি ঠিক হয়ে গেছে"
            "android.os.action.POWER_SAVE_MODE_CHANGED" -> "trigger_power_save" to "Battery saver অবস্থা বদলেছে"
            Intent.ACTION_HEADSET_PLUG -> "trigger_headset" to
                if (intent.getIntExtra("state", 0) == 1) "Headphone লাগানো হলো" else "Headphone খোলা হলো"
            "android.bluetooth.device.action.ACL_CONNECTED" -> "trigger_bt" to "Bluetooth device connect হলো"
            "android.bluetooth.device.action.ACL_DISCONNECTED" -> "trigger_bt" to "Bluetooth device disconnect হলো"
            "android.media.RINGER_MODE_CHANGED" -> "trigger_silent" to "Ringer mode বদলেছে"
            Intent.ACTION_PACKAGE_ADDED -> "trigger_app" to
                "নতুন app install হলো: " + (intent.data?.schemeSpecificPart ?: "")
            Intent.ACTION_PACKAGE_REMOVED -> "trigger_app" to
                "App uninstall হলো: " + (intent.data?.schemeSpecificPart ?: "")
            else -> return
        }
        if (!GroupB.getBool(ctx, "trigger_master", true)) return
        if (!GroupB.getBool(ctx, key)) return
        val extra = GroupB.getStr(ctx, key + "_text")
        val text = if (extra.isBlank()) msg else "$msg — $extra"
        GroupB.notify(ctx, "Nova", text)
        DecisionLog.add(ctx, "trigger", text)
        runCatching { com.novaai.app.voice.Speaker(ctx.applicationContext).apply {
            setLang("bn"); speak(text, "") } }
    }
}

/** 13: একবারের scheduled task (নির্দিষ্ট মিনিট পরে জানানো/বলা)। */
class ScheduledTaskWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val text = inputData.getString("text") ?: return Result.success()
        GroupB.notify(applicationContext, "Nova task", text)
        DecisionLog.add(applicationContext, "scheduled", text)
        runCatching { com.novaai.app.voice.Speaker(applicationContext).apply {
            setLang("bn"); speak(text, "") } }
        return Result.success()
    }
    companion object {
        fun schedule(ctx: Context, minutes: Long, text: String): String {
            val req = OneTimeWorkRequestBuilder<ScheduledTaskWorker>()
                .setInitialDelay(minutes, TimeUnit.MINUTES)
                .setInputData(workDataOf("text" to text)).build()
            WorkManager.getInstance(ctx).enqueue(req)
            val arr = runCatching { JSONArray(GroupB.getStr(ctx, "scheduled", "[]")) }
                .getOrDefault(JSONArray())
            arr.put(JSONObject().put("id", req.id.toString()).put("text", text)
                .put("at", System.currentTimeMillis() + minutes * 60_000))
            GroupB.putStr(ctx, "scheduled", arr.toString())
            return "$minutes মিনিট পরে জানাব: $text"
        }
        fun list(ctx: Context): String {
            val arr = runCatching { JSONArray(GroupB.getStr(ctx, "scheduled", "[]")) }
                .getOrDefault(JSONArray())
            val now = System.currentTimeMillis()
            val items = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                .filter { it.optLong("at") > now }
            return if (items.isEmpty()) "কোনো scheduled task নেই"
            else items.joinToString("\n") { o ->
                "- ${o.optString("text")} (${(o.optLong("at") - now) / 60000} মিনিট পরে)" }
        }
        fun cancelAll(ctx: Context): String {
            val arr = runCatching { JSONArray(GroupB.getStr(ctx, "scheduled", "[]")) }
                .getOrDefault(JSONArray())
            for (i in 0 until arr.length()) {
                val id = arr.optJSONObject(i)?.optString("id") ?: continue
                runCatching { WorkManager.getInstance(ctx)
                    .cancelWorkById(java.util.UUID.fromString(id)) }
            }
            GroupB.putStr(ctx, "scheduled", "[]")
            return "সব scheduled task বাতিল করলাম"
        }
    }
}

/** 16: Sub-agent — ভূমিকা অনুযায়ী আলাদা system prompt, মডেল chain fallback। */
object SubAgent {
    val ROLES = mapOf(
        "researcher" to "তুমি গবেষক sub-agent। তথ্য সাজিয়ে, সূত্রের ধরন উল্লেখ করে, সংক্ষেপে উত্তর দাও।",
        "writer" to "তুমি লেখক sub-agent। পরিষ্কার, সুন্দর বাংলায় লেখো।",
        "coder" to "তুমি কোডার sub-agent। চলমান কোড আর ব্যাখ্যা দাও।",
        "planner" to "তুমি পরিকল্পনাকারী sub-agent। ধাপে ধাপে বাস্তব পরিকল্পনা দাও।",
        "critic" to "তুমি সমালোচক sub-agent। দুর্বলতা আর ঝুঁকি ধরিয়ে দাও, সমাধানসহ।",
    )
    private val CHAIN = listOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-hydrogen")

    suspend fun parallel(app: App, task: String): String =
        kotlinx.coroutines.coroutineScope {
            val a = async { delegate(app, "researcher", task) }
            val b = async { delegate(app, "critic", task) }
            "Parallel sub-agent ফল:\n" + a.await() + "\n\n" + b.await()
        }

    suspend fun delegate(app: App, role: String, task: String): String {
        val key = app.prefs.apiKey.first()
        if (key.isBlank()) return "API key দেওয়া নেই"
        val system = (ROLES[role] ?: ROLES["researcher"]) +
            " শুধু কাজের ফল দাও, ভূমিকা নয়।"
        var lastErr = ""
        for (model in CHAIN) {
            val r = app.gemini.stream(key, model, system, listOf(Turn("user", task))) { }
            if (r.isSuccess && r.getOrNull()?.isNotBlank() == true) {
                DecisionLog.add(app, "sub-agent", "$role ($model) কাজ শেষ")
                return "[$role · $model]\n${r.getOrNull()}"
            }
            lastErr = r.exceptionOrNull()?.message ?: "খালি উত্তর"
        }
        // Maya custom provider: OpenAI-compatible endpoint (Groq/OpenRouter/DeepSeek…)
        val custom = GroupB.getStr(app, "subagent_custom")
        if (custom.isNotBlank()) {
            val parts = custom.split("|")
            if (parts.size >= 4) {
                val (name, base, model, pkey) = parts
                val r = runCatching {
                    val body = JSONObject().put("model", model).put("messages", JSONArray()
                        .put(JSONObject().put("role", "system").put("content", system))
                        .put(JSONObject().put("role", "user").put("content", task)))
                    val req = okhttp3.Request.Builder()
                        .url(base.trimEnd('/') + "/chat/completions")
                        .header("Authorization", "Bearer $pkey")
                        .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                    okhttp3.OkHttpClient().newCall(req).execute().use { resp ->
                        val txt = resp.body?.string().orEmpty()
                        JSONObject(txt).getJSONArray("choices").getJSONObject(0)
                            .getJSONObject("message").getString("content")
                    }
                }
                if (r.isSuccess && r.getOrNull()?.isNotBlank() == true) {
                    DecisionLog.add(app, "sub-agent", "$role ($name/$model) কাজ শেষ")
                    return "[$role · $name/$model]\n${r.getOrNull()}"
                }
                lastErr = r.exceptionOrNull()?.message ?: lastErr
            }
        }
        return "Sub-agent ব্যর্থ: $lastErr"
    }
}

