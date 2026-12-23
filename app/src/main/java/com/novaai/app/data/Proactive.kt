package com.novaai.app.data

import android.app.AppOpsManager
import android.app.Application
import android.app.usage.UsageStatsManager
import android.os.Process

/**
 * Archer-এর AbstractC1254f9 অনুযায়ী: লাইভ সেশনে persona নিজে থেকে কখন কথা বলবে।
 * ফলাফল একটা সিস্টেম-নির্দেশ (মডেলকে পাঠানো হয়); মডেল নিজের গলা ও persona-র ভঙ্গিতে বলে।
 */
object Proactive {
    private val MEDIA = listOf("youtube", "facebook", "instagram", "tiktok", "musically", "netflix", "mxplayer", "vlc", "chrome", "reels", "shorts")
    private const val COOLDOWN_MS = 1_500_000L          // ২৫ মিনিট
    private const val ABSENCE_MS = 14_400_000L          // ৪ ঘণ্টা
    private const val BREAK_MS = 2_700_000L             // ৪৫ মিনিট টানা

    class TopApp(val minutes: Long, val label: String, val pkg: String)
    class Input(
        val now: Long, val lastSessionEnd: Long, val continuousMs: Long, val lastProactiveMs: Long,
        val topApp: TopApp?, val hour: Int, val battery: Int?, val charging: Boolean,
    )

    fun directive(i: Input, sessionStart: Boolean): String? {
        if (sessionStart && i.lastSessionEnd > 0) {
            val gap = i.now - i.lastSessionEnd
            if (gap >= ABSENCE_MS) {
                val h = maxOf(1L, gap / 3_600_000)
                return "[PROACTIVE AWARENESS - CARING GREETING] The user hasn't spoken with you for about $h hours. " +
                    "Warmly and naturally check in right now (for example asking where they were or how they've been, in their preferred language)."
            }
        }
        if (i.lastProactiveMs > 0 && i.now - i.lastProactiveMs < COOLDOWN_MS) return null
        i.topApp?.let { t ->
            if (t.minutes >= 45) {
                val media = MEDIA.any { t.label.lowercase().contains(it) || t.pkg.lowercase().contains(it) }
                return "[PROACTIVE AWARENESS - SCREEN TIME CARE] The user has been ${if (media) "watching/browsing " else "using "}${t.label} " +
                    "for roughly ${t.minutes} minutes recently. Gently show care and suggest resting their eyes or taking a short break (1-2 natural sentences)."
            }
        }
        if (i.continuousMs >= BREAK_MS)
            return "[PROACTIVE AWARENESS - BREAK CARE] We have been working/talking continuously for ${i.continuousMs / 60_000} minutes. " +
                "Kindly remind the user to drink some water and stretch for a minute."
        val b = i.battery
        if (b != null && b in 1..14 && !i.charging)
            return "[PROACTIVE AWARENESS - BATTERY CARE] The phone battery is down to $b% and not charging. " +
                "Politely alert the user and offer to turn on Battery Saver if they'd like."
        if (sessionStart && i.hour in 0..4)
            return "[PROACTIVE AWARENESS - LATE NIGHT CARE] It is late at night (${i.hour}:00 hour). " +
                "Briefly greet them warmly and gently remind them not to stay up too late."
        return null
    }

    /** ব্যবহার-পরিসংখ্যান অনুমতি থাকলে গত ২ ঘণ্টায় সবচেয়ে বেশি চলা অ্যাপ (≥১০ মিনিট, launcher ও Nova বাদে)। */
    fun topApp(app: Application, now: Long): TopApp? = runCatching {
        val ops = app.getSystemService(AppOpsManager::class.java)
        val granted = (if (android.os.Build.VERSION.SDK_INT >= 29)
            ops.unsafeCheckOpNoThrow("android:get_usage_stats", Process.myUid(), app.packageName)
        else @Suppress("DEPRECATION") ops.checkOpNoThrow("android:get_usage_stats", Process.myUid(), app.packageName)) == AppOpsManager.MODE_ALLOWED
        if (!granted) return@runCatching null
        val usm = app.getSystemService(UsageStatsManager::class.java)
        val best = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 7_200_000, now).orEmpty()
            .filter { it.packageName != app.packageName && !it.packageName.contains("launcher", true) && it.totalTimeInForeground >= 600_000 }
            .maxByOrNull { it.totalTimeInForeground } ?: return@runCatching null
        val label = runCatching { app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(best.packageName, 0)).toString() }
            .getOrDefault(best.packageName)
        TopApp(best.totalTimeInForeground / 60_000, label, best.packageName)
    }.getOrNull()
}
