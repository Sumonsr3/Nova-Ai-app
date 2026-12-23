package com.novaai.app.voice

import android.content.Context
import com.novaai.app.groupb.*
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** "শুধু আমার গলা": কথা আটকে রেখে কণ্ঠ মিললে তবেই পাঠায়, না মিললে নীরবতা। */
class VoiceGate(private val ctx: Context) {
    private val exec = Executors.newSingleThreadExecutor()
    private val pre = ArrayDeque<ByteArray>()
    private val held = ArrayList<ByteArray>()
    private var check: Future<Boolean>? = null
    private var state = 0 // 0 নীরব, 1 যাচাই চলছে, 2 অনুমোদিত, 3 বাতিল
    private var quiet = 0
    private var lastOk = 0L
    private var floor = 300.0
    private val window = ArrayList<ByteArray>() // অনুমোদনের পরেও বারবার যাচাই

    private fun templates(): List<FloatArray> {
        val o = VoiceGuardian.voices(ctx)
        return o.keys().asSequence().map { k ->
            o.optString(k).split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()
        }.filter { it.size > 50 }.toList()
    }
    // gate বন্ধ, মডেল নেই বা enroll নেই হলে কিছু আটকায় না
    fun active() = VoiceGuardian.gateOn(ctx) && SpeakerModel.present(ctx) && templates().isNotEmpty()

    private fun rms(b: ByteArray): Double {
        var sum = 0.0; var i = 0
        while (i + 1 < b.size) { val v = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xFF)).toShort().toDouble(); sum += v * v; i += 2 }
        return kotlin.math.sqrt(sum / maxOf(1, b.size / 2))
    }
    private fun verify(chunks: List<ByteArray>): Future<Boolean> = exec.submit<Boolean> {
        val pcm = ShortArray(chunks.sumOf { it.size } / 2)
        var n = 0
        for (c in chunks) { var i = 0; while (i + 1 < c.size) { pcm[n++] = ((c[i + 1].toInt() shl 8) or (c[i].toInt() and 0xFF)).toShort(); i += 2 } }
        val e = SpeakerModel.embedding(ctx, pcm, n) ?: return@submit false
        val best = templates().filter { it.size == e.size }
            .maxOfOrNull { t -> var d = 0f; for (i in t.indices) d += t[i] * e[i]; d } ?: -1f
        DecisionLog.add(ctx, "voice-gate", "মিল ${(best * 100).toInt()}%")
        best >= 0.45f
    }

    /** ৪০ms chunk নেয়; সার্ভারে যা যাবে তার তালিকা ফেরত দেয় (ক্রম ঠিক থাকে)। */
    fun process(chunk: ByteArray): List<ByteArray> {
        val level = rms(chunk)
        val speech = level > maxOf(500.0, floor * 3)
        if (!speech && state == 0) floor = floor * 0.95 + level * 0.05
        quiet = if (speech) 0 else quiet + 1
        val silence = listOf(ByteArray(chunk.size))
        if (state == 0) {
            pre.addLast(chunk); if (pre.size > 8) pre.removeFirst()
            if (speech) { held.clear(); held.addAll(pre); pre.clear(); state = 1 }
            return silence
        }
        val ended = quiet >= 20 // ~0.8s
        if (state == 1) {
            held.add(chunk)
            if (check == null && (held.size >= 50 || (ended && held.size >= 25))) check = verify(ArrayList(held))
            val c = check
            if (c != null && c.isDone) {
                check = null
                if (runCatching { c.get() }.getOrDefault(false)) {
                    lastOk = System.currentTimeMillis(); state = if (ended) 0 else 2
                    return ArrayList(held).also { held.clear() }
                }
                held.clear(); state = if (ended) 0 else 3
            } else if (c == null && ended) {
                // এক সেকেন্ডের কম কথা: মাত্র যাচাই হওয়া থাকলে যেতে দাও
                state = 0
                val recent = System.currentTimeMillis() - lastOk < 15_000
                return if (recent) ArrayList(held).also { held.clear() } else silence.also { held.clear() }
            }
            return silence
        }
        if (state == 2) {
            if (quiet < 3) window.add(chunk)
            if (check == null && window.size >= 50) { check = verify(ArrayList(window)); window.clear() }
            val c = check
            if (c != null && c.isDone) {
                check = null
                if (!runCatching { c.get() }.getOrDefault(false)) state = 3   // অন্য কেউ কথা ধরেছে
            }
        }
        val ok = state == 2
        if (ended) { state = 0; window.clear(); check = null }
        return if (ok) listOf(chunk) else silence
    }
    fun close() { exec.shutdownNow() }
}
