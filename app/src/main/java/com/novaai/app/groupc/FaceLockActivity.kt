package com.novaai.app.groupc

import com.novaai.app.scaledToScreen
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewOutlineProvider
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.Executors

/**
 * মুখ enroll / unlock / live test পর্দা (Maya-ধাঁচ: FACE ID · SETUP, oval + progress arc, pose chips)।
 * ক্যামেরা frame সরাসরি ImageAnalysis থেকে আসে — তাই বোতাম ছাড়াই অটো ক্যাপচার চলে।
 * mode=enroll|unlock|livetest, pkg=লক করা অ্যাপ, name/role = পরিবার/বন্ধু add।
 */
class FaceLockActivity : ComponentActivity() {
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(base.scaledToScreen())

    private lateinit var status: TextView
    private lateinit var hint: TextView
    private lateinit var title: TextView
    private lateinit var oval: OvalGuideView
    private lateinit var manualBtn: Button
    private var otherButtons = listOf<Button>()
    private var preview: PreviewView? = null
    private val chips = mutableListOf<TextView>()
    private var mode = "unlock"; private var pkg = ""
    private var personName = ""; private var personRole = ""
    private var lensFront = true

    private val stepTitles = listOf("সোজা ক্যামেরায় তাকাও", "ধীরে মাথা বামে ঘোরাও", "এবার ডানে ঘোরাও",
        "চিবুক একটু উপরে করো", "এবার চিবুক একটু নিচে করো")
    private val stepNames = listOf("সোজা", "বাম", "ডান", "উপরে", "নিচে")

    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var modelsReady = false
    @Volatile private var dlDone = false
    @Volatile private var finished = false
    @Volatile private var force = false
    private var lastRun = 0L
    private var okFrames = 0
    private var step = 0
    private var stepStart = 0L
    private var basePitch = 0.5f
    private val embeds = mutableListOf<FloatArray>()
    private var lastLive = 0L
    private var lastFail = 0L
    private var lastIntruder = 0L
    private var liveStage = false
    private var liveYaw0 = 0f
    private var liveStart = 0L

