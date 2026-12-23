package com.novaai.app.ui.home

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.opengl.*
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Choreographer
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.Offset
import android.util.Log
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.novaai.app.R
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.*
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val N = 100_000

// Home, Soul ও Onboarding তিন জায়গায় একই কণা-ডাটা; একবার বানিয়ে রাখা হয়।
@Volatile private var cloudCache: Map<String, FloatArray>? = null

/** অ্যাপ শুরুতেই পেছনে cloud তৈরি শুরু — home আসার আগেই avatar তৈরি থাকে। */
fun prewarmAvatarClouds(res: Resources, firstKey: String) {
    if (cloudCache?.size == 3) return
    Thread {
        fun make(k: String): FloatArray = when (k) {
            "Female" -> imageCloud(res, R.drawable.avatar_female, true)
            "Male" -> imageCloud(res, R.drawable.avatar_male, false)
            else -> orbCloud()
        }
        val order = listOf(firstKey, "Orb", "Female", "Male").distinct()
        var map = cloudCache ?: emptyMap()
        for (k in order) {
            if (k !in map) {
                map = map + (k to make(k))
                cloudCache = map
            }
        }
    }.start()
}

/*
 * Archer-এর archer-particle-avatar.js অনুযায়ী (একক Archer "world" ইউনিট, y উপরের দিকে):
 * প্রতিটি কণা = x, y, z, উজ্জ্বলতা (৪টি float)।
 */

// ছবি থেকে ১ লাখ কণা: প্রতি-চ্যানেল কালো-স্তর বাদ, ওজন = 0.25 + lum^0.75, গম্বুজ-গভীরতা z, স্লাইস-ক্রমে সাজানো।
private fun imageCloud(res: Resources, id: Int, female: Boolean): FloatArray {
    val side = 360
    val bmp = Bitmap.createScaledBitmap(BitmapFactory.decodeResource(res, id), side, side, true)
    val px = IntArray(side * side).also { bmp.getPixels(it, 0, side, 0, 0, side, side) }
    val lumArr = FloatArray(px.size)
    val cum = FloatArray(px.size)
    var total = 0f
    for (i in px.indices) {
        val c = px[i]
        val r = max(0f, ((c shr 16) and 255) / 255f - 0.025f)
        val g = max(0f, ((c shr 8) and 255) / 255f - 0.062f)
        val b = max(0f, (c and 255) / 255f - 0.090f)
        val raw = max(r, max(g * 0.95f, b * 0.90f))
        var l = 0f
        if (raw > 0.022f) { l = min(1f, raw * 1.12f); total += 0.25f + l.pow(0.75f) }
        lumArr[i] = l; cum[i] = total
    }
    val worldScale = 1.68f
    val yShift = if (female) 0.058f else 0.015f
    val rnd = Random(id)
    val xs = FloatArray(N); val ys = FloatArray(N); val zs = FloatArray(N); val ls = FloatArray(N); val keys = FloatArray(N)
    var k = 0
    for (n in 0 until N) {
        val t = (n + rnd.nextFloat()) / N * total
        while (k < px.size - 1 && cum[k] < t) k++
        var kk = k
        while (kk < px.size - 1 && lumArr[kk] == 0f) kk++
        val gx = kk % side; val gy = kk / side
        val u = (gx + (rnd.nextFloat() - 0.5f) * 1.15f) / (side - 1)
        val v = 1f - (gy + (rnd.nextFloat() - 0.5f) * 1.15f) / (side - 1)
        val x = (u - 0.5f) * worldScale
        val y = (v - 0.5f) * worldScale + yShift
        val dCenter = hypot(x - 0.02f, y - 0.06f)
        val dome = max(0f, 1f - dCenter * 1.1f) * 0.20f
        xs[n] = x; ys[n] = y
        zs[n] = dome + lumArr[kk] * 0.14f + (rnd.nextFloat() - 0.5f) * 0.018f
        ls[n] = lumArr[kk]
        keys[n] = floor(v * 50f) * 1000f + u
    }
    val order = (0 until N).sortedBy { keys[it] }
    val out = FloatArray(N * 4)
    for ((j, i) in order.withIndex()) {
        out[4 * j] = xs[i]; out[4 * j + 1] = ys[i]; out[4 * j + 2] = zs[i]; out[4 * j + 3] = ls[i]
    }
    return out
}

