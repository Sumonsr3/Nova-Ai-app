package com.novaai.app.health

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.novaai.app.access.NovaAccessibilityService
import com.novaai.app.voice.WakeService

/**
 * Maya-র wake-health / accessibility-health ধারণা থেকে (clean-room, নিজের কোড):
 * কিছু না চললে শুধু "হচ্ছে না" নয় — কারণ ধরে বলা আর এক-ট্যাপ fix-এর পথ।
 */
object Health {
    data class Item(val title: String, val ok: Boolean, val detail: String, val fix: String = "")

    private fun granted(ctx: Context, perm: String) =
        ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED

    fun wakeItems(ctx: Context, wakeOn: Boolean, clapOn: Boolean): List<Item> {
        val pm = ctx.getSystemService(PowerManager::class.java)
        val batteryOk = pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
        val micOk = granted(ctx, Manifest.permission.RECORD_AUDIO)
        val notifOk = Build.VERSION.SDK_INT < 33 || granted(ctx, Manifest.permission.POST_NOTIFICATIONS)
        return listOf(
            Item("Wake / clap চালু", wakeOn || clapOn,
                if (wakeOn || clapOn) "চালু আছে" else "দুটোই বন্ধ — Hey Jarvis / তালিতে জাগবে না"),
            Item("Wake service চলছে", WakeService.running,
                if (WakeService.running) "background-এ শুনছে"
                else "service চলছে না — ফোন মেরে ফেলেছে বা force stop হয়েছে হতে পারে"),
            Item("মাইক permission", micOk,
                if (micOk) "আছে" else "নেই — wake শুনতেই পারবে না", "app_settings"),
            Item("Notification permission", notifOk,
                if (notifOk) "আছে" else "নেই — foreground service টিকতে সমস্যা হতে পারে", "app_settings"),
            Item("Battery optimisation থেকে ছাড়", batteryOk,
                if (batteryOk) "ছাড় পেয়েছে" else "ছাড় নেই — ফোন background-এ Nova মেরে ফেলতে পারে", "battery"),
            Item("Autostart (${Build.MANUFACTURER})", false,
                "Xiaomi/Oppo/vivo জাতীয় ফোনে Autostart চালু না থাকলে reboot-এর পর wake আসে না — " +
                    "Settings → Apps → Nova → Autostart চালু করুন", "app_settings"),
        )
    }

    fun accessibilityEnabled(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        return flat.split(':').any { it.startsWith(ctx.packageName + "/") }
    }

    fun notificationListenerEnabled(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(':').any { it.startsWith(ctx.packageName + "/") }
    }

    /** Maya-র মতো: payment app accessibility চালু থাকলে অনেক সময় খোলে না — তালিকা ধরে জানানো। */
    val PAYMENT_APPS = listOf(
        "com.bKash.customerapp" to "bKash", "com.konasl.nagad" to "Nagad",
        "com.dbbl.mbs.apps.main" to "Rocket", "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "net.one97.paytm" to "Paytm", "com.phonepe.app" to "PhonePe",
    )

    fun installedPaymentApps(ctx: Context): List<String> =
        PAYMENT_APPS.filter { (pkg, _) ->
            runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        }.map { it.second }

    fun accessibilityItems(ctx: Context): List<Item> {
        val enabled = accessibilityEnabled(ctx)
        val running = NovaAccessibilityService.instance != null
        val notif = notificationListenerEnabled(ctx)
        val overlay = Settings.canDrawOverlays(ctx)
        val pay = installedPaymentApps(ctx)
        return listOf(
            Item("Accessibility চালু (Settings-এ)", enabled,
                if (enabled) "চালু করা আছে" else "বন্ধ — WhatsApp/স্ক্রিন পড়া/tap-type চলবে না", "accessibility"),
            Item("Accessibility service জীবিত", running,
                when {
                    running -> "চলছে"
                    enabled -> "চালু করা আছে কিন্তু service মরে গেছে (crash / ফোন মেরেছে / Active apps থেকে stop) — " +
                        "Settings-এ বন্ধ করে আবার চালু করুন"
                    else -> "চালুই করা হয়নি"
                }, "accessibility"),
            Item("Notification access", notif,
                if (notif) "আছে" else "নেই — notification পড়া/auto-reply চলবে না", "notification_access"),
            Item("অন্য অ্যাপের উপরে দেখানো (overlay)", overlay,
                if (overlay) "আছে" else "নেই — floating HUD আসবে না", "overlay"),
            Item("Payment app সতর্কতা", pay.isEmpty(),
                if (pay.isEmpty()) "পরিচিত payment app পাওয়া যায়নি"
                else "${pay.joinToString()} আছে — এগুলো accessibility চালু থাকলে খুলতে না চাইলে " +
                    "নিচের বোতামে accessibility settings খুলে সাময়িক বন্ধ করে কাজ শেষে আবার চালু করুন",
                "accessibility"),
        )
    }

