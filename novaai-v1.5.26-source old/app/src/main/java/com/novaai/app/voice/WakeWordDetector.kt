package com.novaai.app.voice

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Archer-style on-device wake-word model (openWakeWord pipeline, "Hey Jarvis" classifier):
 * 16 kHz PCM -> melspectrogram -> speech embedding -> classifier score.
 * Runs fully offline; no SpeechRecognizer loop. Backbone models Apache-2.0,
 * hey_jarvis classifier CC BY-NC-SA (personal, non-commercial use).
 */
class WakeWordDetector(ctx: Context) {
    private fun load(ctx: Context, name: String): Interpreter {
        val fd = ctx.assets.openFd("wake/$name")
        val buf = FileInputStream(fd.fileDescriptor).channel
            .map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        return Interpreter(buf, Interpreter.Options().setNumThreads(1))
    }

    private val mel = load(ctx, "melspectrogram.tflite").apply {
        resizeInput(0, intArrayOf(1, 1760)); allocateTensors()
    }
    private val emb = load(ctx, "embedding_model.tflite")
    private val head = load(ctx, "hey_jarvis_v0.1.tflite")

    private val audioWin = FloatArray(1760)
    private val melRing = FloatArray(76 * 32)
    private val embRing = FloatArray(16 * 96)
    private var filled = 0

    /** Feed one 1280-sample (80 ms) chunk; returns classifier score 0..1. */
    fun score(chunk: ShortArray): Float {
        System.arraycopy(audioWin, 1280, audioWin, 0, 480)
        for (i in 0 until 1280) audioWin[480 + i] = chunk[i].toFloat()
        val melOut = Array(1) { Array(1) { Array(8) { FloatArray(32) } } }
        mel.run(arrayOf(audioWin), melOut)
        System.arraycopy(melRing, 8 * 32, melRing, 0, 68 * 32)
        var o = 68 * 32
        for (f in 0 until 8) for (b in 0 until 32) melRing[o++] = melOut[0][0][f][b] / 10f + 2f
        val embIn = Array(1) { Array(76) { f -> Array(32) { b -> floatArrayOf(melRing[f * 32 + b]) } } }
        val embOut = Array(1) { FloatArray(96) }
        emb.run(embIn, embOut)
        System.arraycopy(embRing, 96, embRing, 0, 15 * 96)
        System.arraycopy(embOut[0], 0, embRing, 15 * 96, 96)
        if (++filled < 16) return 0f
        val headIn = Array(1) { Array(16) { f -> FloatArray(96) { embRing[f * 96 + it] } } }
        val headOut = Array(1) { FloatArray(1) }
        head.run(headIn, headOut)
        return headOut[0][0]
    }

    /** মাইক ছেড়ে আবার খোলার পর পুরোনো অডিওর রেশ যেন ভুল score না দেয়। */
    fun reset() { audioWin.fill(0f); melRing.fill(0f); embRing.fill(0f); filled = 0 }

    fun close() { runCatching { mel.close() }; runCatching { emb.close() }; runCatching { head.close() } }
}
