package com.novaai.app.voice

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Real-time voice session over the Gemini Live API (WebSocket).
 * Mic: PCM16 16 kHz mono -> server. Server audio: PCM16 24 kHz mono -> speaker.
 * The user's own API key is used; use headphones for the best result (echo).
 */
class LiveClient(private val l: Listener, private val lang: String = "bn",
                 private val ctx: android.content.Context? = null) {
    interface Listener {
        fun onState(s: String)
        fun onUserText(t: String)
        fun onModelText(t: String)
        fun onTurnComplete()
        fun onError(m: String)
        fun onToolCall(name: String, args: JSONObject): String
        fun onClosed()
        /** ব্যবহারকারীর এই পালার কথা (16 kHz mono PCM16)। */
        fun onUserAudio(pcm: ByteArray) {}
    }

    private val http = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS) // long-lived socket
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private var ws: WebSocket? = null
    private val turnAudio = java.io.ByteArrayOutputStream()
    @Volatile private var modelSpeaking = false
    /** barge-in-এর পর এই পালার বাকি অডিও বাজবে না। */
    @Volatile private var dropAudio = false

    /** মডেল উত্তর শুরু করলেই ব্যবহারকারীর অডিও আলাদা করে দেওয়া হয়। */
    private fun handOffAudio() {
        val pcm = synchronized(turnAudio) { turnAudio.toByteArray().also { turnAudio.reset() } }
        if (pcm.isNotEmpty()) l.onUserAudio(pcm)
    }
    private var rec: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: android.media.audiofx.AutomaticGainControl? = null
    private var track: AudioTrack? = null
    private var micThread: Thread? = null
    private var playThread: Thread? = null
    private val playQ = LinkedBlockingQueue<ByteArray>()
    @Volatile private var running = false
    /** Mute থাকলে মাইকের অডিও সার্ভারে যায় না; session চলতে থাকে। */
    @Volatile var muted = false
        private set
    fun setMuted(v: Boolean) {
        if (muted == v) return
        muted = v
        if (v) runCatching {
            ws?.send(JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true)).toString())
        }
    }
    @Volatile private var micStarted = false
    // Live চালু থাকলে সবসময় শোনে — নীরবতার কোনো গেট নেই, যতক্ষণই চুপ থাকুক পরে বললেই সাড়া দেবে।
    @Volatile private var ready = false

    private class Params(val apiKey: String, val model: String, val voice: String, val system: String, val tools: JSONArray?)
    private var params: Params? = null
    /** সেশন resumption: সার্ভার যে handle দেয়, সংযোগ ছিঁড়লে/goAway-তে সেটা দিয়ে আগের প্রসঙ্গসহ আবার জোড়া লাগে। */
    @Volatile private var resumeHandle: String? = null
    private val resumePrefs get() = ctx?.getSharedPreferences("nova_live_resume", android.content.Context.MODE_PRIVATE)
    private fun systemHash(system: String) = system.hashCode().toString()
    private fun loadResume(model: String, system: String): String? {
        val sp = resumePrefs ?: return null
        val h = sp.getString("handle", null) ?: return null
        val age = System.currentTimeMillis() - sp.getLong("at", 0L)
        // handle ~2 ঘণ্টা বাঁচে; model/persona বদলালে পুরোনো প্রসঙ্গ টানা যাবে না
        if (age > 2 * 3600_000L || sp.getString("model", "") != model || sp.getString("sys", "") != systemHash(system)) {
            sp.edit().clear().apply(); return null
        }
        return h
    }
    private fun saveResume(model: String, system: String) {
        val h = resumeHandle ?: return
        resumePrefs?.edit()?.putString("handle", h)?.putLong("at", System.currentTimeMillis())
            ?.putString("model", model)?.putString("sys", systemHash(system))?.apply()
    }
    @Volatile private var gen = 0
    @Volatile private var loudChunks = 0
    /** Echo guard: AI-র নিজের গলার প্রতিধ্বনির baseline; তার ২.৪ গুণের বেশি হলেই আসল barge-in। */
    @Volatile private var echoBaseline = 0.0
    @Volatile private var retries = 0
    // Archer-style model fallback: setup-এর আগেই model reject হলে পরের model।
    @Volatile private var models: List<String> = emptyList()
    @Volatile private var modelIndex = 0
    @Volatile private var setupDone = false
    private fun isQuota(s: String) = s.contains("quota", true) || s.contains("RESOURCE_EXHAUSTED", true) ||
        s.contains("429")

    /** সেভ করা ভাষাই চলবে; Auto (mirror) হলে বাংলা+English দুটোই। */
    private fun langCodes(): JSONArray = when (lang) {
        "en" -> JSONArray().put("en-US")
        "hi" -> JSONArray().put("hi-IN")
        "ur" -> JSONArray().put("ur-PK")
        "auto" -> JSONArray().put("bn-BD").put("en-US").put("hi-IN").put("ur-PK")
        else -> JSONArray().put("bn-BD")
    }
    private fun speechLang(): String = when (lang) {
        "en" -> "en-US"; "hi" -> "hi-IN"; "ur" -> "ur-PK"; else -> "bn-BD"
    }

    fun start(apiKey: String, model: String, voice: String, system: String, tools: JSONArray? = null) {
        running = true
        dropAudio = false
        // Archer-এর model তালিকা: পছন্দের model আগে, তারপর fallback গুলো।
        models = listOf(
            model.removePrefix("models/"),
            "gemini-2.5-flash-native-audio-latest",
            "gemini-3.1-flash-live-preview",
            "gemini-2.5-flash-native-audio-preview-12-2025",
            "gemini-live-2.5-flash-native-audio",
            "gemini-4-live",
            "gemini-3.8-live",
        ).filter { it.isNotBlank() }.distinct()
        modelIndex = 0
        setupDone = false
        resumeHandle = loadResume(models.first(), system)
        params = Params(apiKey, models.first(), voice, system, tools)
        connect()
    }

    /**
     * setup শেষ হওয়ার আগেই ব্যর্থ হলে (quota সহ — প্রতিটি model-এর quota আলাদা) পরের model; সব model শেষ বা
     * সেশন চলাকালীন quota হলে থেমে বাংলায় কারণ। (Archer: LIVE_MODEL_AUTO_FALLBACK)
     */
    private fun tryNextModel(why: String): Boolean {
        if (!setupDone && modelIndex < models.size - 1) {
            modelIndex++
            val p = params ?: return false
            gen++                                  // পুরোনো socket-এর কলব্যাক বাদ
            runCatching { ws?.cancel() }
            params = Params(p.apiKey, models[modelIndex], p.voice, p.system, p.tools)
            resumeHandle = null
            l.onState("Live model বদলে আবার চেষ্টা হচ্ছে: ${models[modelIndex]}…")
            Thread { Thread.sleep(600); if (running) connect() }.also { it.isDaemon = true }.start()
            return true
        }
        if (isQuota(why)) {
            l.onError("Gemini quota শেষ হয়ে গেছে। quota reset হলে আবার চালু করো (সাধারণত রাত ২টার পর, ঢাকা সময়)। বারবার চেষ্টা করে লাভ নেই।")
            stop()
            return true
        }
        return false
    }

    /**
     * gemini-4-* Live model শুধু NON_BLOCKING ফাংশন-কল সমর্থন করে (Archer: behavior=NON_BLOCKING);
     * পুরোনো model-এ tools যেমন ছিল তেমনই যায়।
     */
    private fun toolsFor(model: String, tools: JSONArray?): JSONArray? {
        if (tools == null || !model.startsWith("gemini-4", true)) return tools
        val copy = JSONArray(tools.toString())
        for (i in 0 until copy.length()) {
            val decls = copy.optJSONObject(i)?.optJSONArray("functionDeclarations") ?: continue
            for (k in 0 until decls.length()) decls.optJSONObject(k)?.put("behavior", "NON_BLOCKING")
        }
        return copy
    }

    /** নতুন socket খোলে; পুরোনো socket-এর কলব্যাক [gen] মিলিয়ে বাদ পড়ে। */
    private fun connect() {
        val p = params ?: return
        val myGen = ++gen
        // Archer-এর LIVE_TIMEOUT: নির্দিষ্ট সময়ে setupComplete না এলে পরের model
        Thread {
            Thread.sleep(8000)
            if (running && myGen == gen && !ready) {
                l.onState("Live setup সময়মতো শেষ হয়নি…")
                if (!tryNextModel("setup timeout")) {
                    gen++; runCatching { ws?.cancel() }
                    if (!tryReconnect()) { l.onError("Live সার্ভার সাড়া দিচ্ছে না (setup timeout)"); stop() }
                }
            }
        }.also { it.isDaemon = true }.start()
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta." +
            "GenerativeService.BidiGenerateContent?key=${p.apiKey}"
        ws = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (myGen != gen) return
                val setup = JSONObject().put("setup", JSONObject()
                    .put("model", "models/${p.model}")
                    .put("generationConfig", JSONObject()
                        .put("responseModalities", JSONArray().put("AUDIO"))
                        .put("speechConfig", JSONObject()
                            .put("languageCode", speechLang())
                            .put("voiceConfig",
                            JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", p.voice))))
                        .apply { if (p.model.startsWith("gemini-4", true)) put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL")) })
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", p.system))))
                    .apply { toolsFor(p.model, p.tools)?.let { put("tools", it) } }
                    .put("sessionResumption", JSONObject().apply { resumeHandle?.let { put("handle", it) } })
                    .put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject().put("targetTokens", 100000)))
                    .put("inputAudioTranscription", JSONObject().put("languageCodes", langCodes()))
                    .put("outputAudioTranscription", JSONObject().put("languageCodes", langCodes())))
                webSocket.send(setup.toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) { if (myGen == gen) handle(text) }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { if (myGen == gen) handle(bytes.utf8()) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (myGen != gen || !running) return
                if (tryNextModel("${t.message} HTTP ${response?.code}")) return
                if (tryReconnect()) return
                l.onError(com.novaai.app.data.LogRedactor.redact("${t.message ?: "সংযোগ নষ্ট"}${response?.let { " (HTTP ${it.code})" } ?: ""}"))
                stop()
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (myGen != gen || !running) return
                runCatching { webSocket.close(1000, null) }
                if (code != 1000 && tryNextModel("$code $reason")) return
                if (code != 1000 && tryReconnect()) return
                if (code != 1000) l.onError("সেশন বন্ধ ($code) ${reason.take(120)}")
                stop()
            }
        })
    }

    /** handle থাকলে সর্বোচ্চ ৩ বার আবার জোড়া লাগাতে চেষ্টা করে। */
    private fun tryReconnect(): Boolean {
        if (resumeHandle == null || retries >= 3) return false
        retries++
        ready = false
        l.onState("আবার সংযোগ হচ্ছে…")
        val g = gen
        Thread {
            Thread.sleep(700L * retries)
            if (running && g == gen) connect()
        }.also { it.isDaemon = true }.start()
        return true
    }

    private fun handle(raw: String) {
        val j = runCatching { JSONObject(raw) }.getOrNull() ?: return
        j.optJSONObject("sessionResumptionUpdate")?.let { u ->
            val h = u.optString("newHandle")
            if (u.optBoolean("resumable", true) && h.isNotEmpty()) {
                resumeHandle = h
                params?.let { saveResume(it.model, it.system) }
            }
        }
        if (j.has("setupComplete")) { retries = 0; setupDone = true; ready = true; startAudio(); l.onState("শুনছি… কথা বলুন"); return }
        j.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { calls ->
            // run off the socket-reader thread, then answer with one toolResponse
            val callGen = gen
            Thread {
                val out = JSONArray()
                for (i in 0 until calls.length()) {
                    val c = calls.getJSONObject(i)
                    val name = c.optString("name")
                    // Timeout: একটা tool আটকে গেলে পুরো পালা আটকে থাকবে না।
                    val limitSec = if (name in setOf("screen_task", "deep_research")) 180L else 60L
                    val fut = java.util.concurrent.Executors.newSingleThreadExecutor().submit<String> {
                        runCatching { l.onToolCall(name, c.optJSONObject("args") ?: JSONObject()) }
                            .getOrElse { "ব্যর্থ: ${it.message}" }
                    }
                    val res = runCatching { fut.get(limitSec, java.util.concurrent.TimeUnit.SECONDS) }
                        .getOrElse { fut.cancel(true); "ব্যর্থ: $name সময়মতো শেষ হয়নি (${limitSec} সেকেন্ড)" }
                    out.put(JSONObject().put("id", c.optString("id")).put("name", name)
                        .put("response", JSONObject().put("result", res)))
                }
                // মাঝখানে session বদলে গেলে পুরোনো id-র উত্তর নতুন socket-এ পাঠাই না।
                if (callGen == gen && running) {
                    ws?.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", out)).toString())
                }
            }.start()
            return
        }
        if (j.has("goAway")) {
            // সময় শেষ হওয়ার আগেই নতুন socket-এ handle দিয়ে নিঃশব্দে সরে যাই
            if (resumeHandle != null) { val old = ws; l.onState("সেশন নবায়ন হচ্ছে…"); ready = false; connect(); runCatching { old?.close(1000, null) } }
            else l.onError("সেশনের সময় শেষ হচ্ছে; আবার চালু করুন")
            return
        }
        // transcriptions may sit at top level or inside serverContent depending on API version
        val sc = j.optJSONObject("serverContent")
        (j.optJSONObject("inputTranscription") ?: sc?.optJSONObject("inputTranscription"))
            ?.optString("text")?.takeIf { it.isNotEmpty() }?.let { l.onUserText(it) }
        (j.optJSONObject("outputTranscription") ?: sc?.optJSONObject("outputTranscription"))
            ?.optString("text")?.takeIf { it.isNotEmpty() }?.let { l.onModelText(it) }
        if (sc == null) return
        val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val d = parts.getJSONObject(i).optJSONObject("inlineData")?.optString("data").orEmpty()
                if (d.isNotEmpty() && !dropAudio) { if (!modelSpeaking) { modelSpeaking = true; handOffAudio() }; playQ.offer(Base64.decode(d, Base64.DEFAULT)) }
            }
        }
        if (sc.optBoolean("interrupted")) {
            dropAudio = false
            modelSpeaking = false
            playQ.clear()
            track?.let { runCatching { it.pause(); it.flush(); it.play() } }
        }
        if (sc.optBoolean("turnComplete")) { dropAudio = false; modelSpeaking = false; l.onTurnComplete(); l.onState("শুনছি… কথা বলুন") }
    }

    @SuppressLint("MissingPermission") // RECORD_AUDIO is requested by the UI before start()
    private fun startAudio() {
        if (micStarted) return
        micStarted = true
        val inRate = 16000; val outRate = 24000
        val minIn = AudioRecord.getMinBufferSize(inRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, inRate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minIn, 6400))
        if (r.state != AudioRecord.STATE_INITIALIZED) { l.onError("মাইক চালু করা যায়নি"); stop(); return }
        if (AcousticEchoCanceler.isAvailable()) runCatching { aec = AcousticEchoCanceler.create(r.audioSessionId)?.apply { enabled = true } }
        if (NoiseSuppressor.isAvailable()) runCatching { ns = NoiseSuppressor.create(r.audioSessionId)?.apply { enabled = true } }
        if (android.media.audiofx.AutomaticGainControl.isAvailable()) runCatching {
            agc = android.media.audiofx.AutomaticGainControl.create(r.audioSessionId)?.apply { enabled = true }
        }
        rec = r

        val minOut = AudioTrack.getMinBufferSize(outRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(outRate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(minOut * 2, 8192))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        t.play(); track = t

        playThread = Thread {
            while (running) {
                val chunk = playQ.poll(200, TimeUnit.MILLISECONDS) ?: continue
                runCatching { t.write(chunk, 0, chunk.size) }
            }
        }.also { it.start() }

        r.startRecording()
        micThread = Thread {
            val buf = ByteArray(1280) // 40 ms (Archer-এর মতো)
            val gate = ctx?.let { VoiceGate(it) }
            var gated = false; var tick = 0
            while (running) {
                val n = r.read(buf, 0, buf.size)
                if (n <= 0 || muted || !ready) continue
                // Local barge-in: AI বলার সময় জোরে কথা বললে সঙ্গে সঙ্গে থামে,
                // সার্ভারের interrupted সংকেতের অপেক্ষা নয়।
                if (tick++ % 50 == 0) gated = gate?.active() == true
                // gate অন থাকলে শুধু আওয়াজে থামবে না; যাচাই হওয়া গলাই সার্ভারে গিয়ে থামাবে
                if (modelSpeaking && !gated) {
                    var sum = 0.0; var i = 0
                    while (i + 1 < n) { val v = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt(); sum += v.toDouble() * v; i += 2 }
                    val rms = if (n > 1) kotlin.math.sqrt(sum / (n / 2)) else 0.0
                    val threshold = maxOf(2500.0, echoBaseline * 2.4)
                    // Maya barge mode: off / on / shadow (শুধু log, থামায় না)
                    val bargeMode = ctx?.getSharedPreferences("nova_groupb", 0)
                        ?.getString("barge_mode", "on") ?: "on"
                    if (rms > threshold && bargeMode != "off") { if (++loudChunks >= 3) { loudChunks = 0
                        if (bargeMode == "shadow") {
                            ctx?.let { com.novaai.app.groupb.DecisionLog.add(it, "barge-shadow",
                                "এখানে থামত (rms ${rms.toInt()})") }
                        } else { dropAudio = true; modelSpeaking = false; playQ.clear()
                            ctx?.let { com.novaai.app.groupb.DecisionLog.add(it, "barge-in",
                                "মাঝখানে বলায় থামলাম (rms ${rms.toInt()})") }
                            track?.let { runCatching { it.pause(); it.flush(); it.play() } } } } }
                    else { loudChunks = 0
                        // প্রতিধ্বনি baseline ধীরে শেখা (শুধু স্বাভাবিক মাত্রায়)
                        echoBaseline = if (echoBaseline == 0.0) rms else echoBaseline * 0.92 + rms * 0.08 }
                }
                val chunk = buf.copyOf(n)
                for (out in if (gated) gate!!.process(chunk) else listOf(chunk)) {
                if (!modelSpeaking) synchronized(turnAudio) {
                    if (turnAudio.size() > 640_000) { // শেষ ~১০ সেকেন্ড রাখা
                        val tail = turnAudio.toByteArray().let { it.copyOfRange(it.size - 320_000, it.size) }
                        turnAudio.reset(); turnAudio.write(tail)
                    }
                    turnAudio.write(out, 0, out.size)
                }
                val msg = JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
                    .put("data", Base64.encodeToString(out, Base64.NO_WRAP))
                    .put("mimeType", "audio/pcm;rate=16000")))
                ws?.send(msg.toString())
                }
            }
            gate?.close()
        }.also { it.start() }
    }

    /** Sends one camera / screen frame (JPEG) as real-time video input. */
    fun sendText(text: String) {
        if (!ready || !running) return
        ws?.send(JSONObject().put("realtimeInput", JSONObject().put("text", text)).toString())
    }

    @Volatile private var lastFrameAt = 0L
    fun sendFrame(jpeg: ByteArray) {
        if (!ready || !running) return
        val now = System.currentTimeMillis()
        if (now - lastFrameAt < 900) return // পুরনো/ঘন ফ্রেম বাদ — vision drop
        lastFrameAt = now
        ws?.send(JSONObject().put("realtimeInput", JSONObject().put("video", JSONObject()
            .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
            .put("mimeType", "image/jpeg"))).toString())
    }

    fun stop() {
        if (!running) return
        running = false; ready = false; gen++
        runCatching { ws?.close(1000, null) }
        // join করলে main thread আটকে অ্যাপ হ্যাং মনে হয়; thread নিজে থামবে।
        runCatching { aec?.release() }; runCatching { ns?.release() }; runCatching { agc?.release() }
        aec = null; ns = null; agc = null
        runCatching { rec?.stop(); rec?.release() }
        runCatching { track?.stop(); track?.release() }
        rec = null; track = null; playQ.clear()
        l.onClosed()
    }
}
