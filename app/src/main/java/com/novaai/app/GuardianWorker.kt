package com.novaai.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Archer-এর "archer_proactive" (JW) অনুযায়ী পেছনের Awareness কর্মী:
 *  • Battery health tip — রাতভর ১০০%-এ চার্জে থাকার অভ্যাস দেখলে (৫ দিনে একবার)
 *  • Predictive battery warning — চার্জ না থাকলে ড্রেন-হার থেকে ব্যাটারি কখন শেষ হবে অনুমান
 *  • Usage nudge — একটা অ্যাপে অনেকক্ষণ কাটালে (১২ ঘণ্টায় একবার)
 *  • Self-update চেক
 * প্রতিটা নোটিফিকেশনে cooldown আছে, তাই বারবার বিরক্ত করে না।
 */
class GuardianWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val sp = ctx.getSharedPreferences("nova_proactive", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val bat = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bat?.let {
            val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (l >= 0) l * 100 / s else -1
        } ?: -1
        // ১০০%-এ status FULL হয়, CHARGING থাকে না — প্লাগ লাগানো আছে কিনা সেটাই দেখতে হবে।
        val plugged = (bat?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

        // ── চার্জ-সেশন ট্র্যাকিং (charge_start_ms / charge_start_pct / last_session_overnight) ──
        if (plugged) {
            if (sp.getLong("charge_start_ms", 0L) == 0L)
                sp.edit().putLong("charge_start_ms", now).putInt("charge_start_pct", level).apply()
            sp.edit().putInt("last_plugged_pct", level).apply()
        } else if (sp.getLong("charge_start_ms", 0L) != 0L) {
            val dur = now - sp.getLong("charge_start_ms", now)
            val overnight = dur >= 5 * 3600_000L && sp.getInt("last_plugged_pct", 0) >= 99
            sp.edit().putBoolean("last_session_overnight", overnight).putLong("charge_start_ms", 0L).apply()
        }

        // ── Battery health tip: রাতভর ১০০%-এ থাকার অভ্যাস থাকলে ৫ দিনে একবার ──
        if (plugged && level >= 99 && sp.getBoolean("last_session_overnight", false) &&
            now - sp.getLong("last_charge_nudge_ms", 0L) > 5 * 24 * 3600_000L) {
            notify(ctx, "Battery health tip",
                "Your phone often stays on the charger overnight at 100%. Unplugging around 80–90% preserves battery health.")
            sp.edit().putLong("last_charge_nudge_ms", now).apply()
        }

        // ── Predictive battery warning: ড্রেন-হার থেকে বাকি সময় অনুমান ──
        if (!plugged && level >= 0) {
            val prevPct = sp.getInt("sample_pct", -1); val prevMs = sp.getLong("sample_ms", 0L)
            sp.edit().putInt("sample_pct", level).putLong("sample_ms", now).apply()
            if (level <= 15 && now - sp.getLong("last_battery_fire_ms", 0L) > 2 * 3600_000L) {
                val hours = (now - prevMs) / 3_600_000.0
                val rate = if (prevPct > level && hours > 0.1) (prevPct - level) / hours else 0.0 // % প্রতি ঘণ্টা
                val mins = if (rate > 0) (level / rate * 60).toInt() else -1
                if (mins in 0..90) {
                    notify(ctx, "Battery will run out soon",
                        "Battery $level% with ~$mins min projected runtime. I suggest enabling battery saver now — tap to open Nova.")
                    sp.edit().putLong("last_battery_fire_ms", now).apply()
                } else if (level <= 10) {
                    notify(ctx, "Battery low: $level%", "Plug in the charger — wake listening drains the battery.")
                    sp.edit().putLong("last_battery_fire_ms", now).apply()
                }
            }
        } else sp.edit().putInt("sample_pct", -1).apply()

        // ── Usage nudge (Usage access থাকলে) ──
        runCatching {
            val usm = ctx.getSystemService(UsageStatsManager::class.java)
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 86_400_000, now)
            val top = stats?.maxByOrNull { it.totalTimeInForeground }
            if (top != null && top.totalTimeInForeground > 3 * 3600_000L &&
                now - sp.getLong("last_usage_nudge_ms", 0L) > 12 * 3600_000L) {
                notify(ctx, "Lots of time spent today",
                    "More than ${top.totalTimeInForeground / 3600_000} hours in ${top.packageName}.")
                sp.edit().putLong("last_usage_nudge_ms", now).apply()
            }
        }

        // ── Self-update চেক: প্রতিটা নতুন version-এ একবার (JSON manifest বা plain code) ──
        runCatching {
            val url = (ctx as App).prefs.updateUrlValue()
            if (url.isNotBlank()) {
                val manifest = com.novaai.app.data.Updater.fetchManifest(url)
                val latest = manifest?.versionCode ?: 0
                val mine = com.novaai.app.data.Updater.currentCode(ctx)
                if (latest > mine && sp.getInt("notified_update", 0) < latest) {
                    notify(ctx, "NovaAI update available",
                        "New version ${manifest?.versionName?.ifBlank { latest.toString() }} is available. Settings → About & Updates থেকে ইনস্টল করুন।")
                    sp.edit().putInt("notified_update", latest).apply()
                }
            }
        }
        return Result.success()
    }

    private fun notify(ctx: Context, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("nova_proactive", "Nova Proactive",
            NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Predictive interventions" })
        val open = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(title.hashCode(), NotificationCompat.Builder(ctx, "nova_proactive")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build())
    }

    companion object {
        fun schedule(ctx: Context) {
            // ড্রেন-হার মাপতে ৩০ মিনিট পরপর (আগে ৩ ঘণ্টা ছিল); UPDATE দিয়ে পুরোনো ইনস্টলেও নতুন ব্যবধান বসে।
            val req = PeriodicWorkRequestBuilder<GuardianWorker>(30, TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "guardian", ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}

/** ৩৬. Native shield-এর Java দিক: root/debug/emulator যাচাই (সতর্ক করে, বন্ধ করে না)। */
object SecurityCheck {
    fun report(): String {
        val root = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su").any { File(it).exists() } ||
            Build.TAGS?.contains("test-keys") == true
        val emu = Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("Emulator")
        val debug = android.os.Debug.isDebuggerConnected()
        return when {
            root -> "Warning: signs of root on this phone — keep your API key safe."
            emu -> "This looks like an emulator."
            debug -> "A debugger is attached."
            else -> "Security check passed."
        }
    }
}