    private fun round(color: Int, r: Float, stroke: Int = 0): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = r
            if (stroke != 0) setStroke(2, stroke) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getStringExtra("mode") ?: "unlock"
        pkg = intent.getStringExtra("pkg") ?: ""
        personName = intent.getStringExtra("name") ?: ""
        personRole = intent.getStringExtra("role") ?: ""

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF070B09.toInt()); setPadding(dp(18), dp(36), dp(18), dp(16)) }
        val tag = TextView(this).apply {
            text = when (mode) { "enroll" -> "FACE ID · SETUP"; "livetest" -> "FACE ID · LIVE TEST"; else -> "FACE ID · UNLOCK" }
            setTextColor(0xFF5FE1FF.toInt()); textSize = 11f; letterSpacing = 0.2f
            gravity = Gravity.CENTER }
        title = TextView(this).apply {
            text = when (mode) {
                "enroll" -> if (personName.isBlank()) "নিজের face save করো" else "$personName-এর face save করো"
                "livetest" -> "Nova কাকে দেখছে?"; else -> "মুখ দেখিয়ে খোলো" }
            textSize = 22f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD) }
        status = TextView(this).apply {
            text = if (mode == "enroll") stepTitles[0] else "ক্যামেরার দিকে তাকাও"
            setTextColor(0xFFFFFFFF.toInt()); textSize = 15f; gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(10)) }
        val pv = PreviewView(this).apply { layoutParams = FrameLayout.LayoutParams(-1, -1)
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
        preview = pv
        oval = OvalGuideView(this).apply { segments = if (mode == "enroll") 5 else 0; layoutParams = FrameLayout.LayoutParams(-1, -1) }
        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            background = round(0xFF0D1512.toInt(), dp(22).toFloat(), 0xFF1E3A2E.toInt())
            outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true
            addView(pv); addView(oval) }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(4)) }
        if (mode == "enroll") stepNames.forEach { n ->
            val c = TextView(this).apply { text = n; textSize = 12f
                setTextColor(0xFFB0BEC5.toInt()); setPadding(dp(2), dp(6), dp(2), dp(6)); gravity = Gravity.CENTER; maxLines = 1
                background = round(0xFF0A1318.toInt(), dp(14).toFloat(), 0xFF1B3B45.toInt()) }
            val lp = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
            chipRow.addView(c, lp); chips.add(c) }
        hint = TextView(this).apply { text = "নিজের চেহারা oval-এর ভেতরে আনো"
            setTextColor(0xFF8FA89B.toInt()); textSize = 13f; gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(10)) }
        fun btn(t: String, accent: Boolean, click: () -> Unit) = Button(this).apply {
            text = t; isAllCaps = false; setTextColor(0xFFFFFFFF.toInt()); textSize = 13f
            background = round(if (accent) 0xFF16301F.toInt() else 0xFF0A1318.toInt(), dp(18).toFloat(),
                if (accent) 0xFF00E676.toInt() else 0xFF1B3B45.toInt())
            setOnClickListener { click() } }
        manualBtn = btn(when (mode) { "enroll" -> "হাতে ছবি নাও"; "livetest" -> "এখনই দেখো"; else -> "মুখ যাচাই করো" }, true) { force = true }
        val switchBtn = btn("Camera বদলো", false) { lensFront = !lensFront; preview?.let { startCamera(it) } }
        val cancelBtn = btn(if (mode == "enroll" || mode == "livetest") "Cancel" else "বন্ধ", false) {
            if (mode == "unlock") onBackPressed() else finish() }
        if (mode == "enroll") manualBtn.visibility = android.view.View.GONE
        markStep(0)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        otherButtons = listOf(switchBtn, cancelBtn)
        listOf(switchBtn, manualBtn, cancelBtn).forEach {
            row.addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), 0, dp(4), 0) }) }

        root.addView(tag); root.addView(title); root.addView(status); root.addView(frame)
        if (mode == "enroll") root.addView(chipRow)
        root.addView(hint); root.addView(row)
        if (mode == "unlock") {
            val pin = EditText(this).apply { hint = "PIN (fallback)"
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                    android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
                setTextColor(0xFFFFFFFF.toInt()); setHintTextColor(0xFF888888.toInt()) }
            val pinBtn = btn("PIN দিয়ে খোলো", false) {
                val saved = SecPrefs.str(this@FaceLockActivity, "lock_pin")
                if (saved.isNotBlank() && pin.text.toString() == saved) unlockOk("PIN")
                else status.text = "PIN ভুল বা বসানো নেই" }
            root.addView(pin); root.addView(pinBtn)
        }
        setContentView(root)
        stepStart = System.currentTimeMillis()
        prepareModels()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            startCamera(pv)
        else ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 7)
    }

    /** মডেল না থাকলে এখানে নামে; progress status-এ দেখায়। */
    private fun prepareModels() {
        Thread {
            val need = !FaceModels.ready(this)
            if (need) Thread {
                while (!dlDone && !isFinishing) {
                    runOnUiThread { if (!modelsReady) status.text = "Face model নামছে… ${FaceModels.percent()}%" }
                    Thread.sleep(400)
                }
            }.start()
            val ok = FaceModels.downloadAll(this) && YuNet.init(this) && FaceEngine.init(this)
            dlDone = true; modelsReady = ok
            runOnUiThread {
                if (!ok) status.text = "Model পাওয়া যায়নি: " +
                    (FaceModels.error().ifBlank { FaceEngine.lastError }) + "\nSettings → Faces থেকে Download করো"
                else if (mode == "enroll") status.text = stepTitles[0]
                else status.text = "ক্যামেরার দিকে তাকাও"
            }
            stepStart = System.currentTimeMillis()
        }.start()
    }

    private fun markStep(done: Int) {
        chips.forEachIndexed { i, c ->
            val color = if (i < done) 0xFF00E676.toInt() else if (i == done) 0xFF5FE1FF.toInt() else 0xFFB0BEC5.toInt()
            c.setTextColor(color)
            c.background = round(if (i < done) 0xFF16301F.toInt() else 0xFF0A1318.toInt(), dp(14).toFloat(),
                if (i <= done) color else 0xFF1B3B45.toInt())
            c.text = if (i < done) "✓ " + stepNames[i] else stepNames[i]
        }
    }

    override fun onRequestPermissionsResult(rc: Int, perms: Array<String>, res: IntArray) {
        super.onRequestPermissionsResult(rc, perms, res)
        if (res.firstOrNull() == PackageManager.PERMISSION_GRANTED) preview?.let { startCamera(it) }
        else status.text = "ক্যামেরা permission লাগবে"
    }

    private fun startCamera(pv: PreviewView) {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val prev = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build()
            analysis.setAnalyzer(exec) { analyze(it) }
            val sel = if (lensFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            runCatching { provider.unbindAll(); provider.bindToLifecycle(this, sel, prev, analysis) }
                .onFailure { status.text = "ক্যামেরা খুলছে না: ${it.message}" }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyze(img: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            if (finished || !modelsReady || (now - lastRun < 280 && !force)) return
            lastRun = now
            val raw = img.toBitmap()
            val rot = img.imageInfo.rotationDegrees
            val bmp = if (rot != 0) Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height,
                Matrix().apply { postRotate(rot.toFloat()) }, true) else raw
            val face = YuNet.detect(this, bmp)
            val good = face != null && faceOk(face, bmp)
            val go = force; force = false
            runOnUiThread { oval.ok = good; if (!good) oval.progress = 0f; oval.invalidate() }
            when (mode) {
                "enroll" -> enrollTick(bmp, face, good, go)
                "livetest" -> liveTick(bmp, face, good, go)
                else -> unlockTick(bmp, face, good, go)
            }
        } catch (e: Exception) {
            runOnUiThread { hint.text = "frame সমস্যা: ${e.message}" }
        } finally { img.close() }
    }

    private fun faceOk(f: FloatArray, b: Bitmap): Boolean {
        val m = minOf(b.width, b.height).toFloat()
        val cx = f[0] + f[2] / 2; val cy = f[1] + f[3] / 2
        return f[2] > 0.22f * m && cx > 0.2f * b.width && cx < 0.8f * b.width &&
            cy > 0.15f * b.height && cy < 0.85f * b.height
    }
    private fun ui(s: String? = null, h: String? = null, p: Float? = null) = runOnUiThread {
        if (s != null) status.text = s; if (h != null) hint.text = h
        if (p != null) { oval.progress = p; oval.invalidate() } }

    // ---- enroll: ৫ view, প্রতিটার পোজ দেখে অটো ক্যাপচার; ৯ সেকেন্ডে না মিললে যা আছে তাই নেয় ----
    private fun poseOk(i: Int, yaw: Float, pitch: Float) = when (i) {
        0 -> kotlin.math.abs(yaw) < 0.15f
        1 -> yaw > 0.18f
        2 -> yaw < -0.18f
        3 -> pitch < basePitch - 0.05f
        else -> pitch > basePitch + 0.05f
    }
    private fun enrollTick(bmp: Bitmap, face: FloatArray?, good: Boolean, manual: Boolean) {
        if (step >= stepTitles.size) return
        if (!good || face == null) {
            okFrames = 0; ui(h = "নিজের চেহারা oval-এর ভেতরে আনো", p = 0f)
            if (manual) ui(h = "মুখ দেখা যাচ্ছে না — আলোতে সামনে আসো")
            return
        }
        val (yaw, pitch) = FaceEngine.pose(face)
        val waited = System.currentTimeMillis() - stepStart > 9000
        val posed = poseOk(step, yaw, pitch)
        if (!posed && !waited && !manual) {
            okFrames = 0; ui(s = stepTitles[step], h = "তীরের দিকে ধীরে মাথা ঘোরাও", p = 0f); return
        }
        okFrames++
        if (!manual && okFrames < 3) { ui(h = "ঠিক এভাবেই থাকো…", p = okFrames / 3f); return }
        val e = FaceEngine.embedFace(this, bmp, face) ?: run { ui(h = "মুখ পড়া যায়নি, আবার"); return }
        embeds.add(e); if (step == 0) basePitch = pitch
        val done = step; step++; okFrames = 0; stepStart = System.currentTimeMillis()
        val count = step
        runOnUiThread { markStep(count); oval.doneSteps = count; oval.progress = 0f; oval.invalidate() }
        if (step < stepTitles.size) ui(s = stepTitles[step], h = "চমৎকার — এবার পরেরটা", p = 0f)
        else {
            finished = true
            val r = if (personName.isNotBlank()) FaceEngine.savePerson(this, personName, personRole, embeds.toList())
                else FaceEngine.saveOwner(this, embeds.toList())
            runOnUiThread {
                status.text = r; hint.text = "Check করতে Live test চালাও"
                oval.ok = true; oval.progress = 1f; oval.invalidate()
                manualBtn.text = "হয়ে গেছে"; manualBtn.setOnClickListener { finish() }
                manualBtn.visibility = android.view.View.VISIBLE
                chips.firstOrNull()?.let { (it.parent as android.view.View).visibility = android.view.View.GONE }
                otherButtons.forEach { it.visibility = android.view.View.GONE }
            }
        }
    }

    // ---- live test: অটো, প্রতি ~০.৭ সেকেন্ডে কে সামনে ----
    private fun liveTick(bmp: Bitmap, face: FloatArray?, good: Boolean, manual: Boolean) {
        val now = System.currentTimeMillis()
        if (!good || face == null) { ui(s = "কোনো মুখ দেখা যাচ্ছে না", h = "ক্যামেরার সামনে আসো"); return }
        if (now - lastLive < 700 && !manual) return; lastLive = now
        if (!FaceEngine.enrolled(this)) { ui(s = "আগে মুখ save করো"); return }
        val e = FaceEngine.embedFace(this, bmp, face) ?: return
        val (who, score) = FaceEngine.identifyEmbed(this, e)
        ui(s = if (score >= FaceEngine.THRESHOLD) "$who — %.2f — পাক্কা ✓".format(score)
            else "মিল কম — %.2f".format(score), h = "অন্য কেউ এলেও এভাবেই চিনবে", p = score.coerceIn(0f, 1f))
    }

    // ---- unlock: অটো; চাইলে "সার ঘুরাও" liveness (Settings-এ চালু থাকলে) ----
    private fun unlockTick(bmp: Bitmap, face: FloatArray?, good: Boolean, manual: Boolean) {
        val now = System.currentTimeMillis()
        if (!FaceEngine.enrolled(this)) { ui(s = "আগে মুখ enroll করো (Settings → Faces)"); return }
        if (!good || face == null) { okFrames = 0; ui(s = "ক্যামেরার দিকে তাকাও", p = 0f); return }
        if (liveStage) {
            val yaw = FaceEngine.pose(face).first
            ui(s = "এবার একটু মাথা ঘোরাও", h = "photo বা video হলে এটা পারবে না", p = 0.5f)
            if (kotlin.math.abs(yaw - liveYaw0) > 0.15f) {
                val e = FaceEngine.embedFace(this, bmp, face)
                if (e != null && FaceEngine.matchEmbed(this, e) >= FaceEngine.THRESHOLD) { unlockOk("মুখ + ঘোরা"); return }
            }
            if (now - liveStart > 8000) { liveStage = false; okFrames = 0; ui(s = "ঘোরা ধরা পড়েনি, আবার চেষ্টা করো") }
            return
        }
        okFrames++
        if (!manual && okFrames < 2) { ui(p = 0.4f); return }
        if (now - lastFail < 1500 && !manual) return
        val e = FaceEngine.embedFace(this, bmp, face) ?: return
        val score = FaceEngine.matchEmbed(this, e)
        if (score >= FaceEngine.THRESHOLD) {
            if (SecPrefs.bool(this, "face_liveness", true)) {
                liveStage = true; liveYaw0 = FaceEngine.pose(face).first; liveStart = now
                ui(s = "মিলেছে ✓ এবার একটু মাথা ঘোরাও", p = 0.5f)
            } else unlockOk("মুখ %.2f".format(score))
        } else {
            lastFail = now; okFrames = 0
            ui(s = "মুখ মেলেনি (%.2f), আবার চেষ্টা করো".format(score), p = 0f)
            AppLock.logAttempt(this, false, pkg)
            if (SecPrefs.bool(this, "intruder_photo", true) && now - lastIntruder > 8000) {
                lastIntruder = now; saveIntruder(bmp) }
        }
    }

    private fun saveIntruder(b: Bitmap) {
        runCatching {
            val dir = File(filesDir, "intruders").apply { mkdirs() }
            File(dir, "intruder_${System.currentTimeMillis()}.jpg").outputStream().use {
                b.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        }
    }
    private fun unlockOk(how: String) {
        if (finished) return; finished = true
        val sec = SecPrefs.str(this, "relock_sec", "300").toLongOrNull() ?: 300L
        AppLock.markUnlocked(pkg, sec); AppLock.logAttempt(this, true, "$pkg ($how)")
        runOnUiThread { finish() }
    }
    override fun onDestroy() {
        finished = true; exec.shutdown()
        if (mode == "unlock") AppLock.lockClosed(); super.onDestroy()
    }
    @Deprecated("deprecated") override fun onBackPressed() {
        if (mode == "unlock") { // পেছনে গেলে লক করা অ্যাপ থেকে বেরিয়ে হোমে
            val home = android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_HOME)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(home); finish()
        } else super.onBackPressed()
    }
}

