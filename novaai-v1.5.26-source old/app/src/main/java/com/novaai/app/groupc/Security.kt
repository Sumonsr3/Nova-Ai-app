package com.novaai.app.groupc

import android.app.*
import android.content.*
import android.graphics.*
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.LocationManager
import android.media.*
import android.os.*
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import com.novaai.app.groupb.DecisionLog
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.sqrt

/** Group C 17: Maya-র সুরক্ষা স্যুটের clean-room রূপ — face/app lock (মডেল APK-র ভিতরে),
 *  find phone, SOS। কোনো Maya কোড/অ্যাসেট নয়। */
object SecPrefs {
    fun p(ctx: Context) = ctx.getSharedPreferences("nova_security", Context.MODE_PRIVATE)
    fun bool(ctx: Context, k: String, d: Boolean = false) = p(ctx).getBoolean(k, d)
    fun putBool(ctx: Context, k: String, v: Boolean) = p(ctx).edit().putBoolean(k, v).apply()
    fun str(ctx: Context, k: String, d: String = "") = p(ctx).getString(k, d) ?: d
    fun putStr(ctx: Context, k: String, v: String) = p(ctx).edit().putString(k, v).apply()
}

/** Face মডেল APK-তে নয়, নিজে ডাউনলোড হয় (SFace ONNX, progress + cancel সহ)। */
object FaceModel {
    const val URL = "https://github.com/Sumonsr3/Nova-ai/raw/main/sface_w8.onnx"
    fun file(ctx: Context) = java.io.File(ctx.filesDir, "face_models/sface_w8.onnx")
    fun present(ctx: Context) = file(ctx).let { it.exists() && it.length() > 1_000_000 }
    fun download(ctx: Context): String {
        if (present(ctx)) return "Face মডেল আছে"
        return if (ModelDl.fetch("sface", URL, file(ctx), 1_000_000)) "Face মডেল ডাউনলোড শেষ"
        else "Face মডেল ডাউনলোড ব্যর্থ: ${ModelDl.st("sface").error}"
    }
}

/** দুটো মডেল (YuNet + SFace) একসাথে: Settings-এর Face model card আর Activity এটাই ব্যবহার করে। */
object FaceModels {
    val ids = listOf("sface", "yunet")
    fun ready(ctx: Context) = FaceModel.present(ctx) && YuNet.present(ctx)
    fun downloadAll(ctx: Context): Boolean {
        if (!YuNet.present(ctx)) {
            YuNet.download(ctx)
            if (ModelDl.st("yunet").error == "বাতিল করা হয়েছে") { ModelDl.st("sface").running = false; return false }
        }
        if (!FaceModel.present(ctx)) FaceModel.download(ctx)
        return ready(ctx)
    }
    fun cancel() = ids.forEach { ModelDl.cancel(it) }
    fun running() = ids.any { ModelDl.st(it).running }
    fun doneBytes() = ids.sumOf { ModelDl.st(it).done }
    fun totalBytes() = ids.sumOf { ModelDl.st(it).total }
    fun percent(): Int { val t = totalBytes(); return if (t > 0) (doneBytes() * 100 / t).toInt() else 0 }
    fun error() = ids.map { ModelDl.st(it).error }.firstOrNull { it.isNotBlank() } ?: ""
    fun delete(ctx: Context) { FaceModel.file(ctx).delete(); YuNet.file(ctx).delete(); FaceEngine.reset(); YuNet.reset() }
}

