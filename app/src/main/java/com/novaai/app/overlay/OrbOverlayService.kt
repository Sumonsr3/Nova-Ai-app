package com.novaai.app.overlay

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.novaai.app.MainActivity
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Archer-এর ArcherOverlayService-এর মতো ভাসমান HUD (SYSTEM_ALERT_WINDOW)।
 * প্যানেল: শিরোনাম + ( − ↗ ✕ ) + avatar বৃত্ত + অবস্থা + START AI/TERMINATE + MUTE।
 * "−" প্যানেল লুকিয়ে ৫৮dp বুদবুদ দেখায়; বুদবুদে ট্যাপ করলে প্যানেল ফেরে। "↗" অ্যাপ খুলে HUD বন্ধ করে।
 * শিরোনাম/অবতার/বুদবুদ টেনে সরানো যায় (১০px-এর কম নড়লে ট্যাপ)।
 */
class OrbOverlayService : Service() {
    companion object {
        @Volatile var running = false
        private const val PREFS = "nova_setup"
        fun enabled(ctx: Context) = ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("overlay_on", false)
        fun setEnabled(ctx: Context, on: Boolean) = ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("overlay_on", on).apply()
        /** অনুমতি থাকলে চালু করে; না থাকলে false। */
        fun start(ctx: Context): Boolean {
            // Sk-এর নিয়ম: শুধু Live mode চালু থাকলেই floating HUD; Live বন্ধ থাকলে কখনো নয়
            if (!HudBridge.liveOn) return false
            if (!Settings.canDrawOverlays(ctx)) return false
            runCatching { ctx.startForegroundService(Intent(ctx, OrbOverlayService::class.java)) }
            return true
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, OrbOverlayService::class.java)) }

        // Archer ST enum-এর রং (C2708w7 / C2734wU থেকে)
        fun textColor(st: String) = when (st) {
            "IDLE" -> 0xFF80CBC4; "CONNECTING", "THINKING" -> 0xFFFFD54F; "LISTENING" -> 0xFF5FE1FF
            "SPEAKING" -> 0xFF00FF66; else -> 0xFFFF6B6B }.toInt()
        fun dotColor(st: String) = when (st) { "IDLE" -> 0xFF4CAF50; "ERROR" -> 0xFFFF5252; else -> 0xFF00FF66 }.toInt()
        fun orbColor(st: String) = when (st) {
            "IDLE" -> 0xFF1FA86B; "CONNECTING", "THINKING" -> 0xFFFFD54F; "LISTENING" -> 0xFF00E5FF
            "SPEAKING" -> 0xFF00FF66; else -> 0xFFFF5252 }.toInt()
    }

    private var wm: WindowManager? = null
    private var root: FrameLayout? = null
    private var lp: WindowManager.LayoutParams? = null
    private val main = Handler(Looper.getMainLooper())

    // HUD অংশ (Archer: c=panel d=bubble f/l=orb n=status m=dot o=start p=mute)
    private var panel: LinearLayout? = null
    private var bubble: FrameLayout? = null
    private var orbBig: HudOrbView? = null
    private var orbMini: HudOrbView? = null
    private var avatarImg: ImageView? = null
    private var statusTv: TextView? = null
    private var dot: View? = null
    private var startTv: TextView? = null
    private var muteTv: TextView? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("nova_overlay", "Nova floating HUD", NotificationManager.IMPORTANCE_MIN))
        val pi = PendingIntent.getActivity(this, 21, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, "nova_overlay")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Nova HUD চালু").setContentText("ভাসমান ভয়েস HUD সক্রিয়")
            .setContentIntent(pi).setOngoing(true).build()
        ServiceCompat.startForeground(this, 31, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        if (root == null) addView()
        main.removeCallbacks(watchRunnable); main.post(watchRunnable)
        running = true
        return START_STICKY
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun box(fill: String, stroke: String) = GradientDrawable().apply {
        setColor(Color.parseColor(fill)); cornerRadius = dp(10).toFloat(); setStroke(dp(1), Color.parseColor(stroke)) }

    private fun openApp() {
        runCatching { startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
    }

    /** Archer g(): চলমান হলে বন্ধ; নইলে মাইক-অনুমতি না থাকলে অ্যাপ খোলা, থাকলে শুরু। callback না থাকলে অ্যাপ খোলা। */
    private fun primaryAction() {
        val active = HudBridge.state != "IDLE" && HudBridge.state != "ERROR"
        if (active) { (HudBridge.onTerminate ?: run { openApp(); return }).invoke(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { openApp(); return }
        (HudBridge.onStart ?: run { openApp(); return }).invoke()
    }

    private fun smallBtn(label: String, onTap: () -> Unit) = TextView(this).apply {
        text = label; gravity = Gravity.CENTER; setTextColor(Color.parseColor("#90A4AE")); textSize = 12f
        setPadding(dp(6), dp(2), dp(6), dp(2)); setOnClickListener { onTap() }
    }

    /** Archer a(): ট্যাপ বনাম টানা — ১০px-এর বেশি নড়লে টানা। */
    private fun attachDrag(v: View, onTap: (() -> Unit)?) {
        var sx = 0; var sy = 0; var dx0 = 0f; var dy0 = 0f; var tap = false
        v.setOnTouchListener { _, e ->
            val p = lp ?: return@setOnTouchListener false
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = p.x; sy = p.y; dx0 = e.rawX; dy0 = e.rawY; tap = true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - dx0).toInt(); val dy = (e.rawY - dy0).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) tap = false
                    p.x = sx + dx; p.y = sy + dy
                    root?.let { r -> runCatching { wm?.updateViewLayout(r, p) } }
                }
                MotionEvent.ACTION_UP -> {
                    if (tap) onTap?.invoke()
                    else getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("overlay_x", p.x).putInt("overlay_y", p.y).apply()
                }
            }
            true
        }
    }

    /**
     * Sk-এর নিয়ম (2026-12-21):
     * - Nova অ্যাপ খোলা/সামনে থাকলে HUD কার্ড বা ছোট বাটন কোনোটাই নয়।
     * - অন্য অ্যাপ চালু থাকলে শুধু ছোট বাটন (bubble), বড় কার্ড নয়।
     * - বড় কার্ড শুধু মোবাইলের হোম স্ক্রিনে (launcher) গেলে।
     * - Nova background-এ থাকলেই কেবল কার্ড/বাটন আসতে পারে।
     */
    private var lastMode = ""
    /** ছোট বাটনে ক্লিক করে ব্যবহারকারী নিজে বড় কার্ড খুললে true; অ্যাপ বদলালে আবার ছোট বাটন। */
    @Volatile private var manualExpand = false
    private var lastFg: String? = null
    private val watchRunnable = object : Runnable {
        override fun run() {
            applyForegroundMode()
            main.postDelayed(this, 700)
        }
    }

    private fun launcherPackage(): String? = runCatching {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
    }.getOrNull()

    private fun applyForegroundMode() {
        val r = root ?: return
        if (!HudBridge.liveOn) { r.visibility = View.GONE; stopSelf(); return }
        val fg = com.novaai.app.access.NovaAccessibilityService.instance?.foregroundPackage()
        if (fg != lastFg) { lastFg = fg; manualExpand = false }
        val mode = when {
            HudBridge.appForeground || fg == packageName -> "hidden"
            fg != null && fg == launcherPackage() -> "panel"
            fg != null -> "bubble"
            // Accessibility বন্ধ থাকলে foreground জানা যায় না: Nova সামনে না থাকলে
            // নিরাপদ ছোট বাটনই দেখাই, বড় কার্ড নয়।
            else -> "bubble"
        }
        if (mode == lastMode && mode != "bubble") return
        lastMode = mode
        when (mode) {
            "hidden" -> r.visibility = View.GONE
            "panel" -> {
                r.visibility = View.VISIBLE
                panel?.visibility = View.VISIBLE; bubble?.visibility = View.GONE
            }
            else -> {
                r.visibility = View.VISIBLE
                if (manualExpand) { panel?.visibility = View.VISIBLE; bubble?.visibility = View.GONE }
                else { panel?.visibility = View.GONE; bubble?.visibility = View.VISIBLE }
            }
        }
    }

    private fun addView() {
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        val manager = getSystemService(WindowManager::class.java)
        val sp = getSharedPreferences(PREFS, MODE_PRIVATE)
        // Archer: TYPE_APPLICATION_OVERLAY, flags NOT_FOCUSABLE|NOT_TOUCH_MODAL, WRAP_CONTENT, TOP|START, শুরুর x=18dp y=110dp
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = sp.getInt("overlay_x", dp(18)); y = sp.getInt("overlay_y", dp(110)) }
        lp = params

        val frame = FrameLayout(this).apply { visibility = View.GONE } // foreground নিয়ম ঠিক না করা পর্যন্ত লুকানো

        // ── প্যানেল (Archer b()) ──
        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE08130D")); cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#6600FF66")) }
            setPadding(dp(14), dp(10), dp(14), dp(12))
            layoutParams = FrameLayout.LayoutParams(dp(252), FrameLayout.LayoutParams.WRAP_CONTENT)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        val d = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#00FF66")) }
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) }
        }
        dot = d
        val title = TextView(this).apply {
            text = "NOVA HUD"; setTextColor(Color.parseColor("#B9F6CA")); textSize = 10.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val minBtn = smallBtn("−") { manualExpand = false; panel?.visibility = View.GONE; bubble?.visibility = View.VISIBLE }
        val expandBtn = smallBtn("↗") { openApp(); setEnabled(this, false); stopSelf() }   // Archer: e(); stopSelf()
        val closeBtn = smallBtn("✕") { setEnabled(this, false); stopSelf() }
        header.addView(d); header.addView(title); header.addView(minBtn); header.addView(expandBtn); header.addView(closeBtn)
        attachDrag(header, null)
        p.addView(header)

        // avatar বৃত্ত: ১৪৪dp, উপরে ৮dp নিচে ৬dp, কেন্দ্রে (Archer frameLayout2)
        val avatarFrame = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.parseColor("#FF040A07")); setStroke(dp(1), Color.parseColor("#4400FF66")) }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) } }
            layoutParams = LinearLayout.LayoutParams(dp(144), dp(144)).apply {
                gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8); bottomMargin = dp(6) }
        }
        val big = HudOrbView(this).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) }
        orbBig = big
        // Archer avatar WebView-এ setAvatarScale(1.18) দেয় — এখানেও ছবি ১.১৮ গুণ
        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; scaleX = 1.18f; scaleY = 1.18f
            layoutParams = FrameLayout.LayoutParams(-1, -1); visibility = View.GONE
        }
        avatarImg = img
        avatarFrame.addView(big); avatarFrame.addView(img)
        attachDrag(avatarFrame) { primaryAction() }      // Archer: avatar ট্যাপ = g()
        p.addView(avatarFrame)

        val st = TextView(this).apply {
            text = "STANDBY"; gravity = Gravity.CENTER; textSize = 10.5f; setTextColor(Color.parseColor("#80CBC4"))
            typeface = Typeface.MONOSPACE; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        }
        statusTv = st
        p.addView(st)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(-1, -2) }
        val startB = TextView(this).apply {
            text = "START AI"; gravity = Gravity.CENTER; textSize = 11f; setTextColor(Color.parseColor("#00FF66"))
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); setPadding(dp(12), dp(8), dp(12), dp(8))
            background = box("#1A00FF66", "#9900FF66")
            layoutParams = LinearLayout.LayoutParams(0, -2, 1.3f).apply { marginEnd = dp(6) }
            setOnClickListener { primaryAction() }
        }
        startTv = startB
        val muteB = TextView(this).apply {
            text = "MUTE"; gravity = Gravity.CENTER; textSize = 10.5f; setTextColor(Color.parseColor("#B0BEC5"))
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); setPadding(dp(8), dp(8), dp(8), dp(8))
            background = box("#141E19", "#446B57")
            layoutParams = LinearLayout.LayoutParams(0, -2, 0.9f)
            setOnClickListener { (HudBridge.onToggleMute ?: run { openApp(); return@setOnClickListener }).invoke() }
        }
        muteTv = muteB
        row.addView(startB); row.addView(muteB)
        p.addView(row)
        panel = p
        frame.addView(p)

        // ── ছোট বুদবুদ (Archer frameLayout3): ৫৮dp বৃত্ত, ভেতরে ৪৮dp orb ──
        val b = FrameLayout(this).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.parseColor("#EE08130D")); setStroke(dp(2), Color.parseColor("#AA00FF66")) }
            layoutParams = FrameLayout.LayoutParams(dp(58), dp(58))
        }
        val mini = HudOrbView(this).apply { layoutParams = FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER) }
        orbMini = mini
        b.addView(mini)
        attachDrag(b) {
            // ছোট বাটনে ক্লিক = বড় কার্ড বের হবে (ব্যবহারকারী নিজে খুললে)
            manualExpand = true; bubble?.visibility = View.GONE; panel?.visibility = View.VISIBLE
        }
        bubble = b
        frame.addView(b)

        runCatching { manager.addView(frame, params) }.onSuccess { wm = manager; root = frame }
        sp.getString("avatar_mode", null)?.let { HudBridge.avatarMode = it }   // VM তৈরির আগে সার্ভিস উঠলে
        HudBridge.onChange = { main.post { render() } }
        render()
    }

    /** Archer C2708w7 case 0: অবস্থা থেকে সব অংশ আঁকা। */
    private fun render() {
        if (root == null) return
        applyForegroundMode()
        val stt = HudBridge.state
        val muted = HudBridge.muted
        orbBig?.setHudState(stt); orbMini?.setHudState(stt)

        // avatar: orb হলে কণা-orb, নইলে ছবি
        val mode = HudBridge.avatarMode.lowercase()
        if (mode.contains("female") || mode.contains("male")) {
            val res = if (mode.contains("female")) com.novaai.app.R.drawable.avatar_female else com.novaai.app.R.drawable.avatar_male
            avatarImg?.setImageResource(res); avatarImg?.visibility = View.VISIBLE; orbBig?.visibility = View.GONE
        } else { avatarImg?.visibility = View.GONE; orbBig?.visibility = View.VISIBLE }

        // অবস্থা-লেখা: IDLE=STANDBY, ERROR=প্রথম ২৮ অক্ষর, mute+LISTENING="MIC MUTED", নইলে অবস্থার নাম (Archer C0405Kn)
        val text = when {
            muted && stt == "LISTENING" -> "MIC MUTED"
            stt == "IDLE" -> "STANDBY"
            stt == "ERROR" -> HudBridge.errorText.take(28).ifBlank { "ERROR" }
            else -> stt
        }
        statusTv?.text = text; statusTv?.setTextColor(textColor(stt))
        (dot?.background as? GradientDrawable)?.setColor(dotColor(stt))

        val active = stt != "IDLE" && stt != "ERROR"
        startTv?.apply {
            this.text = if (active) "TERMINATE" else "START AI"
            setTextColor(Color.parseColor(if (active) "#FF6B6B" else "#00FF66"))
            background = if (active) box("#2A1214", "#88FF5252") else box("#1A00FF66", "#9900FF66")
        }
        muteTv?.apply {
            this.text = if (muted) "MUTED" else "MUTE"
            setTextColor(Color.parseColor(if (muted) "#FFD54F" else "#B0BEC5"))
            background = if (muted) box("#2B2410", "#99FFD54F") else box("#141E19", "#446B57")
        }
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacks(watchRunnable)
        HudBridge.onChange = null
        main.removeCallbacksAndMessages(null)
        root?.let { v -> runCatching { wm?.removeView(v) } }
        root = null
        super.onDestroy()
    }
}

