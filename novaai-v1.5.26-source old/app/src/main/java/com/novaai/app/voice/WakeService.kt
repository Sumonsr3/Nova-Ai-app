package com.novaai.app.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.novaai.app.App
import com.novaai.app.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Set to true by MainActivity when it was opened by the wake word; HomeScreen then starts Live Voice. */
object WakeBus { val request = MutableStateFlow(false) }

/**
 * Wake word = on-device TFLite model ("Hey Jarvis", openWakeWord pipeline) — Nova's own addition;
 * Archer itself uses a SpeechRecognizer phrase loop. Fully offline, no SpeechRecognizer loop. The recognizer loop remains only as a fallback
 * if the model fails to load. Double-clap detection shares the same mic stream.
 * Needs RECORD_AUDIO (and notifications on Android 13+).
 *
 * v0.2.83 hang fixes:
 *  - prefs are read OFF the main thread (runBlocking on main froze the app after a sticky restart);
 *  - trigger() no longer starts a SpeechRecognizer chain while the model is running (each wake
 *    spawned another recognizer loop that fought Live Voice for the mic);
 *  - the recognizer loop is a single de-duplicated chain;
 *  - the mic is fully RELEASED while Live Voice owns it and re-opened afterwards;
 *  - a dead AudioRecord (read() <= 0) no longer busy-spins the CPU: it sleeps and re-opens.
 */