/** Maya-র মতো YuNet মুখ-খোঁজা detector (~0.23MB), নিজে ডাউনলোড হয়। */
object YuNet {
    private const val URL =
        "https://github.com/Sumonsr3/Nova-ai/raw/main/yunet_640.onnx"
    fun file(ctx: Context) = File(ctx.filesDir, "face_models/yunet_640.onnx")
    fun present(ctx: Context) = file(ctx).exists() && file(ctx).length() > 50_000
    private var session: ai.onnxruntime.OrtSession? = null
    fun download(ctx: Context): Boolean =
        present(ctx) || ModelDl.fetch("yunet", URL, file(ctx), 50_000)
    @Synchronized fun reset() { runCatching { session?.close() }; session = null }
    @Synchronized fun init(ctx: Context): Boolean {
        if (session != null) return true
        if (!present(ctx)) download(ctx)
        if (!present(ctx)) return false
        return runCatching {
            session = ai.onnxruntime.OrtEnvironment.getEnvironment()
                .createSession(file(ctx).absolutePath); true
        }.onFailure { FaceEngine.lastError = "YuNet init: ${it.message}" }.getOrDefault(false)
    }
    /** সেরা মুখ: [left, top, width, height, তারপর 5 landmark-এর x,y], না পেলে null। */
    fun detect(ctx: Context, src: Bitmap): FloatArray? {
        if (!init(ctx)) return null
        val size = 640
        val k = size.toFloat() / maxOf(src.width, src.height)
        val canvasBmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(canvasBmp).drawBitmap(src, Matrix().apply { setScale(k, k) }, Paint(Paint.FILTER_BITMAP_FLAG))
        val px = IntArray(size * size); canvasBmp.getPixels(px, 0, size, 0, 0, size, size)
        val data = FloatArray(3 * size * size)
        for (i in px.indices) {
            data[i] = (px[i] and 0xFF).toFloat()
            data[size * size + i] = ((px[i] shr 8) and 0xFF).toFloat()
            data[2 * size * size + i] = ((px[i] shr 16) and 0xFF).toFloat()
        }
        return runCatching {
            val env = ai.onnxruntime.OrtEnvironment.getEnvironment()
            ai.onnxruntime.OnnxTensor.createTensor(env, java.nio.FloatBuffer.wrap(data),
                longArrayOf(1, 3, 640, 640)).use { input ->
                session!!.run(mapOf(session!!.inputNames.first() to input)).use { res ->
                    fun out(n: String): FloatArray {
                        val b = (res.get(n).get() as ai.onnxruntime.OnnxTensor).floatBuffer
                        return FloatArray(b.remaining()).also { b.get(it) }
                    }
                    var best: FloatArray? = null; var bestScore = 0.45f
                    for (stride in listOf(8, 16, 32)) {
                        val cls = out("cls_$stride"); val obj = out("obj_$stride")
                        val box = out("bbox_$stride"); val kps = out("kps_$stride")
                        val grid = size / stride
                        for (i in cls.indices) {
                            val score = sqrt(cls[i].coerceIn(0f, 1f) * obj[i].coerceIn(0f, 1f))
                            if (score <= bestScore) continue
                            val row = i / grid; val col = i % grid
                            val w = kotlin.math.exp(box[i * 4 + 2]) * stride
                            val h = kotlin.math.exp(box[i * 4 + 3]) * stride
                            val f = FloatArray(14)
                            f[0] = ((col + box[i * 4]) * stride - w / 2) / k
                            f[1] = ((row + box[i * 4 + 1]) * stride - h / 2) / k
                            f[2] = w / k; f[3] = h / k
                            for (p in 0 until 5) {
                                f[4 + 2 * p] = (col + kps[i * 10 + 2 * p]) * stride / k
                                f[5 + 2 * p] = (row + kps[i * 10 + 2 * p + 1]) * stride / k
                            }
                            bestScore = score; best = f
                        }
                    }
                    best
                }
            }
        }.onFailure { FaceEngine.lastError = "YuNet: ${it.message}" }.getOrNull()
    }
}

object FaceEngine {
    @Volatile var lastError: String = ""
    private var session: ai.onnxruntime.OrtSession? = null
    @Synchronized fun reset() { runCatching { session?.close() }; session = null }
    @Synchronized fun init(ctx: Context): Boolean {
        if (session != null) return true
        if (!FaceModel.present(ctx)) {
            val r = FaceModel.download(ctx)
            if (!FaceModel.present(ctx)) { lastError = r; return false }
        }
        return runCatching {
            session = ai.onnxruntime.OrtEnvironment.getEnvironment()
                .createSession(FaceModel.file(ctx).absolutePath); true
        }.onFailure { lastError = it.message ?: "model error" }.getOrDefault(false)
    }
    private val TEMPLATE = floatArrayOf(38.2946f, 51.6963f, 73.5318f, 51.5014f,
        56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f)

