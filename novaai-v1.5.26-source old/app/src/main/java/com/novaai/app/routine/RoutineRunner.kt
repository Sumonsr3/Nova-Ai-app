package com.novaai.app.routine

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.novaai.app.App
import com.novaai.app.control.PhoneControl
import com.novaai.app.data.RoutineEntity
import com.novaai.app.voice.Speaker
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/**
 * Routine-এর ধাপগুলো পরপর চালায়। ধাপের action:
 *  - PhoneControl-এর যেকোনো action (open_app, volume, alarm, call, calendar_today…)
 *  - notify (text) : নোটিফিকেশন   - speak (text) : জোরে পড়ে শোনায়
 *  - headlines     : আজকের খবরের শিরোনাম নোটিফিকেশনে   - wait (value=সেকেন্ড, সর্বোচ্চ ৬০)
 * দ্রষ্টব্য: Android ব্যাকগ্রাউন্ড থেকে অ্যাপ খুলতে দেয় না; Accessibility সার্ভিস চালু থাকলে open_app কাজ করে।
 */
object RoutineRunner {
    private const val CH = "nova_routine"

    fun parseSteps(json: String): List<JSONObject> = runCatching {
        val a = JSONArray(json); (0 until a.length()).map { a.getJSONObject(it) }
    }.getOrDefault(emptyList())

    fun notify(ctx: Context, id: Int, title: String, body: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Nova routines", NotificationManager.IMPORTANCE_DEFAULT))
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title).setContentText(body.lineSequence().firstOrNull().orEmpty())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(ctx).notify(id, n) }
    }

    suspend fun run(app: App, r: RoutineEntity): List<String> {
        val results = mutableListOf<String>()
        for ((i, step) in parseSteps(r.steps).withIndex()) {
            val action = step.optString("action").lowercase()
            val text = step.optString("text").ifBlank { step.optString("target") }
            val res = runCatching {
                when (action) {
                    "notify" -> { notify(app, 5000 + r.id.toInt() * 10 + i, r.name, text); "নোটিফিকেশন দিয়েছি" }
                    "speak" -> { speak(app, text); "বলেছি" }
                    "headlines" -> {
                        val hs = app.news.fetch(app.prefs.feedUrl.first(), 5).getOrThrow()
                        val body = hs.joinToString("\n") { "• ${it.title}" }.ifBlank { "কোনো খবর নেই" }
                        notify(app, 5000 + r.id.toInt() * 10 + i, "আজকের শিরোনাম", body); body.take(80)
                    }
                    "wait" -> { delay((step.optString("value").toLongOrNull() ?: 1L).coerceIn(1, 60) * 1000); "অপেক্ষা" }
                    "" -> "ফাঁকা ধাপ"
                    else -> PhoneControl.run(app, action, step)
                }
            }.getOrElse { "ব্যর্থ: ${it.message}" }
            results += "$action: $res"
        }
        notify(app, 4000 + r.id.toInt(), "রুটিন: ${r.name}", results.joinToString("\n").ifBlank { "কোনো ধাপ নেই" })
        return results
    }

    private suspend fun speak(app: App, text: String) {
        if (text.isBlank()) return
        val sp = Speaker(app)
        sp.setLang(app.prefs.lang.first())
        delay(1500) // TTS ইঞ্জিন তৈরি হতে সময় লাগে
        sp.speak(text, app.prefs.persona.first())
        delay((text.length * 90L).coerceIn(1500, 20_000)) // মোটামুটি শেষ হওয়া পর্যন্ত
        sp.shutdown()
    }
}