// Archer-এর "Orb": ফিবোনাচ্চি গোলক r≈0.52 (হালকা তরঙ্গ), কিনারা বেশি উজ্জ্বল; শেডার এটাকে ঘোরায়।
private fun orbCloud(): FloatArray {
    val out = FloatArray(N * 4)
    for (i in 0 until N) {
        val u = (i + 0.5f) / N
        val phi = acos(1f - 2f * u)
        val theta = (PI * (1.0 + sqrt(5.0))).toFloat() * i
        val r = 0.71f + 0.04f * sin(phi * 6f) * cos(theta * 4f)
        out[4 * i] = r * sin(phi) * cos(theta)
        out[4 * i + 1] = r * cos(phi) + 0.04f
        out[4 * i + 2] = r * sin(phi) * sin(theta)
        val rim = (1f - abs(sin(phi) * sin(theta))).pow(1.5f)
        out[4 * i + 3] = 0.35f + rim * 0.55f
    }
    return out
}

private const val VS = """
attribute vec4 aFrom; attribute vec4 aTo; attribute float aPhase;
uniform float uMorph, uTime, uAudio, uVP, uAspect, uFromOrb, uToOrb;
varying vec3 vCol; varying float vA;
const float TANH = 0.27732;   // tan(31deg/2), Archer ক্যামেরা FOV
vec3 orbRot(vec3 p) { float a = uTime * 0.45; float c = cos(a), s = sin(a); return vec3(c * p.x + s * p.z, p.y, -s * p.x + c * p.z); }
void main() {
  float stagger = fract(aPhase * 0.15915) * 0.22;
  float m = clamp((uMorph - stagger * 0.5) / (1.0 - 0.11), 0.0, 1.0);
  m = smoothstep(0.0, 1.0, m);
  float pulseO = 1.0 + uAudio * 0.18 * sin(uTime * 10.0 + aPhase);
  vec3 pf = aFrom.xyz; vec3 pt = aTo.xyz;
  if (uFromOrb > 0.5) pf = orbRot(pf) * pulseO;
  if (uToOrb > 0.5) pt = orbRot(pt) * pulseO;
  vec3 p = mix(pf, pt, m);
  float lum = mix(aFrom.w, aTo.w, m);
  float orbness = mix(uFromOrb, uToOrb, m);

  // রূপান্তরের সময় ঘূর্ণি (Archer-এর aSwirl)
  float arc = sin(m * 3.14159265);
  if (arc > 0.001) {
    float ang = arc * 2.4 * sin(aPhase + uTime * 2.2);
    vec3 sw = vec3(cos(aPhase * 3.1) * sin(aPhase * 1.7), cos(aPhase * 1.3), sin(aPhase * 3.1) * sin(aPhase * 1.7)) * (0.05 + 0.14 * fract(aPhase * 7.3));
    float cs = cos(ang), sn = sin(ang);
    sw.xy = vec2(cs * sw.x + sn * sw.y, -sn * sw.x + cs * sw.y);
    p += sw * arc;
  }

  // মুখ/শরীরের নড়াচড়া: চুলের ঢেউ, কাপড়ের কাঁপন, শ্বাস, কথা বললে কাঁপুনি (শুধু মুখের মোডে)
  float face = 1.0 - orbness;
  float dFace = length((p.xy - vec2(0.04, 0.11)) / vec2(0.26, 0.32));
  float dNeck = length((p.xy - vec2(0.01, -0.14)) / vec2(0.22, 0.19));
  float outer = smoothstep(0.85, 1.55, min(dFace, dNeck));
  float hairRegion = smoothstep(-0.15, 0.25, p.y) * outer;
  float leftLocks = smoothstep(0.05, -0.45, p.x) * smoothstep(-0.30, 0.20, p.y);
  float hairW = clamp(hairRegion * 0.65 + leftLocks * outer * 0.75, 0.0, 1.0);
  float boost = 1.0 + uAudio * 0.55;
  vec3 hairWave = vec3(sin(uTime * 1.45 + p.y * 5.2 + p.x * 2.5) * 0.022, cos(uTime * 1.20 + p.x * 4.5 + p.y * 3.5) * 0.014, sin(uTime * 1.30 + p.x * 4.0) * 0.015);
  p += hairWave * hairW * boost * face;
  float clothW = smoothstep(-0.14, -0.46, p.y) * outer;
  vec3 cloth = vec3(sin(uTime * 1.15 + p.y * 4.0 + p.x * 3.0) * 0.010, cos(uTime * 1.25 + p.x * 4.2) * 0.014, sin(uTime * 1.35 + p.x * 4.8 + p.y * 3.0) * 0.018);
  p += cloth * clothW * boost * face;
  float upper = smoothstep(-0.65, 0.10, p.y);
  p.y += (sin(uTime * 1.4) * 0.007 + sin(uTime * 7.2) * 0.006 * uAudio) * upper * face;

  // রঙ ও উজ্জ্বলতা
  float cheek = 1.0 - smoothstep(0.0, 1.0, length((p.xy - vec2(0.10, 0.02)) / vec2(0.32, 0.38)));
  float pulse = 0.65 + 0.35 * sin(uTime * 15.0 + aPhase);
  float voice = 1.0 + uAudio * (0.28 + 0.85 * cheek * pulse) * face;
  float aFace = clamp(0.06 + lum * 0.34, 0.0, 1.0) * voice;
  vec3 cFace = vec3(0.28 + lum * 0.55, 0.86, 1.0);
  float rim = clamp((lum - 0.35) / 0.55, 0.0, 1.0);
  vec3 cOrb = vec3(0.15 + rim * 0.45, 0.65 + rim * 0.35, 0.78 + rim * 0.22);
  float aOrb = clamp(0.10 + lum * 0.30, 0.0, 1.0);
  vCol = mix(cFace, cOrb, orbness);
  vA = mix(aFace, aOrb, orbness);

  // পারসপেক্টিভ ক্যামেরা: (0, 0.05, 3.66), FOV 31°
  float depth = 3.66 - p.z;
  gl_Position = vec4(p.x / (TANH * uAspect * depth), (p.y - 0.05) / (TANH * depth), 0.0, 1.0);
  float ptSize = mix(4.0, 7.0, lum) * 0.95 * uVP * (1.0 - arc * 0.22);
  gl_PointSize = max(1.5, ptSize * (3.66 / depth));
}"""
private const val FS = """
precision mediump float;
varying vec3 vCol; varying float vA;
void main() {
  vec2 uv = gl_PointCoord - vec2(0.5);
  float d = length(uv) * 2.0;
  if (d > 1.0) discard;
  float k = exp(-d * d * 3.2) * (1.0 - d * d);
  float a = clamp(vA * k * 1.7, 0.0, 1.0);
  gl_FragColor = vec4(vCol * a, a);
}"""