    /** 5 landmark-কে ArcFace template-এ বসানোর similarity transform (least squares)। */
    private fun align(src: Bitmap, f: FloatArray): Bitmap {
        var mx = 0f; var my = 0f; var mu = 0f; var mv = 0f
        for (p in 0 until 5) {
            mx += f[4 + 2 * p] / 5; my += f[5 + 2 * p] / 5
            mu += TEMPLATE[2 * p] / 5; mv += TEMPLATE[2 * p + 1] / 5
        }
        var a = 0f; var b = 0f; var d = 0f
        for (p in 0 until 5) {
            val x = f[4 + 2 * p] - mx; val y = f[5 + 2 * p] - my
            val u = TEMPLATE[2 * p] - mu; val v = TEMPLATE[2 * p + 1] - mv
            a += x * u + y * v; b += x * v - y * u; d += x * x + y * y
        }
        a /= d; b /= d
        val m = Matrix().apply { setValues(floatArrayOf(
            a, -b, mu - a * mx + b * my,
            b, a, mv - b * mx - a * my,
            0f, 0f, 1f)) }
        val out = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    data class PersonInfo(val name: String, val role: String, val views: Int, val contact: String)

    private fun l2(a: FloatArray): FloatArray {
        var n = 0f; for (v in a) n += v * v
        n = sqrt(n); return if (n == 0f) a else FloatArray(a.size) { a[it] / n }
    }
    private fun avgNorm(list: List<FloatArray>): FloatArray {
        val dim = list[0].size
        val sum = FloatArray(dim)
        for (e in list) for (i in 0 until dim) sum[i] += e[i]
        return l2(sum)
    }
    private fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0f; var na = 0f; var nb = 0f
        for (i in a.indices) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        return if (na == 0f || nb == 0f) 0f else dot / (sqrt(na) * sqrt(nb))
    }
    private fun parse(saved: String) = saved.split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()

    /** মাথার ঘোরা: yaw>0 = নিজের বামে ঘুরেছে, pitch বাড়লে চিবুক নিচে (YuNet landmark থেকে)। */
    fun pose(f: FloatArray): Pair<Float, Float> {
        val ex = (f[4] + f[6]) / 2; val ey = (f[5] + f[7]) / 2
        val eyeD = kotlin.math.abs(f[6] - f[4]).coerceAtLeast(1f)
        val my = (f[11] + f[13]) / 2
        val yaw = (f[8] - ex) / eyeD
        val pitch = (f[9] - ey) / (my - ey).coerceAtLeast(1f)
        return yaw to pitch
    }

    fun embed(ctx: Context, src: Bitmap): FloatArray? {
        if (!init(ctx)) return null
        val face = YuNet.detect(ctx, src) ?: return null
        return embedFace(ctx, src, face)
    }
    /** আগে থেকে detect করা মুখ দিয়ে embedding (দ্বিতীয়বার detect লাগে না)। */
    fun embedFace(ctx: Context, src: Bitmap, face: FloatArray): FloatArray? {
        if (!init(ctx)) return null
        val scaled = align(src, face)
        val px = IntArray(112 * 112); scaled.getPixels(px, 0, 112, 0, 0, 112, 112)
        // SFace: NCHW, RGB, কাঁচা 0..255
        val data = FloatArray(3 * 112 * 112)
        for (i in px.indices) {
            data[i] = ((px[i] shr 16) and 0xFF).toFloat()
            data[112 * 112 + i] = ((px[i] shr 8) and 0xFF).toFloat()
            data[2 * 112 * 112 + i] = (px[i] and 0xFF).toFloat()
        }
        return runCatching {
            val env = ai.onnxruntime.OrtEnvironment.getEnvironment()
            ai.onnxruntime.OnnxTensor.createTensor(env,
                java.nio.FloatBuffer.wrap(data), longArrayOf(1, 3, 112, 112)).use { tensor ->
                session!!.run(mapOf(session!!.inputNames.first() to tensor)).use { res ->
                    @Suppress("UNCHECKED_CAST")
                    l2((res[0].value as Array<FloatArray>)[0])
                }
            }
        }.onFailure { lastError = it.message ?: "model error" }.getOrNull()
    }