    fun fixIntent(ctx: Context, fix: String): Intent? = when (fix) {
        "app_settings" -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${ctx.packageName}"))
        "battery" -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${ctx.packageName}"))
        "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        "notification_access" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${ctx.packageName}"))
        else -> null
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun summaryText(ctx: Context, wakeOn: Boolean, clapOn: Boolean): String {
        fun line(i: Item) = (if (i.ok) "✓ " else "✗ ") + i.title + ": " + i.detail
        return "Wake health:\n" + wakeItems(ctx, wakeOn, clapOn).joinToString("\n") { line(it) } +
            "\nAccessibility health:\n" + accessibilityItems(ctx).joinToString("\n") { line(it) } + "\n" + A11yHealth.statusLine(ctx)
    }
}

/** Maya wake-health banner-এর clean-room রূপ: wake ব্যর্থ হলে কারণ ধরে Home-এ banner + fix বাটন। */
object WakeHealth {
    private fun p(ctx: Context) = ctx.getSharedPreferences("nova_wake_health", Context.MODE_PRIVATE)
    fun recordWake(ctx: Context) = p(ctx).edit()
        .putLong("last_wake", System.currentTimeMillis()).apply()
    fun dismissToday(ctx: Context) = p(ctx).edit()
        .putLong("dismissed", System.currentTimeMillis()).apply()

    data class Diag(val title: String, val reason: String, val fix: String, val fixLabel: String)

    /** null = সব ঠিক / banner দেখানোর দরকার নেই। */
    fun diagnose(ctx: Context, wakeOn: Boolean, clapOn: Boolean): Diag? {
        if (!wakeOn && !clapOn) return null
        val now = System.currentTimeMillis()
        if (now - p(ctx).getLong("dismissed", 0) < 24 * 3600_000L) return null
        val micOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val pm = ctx.getSystemService(PowerManager::class.java)
        val batteryOk = pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
        val lastWake = p(ctx).getLong("last_wake", 0)
        val stale = lastWake > 0 && now - lastWake > 24 * 3600_000L
        return when {
            !micOk -> Diag("Wake শুনতে পারছে না",
                "ফোন মাইক permission ফিরিয়ে নিয়েছে, তাই ডাক শোনা যাচ্ছে না।",
                "app_settings", "মাইক allow করো")
            !WakeService.running -> Diag("Wake বন্ধ হয়ে গেছে",
                "ফোন background-এ Nova-কে বন্ধ করে দিয়েছে হতে পারে। Autostart চালু করে আবার শোনো।",
                "rearm", "আবার চালু করো")
            stale && !batteryOk -> Diag("কাল থেকে একবারও জাগেনি",
                "ফোন background-এ Nova বন্ধ করে দিচ্ছে। Battery optimisation থেকে ছাড় দাও।",
                "battery", "Battery setting খোলো")
            stale -> Diag("কাল থেকে একবারও জাগেনি",
                "অন্য অ্যাপ মাইক ধরে থাকতে পারে, বা Quick Settings-এ Microphone access বন্ধ।",
                "rearm", "আবার শোনো")
            else -> null
        }
    }

