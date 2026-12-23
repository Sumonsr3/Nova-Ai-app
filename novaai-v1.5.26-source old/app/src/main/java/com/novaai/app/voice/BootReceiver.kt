package com.novaai.app.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.novaai.app.App
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Archer-এর BootReceiver মতো: Android 14+-এ বুট-পরবর্তী পটভূমি থেকে microphone foreground service শুরু করা যায় না
 * (ForegroundServiceStartNotAllowedException), তাই সেখানে কিছু করা হয় না; অ্যাপ খুললে MainActivity wake আবার চালু করে।
 * পুরোনো Android-এ আগের মতো wake/clap আবার চালু হয়। prefs পড়া আলাদা থ্রেডে (receiver-এর main thread আটকায় না)।
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        if (Build.VERSION.SDK_INT >= 34) return
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                val enabled = runCatching {
                    val p = (app as App).prefs
                    runBlocking { p.wakeEnabled.first() || p.clapEnabled.first() }
                }.getOrDefault(false)
                if (enabled && android.os.Build.VERSION.SDK_INT < 35) runCatching { WakeService.start(app) }
            } finally { pending.finish() }
        }.start()
    }
}