    private fun migrate(ctx: Context) {
        if (SecPrefs.str(ctx, "face_model_version") == "nova-align-v2") return
        SecPrefs.putStr(ctx, "face_embed", ""); SecPrefs.putStr(ctx, "face_people", "")
        SecPrefs.putStr(ctx, "face_model_version", "nova-align-v2")
    }
    fun enrolled(ctx: Context): Boolean { migrate(ctx); return SecPrefs.str(ctx, "face_embed").isNotBlank() }
    fun stale(ctx: Context) = enrolled(ctx) &&
        SecPrefs.str(ctx, "face_model_version") != "nova-align-v2"
    fun ownerViews(ctx: Context): Int = SecPrefs.str(ctx, "face_views").toIntOrNull() ?: 0

    private fun rawPeople(ctx: Context): MutableList<org.json.JSONObject> {
        migrate(ctx)
        val raw = SecPrefs.str(ctx, "face_people"); if (raw.isBlank()) return mutableListOf()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            MutableList(arr.length()) { arr.getJSONObject(it) }
        }.getOrDefault(mutableListOf())
    }
    private fun putPeople(ctx: Context, l: List<org.json.JSONObject>) =
        SecPrefs.putStr(ctx, "face_people", org.json.JSONArray(l).toString())

    // পরিবার/বন্ধু: নাম + সম্পর্ক + face print, শুধু এই ফোনে
    fun people(ctx: Context): List<Triple<String, String, String>> =
        rawPeople(ctx).map { Triple(it.optString("name"), it.optString("role"), it.optString("embed")) }
    fun peopleInfo(ctx: Context): List<PersonInfo> = rawPeople(ctx).map {
        PersonInfo(it.optString("name"), it.optString("role"), it.optInt("views", 0), it.optString("contact")) }

    /** নিজের মুখ: embedding গুলো normalize করে গড় — মুখ না পেলে/কম হলে বার্তা। */
    fun saveOwner(ctx: Context, embeds: List<FloatArray>): String {
        migrate(ctx)
        if (embeds.size < 3) return "মুখ ঠিকমতো পাওয়া যায়নি (${embeds.size}/5), আলোতে আবার চেষ্টা করো"
        SecPrefs.putStr(ctx, "face_embed", avgNorm(embeds).joinToString(","))
        SecPrefs.putStr(ctx, "face_views", embeds.size.toString())
        SecPrefs.putStr(ctx, "face_model_version", "nova-align-v2")
        DecisionLog.add(ctx, "face_enroll", "মুখ enroll ${embeds.size} view")
        return "Save হয়ে গেছে ✅ (${embeds.size} view)"
    }
    /** একই নামে আবার করলে পুরনোটা বদলে যায় (duplicate হয় না); contact link থেকে যায়। */
    fun savePerson(ctx: Context, name: String, role: String, embeds: List<FloatArray>): String {
        migrate(ctx)
        if (embeds.size < 3) return "মুখ ঠিকমতো পাওয়া যায়নি (${embeds.size}/5)"
        val list = rawPeople(ctx)
        val old = list.firstOrNull { it.optString("name") == name }
        list.removeAll { it.optString("name") == name }
        list.add(org.json.JSONObject().put("name", name).put("role", role)
            .put("embed", avgNorm(embeds).joinToString(","))
            .put("views", embeds.size).put("contact", old?.optString("contact") ?: ""))
        putPeople(ctx, list)
        return "$name save হয়ে গেছে ✅"
    }
    fun enroll(ctx: Context, bmp: Bitmap): String {
        val e = embed(ctx, bmp) ?: return "মুখ পাওয়া যায়নি ($lastError), আলোতে সামনে তাকিয়ে আবার চেষ্টা করো"
        migrate(ctx)
        SecPrefs.putStr(ctx, "face_embed", e.joinToString(","))
        SecPrefs.putStr(ctx, "face_views", "1")
        DecisionLog.add(ctx, "face_enroll", "মুখ enroll করা হলো")
        return "মুখ enroll হয়ে গেছে ✅"
    }
    fun enrollViews(ctx: Context, bmps: List<Bitmap>): String =
        saveOwner(ctx, bmps.mapNotNull { embed(ctx, it) })
    fun enrollPerson(ctx: Context, name: String, role: String, bmps: List<Bitmap>): String =
        savePerson(ctx, name, role, bmps.mapNotNull { embed(ctx, it) })
    fun removePerson(ctx: Context, name: String) =
        putPeople(ctx, rawPeople(ctx).filter { it.optString("name") != name })
    fun setContact(ctx: Context, name: String, contact: String) {
        val l = rawPeople(ctx); l.firstOrNull { it.optString("name") == name }?.put("contact", contact)
        putPeople(ctx, l)
    }
    fun wipe(ctx: Context) {
        listOf("face_embed", "face_views", "face_people").forEach { SecPrefs.putStr(ctx, it, "") }
    }

    fun identifyEmbed(ctx: Context, b: FloatArray): Pair<String, Float> {
        var best = "তুমি" to cosine(parse(SecPrefs.str(ctx, "face_embed")), b)
        for ((name, _, e) in people(ctx)) { val sc = cosine(parse(e), b); if (sc > best.second) best = name to sc }
        return best
    }
    fun matchEmbed(ctx: Context, b: FloatArray): Float {
        migrate(ctx)
        val saved = SecPrefs.str(ctx, "face_embed"); if (saved.isBlank()) return -1f
        return cosine(parse(saved), b)
    }
    /** Live test: কে সামনে — নাম + score। */
    fun identify(ctx: Context, bmp: Bitmap): Pair<String, Float> {
        val b = embed(ctx, bmp) ?: return "" to 0f
        return identifyEmbed(ctx, b)
    }
    fun match(ctx: Context, bmp: Bitmap): Float {
        migrate(ctx)
        if (SecPrefs.str(ctx, "face_embed").isBlank()) return -1f
        val b = embed(ctx, bmp) ?: return 0f
        return matchEmbed(ctx, b)
    }
    const val THRESHOLD = 0.36f
}

