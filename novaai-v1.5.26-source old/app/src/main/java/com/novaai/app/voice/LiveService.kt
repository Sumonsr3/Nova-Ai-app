package com.novaai.app.voice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Keeps the microphone alive while a Live Voice session runs, so the session survives when a voice
 * command opens another app (Android silences the mic of a backgrounded app without a foreground service).
 */
class LiveService : Service() {
    companion object {
        @Volatile var running = false
        /** Set by the ViewModel; called when the user taps "বন্ধ করুন" in the notification. */
        @Volatile var onStopRequested: (() -> Unit)? = null
        /** microphone FGS শুরু করতে না পারলে (অ্যাপ ব্যাকগ্রাউন্ডে) ViewModel-কে জানায়, ক্র্যাশ করে না। */
        @Volatile var onStartFailed: (() -> Unit)? = null
        fun start(ctx: Context) { runCatching { ctx.startForegroundService(Intent(ctx, LiveService::class.java)) } }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, LiveService::class.java)) }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // অডিও রুট: কমিউনিকেশন মোড + স্পিকার — Live-এর শব্দ স্পিকারে, মাইক AEC পায়
        runCatching {
            val am = getSystemService(android.media.AudioManager::class.java)
            am.mode = android.media.AudioManager.MODE_IN_COMMUNICATION
            // Bluetooth হেডসেট থাকলে শব্দ সেখানে, নইলে স্পিকার (Archer-এর রুট লজিক)
            val bt = am.availableCommunicationDevices.firstOrNull {
                it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET }
            if (bt != null) am.setCommunicationDevice(bt)
            else @Suppress("DEPRECATION") am.isSpeakerphoneOn = true
        }
        if (intent?.action == "STOP") { onStopRequested?.invoke(); stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("nova_live", "Nova live voice", NotificationManager.IMPORTANCE_LOW))
        val stopPi = PendingIntent.getService(this, 11, Intent(this, LiveService::class.java).setAction("STOP"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, "nova_live")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Nova লাইভ ভয়েস চলছে")
            .setContentText("মাইক চালু আছে")
            .addAction(0, "বন্ধ করুন", stopPi)
            .setOngoing(true).build()
        // Archer f(): startForeground-এর SecurityException/IllegalStateException ধরে নিঃশব্দে থামে, ক্র্যাশ নয়।
        try { ServiceCompat.startForeground(this, 4, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
        catch (e: Exception) { android.util.Log.w("LiveService", "mic FGS blocked: ${e.javaClass.simpleName}: ${e.message}"); running = false
            // VM-কে জানাই: নইলে সেশন "চালু" দেখাবে কিন্তু মাইক থাকবে না
            onStartFailed?.invoke(); stopSelf(); return START_NOT_STICKY }
        running = true
        // Live চলাকালে CPU জেগে থাকবে (রেফারেন্সের WAKE_LOCK-এর মতো)
        runCatching {
            val pm = getSystemService(android.os.PowerManager::class.java)
            wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "NovaAI:live")
                .apply { setReferenceCounted(false); acquire(30 * 60 * 1000L) }
        }
        return START_NOT_STICKY
    }

    private var wakeLock: android.os.PowerManager.WakeLock? = null
    override fun onDestroy() {
        runCatching {
            val am = getSystemService(android.media.AudioManager::class.java)
            am.clearCommunicationDevice()
            am.mode = android.media.AudioManager.MODE_NORMAL
            @Suppress("DEPRECATION") am.isSpeakerphoneOn = false
        }
        running = false
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        super.onDestroy()
    }
}