/** Archer-এর C2734wU পোর্ট: অবস্থা-রঙের orb — ২টি glow, ২টি রিং, ৩৪টি ঘুরন্ত কণা; প্রতি ৫০ms-এ কোণ +০.১৪। */
private class HudOrbView(ctx: Context) : View(ctx) {
    private var st = "IDLE"
    private var amp = 0f
    private var phase = 0f
    private val h = Handler(Looper.getMainLooper())
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.6f }
    private val dots = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tick = object : Runnable {
        override fun run() {
            if (isAttachedToWindow) { phase = (phase + 0.14f) % 6.2831855f; invalidate(); h.postDelayed(this, 50) }
        }
    }
    fun setHudState(s: String, a: Float = 0f) { st = s; amp = a; invalidate() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); h.removeCallbacks(tick); h.post(tick) }
    override fun onDetachedFromWindow() { h.removeCallbacks(tick); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        // Archer T20.d(f,f2,f3,f4) = ((f*f2)+f3)*f4  →  (amp*0.22 + 1 + 0.05*sin) * min*0.37
        val r = ((amp * 0.22f) + (sin(phase) * 0.05f + 1f)) * (minOf(width, height) * 0.37f)
        val col = OrbOverlayService.orbColor(st)
        fun a(al: Int) = Color.argb(al, Color.red(col), Color.green(col), Color.blue(col))
        glow.color = a(58); c.drawCircle(cx, cy, 1.16f * r, glow)
        glow.color = a(95); c.drawCircle(cx, cy, 0.56f * r, glow)
        ring.color = col; ring.alpha = 205; ring.strokeWidth = 2.6f; c.drawCircle(cx, cy, r, ring)
        ring.alpha = 110; ring.strokeWidth = 1.4f; c.drawCircle(cx, cy, 0.74f * r, ring)
        dots.color = col
        for (i in 0 until 34) {
            val dir = if (i % 2 == 0) 1.0f else -0.75f
            val rr = (sin(i * 0.7f + phase * 1.3f) * 0.48f + 0.52f)
            val ang = (6.2831855f / 34f) * i + dir * phase
            dots.alpha = ((i * 23) % 120) + 135
            c.drawCircle(cx + cos(ang) * r * rr, cy + sin(ang) * r * rr, if (i % 4 == 0) 2.7f else 1.7f, dots)
        }
    }
}