/** App lock: বেছে দেওয়া অ্যাপ খুললে FaceLockActivity। Accessibility থেকে ডাকা হয়। */
object AppLock {
    @Volatile private var unlockedPkg = ""
    @Volatile private var graceMs = 0L
    @Volatile private var leftAt = 0L   // 0 = unlock করা app এখনো সামনে
    @Volatile private var shownAt = 0L
    fun lockedApps(ctx: Context): Set<String> =
        SecPrefs.str(ctx, "locked_apps").split(",").filter { it.isNotBlank() }.toSet()
    fun setLocked(ctx: Context, pkg: String, on: Boolean) {
        val s = lockedApps(ctx).toMutableSet(); if (on) s.add(pkg) else s.remove(pkg)
        SecPrefs.putStr(ctx, "locked_apps", s.joinToString(","))
    }
    fun onForeground(ctx: Context, pkg: String?) {
        if (pkg.isNullOrBlank() || pkg == ctx.packageName || pkg == "com.android.systemui") return
        val ime = android.provider.Settings.Secure.getString(ctx.contentResolver, "default_input_method")
        if (ime?.substringBefore('/') == pkg) return
        val now = System.currentTimeMillis()
        if (pkg == unlockedPkg) {
            if (leftAt == 0L || now - leftAt < graceMs) { leftAt = 0L; return }
            unlockedPkg = ""
        } else if (unlockedPkg.isNotEmpty() && leftAt == 0L) leftAt = now
        if (!SecPrefs.bool(ctx, "app_lock_on") || pkg !in lockedApps(ctx)) return
        // flag আটকে থাকবে না: lock screen খুলতে না পারলেও কিছুক্ষণ পর আবার চেষ্টা হবে
        if (now - shownAt < 2000) return
        shownAt = now
        val i = Intent(ctx, FaceLockActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("mode", "unlock"); putExtra("pkg", pkg)
        }
        runCatching { ctx.startActivity(i) }.onFailure { shownAt = 0L }
    }
    fun markUnlocked(pkg: String, sec: Long = 300) {
        unlockedPkg = pkg; graceMs = sec * 1000; leftAt = 0L; shownAt = 0L
    }
    fun lockClosed() { shownAt = 0L }
    fun logAttempt(ctx: Context, ok: Boolean, pkg: String) {
        val f = File(ctx.filesDir, "face_attempts.txt")
        runCatching { f.appendText("${java.util.Date()} ${if (ok) "খুলেছে" else "ব্যর্থ"} $pkg\n") }
        DecisionLog.add(ctx, "face_lock", "$pkg ${if (ok) "খুলেছে" else "খুলতে ব্যর্থ"}")
    }
    fun attempts(ctx: Context): String =
        runCatching { File(ctx.filesDir, "face_attempts.txt").readText().lines().takeLast(20)
            .joinToString("\n") }.getOrDefault("কোনো চেষ্টা নেই")
}

