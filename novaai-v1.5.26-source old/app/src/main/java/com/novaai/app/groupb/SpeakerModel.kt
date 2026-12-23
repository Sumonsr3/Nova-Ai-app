package com.novaai.app.groupb

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.novaai.app.groupc.ModelDl
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.*

/**
 * Maya-র মতো speaker মডেল APK-তে নয়, ডাউনলোড হয় (ERes2Net, VoxCeleb,
 * ~26 MB, sherpa-onnx release)। ডাউনলোডের পর filesDir/speaker/model.onnx।
 * মডেল না থাকলে Voice Guardian কাউকে চেনে না এবং কাউকে আটকায় না।
 */
object SpeakerModel {
    // Maya-র একই মডেল ReDimNet2-B6, Sk-এর GitHub থেকে ডাউনলোড হয়
    const val URL = "https://github.com/Sumonsr3/Nova-ai/raw/main/redimnet2-b6-int8.onnx"
    const val NAME = "redimnet2-b6"
    fun file(ctx: Context) = File(ctx.filesDir, "speaker/model.onnx")
    fun present(ctx: Context) = file(ctx).let { it.exists() && it.length() > 1_000_000 }
    fun sizeMb(ctx: Context) = file(ctx).length() / 1024 / 1024
    fun status(ctx: Context): String = if (present(ctx))
        "Powerful · ${sizeMb(ctx)} MB · ব্যবহারে ($NAME)"
    else "Recognition model নেই — Download করো। ততক্ষণ Guardian কাউকে চেনে না, মাঝেও আসে না।"

    fun running() = ModelDl.st("speaker").running
    fun percent(): Int { val s = ModelDl.st("speaker"); return if (s.total > 0) (s.done * 100 / s.total).toInt() else 0 }
    fun cancel() = ModelDl.cancel("speaker")

    fun download(ctx: Context): String {
        if (present(ctx)) return status(ctx)
        val ok = com.novaai.app.groupc.ModelDl.fetch("speaker", URL, file(ctx), 1_000_000)
        if (!ok) return "ডাউনলোড ব্যর্থ: ${ModelDl.st("speaker").error}"
        DecisionLog.add(ctx, "voice-guardian", "speaker মডেল ডাউনলোড হলো")
        return "Speaker মডেল ডাউনলোড শেষ (${sizeMb(ctx)} MB)। এখন কণ্ঠ enroll করো।"
    }

    fun delete(ctx: Context): String {
        session = null
        return if (file(ctx).delete()) "Speaker মডেল মুছে ফেললাম" else "মডেল নেই"
    }

    private var session: OrtSession? = null
    private fun session(ctx: Context): OrtSession? {
        session?.let { return it }
        if (!present(ctx)) return null
        return runCatching {
            OrtEnvironment.getEnvironment().createSession(file(ctx).absolutePath)
                .also { session = it }
        }.getOrNull()
    }

    /** ReDimNet2: 16kHz waveform সরাসরি input, 192-dim embedding। */
    fun embedding(ctx: Context, samples: ShortArray, got: Int): FloatArray? {
        val sess = session(ctx) ?: return null
        if (got < 16000) return null
        val wave = FloatArray(got) { samples[it] / 32768f }
        return runCatching {
            val env = OrtEnvironment.getEnvironment()
            val tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(wave),
                longArrayOf(1, got.toLong()))
            sess.run(mapOf(sess.inputNames.first() to tensor)).use { res ->
                @Suppress("UNCHECKED_CAST")
                val emb = (res[0].value as Array<FloatArray>)[0]
                val norm = sqrt(emb.sumOf { (it * it).toDouble() }).toFloat()
                if (norm == 0f) null else FloatArray(emb.size) { emb[it] / norm }
            }
        }.getOrNull()
    }
}