private const val DUST = 180
private const val DUST_VS = """
attribute vec3 aP; attribute float aPh;
uniform float uTime, uVP, uAspect, uAudio;
varying float vAl;
const float TANH = 0.27732;
void main() {
  vec3 p = aP;
  p.y += sin(uTime * 0.45 + aPh) * 0.05;
  p.x += cos(uTime * 0.35 + aPh * 1.3) * 0.04;
  float depth = 3.66 - p.z;
  gl_Position = vec4(p.x / (TANH * uAspect * depth), (p.y - 0.05) / (TANH * depth), 0.0, 1.0);
  gl_PointSize = max(1.5, (4.2 + sin(aPh * 3.0) * 2.0 + uAudio * 2.0) * uVP * (3.66 / depth));
  vAl = 0.07 + 0.07 * sin(uTime * 1.2 + aPh);
}"""
private const val DUST_FS = """
precision mediump float;
varying float vAl;
void main() {
  float d = length(gl_PointCoord - vec2(0.5)) * 2.0;
  if (d > 1.0) discard;
  float a = exp(-d * d * 3.2) * vAl;
  gl_FragColor = vec4(vec3(0.42, 0.84, 0.96) * a, a);
}"""

private class ParticleView(ctx: Context) : TextureView(ctx), TextureView.SurfaceTextureListener {
    @Volatile var active = false
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var pending: FloatArray? = null
    private var pendingOrb = false

    init { isOpaque = false; surfaceTextureListener = this }

    fun show(cloud: FloatArray, isOrb: Boolean) {
        if (pending === cloud) return
        pending = cloud; pendingOrb = isOrb
        handler?.post { renderer?.morphTo(cloud, isOrb) }
    }

