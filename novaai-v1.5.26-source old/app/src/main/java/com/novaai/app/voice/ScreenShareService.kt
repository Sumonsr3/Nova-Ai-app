package com.novaai.app.voice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.io.ByteArrayOutputStream

/**
 * Captures the screen (about 1 frame/second, max 720 px) and hands JPEGs to [FrameBus] for the Live session.
 * Runs as a foreground service (mediaProjection + microphone) so Live Voice keeps working while you use other apps.
 * Everything visible on screen is sent to Google while this is on; secure windows (FLAG_SECURE) are blanked by Android.
 */
class ScreenShareService : Service() {
    companion object {
        @Volatile var running = false
        private const val CH = "nova_share"
        fun start(ctx: Context, code: Int, data: Intent) {
            ctx.startForegroundService(Intent(ctx, ScreenShareService::class.java).putExtra("code", code).putExtra("data", data))
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, ScreenShareService::class.java)) }
    }

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var last = 0L
    private val mainHandler = Handler(android.os.Looper.getMainLooper())
    private var overlayWm: android.view.WindowManager? = null
    private var overlayBox: android.widget.LinearLayout? = null
    private var overlayThumb: android.widget.ImageView? = null

    /** Floating "SCREEN SHARE" popup with a live thumbnail, draggable — ported from Archer AI. */
    private fun addOverlay() {
        mainHandler.post {
            try {
                if (overlayBox != null) return@post
                if (!android.provider.Settings.canDrawOverlays(this)) return@post
                val d = resources.displayMetrics.density
                val box = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    gravity = android.view.Gravity.CENTER_HORIZONTAL
                    setBackgroundColor(0xE6070B09.toInt())
                    setPadding((6 * d).toInt(), (4 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
                }
                box.addView(
                    android.widget.TextView(this).apply {
                        text = "SCREEN SHARE"
                        textSize = 9f
                        setTextColor(0xFF00E676.toInt())
                        gravity = android.view.Gravity.CENTER
                    },
                )
                val iv = android.widget.ImageView(this).apply {
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                }
                box.addView(iv, android.widget.LinearLayout.LayoutParams((64 * d).toInt(), (112 * d).toInt()))
                val lp = android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                    android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = android.view.Gravity.TOP or android.view.Gravity.END
                    x = (8 * d).toInt(); y = (140 * d).toInt()
                }
                val w = getSystemService(android.view.WindowManager::class.java)
                var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
                box.setOnTouchListener { _, e ->
                    when (e.action) {
                        android.view.MotionEvent.ACTION_DOWN -> {
                            downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; true
                        }
                        android.view.MotionEvent.ACTION_MOVE -> {
                            lp.x = startX - (e.rawX - downX).toInt()
                            lp.y = startY + (e.rawY - downY).toInt()
                            try { w.updateViewLayout(box, lp) } catch (_: Exception) {}
                            true
                        }
                        else -> true
                    }
                }
                w.addView(box, lp)
                overlayWm = w; overlayBox = box; overlayThumb = iv
            } catch (_: Exception) {
            }
        }
    }

    private fun removeOverlay() {
        mainHandler.post {
            try { overlayBox?.let { overlayWm?.removeView(it) } } catch (_: Exception) {}
            overlayBox = null; overlayThumb = null
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        val code = intent?.getIntExtra("code", 0) ?: 0
        val data = intent?.let { IntentCompat.getParcelableExtra(it, "data", Intent::class.java) }
        if (data == null) { stopSelf(); return START_NOT_STICKY }

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Nova screen share", NotificationManager.IMPORTANCE_LOW))
        val stopPi = PendingIntent.getService(this, 9, Intent(this, ScreenShareService::class.java).setAction("STOP"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Nova আপনার স্ক্রিন দেখছে")
            .setContentText("বন্ধ করতে ট্যাপ করুন")
            .setContentIntent(stopPi)
            .addAction(0, "বন্ধ করুন", stopPi)
            .setOngoing(true).build()
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (runCatching { ServiceCompat.startForeground(this, 3, n, types) }.isFailure) { stopSelf(); return START_NOT_STICKY }

        thread = HandlerThread("nova-share").also { it.start() }
        val h = Handler(thread!!.looper)
        val mp = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() { override fun onStop() { stopSelf() } }, h)

        val m = resources.displayMetrics
        val scale = minOf(1f, 720f / maxOf(m.widthPixels, m.heightPixels))
        val w = (m.widthPixels * scale).toInt().coerceAtLeast(2)
        val ht = (m.heightPixels * scale).toInt().coerceAtLeast(2)
        val r = ImageReader.newInstance(w, ht, PixelFormat.RGBA_8888, 2)
        reader = r
        display = mp.createVirtualDisplay("nova-share", w, ht, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, h)
        r.setOnImageAvailableListener({ rd ->
            val img = rd.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                val sink = FrameBus.sink
                if ((sink != null || overlayThumb != null) && now - last >= 1000) {
                    last = now
                    val p = img.planes[0]
                    val rowPad = p.rowStride - p.pixelStride * w
                    val full = Bitmap.createBitmap(w + rowPad / p.pixelStride, ht, Bitmap.Config.ARGB_8888)
                    full.copyPixelsFromBuffer(p.buffer)
                    val bmp = Bitmap.createBitmap(full, 0, 0, w, ht)
                    if (sink != null) {
                        val out = ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.JPEG, 60, out)
                        sink(out.toByteArray())
                    }
                    overlayThumb?.let { iv ->
                        val th = Bitmap.createScaledBitmap(bmp, 128, 128 * bmp.height / bmp.width, true)
                        mainHandler.post { iv.setImageBitmap(th) }
                    }
                }
            } finally { img.close() }
        }, h)
        running = true
        addOverlay()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        removeOverlay()
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        thread?.quitSafely()
        super.onDestroy()
    }
}