/** Find phone + SOS: SMS keyword-এ location + siren; SOS contact-দের location SMS। */
object Sos {
    fun contacts(ctx: Context): List<String> =
        SecPrefs.str(ctx, "sos_contacts").split(",").map { it.trim() }.filter { it.isNotBlank() }
    fun location(ctx: Context): String {
        val lm = ctx.getSystemService(LocationManager::class.java)
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull()
            if (loc != null) return "https://maps.google.com/?q=${loc.latitude},${loc.longitude}"
        }
        return "location পাওয়া যায়নি (GPS বন্ধ থাকতে পারে)"
    }
    fun sendToContacts(ctx: Context, msg: String): String {
        val cs = contacts(ctx); if (cs.isEmpty()) return "SOS contact বসানো নেই (Settings → Group C)"
        var ok = 0
        for (n in cs) runCatching {
            SmsManager.getDefault().sendTextMessage(n, null, msg, null, null); ok++ }
        return "$ok জনকে SMS পাঠানো হয়েছে"
    }
    fun sos(ctx: Context): String {
        siren(ctx)
        val r = sendToContacts(ctx, "SOS! আমার সাহায্য দরকার। Location: ${location(ctx)}")
        DecisionLog.add(ctx, "sos", r); return "SOS চালু, siren বাজছে। $r"
    }
    fun siren(ctx: Context) {
        Thread {
            runCatching {
                val tg = ToneGenerator(AudioManager.STREAM_ALARM, 100)
                repeat(10) { tg.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 700)
                    Thread.sleep(800) }
                tg.release()
            }
        }.start()
    }
}

class FindPhoneReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (!SecPrefs.bool(ctx, "find_phone_on")) return
        val keyword = SecPrefs.str(ctx, "find_keyword", "nova find").lowercase()
        for (sms in Telephony.Sms.Intents.getMessagesFromIntent(intent)) {
            val body = sms.messageBody?.lowercase() ?: continue
            if (body.contains(keyword) || body.contains("help nova")) {
                Sos.siren(ctx)
                runCatching { SmsManager.getDefault().sendTextMessage(sms.originatingAddress,
                    null, "Nova: ফোন এখানে ${Sos.location(ctx)}", null, null) }
                DecisionLog.add(ctx, "find_phone", "SMS-এ location পাঠানো হলো")
            }
        }
    }
}