    private var renderer: Renderer? = null

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        val t = HandlerThread("particles").also { it.start() }
        thread = t
        handler = Handler(t.looper).also { it.post {
            val r = Renderer(st, w, h)
            renderer = r
            pending?.let { c -> r.morphTo(c, pendingOrb) }
            r.frame()
        } }
    }
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
        handler?.post { renderer?.resize(w, h) }
    }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        handler?.post { renderer?.release(); renderer = null; st.release(); thread?.quitSafely() }
        handler = null
        return false // GL থ্রেড নিজে release করে
    }

    private inner class Renderer(st: SurfaceTexture, private var w: Int, private var h: Int) {
        private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: EGLContext
        private val surface: EGLSurface
        private val program: Int
        private var from = FloatArray(N * 4)
        private var to: FloatArray? = null
        private var toOrb = false
        private var fromOrb = false
        private var start = 0L
        private var released = false

        private fun buffer(size: Int): FloatBuffer =
            ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        private val fromBuf = buffer(N * 4)
        private val toBuf = buffer(N * 4)
        private val phase = buffer(N).apply { for (i in 0 until N) put(i, i * 0.7f % 6.283f) }
        // Archer-এর অবতারের চারপাশে ভাসমান ১৮০টি ঝাপসা কণা + কথার সাথে মসৃণ audioLevel
        private val dustPos = buffer(DUST * 3).apply {
            val r = Random(7)
            for (i in 0 until DUST) { put(i * 3, (r.nextFloat() - 0.5f) * 1.5f); put(i * 3 + 1, (r.nextFloat() - 0.5f) * 1.5f); put(i * 3 + 2, (r.nextFloat() - 0.5f) * 0.5f) }
        }
        private val dustPhase = buffer(DUST).apply { val r = Random(9); for (i in 0 until DUST) put(i, r.nextFloat() * 6.2832f) }
        private var dustProgram = 0
        private var audioLevel = 0f

        init {
            val v = IntArray(2); EGL14.eglInitialize(display, v, 0, v, 1)
            val cfg = arrayOfNulls<EGLConfig>(1)
            EGL14.eglChooseConfig(display, intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE
            ), 0, cfg, 0, 1, IntArray(1), 0)
            context = EGL14.eglCreateContext(display, cfg[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            surface = EGL14.eglCreateWindowSurface(display, cfg[0], st, intArrayOf(EGL14.EGL_NONE), 0)
            EGL14.eglMakeCurrent(display, surface, surface, context)
            program = GLES20.glCreateProgram()
            for ((type, src) in listOf(GLES20.GL_VERTEX_SHADER to VS, GLES20.GL_FRAGMENT_SHADER to FS)) {
                val s = GLES20.glCreateShader(type)
                GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
                val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
                if (ok[0] == 0) Log.e("ParticleAvatar", "shader compile failed: " + GLES20.glGetShaderInfoLog(s))
                GLES20.glAttachShader(program, s)
            }
            GLES20.glLinkProgram(program)
            dustProgram = GLES20.glCreateProgram()
            for ((type, src) in listOf(GLES20.GL_VERTEX_SHADER to DUST_VS, GLES20.GL_FRAGMENT_SHADER to DUST_FS)) {
                val sh = GLES20.glCreateShader(type)
                GLES20.glShaderSource(sh, src); GLES20.glCompileShader(sh)
                val ok = IntArray(1); GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, ok, 0)
                if (ok[0] == 0) Log.e("ParticleAvatar", "dust shader compile failed: " + GLES20.glGetShaderInfoLog(sh))
                GLES20.glAttachShader(dustProgram, sh)
            }
            GLES20.glLinkProgram(dustProgram)
            GLES20.glUseProgram(program)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        }

        private fun nowSec() = (SystemClock.uptimeMillis() % 3_600_000L) / 1000f

        private fun progress(): Float {
            val t = ((SystemClock.uptimeMillis() - start) / 1400f).coerceIn(0f, 1f)
            return t * t * (3 - 2 * t)
        }

        /** গোলক-ঘূর্ণন (শেডারের orbRot) বর্তমান কোণে CPU-তে বেক করে, যাতে রূপান্তরের শুরুতে লাফ না দেয়। */
        private fun bakeOrbRotation(a: FloatArray) {
            val ang = nowSec() * 0.45f; val c = cos(ang); val s = sin(ang)
            var i = 0
            while (i < a.size) {
                val x = a[i]; val z = a[i + 2]
                a[i] = c * x + s * z; a[i + 2] = -s * x + c * z
                i += 4
            }
        }

        fun morphTo(next: FloatArray, nextOrb: Boolean) {
            val old = to
            if (old === next) return
            if (old == null) { from = next.copyOf(); fromOrb = nextOrb }
            else {
                val m = progress()
                for (i in from.indices) from[i] += (old[i] - from[i]) * m
                if (m >= 0.999f && toOrb) bakeOrbRotation(from)
                fromOrb = false
            }
            to = next; toOrb = nextOrb
            start = if (old == null) 0L else SystemClock.uptimeMillis()
            fromBuf.position(0); fromBuf.put(from)
            toBuf.position(0); toBuf.put(next)
        }

        fun resize(width: Int, height: Int) { w = width; h = height }

        private fun attr(name: String, size: Int, b: FloatBuffer) {
            val l = GLES20.glGetAttribLocation(program, name)
            b.position(0)
            GLES20.glEnableVertexAttribArray(l)
            GLES20.glVertexAttribPointer(l, size, GLES20.GL_FLOAT, false, 0, b)
        }
        private fun uniform(name: String, value: Float) =
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, name), value)
        private fun dAttr(name: String, size: Int, b: FloatBuffer) {
            val l = GLES20.glGetAttribLocation(dustProgram, name)
            b.position(0)
            GLES20.glEnableVertexAttribArray(l)
            GLES20.glVertexAttribPointer(l, size, GLES20.GL_FLOAT, false, 0, b)
        }
        private fun dUniform(name: String, value: Float) =
            GLES20.glUniform1f(GLES20.glGetUniformLocation(dustProgram, name), value)

        fun frame() {
            if (released) return
            // স্ক্রিনে না দেখা গেলে আঁকা বন্ধ (ব্যাটারি বাঁচাতে)
            if (to != null && windowVisibility == View.VISIBLE && isShown) {
                val time = nowSec()
                GLES20.glViewport(0, 0, w, h)
                GLES20.glClearColor(0f, 0f, 0f, 0f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                attr("aFrom", 4, fromBuf); attr("aTo", 4, toBuf); attr("aPhase", 1, phase)
                uniform("uMorph", progress())
                uniform("uTime", time)
                val rawVoice = if (active) min(1f, max(0f, sin(time * 1.5f) * 0.6f + 0.55f) *
                    (0.5f + 0.5f * sin(time * 12f) * cos(time * 4.5f)) * 0.95f) else 0f
                audioLevel += (rawVoice - audioLevel) * 0.2f
                uniform("uAudio", audioLevel)
                uniform("uVP", (h / 520f) * 0.646f)   // Archer: uViewportScale × (2.5 / 3.66)
                uniform("uAspect", w.toFloat() / max(1, h))
                uniform("uFromOrb", if (fromOrb) 1f else 0f)
                uniform("uToOrb", if (toOrb) 1f else 0f)
                GLES20.glDrawArrays(GLES20.GL_POINTS, 0, N)
                // ঝাপসা ধুলো-কণা (অবতার ও অর্ব দুই অবস্থাতেই)
                GLES20.glUseProgram(dustProgram)
                dAttr("aP", 3, dustPos); dAttr("aPh", 1, dustPhase)
                dUniform("uTime", time); dUniform("uVP", (h / 520f) * 0.646f)
                dUniform("uAspect", w.toFloat() / max(1, h)); dUniform("uAudio", audioLevel)
                GLES20.glDrawArrays(GLES20.GL_POINTS, 0, DUST)
                GLES20.glUseProgram(program)
                EGL14.eglSwapBuffers(display, surface)
            }
            Choreographer.getInstance().postFrameCallback { frame() }
        }

        fun release() {
            released = true
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
        }
    }
}