/** বাইরে আবছা, নীল oval, ৫ ভাগের progress ring, দিকের তীর আর scan line। */
class OvalGuideView(ctx: android.content.Context) : android.view.View(ctx) {
    var ok = false
    var progress = 0f
    var doneSteps = 0
    var segments = 0   // enroll হলে ৫
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val green = 0xFF00E676.toInt()
    private val blue = 0xFF5FE1FF.toInt()
    override fun onDraw(c: android.graphics.Canvas) {
        super.onDraw(c)
        val d = resources.displayMetrics.density
        val w = minOf(width * 0.66f, height * 0.62f); val h = w * 1.34f
        val rect = android.graphics.RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        val outside = android.graphics.Path().apply {
            addRect(0f, 0f, width.toFloat(), height.toFloat(), android.graphics.Path.Direction.CW)
            addOval(rect, android.graphics.Path.Direction.CW)
            fillType = android.graphics.Path.FillType.EVEN_ODD }
        paint.style = android.graphics.Paint.Style.FILL; paint.color = 0x99070B09.toInt()
        c.drawPath(outside, paint)
        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeCap = android.graphics.Paint.Cap.ROUND
        paint.strokeWidth = 3 * d; paint.color = if (ok) green else blue
        c.drawOval(rect, paint)
        val ring = android.graphics.RectF(rect).apply { inset(-12 * d, -12 * d) }
        paint.strokeWidth = 4 * d
        if (segments > 0) {
            val sweep = 360f / segments
            for (i in 0 until segments) {
                val start = -90f + i * sweep + 5f
                paint.color = if (i < doneSteps) green else 0x66B0BEC5
                c.drawArc(ring, start, sweep - 10f, false, paint)
                if (i == doneSteps && progress > 0f) {
                    paint.color = green
                    c.drawArc(ring, start, (sweep - 10f) * progress.coerceIn(0f, 1f), false, paint)
                }
            }
        } else if (progress > 0f) {
            paint.color = green; c.drawArc(ring, -90f, 360f * progress.coerceIn(0f, 1f), false, paint)
        }
        if (segments > 0 && doneSteps >= segments) return
        // দিকের তীর: ১=বামে, ২=ডানে, ৩=উপরে, ৪=নিচে
        if (segments > 0 && doneSteps in 1..4) {
            val x = when (doneSteps) { 1 -> rect.left; 2 -> rect.right; else -> rect.centerX() }
            val y = when (doneSteps) { 3 -> rect.top; 4 -> rect.bottom; else -> rect.centerY() }
            val angle = when (doneSteps) { 1 -> 180f; 2 -> 0f; 3 -> 270f; else -> 90f }
            c.save(); c.rotate(angle, x, y)
            paint.color = blue; paint.strokeWidth = 3 * d
            for (k in 0..1) {
                val ax = x + k * 9 * d
                c.drawLine(ax, y - 10 * d, ax + 9 * d, y, paint)
                c.drawLine(ax + 9 * d, y, ax, y + 10 * d, paint)
            }
            c.restore()
        }
        val t = (System.currentTimeMillis() % 2000L) / 2000f
        val ly = rect.top + rect.height() * t
        val half = rect.width() / 2 * kotlin.math.sqrt(1f - (2 * t - 1) * (2 * t - 1))
        paint.color = 0x885FE1FF.toInt(); paint.strokeWidth = 2 * d
        c.drawLine(rect.centerX() - half, ly, rect.centerX() + half, ly, paint)
        postInvalidateDelayed(32)
    }
}
