package com.novaai.app.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.novaai.app.data.Souls
import java.util.Locale

/**
 * Text-to-speech wrapper (Live voice না চললে fallback)।
 * Bangla needs a Bangla voice installed in the device TTS engine.
 *
 * সংশোধনসমূহ:
 * - ভাষা সেট করার ফলাফল যাচাই করা হয়; বাংলা ভয়েস না থাকলে [lastError]-এ জানা যায়
 *   এবং English-এ fallback হয় (আগে নীরবে ব্যর্থ হতো)।
 * - ১৫০০ অক্ষরে লেখা কেটে ফেলা হয় না; বাক্য ধরে টুকরো করে পরপর বলা হয়।
 * - init হওয়ার আগের অনুরোধ একটা নয়, সারি ধরে রাখা হয়।
 * - persona হিসেবে Soul id ("girlfriend", "jarvis"…) দিলে সেই Soul-এর pitch/rate
 *   ব্যবহার হয়; পুরনো "female"/"male"/"orb" মানও চলবে।
 */
class Speaker(ctx: Context) : TextToSpeech.OnInitListener {
    // সতর্কতা: TextToSpeech constructor-এর ভেতর থেকেই onInit callback আসতে পারে
    // (device-এ দেখা গেছে), তাই callback-এ ব্যবহৃত সব field TTS তৈরির আগেই
    // initialize করতে হবে — নাহলে pending/lastError তখনও null থাকে আর ক্র্যাশ হয়।
    private var ready = false
    private var tag = "bn-BD"
    private val pending = ArrayDeque<Pair<String, String>>()

    /** সর্বশেষ সমস্যা (ভাষা/ভয়েস না থাকা ইত্যাদি); UI চাইলে দেখাতে পারে। */
    var lastError: String? = null
        private set

    /** কথা বলা শেষ হলে ডাকা হয় (onboarding-এর আসল যাচাইয়ে লাগে)। */
    var onUtteranceDone: (() -> Unit)? = null

    val isReady: Boolean get() = ready
    val isSpeaking: Boolean get() = tts?.isSpeaking == true

    // nullable: constructor-এর ভেতরে onInit এলে tts তখনও বসেনি; init block-এ বসার পর setup হয়।
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(ctx, this)
        if (ready) setupTts() // onInit constructor-এর ভেতরেই এসে গিয়েছিল
    }

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            if (tts != null) setupTts() // tts না বসলে init block setup করবে
        } else {
            lastError = "TTS engine চালু হয়নি (status=$status)"
            pending.clear()
        }
    }

    private fun setupTts() {
        val t = tts ?: return
        runCatching {
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { onUtteranceDone?.invoke() }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    lastError = "TTS বলতে পারেনি ($utteranceId)"
                }
            })
        }
        runCatching { applyLang() }
        while (pending.isNotEmpty()) {
            val (text, persona) = pending.removeFirst()
            speak(text, persona)
        }
    }

    /** @param lang "bn", "en", "mix" (Banglish) বা "auto" */
    fun setLang(lang: String) {
        tag = when (lang) { "en" -> "en-US"; "hi" -> "hi-IN"; "ur" -> "ur-PK"; else -> "bn-BD" }
        if (ready) applyLang()
    }

    private fun applyLang() {
        val result = runCatching { tts?.language = Locale.forLanguageTag(tag) }
            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            lastError = if (tag.startsWith("bn"))
                "ডিভাইসে বাংলা TTS ভয়েস নেই — Settings > Text-to-speech থেকে বাংলা ভয়েস নামান"
            else
                "TTS ভাষা ($tag) সমর্থিত নয়"
            // একেবারে চুপ থাকার চেয়ে English ভয়েসে বলা ভালো।
            if (!tag.startsWith("en")) {
                runCatching { tts?.language = Locale.US }
            }
        } else {
            lastError = null
        }
    }

    /**
     * @param persona Soul id ("girlfriend", "jarvis", "listener"…) অথবা
     *                পুরনো avatar মান ("female" / "male" / "orb")।
     */
    @Volatile var userRate = 1f
    @Volatile var userPitch = 1f
    @Volatile var pauseMs = 250L
    fun speak(text: String, persona: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (!ready || tts == null) {
            pending.addLast(clean to persona)
            return
        }
        val soul = Souls.byIdOrNull(persona)
        val (pitch, rate) = when {
            soul != null -> soul.pitch to soul.rate
            persona == "female" -> 1.12f to 0.96f
            persona == "male" -> 0.92f to 0.94f
            else -> 1f to 0.98f
        }
        // বাক্য ধরে টুকরো করে বলা হয়, প্রতিটি বাক্যে সামান্য pitch/rate ওঠানামা —
        // একই সুরে পড়ার রোবট-ভাবটা কমে, মানুষের বলার মতো শোনায়।
        val chunks = sentences(clean).flatMap { chunk(it) }
        chunks.forEachIndexed { i, chunk ->
            val wobble = ((i % 3) - 1) * 0.015f // -0.015, 0, +0.015 ঘুরিয়ে
            tts?.setPitch((pitch * userPitch + wobble).coerceIn(0.5f, 2f))
            tts?.setSpeechRate((rate * userRate - wobble).coerceIn(0.5f, 2f))
            val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts?.speak(chunk, mode, null, "reply-$i")
        }
    }

    fun stop() {
        pending.clear()
        if (ready) runCatching { tts?.stop() }
    }

    fun shutdown() {
        pending.clear()
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        ready = false
    }

    /** বাক্য ধরে ভাগ করে (। . ! ? …), যাতে প্রতিটি বাক্য আলাদা নিঃশ্বাসে বলা যায়। */
    private fun sentences(text: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        for (ch in text) {
            cur.append(ch)
            if (ch in "।.!?…\n") {
                val t = cur.toString().trim()
                if (t.isNotEmpty()) out += t
                cur.clear()
            }
        }
        val t = cur.toString().trim()
        if (t.isNotEmpty()) out += t
        return out.ifEmpty { listOf(text) }
    }

    /** বাক্যের সীমানায় (। . ! ? …) ভেঙে সর্বোচ্চ ~১২০০ অক্ষরের টুকরো বানায়। */
    private fun chunk(text: String, max: Int = 1200): List<String> {
        if (text.length <= max) return listOf(text)
        val out = mutableListOf<String>()
        var rest = text
        while (rest.length > max) {
            val window = rest.substring(0, max)
            val cut = maxOf(
                window.lastIndexOf('।'),
                window.lastIndexOf('.'),
                window.lastIndexOf('!'),
                window.lastIndexOf('?'),
                window.lastIndexOf('\n'),
                window.lastIndexOf(' '),
            )
            val at = if (cut > max / 2) cut + 1 else max
            out += rest.substring(0, at).trim()
            rest = rest.substring(at).trim()
        }
        if (rest.isNotEmpty()) out += rest
        return out.filter { it.isNotEmpty() }
    }
}