/** Archer-এর avatar_view.html-এর SVG HUD reticle: ৪টি বৃত্ত (একটি নিরেট, দুটি ড্যাশ) + ১২টি কম্পাস-টিক, ৪৮ সেকেন্ডে এক পাক। */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawReticle(deg: Float) {
    val k = size.minDimension / 1000f
    val c = Offset(size.width / 2f, size.height / 2f)
    val line = Color(0xFF5FE1FF)
    rotate(deg, c) {
        fun ring(r: Float, alpha: Float, dash: FloatArray? = null) {
            val pe = dash?.let { d -> PathEffect.dashPathEffect(floatArrayOf(d[0] * k, d[1] * k)) }
            // মৃদু glow (drop-shadow), তারপর আসল রেখা
            drawCircle(line.copy(alpha = 0.5f * alpha * 0.28f), r * k, c, style = Stroke(6f * k.coerceAtLeast(0.6f), pathEffect = pe))
            drawCircle(line.copy(alpha = 0.72f * alpha), r * k, c, style = Stroke(max(1.2f, 1.5f * k), pathEffect = pe))
        }
        ring(450f, 1f)
        ring(488f, 0.35f, floatArrayOf(4f, 8f))
        ring(416f, 0.25f)
        ring(380f, 0.15f, floatArrayOf(12f, 12f))
        for (i in 0 until 12) {
            val a = (i * 30f) * (PI.toFloat() / 180f)
            drawLine(Color(0xF2E8FBFF), Offset(c.x + cos(a) * 456f * k, c.y + sin(a) * 456f * k),
                Offset(c.x + cos(a) * 442f * k, c.y + sin(a) * 442f * k), strokeWidth = max(1.5f, 2f * k))
        }
    }
}