    fun runFix(ctx: Context, fix: String) {
        when (fix) {
            "battery" -> runCatching { ctx.startActivity(Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + ctx.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "app_settings" -> runCatching { ctx.startActivity(Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + ctx.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "rearm" -> { WakeService.stop(ctx); WakeService.start(ctx) }
        }
    }
}

/**
 * তালিকা ২ — Maya-র accessibility সুরক্ষা ব্যবস্থার clean-room রূপ (কোড মিলিয়ে দেখা, নিজের লেখা):
 * service বন্ধ/মরে গেলে কারণ ধরে Home-এ banner; WRITE_SECURE_SETTINGS একবার ADB/root দিয়ে
 * grant পেলে Nova নিজেই accessibility আবার চালু করে, payment app-এর জন্য সাময়িক বন্ধও করে
 * (Maya: Settings.Secure enabled_accessibility_services-এ component যোগ/বাদ + accessibility_enabled)।
 */
object A11yHealth {
    private fun p(ctx: Context) = ctx.getSharedPreferences("nova_a11y_health", Context.MODE_PRIVATE)

    fun recordAlive(ctx: Context) = p(ctx).edit()
        .putLong("last_alive", System.currentTimeMillis())
        .putBoolean("paused_by_user", false).apply()

    fun recordGone(ctx: Context, reason: String) = p(ctx).edit()
        .putLong("last_gone", System.currentTimeMillis())
        .putString("gone_reason", reason).apply()

    fun dismissToday(ctx: Context) = p(ctx).edit()
        .putLong("dismissed", System.currentTimeMillis()).apply()

    /** এক-ট্যাপ fix সম্ভব কিনা: ADB/root grant পেলে true। */
    fun canSelfFix(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, "android.permission.WRITE_SECURE_SETTINGS") ==
            PackageManager.PERMISSION_GRANTED

    fun adbCommand(ctx: Context) =
        "adb shell pm grant ${ctx.packageName} android.permission.WRITE_SECURE_SETTINGS"

    fun copyAdb(ctx: Context): String {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("nova-adb", adbCommand(ctx)))
        return "ADB command copy হয়েছে। Computer-এ একবার চালালেই Nova নিজে accessibility " +
            "আবার চালু / payment-এর জন্য সাময়িক বন্ধ করতে পারবে: ${adbCommand(ctx)}"
    }

    private fun component(ctx: Context): String =
        ComponentName(ctx, NovaAccessibilityService::class.java).flattenToShortString()

    /** Maya-র মতো নিজে চালু/বন্ধ। অন্য অ্যাপের accessibility entry ছোঁয়া হয় না। */
    fun selfSet(ctx: Context, enable: Boolean): String {
        if (!canSelfFix(ctx)) return "এক-ট্যাপ fix-এর permission এখনো নেই। " + copyAdb(ctx)
        return runCatching {
            val cr = ctx.contentResolver
            val flat = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            val others = flat.split(':').filter {
                it.isNotBlank() && !it.startsWith(ctx.packageName + "/")
            }
            // চালু থাকা অবস্থায় মরে গেলে একই entry আবার লিখলে system rebind করে না —
            // Maya-র মতো বাদ দিয়ে ৭০০ms পরে আবার যোগ (background thread-এ)
            if (enable && flat.split(':').any { it.startsWith(ctx.packageName + "/") }) {
                p(ctx).edit().putBoolean("paused_by_user", false).apply()
                Thread {
                    runCatching {
                        Settings.Secure.putString(cr,
                            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others.joinToString(":"))
                        Thread.sleep(700)
                        Settings.Secure.putString(cr,
                            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                            (others + component(ctx)).joinToString(":"))
                        Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                    }
                }.start()
                return "Accessibility বন্ধ করে আবার চালু করছি (মরে যাওয়া service জাগাতে)।"
            }
            val next = if (enable) others + component(ctx) else others
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                next.joinToString(":"))
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED,
                if (next.isEmpty()) 0 else 1)
            p(ctx).edit().putBoolean("paused_by_user", !enable).apply()
            if (enable) "Accessibility আবার চালু করে দিলাম।"
            else "Accessibility সাময়িক বন্ধ করলাম — payment app-এর কাজ শেষে " +
                "Health Check পেজ থেকে বা আমাকে বলে আবার চালু করে নিও।"
        }.getOrElse { "নিজে বদলানো গেল না (${it.message}) — Settings থেকে করো।" }
    }

    /** Maya-র root পথ: su দিয়ে নিজেকেই grant। শুধু বোতাম চাপলেই চলে। */
    fun rootGrant(ctx: Context): String {
        if (canSelfFix(ctx)) return "এক-ট্যাপ fix permission আগেই আছে।"
        return runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c",
                "pm grant ${ctx.packageName} android.permission.WRITE_SECURE_SETTINGS"))
            val done = proc.waitFor(25, java.util.concurrent.TimeUnit.SECONDS)
            if (!done) { proc.destroy(); "Root grant সময়মতো শেষ হয়নি।" }
            else if (canSelfFix(ctx)) "Root দিয়ে grant হয়ে গেছে — এখন এক-ট্যাপ fix চলবে।"
            else "Root grant হয়নি (ফোন rooted নয় হতে পারে)। ADB command-টাই পথ।"
        }.getOrElse { "Root পাওয়া যায়নি। ADB command-টাই পথ: ${adbCommand(ctx)}" }
    }

    fun statusLine(ctx: Context): String {
        val alive = NovaAccessibilityService.instance != null
        val paused = p(ctx).getBoolean("paused_by_user", false)
        return "এক-ট্যাপ fix (WRITE_SECURE_SETTINGS): " +
            (if (canSelfFix(ctx)) "আছে — নিজে চালু/সাময়িক বন্ধ পারি"
             else "নেই — ADB একবার: ${adbCommand(ctx)}") +
            (if (paused && !alive) "; এখন payment-এর জন্য সাময়িক বন্ধ রাখা আছে" else "")
    }

    /** null = ঠিক আছে / banner লাগবে না। প্রথম setup-এ নাগ করে না। */
    fun diagnose(ctx: Context): WakeHealth.Diag? {
        if (NovaAccessibilityService.instance != null) return null
        val now = System.currentTimeMillis()
        if (now - p(ctx).getLong("dismissed", 0) < 24 * 3600_000L) return null
        if (android.os.SystemClock.elapsedRealtime() < 5 * 60_000L) return null // reboot-এর পর bind-এর সময় দাও
        val lastAlive = p(ctx).getLong("last_alive", 0)
        if (lastAlive == 0L) return null // কখনো চালুই হয়নি — Health পেজেই পথ আছে
        val enabled = Health.accessibilityEnabled(ctx)
        val paused = p(ctx).getBoolean("paused_by_user", false)
        return when {
            enabled -> WakeHealth.Diag("Accessibility চালু আছে কিন্তু চলছে না",
                "ফোন service-টা মেরে ফেলেছে, crash হয়েছে, বা Active apps থেকে stop হয়েছে হতে পারে। " +
                    if (canSelfFix(ctx)) "এক ট্যাপেই আবার চালু করে দিচ্ছি।"
                    else "Settings-এ বন্ধ করে আবার চালু করো; Autostart আর Battery ছাড়ও দেখে নিও।",
                if (canSelfFix(ctx)) "self_enable" else "settings",
                if (canSelfFix(ctx)) "আবার চালু করো" else "Accessibility settings খোলো")
            paused -> null // নিজেই payment-এর জন্য বন্ধ রেখেছে
            now - lastAlive < 7 * 24 * 3600_000L -> WakeHealth.Diag("Accessibility বন্ধ হয়ে গেছে",
                "Settings থেকে বন্ধ হয়েছে, force stop হয়েছে, বা payment app-এর জন্য বন্ধ ছিল হতে পারে। " +
                    "এটা ছাড়া WhatsApp/স্ক্রিন পড়া/tap-type চলবে না।",
                if (canSelfFix(ctx)) "self_enable" else "settings",
                if (canSelfFix(ctx)) "আবার চালু করো" else "Accessibility settings খোলো")
            else -> null
        }
    }

    fun runFix(ctx: Context, fix: String) {
        when (fix) {
            "self_enable" -> selfSet(ctx, true)
            "settings" -> runCatching { ctx.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}