class WakeService : Service() {
    companion object {
        @Volatile var running = false
        /** Set while Live Voice owns the microphone, so the two do not fight over it. */
        @Volatile var paused = false
        private val holders = java.util.concurrent.atomic.AtomicInteger(0)
        val micHeld: Boolean get() = holders.get() > 0
        private const val CH = "nova_wake"
        fun start(ctx: Context) { runCatching { ctx.startForegroundService(Intent(ctx, WakeService::class.java)) } }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, WakeService::class.java)) }
    }

    private val main = Handler(Looper.getMainLooper())
    private var sr: SpeechRecognizer? = null
    @Volatile private var phrases: List<String> = emptyList()
    @Volatile private var lastTrigger = 0L
    @Volatile private var clapRunning = false
    @Volatile private var modelRunning = false
    @Volatile private var recognizerMode = false
    @Volatile private var clapWanted = false
    /** Bumped only in onDestroy so stale background work of a dead instance can tell it is outdated. */
    @Volatile private var gen = 0
    private val listenRunnable = Runnable { listen() }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Nova wake word", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("nova_wake_alert", "Nova call", NotificationManager.IMPORTANCE_HIGH))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Nova শুনছে")
            .setContentText("Wake word চালু আছে")
            .setOngoing(true).build()
        // Android 14+ পটভূমি থেকে microphone FGS দিলে exception ছোড়ে; ক্র্যাশ না করে নিজে বন্ধ হই (Archer-এর "foreground-only" নীতি)
        try { ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
        catch (e: Exception) { running = false; stopSelf(); return START_NOT_STICKY }
        // Archer-এর VoiceForegroundService সবসময় START_NOT_STICKY (return 2) দেয়; null intent এলে নিজেই বন্ধ হয়।
        // START_STICKY-তে recents থেকে বন্ধ করার পর সিস্টেম মরা প্রসেসে সার্ভিস জোর করে তুলত আর অ্যাপ খোলার সাথে ভিড় করে হ্যাং হতো।
        // অ্যাপ খুললে MainActivity আবার চালু করে দেয়; reboot-এ BootReceiver।
        if (intent == null) { stopSelf(); return START_NOT_STICKY }
        val prefs = (application as App).prefs
        val myGen = gen
        // DataStore পড়া main thread-এ runBlocking করলে (বিশেষ করে recents থেকে বন্ধ করার পর sticky
        // restart-এ) অ্যাপ হ্যাং হয়। তাই আলাদা থ্রেডে পড়ে main-এ ফল আনি।
        Thread {
            val wakeOn = runCatching { runBlocking { prefs.wakeEnabled.first() } }.getOrDefault(false)
            val clapOn = runCatching { runBlocking { prefs.clapEnabled.first() } }.getOrDefault(false)
            val words = runCatching { runBlocking { prefs.wakeWords.first() } }.getOrDefault("")
            main.post {
                if (myGen != gen) return@post
                if (!wakeOn && !clapOn) { running = false; stopSelf(); return@post }
                running = true
                phrases = words.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                clapWanted = clapOn
                if (wakeOn) startModelWake() else if (clapOn) startClapDetector()
            }
        }.also { it.isDaemon = true; it.start() }
        return START_NOT_STICKY
    }

    private fun openRecorder(minBytes: Int): AudioRecord? {
        val rate = 16000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, minBytes))
        }.getOrNull() ?: return null
        if (rec.state != AudioRecord.STATE_INITIALIZED) { runCatching { rec.release() }; return null }
        if (runCatching { rec.startRecording() }.isFailure) { runCatching { rec.release() }; return null }
        holders.incrementAndGet()
        return rec
    }

    private fun closeRecorder(rec: AudioRecord?) {
        if (rec == null) return
        runCatching { rec.stop() }
        runCatching { rec.release() }
        holders.updateAndGet { maxOf(0, it - 1) }
    }

    /** Double-clap = two sharp loud peaks 250-900 ms apart. State lives in the caller. */
    private class ClapState { var noise = 300.0; var firstClapAt = 0L; var lastPeakAt = 0L }

    private fun clapStep(st: ClapState, buf: ShortArray, n: Int, now: Long): Boolean {
        var peak = 0; var sum = 0.0
        for (i in 0 until n) { val v = kotlin.math.abs(buf[i].toInt()); if (v > peak) peak = v; sum += v }
        val avg = sum / n
        val isClap = peak > 9000 && peak > st.noise * 6 && avg < peak * 0.35
        if (isClap && now - st.lastPeakAt > 180) {
            st.lastPeakAt = now
            if (st.firstClapAt != 0L && now - st.firstClapAt in 250..900) { st.firstClapAt = 0L; return true }
            st.firstClapAt = now
        } else {
            st.noise = st.noise * 0.95 + avg * 0.05
            if (st.firstClapAt != 0L && now - st.firstClapAt > 900) st.firstClapAt = 0L
        }
        return false
    }

    /** TFLite wake model on the mic stream; clap detection rides the same stream. */
    private fun startModelWake() {
        if (modelRunning) return
        modelRunning = true
        val myGen = gen
        Thread {
            val detectorRes = runCatching { WakeWordDetector(this) }
            val detector = detectorRes.getOrNull()
            if (detector == null) { // model load failed: old recognizer loop as fallback
                modelRunning = false
                recognizerMode = true
                // recognizer mic দখল করে থাকে — পাশাপাশি clap recorder খুললে দুজন mic নিয়ে লড়ে,
                // তাই fallback মোডে clap বন্ধ থাকে (model মোডে একই stream-এ চলে)।
                updateStatus("Wake মডেল load হয়নি (${detectorRes.exceptionOrNull()?.message?.take(60)}); recognizer fallback চলছে" +
                    if (clapWanted) " (clap এই মোডে বন্ধ)" else "")
                main.post { if (myGen == gen) again(0) }
                return@Thread
            }
            val chunk = ShortArray(1280)
            val clap = ClapState()
            var rec: AudioRecord? = null
            var failStreak = 0
            try {
                while (modelRunning && running && myGen == gen) {
                    if (paused) {
                        // Live চলাকালে মাইক পুরো ছেড়ে দাও — দুই recorder একসাথে থাকলে Live-এর মাইক আটকে অ্যাপ হ্যাং হয়।
                        if (rec != null) { closeRecorder(rec); rec = null }
                        Thread.sleep(300); continue
                    }
                    if (rec == null) {
                        rec = openRecorder(12800)
                        if (rec == null) {
                            updateStatus("মাইক পাওয়া যাচ্ছে না, আবার চেষ্টা হচ্ছে…")
                            Thread.sleep(3000); continue
                        }
                        detector.reset()
                        updateStatus("Wake word চালু আছে — Hey Jarvis বলুন")
                    }
                    var got = 0
                    while (got < 1280 && modelRunning && running && !paused) {
                        val n = rec.read(chunk, got, 1280 - got)
                        if (n <= 0) break
                        got += n
                    }
                    if (got < 1280) {
                        if (paused || !modelRunning || !running) continue
                        // read() ব্যর্থ: আগে এটা CPU 100% ঘুরত। এখন অল্প ঘুমিয়ে, বারবার ব্যর্থ হলে recorder নতুন করে খুলি।
                        Thread.sleep(40)
                        if (++failStreak > 25) { closeRecorder(rec); rec = null; failStreak = 0 }
                        continue
                    }
                    failStreak = 0
                    var rms = 0.0
                    for (v0 in chunk) rms += v0.toDouble() * v0
                    rms = kotlin.math.sqrt(rms / chunk.size)
                    val score = if (rms < 120.0) 0f else runCatching { detector.score(chunk) }.getOrDefault(0f)
                    val now = System.currentTimeMillis()
                    if (score > 0.5f && now - lastTrigger > 5000) {
                        lastTrigger = now
                        main.post { trigger() }
                        continue
                    }
                    if (clapWanted && clapStep(clap, chunk, chunk.size, now) && now - lastTrigger > 5000) {
                        lastTrigger = now
                        main.post { trigger() }
                    }
                }
            } catch (_: InterruptedException) {
            } finally {
                closeRecorder(rec)
                detector.close()
                if (myGen == gen) modelRunning = false
            }
        }.also { it.isDaemon = true; it.start() }
    }

    private fun listen() {
        if (!running || !recognizerMode) return
        if (paused || !SpeechRecognizer.isRecognitionAvailable(this)) { again(1500); return }
        runCatching { sr?.destroy() }
        val service = SpeechServices.list(this).firstOrNull()
        sr = (if (service != null) SpeechRecognizer.createSpeechRecognizer(this, service)
              else SpeechRecognizer.createSpeechRecognizer(this)).also { r ->
            r.setRecognitionListener(object : RecognitionListener {
                override fun onPartialResults(b: Bundle?) = check(b)
                override fun onResults(b: Bundle?) { check(b); again(400) }
                override fun onError(error: Int) = again(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 2500 else 600)
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(t: Int, b: Bundle?) {}
            })
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            })
        }
    }

    /** একটাই recognizer-চেইন থাকে: নতুন schedule আগেরটা বাতিল করে। */
    private fun again(delayMs: Long) {
        if (!recognizerMode) return
        main.removeCallbacks(listenRunnable)
        main.postDelayed(listenRunnable, delayMs)
    }

    private fun check(b: Bundle?) {
        fun norm(x: String) = x.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}\\s]"), " ").replace(Regex("\\s+"), " ").trim()
        val heard = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.map { norm(it) } ?: return
        val want = phrases.map { norm(it) }.filter { it.isNotEmpty() }
        if (want.isEmpty() || heard.none { h -> want.any { h.contains(it) } }) return
        val now = System.currentTimeMillis()
        if (now - lastTrigger < 5000) return
        lastTrigger = now
        sr?.cancel()
        trigger()
    }

    /** Double-clap wake when the phrase detector is off (or as fallback). */
    private fun startClapDetector() {
        if (clapRunning) return
        clapRunning = true
        val myGen = gen
        Thread {
            val buf = ShortArray(800)
            val clap = ClapState()
            var rec: AudioRecord? = null
            var failStreak = 0
            try {
                while (clapRunning && running && myGen == gen) {
                    if (paused) { if (rec != null) { closeRecorder(rec); rec = null }; Thread.sleep(300); continue }
                    if (rec == null) {
                        rec = openRecorder(6400)
                        if (rec == null) { Thread.sleep(3000); continue }
                    }
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) {
                        Thread.sleep(40)
                        if (++failStreak > 25) { closeRecorder(rec); rec = null; failStreak = 0 }
                        continue
                    }
                    failStreak = 0
                    val now = System.currentTimeMillis()
                    if (clapStep(clap, buf, n, now) && now - lastTrigger > 5000) {
                        lastTrigger = now
                        main.post { trigger() }
                    }
                }
            } catch (_: InterruptedException) {
            } finally {
                closeRecorder(rec)
                if (myGen == gen) clapRunning = false
            }
        }.also { it.isDaemon = true; it.start() }
    }

    private fun updateStatus(text: String) {
        val n = NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Nova শুনছে")
            .setContentText(text)
            .setOngoing(true).build()
        runCatching { getSystemService(NotificationManager::class.java).notify(1, n) }
    }

    private fun trigger() {
        // Live ওঠার আগেই wake mic ছেড়ে দাও — দুই recorder একসাথে থাকলে Live-এর mic আটকায়।
        // Live না উঠলে 20 সেকেন্ড পর wake আবার শুনতে শুরু করে।
        paused = true
        main.postDelayed({ if (!LiveService.running) paused = false }, 20_000)
        WakeBus.request.value = true
        val open = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("wake", true)
        // Background থেকে activity খোলা আটকে যেতে পারে: overlay window দেখিয়ে খুলি
        // (BAL ছাড়), নোটিফিকেশন fallback হিসেবে থাকেই।
        val wm = getSystemService(android.view.WindowManager::class.java)
        val dot = android.view.View(this)
        val lp = android.view.WindowManager.LayoutParams(1, 1,
            if (android.provider.Settings.canDrawOverlays(this))
                android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            android.graphics.PixelFormat.TRANSLUCENT).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START }
        val added = runCatching { wm.addView(dot, lp) }.isSuccess
        main.postDelayed({ runCatching { startActivity(open) } }, 200)
        if (added) main.postDelayed({ runCatching { wm.removeView(dot) } }, 2500)
        val pi = PendingIntent.getActivity(this, 7, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, "nova_wake_alert")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Nova")
            .setContentText("ট্যাপ করে কথা বলুন")
            .setCategory(Notification.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi).setAutoCancel(true).build()
        getSystemService(NotificationManager::class.java).notify(2, n)
        // শুধু fallback recognizer মোডে আবার শোনা শুরু (model মোডে আর recognizer চালু করা হয় না)
        if (recognizerMode) again(8000)
    }

    override fun onDestroy() {
        gen++
        clapRunning = false
        modelRunning = false
        recognizerMode = false
        running = false
        main.removeCallbacksAndMessages(null)
        runCatching { sr?.destroy() }; sr = null
        super.onDestroy()
    }
}