/** Orb / Female / Male — বদলালে ১ লাখ কণা ঘূর্ণি দিয়ে নতুন আকৃতিতে যায়। */
@Composable
fun ParticleAvatar(avatar: String, active: Boolean, modifier: Modifier = Modifier, rings: Boolean = true) {
    val res = LocalContext.current.resources
    // Soul পেজ ছোট হাতের নাম পাঠায় (male/female/orb), Home বড় হাতের — দুটোই চলবে।
    val key = when (avatar.lowercase()) {
        "female" -> "Female"
        "male" -> "Male"
        else -> "Orb"
    }
    // বাছাই করা avatar-এর cloud আগে তৈরি করে সঙ্গে সঙ্গে দেখানো; বাকি দুটো
    // পেছনে তৈরি হয়। আগে তিনটাই একসঙ্গে তৈরি হতো বলে Orb-ও দেরি করে আসত
    // আর Female/Male-এ ছবি-preview দেখাত।
    val clouds by produceState<Map<String, FloatArray>?>(cloudCache, key) {
        fun make(k: String): FloatArray = when (k) {
            "Female" -> imageCloud(res, R.drawable.avatar_female, true)
            "Male" -> imageCloud(res, R.drawable.avatar_male, false)
            else -> orbCloud()
        }
        val cached = cloudCache
        if (cached != null && cached.containsKey(key)) {
            value = cached
            if (cached.size < 3) {
                val full = withContext(Dispatchers.Default) {
                    cached + listOf("Orb", "Female", "Male").filter { it !in cached }
                        .associateWith { make(it) }
                }
                cloudCache = full; value = full
            }
        } else {
            val first = withContext(Dispatchers.Default) { make(key) }
            val partial = (cached ?: emptyMap()) + (key to first)
            cloudCache = partial; value = partial
            val full = withContext(Dispatchers.Default) {
                partial + listOf("Orb", "Female", "Male").filter { it !in partial }
                    .associateWith { make(it) }
            }
            cloudCache = full; value = full
        }
    }
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "avatar-reticle")
    val spin by transition.animateFloat(0f, 360f,
        androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(48_000, easing = androidx.compose.animation.core.LinearEasing),
            androidx.compose.animation.core.RepeatMode.Restart), label = "spin")
    Box(modifier) {
        // সার্কেলের ভিতরে নিজের ব্যাকগ্রাউন্ড — পেজের grid-এর দাগ ভিতরে দেখা যাবে না (Sk)
        // ব্যাকগ্রাউন্ড একটু ছোট — ডট-ডট রিংটা ব্যাকগ্রাউন্ডের বাইরে থাকবে (Sk)
        Box(Modifier.fillMaxSize(0.88f).align(androidx.compose.ui.Alignment.Center)
            .clip(CircleShape).background(
            Brush.radialGradient(listOf(Color(0xFF0A1F16), Color(0xFF04100B), Color(0xFF020805)))))
        // কণা-ডাটা তৈরি না হওয়া পর্যন্ত ছবি দেখাবে, ফাঁকা কালো বৃত্ত নয়।
        if (clouds == null && key != "Orb") {
            Image(
                painterResource(if (key == "Female") R.drawable.avatar_female else R.drawable.avatar_male),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        }
        if (rings) Canvas(Modifier.fillMaxSize()) { drawReticle(spin) }
        AndroidView(
            factory = { ParticleView(it) },
            modifier = Modifier.fillMaxSize(),
            update = { view -> view.active = active; clouds?.get(key)?.let { c -> view.show(c, key == "Orb") } },
        )
    }
}
