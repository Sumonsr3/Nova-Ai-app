package com.novaai.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** One conversation turn. [imageB64] (JPEG, base64) is attached only when the turn has a picture. */
data class Turn(val role: String, val text: String, val imageB64: String? = null, val mimeType: String = "image/jpeg", val fileUri: String? = null)

/** Gemini REST client (streaming via SSE). The user supplies their own API key. */
class GeminiClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS) // per-read timeout, so long streams are fine
        .build()

    /** Gemini REST-এর জন্য function declaration পরিষ্কার করে: খালি parameters বাদ, Live-only tool বাদ। */
    private fun cleanTools(src: JSONArray): JSONArray {
        val skip = setOf("stop_live", "end_session", "change_assistant")
        val out = JSONArray()
        for (i in 0 until src.length()) {
            val grp = src.optJSONObject(i) ?: continue
            val decls = grp.optJSONArray("functionDeclarations") ?: continue
            val clean = JSONArray()
            for (k in 0 until decls.length()) {
                val d = JSONObject(decls.getJSONObject(k).toString())
                if (d.optString("name") in skip) continue
                val props = d.optJSONObject("parameters")?.optJSONObject("properties")
                if (props == null || props.length() == 0) d.remove("parameters")
                clean.put(d)
            }
            out.put(JSONObject().put("functionDeclarations", clean))
        }
        return out
    }

    /**
     * Streams the reply; [onDelta] is called (on the IO thread) with each new piece of text. Returns the full text.
     * [tools] দিলে (functionDeclarations) মডেল ফোন-টুল ডাকতে পারে; [onToolCall] টুল চালিয়ে ফল ফেরত দেয়।
     */
    suspend fun stream(
        apiKey: String,
        model: String,
        system: String,
        history: List<Turn>,
        grounding: Boolean = false,
        tools: JSONArray? = null,
        onToolCall: ((String, JSONObject) -> String)? = null,
        onDelta: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val contents = JSONArray()
            history.forEach { t ->
                val parts = JSONArray().put(JSONObject().put("text", t.text))
                if (t.fileUri != null) {
                    parts.put(JSONObject().put("fileData",
                        JSONObject().put("mimeType", t.mimeType).put("fileUri", t.fileUri)))
                } else if (t.imageB64 != null) {
                    parts.put(
                        JSONObject().put(
                            "inlineData",
                            JSONObject().put("mimeType", t.mimeType).put("data", t.imageB64)
                        )
                    )
                }
                contents.put(JSONObject().put("role", t.role).put("parts", parts))
            }
            val sysObj = JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
            val fnTools = if (tools != null && onToolCall != null) cleanTools(tools) else null

            // mode: "fn" = ফোন-টুল সহ, "ground" = Google Search grounding, "plain" = কিছু ছাড়া
            fun runStream(mode: String): String {
                val convo = JSONArray(contents.toString())
                val total = StringBuilder()
                var round = 0
                while (true) {
                    val b = JSONObject().put("systemInstruction", sysObj).put("contents", convo)
                    when (mode) {
                        "fn" -> b.put("tools", fnTools)
                        "ground" -> b.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
                    }
                    var modelParts = JSONArray()
                    val calls = ArrayList<JSONObject>()
                    val sources = linkedMapOf<String, String>()
                    val text = withFallback(model, CHAT_CHAIN) { m ->
                        modelParts = JSONArray()
                        calls.clear()
                        val req = Request.Builder()
                            .url("https://generativelanguage.googleapis.com/v1beta/models/$m:streamGenerateContent?alt=sse")
                            .header("x-goog-api-key", apiKey)
                            .post(b.toString().toRequestBody("application/json".toMediaType()))
                            .build()
                        http.newCall(req).execute().use { r ->
                            if (!r.isSuccessful) throw ApiFail(r.code, describeError(r.code, r.body?.string().orEmpty(), m, apiKey))
                            val src = r.body?.source() ?: error("empty body")
                            val full = StringBuilder()
                            while (true) {
                                val line = src.readUtf8Line() ?: break
                                if (!line.startsWith("data:")) continue
                                val json = line.removePrefix("data:").trim()
                                if (json.isEmpty() || json == "[DONE]") continue
                                val cand = JSONObject(json).optJSONArray("candidates")?.optJSONObject(0) ?: continue
                                cand.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")?.let { gc ->
                                    for (i in 0 until gc.length()) {
                                        val web = gc.optJSONObject(i)?.optJSONObject("web") ?: continue
                                        val uri = web.optString("uri"); val title = web.optString("title")
                                        if (uri.isNotBlank()) sources[uri] = title.ifBlank { uri }
                                    }
                                }
                                val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: continue
                                for (i in 0 until parts.length()) {
                                    val part = parts.getJSONObject(i)
                                    modelParts.put(part) // thoughtSignature সহ হুবহু ফেরত পাঠাতে হয়
                                    if (part.has("functionCall")) { calls.add(part); continue }
                                    if (part.optBoolean("thought", false)) continue
                                    val piece = part.optString("text")
                                    if (piece.isNotEmpty()) { full.append(piece); onDelta(piece) }
                                }
                            }
                            full.toString()
                        }
                    }
                    total.append(text)
                    if (mode == "ground" && sources.isNotEmpty()) {
                        val srcText = "\n\nসূত্র:\n" + sources.entries.take(8)
                            .joinToString("\n") { "- ${it.value} — ${it.key}" }
                        total.append(srcText); onDelta(srcText)
                    }
                    if (mode != "fn" || calls.isEmpty() || round >= 4) break
                    // মডেলের পালা + টুলের ফল যোগ করে আবার পাঠাই
                    convo.put(JSONObject().put("role", "model").put("parts", modelParts))
                    val respParts = JSONArray()
                    for (c in calls) {
                        val fc = c.getJSONObject("functionCall")
                        val name = fc.optString("name")
                        val args = fc.optJSONObject("args") ?: JSONObject()
                        val res = runCatching { onToolCall!!.invoke(name, args) }.getOrElse { "টুল ব্যর্থ: ${it.message}" }
                        respParts.put(JSONObject().put("functionResponse",
                            JSONObject().put("name", name).put("response", JSONObject().put("result", res))))
                    }
                    convo.put(JSONObject().put("role", "user").put("parts", respParts))
                    round++
                }
                return total.toString()
            }

            // টুল সহ চেষ্টা; টুল-সংক্রান্ত 400 হলে আগের আচরণে (grounding → plain) ফিরে যাই।
            // Search grounding-এর কোটা আলাদা (ফ্রি টিয়ারে প্রায়ই 0) — 429 এলে grounding ছাড়া আবার চেষ্টা।
            if (fnTools != null) {
                try { return@runCatching runStream("fn") }
                catch (e: ApiFail) { if (e.code != 400) throw e }
            }
            if (grounding) {
                try { runStream("ground") }
                catch (e: ApiFail) { if (e.code == 429) runStream("plain") else throw e }
            } else runStream("plain")
        }
    }

    /**
     * Gemini Files API-তে ফাইল (PDF) আপলোড করে fileUri ফেরত দেয়।
     * বড় PDF inline base64-তে পাঠালে request সীমা ছাড়ায়; Files API-তে সেটা হয় না।
     */
    suspend fun uploadFile(apiKey: String, bytes: ByteArray, mimeType: String, displayName: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val startReq = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/upload/v1beta/files")
                    .header("x-goog-api-key", cleanKey(apiKey))
                    .header("X-Goog-Upload-Protocol", "resumable")
                    .header("X-Goog-Upload-Command", "start")
                    .header("X-Goog-Upload-Header-Content-Length", bytes.size.toString())
                    .header("X-Goog-Upload-Header-Content-Type", mimeType)
                    .post(JSONObject().put("file", JSONObject().put("display_name", displayName))
                        .toString().toRequestBody("application/json".toMediaType()))
                    .build()
                val uploadUrl = http.newCall(startReq).execute().use { r ->
                    if (!r.isSuccessful) throw ApiFail(r.code, describeError(r.code, r.body?.string().orEmpty(), "files", apiKey))
                    r.header("x-goog-upload-url") ?: error("upload URL পাওয়া যায়নি")
                }
                val upReq = Request.Builder().url(uploadUrl)
                    .header("Content-Length", bytes.size.toString())
                    .header("X-Goog-Upload-Offset", "0")
                    .header("X-Goog-Upload-Command", "upload, finalize")
                    .post(bytes.toRequestBody(mimeType.toMediaType()))
                    .build()
                var fileObj = http.newCall(upReq).execute().use { r ->
                    val raw = r.body?.string().orEmpty()
                    if (!r.isSuccessful) throw ApiFail(r.code, describeError(r.code, raw, "files", apiKey))
                    JSONObject(raw).getJSONObject("file")
                }
                // PDF প্রসেস হতে সময় লাগতে পারে: ACTIVE না হওয়া পর্যন্ত অপেক্ষা (সর্বোচ্চ ~60 সেকেন্ড)
                var waited = 0
                while (fileObj.optString("state") == "PROCESSING" && waited < 60_000) {
                    Thread.sleep(2000); waited += 2000
                    val name = fileObj.optString("name")
                    val getReq = Request.Builder()
                        .url("https://generativelanguage.googleapis.com/v1beta/$name")
                        .header("x-goog-api-key", apiKey.trim()).build()
                    fileObj = http.newCall(getReq).execute().use { r ->
                        val raw = r.body?.string().orEmpty()
                        if (!r.isSuccessful) throw ApiFail(r.code, describeError(r.code, raw, "files", apiKey))
                        JSONObject(raw)
                    }
                }
                if (fileObj.optString("state") == "FAILED") error("PDF প্রসেস করা যায়নি")
                fileObj.getString("uri")
            }
        }

    /** Live-এর transcript ভুল ভাষায় এলে অডিও থেকে আবার বাংলা লেখা বের করে। */
    suspend fun transcribeBangla(apiKey: String, model: String, pcm: ByteArray): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    .put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray())
                    .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
                    .put("data".toByteArray()).putInt(pcm.size).array()
                val audio = JSONObject().put("mimeType", "audio/wav")
                    .put("data", android.util.Base64.encodeToString(header + pcm, android.util.Base64.NO_WRAP))
                val parts = JSONArray()
                    .put(JSONObject().put("text", "The speaker is speaking Bengali. Transcribe the speech exactly in Bangla script (English app or brand names may stay in English). Output only the transcript; output nothing if there is no speech."))
                    .put(JSONObject().put("inlineData", audio))
                val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                withFallback(model) { m ->
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent")
                    .header("x-goog-api-key", apiKey)
                    .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                http.newCall(req).execute().use { r ->
                    val raw = r.body?.string().orEmpty()
                    if (!r.isSuccessful) throw ApiFail(r.code, describeError(r.code, raw, m, apiKey))
                    val out = JSONObject(raw).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts")
                    buildString { for (i in 0 until out.length()) append(out.getJSONObject(i).optString("text")) }.trim()
                }
                }
            }
        }

    /** One-shot JSON-mode call (used by the screen agent). */
    suspend fun generateJson(apiKey: String, model: String, system: String, prompt: String, imageB64: String? = null): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", prompt)).apply {
                            if (imageB64 != null) put(JSONObject().put("inlineData",
                                JSONObject().put("mimeType", "image/jpeg").put("data", imageB64)))
                        })))
                    .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("temperature", 0.2))
                withFallback(model) { m ->
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent")
                    .header("x-goog-api-key", apiKey)
                    .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                http.newCall(req).execute().use { r ->
                    val raw = r.body?.string().orEmpty()
                    if (!r.isSuccessful) throw ApiFail(r.code, describeError(r.code, raw, m, apiKey))
                    val parts = JSONObject(raw).getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts")
                    buildString { for (i in 0 until parts.length()) append(parts.getJSONObject(i).optString("text")) }
                }
                }
            }
        }

    /**
     * Google-এর ত্রুটি JSON থেকে আসল কারণ বের করে (আগে ২০০ অক্ষরে কেটে যেত, তাই কোন কোটা/মডেল সেটা দেখা যেত না)।
     */
    private fun describeError(code: Int, raw: String, model: String, apiKey: String = ""): String {
        val err = runCatching { JSONObject(raw).optJSONObject("error") }.getOrNull()
        val msg = err?.optString("message").orEmpty().ifBlank { raw.take(200) }
        val status = err?.optString("status").orEmpty()
        var retry = ""
        val quotas = linkedSetOf<String>()
        err?.optJSONArray("details")?.let { d ->
            for (i in 0 until d.length()) {
                val o = d.optJSONObject(i) ?: continue
                val type = o.optString("@type")
                if (type.endsWith("RetryInfo")) retry = o.optString("retryDelay")
                if (type.endsWith("QuotaFailure")) o.optJSONArray("violations")?.let { v ->
                    for (k in 0 until v.length()) {
                        val q = v.optJSONObject(k) ?: continue
                        val metric = q.optString("quotaMetric").substringAfterLast('/')
                        val m = q.optJSONObject("quotaDimensions")?.optString("model").orEmpty()
                        if (metric.isNotBlank()) quotas += metric + if (m.isNotBlank()) " (মডেল: $m)" else ""
                    }
                }
            }
        }
        val head = when {
            code == 429 -> "কোটা/রেট লিমিট শেষ (HTTP 429)"
            code == 400 && msg.contains("API key", true) -> "API key ঠিক নয় (HTTP 400)"
            code == 401 || code == 403 -> "API key গ্রহণ হয়নি বা অনুমতি নেই (HTTP $code)"
            code == 404 -> "মডেল '$model' পাওয়া যায়নি (HTTP 404) — Settings-এ Chat model বদলান"
            else -> "HTTP $code $status".trim()
        }
        val sb = StringBuilder(head)
        sb.append("\nমডেল: ").append(model)
        if (quotas.isNotEmpty()) sb.append("\nকোন কোটা: ").append(quotas.joinToString(", "))
        if (retry.isNotBlank()) sb.append("\nআবার চেষ্টা: ").append(retry).append(" পরে")
        if (code == 429) {
            if (msg.contains("limit: 0")) sb.append("\nএই মডেলে এই key-র কোটাই 0 (ফ্রি টিয়ারে নেই)।")
            sb.append("\nমনে রাখুন: একই Google প্রজেক্টের নতুন key একই কোটা ভাগ করে। AI Studio-তে নতুন প্রজেক্টে key বানান, " +
                "অথবা Settings-এ অন্য Chat model দিন, অথবা billing চালু করুন।")
        }
        // ডায়াগনস্টিক: কোন key (শেষ ৪ অক্ষর) যাচ্ছে + Google-এর পুরো বার্তা (আগে ১৬০ অক্ষরে কাটা হতো)
        val k = apiKey.trim()
        sb.append("\nব্যবহৃত key: ").append(if (k.length >= 4) "…" + k.takeLast(4) else "(ফাঁকা/ছোট)")
        sb.append("\nGoogle: ").append(msg.take(700))
        return sb.toString()
    }

    /** Settings-এর "Test key": ছোট একটা অনুরোধ পাঠিয়ে key + মডেল কাজ করছে কি না দেখায়। */
    suspend fun ping(apiKey: String, model: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (apiKey.isBlank()) error("Chat API key ফাঁকা")
            if (cleanKey(apiKey).length < 32) error("API key খুব ছোট (Gemini key সাধারণত ৩৯ অক্ষরের); পুরোটা কপি করেছেন কি না দেখুন")
            val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", "Reply with the single word: ok")))))
            val used = withFallback(model, CHAT_CHAIN) { m ->
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent")
                    .header("x-goog-api-key", apiKey.trim())
                    .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                http.newCall(req).execute().use { r ->
                    val raw = r.body?.string().orEmpty()
                    if (!r.isSuccessful) throw ApiFail(r.code, describeError(r.code, raw, m, apiKey))
                    m
                }
            }
            if (used == model) "✓ key কাজ করছে (মডেল: $model)"
            else "✓ key কাজ করছে, কিন্তু '$model' কোটা/সমস্যায় — চ্যাট এখন ফলব্যাক মডেল '$used' দিয়ে চলবে"
        }
    }

    // ---- মডেল ফলব্যাক (Archer-এর a.java/c.java-র মতো: gemini-3.5-flash-lite → gemini-3.8-flash → gemini-4-hydrogen) ----
    private class ApiFail(val code: Int, message: String) : Exception(message)

    /** Archer SO.java: চ্যাটের মডেল-ক্রম — gemini-4-hydrogen → gemini-3.8-flash → gemini-3.5-flash-lite। */
    private val CHAT_CHAIN = listOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-hydrogen")
    /** Archer data/ai/a.java (JSON/ট্রান্সক্রিপশন): দ্রুত-সস্তা আগে — flash-lite → 3.8-flash → hydrogen। */
    private val FALLBACK_MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-hydrogen")

    /** 429 (কোটা), 404 (মডেল নেই) আর 5xx হলে পরের মডেল; key ভুল/অনুমতি নেই হলে থামে। */
    private fun retriable(code: Int) = code == 429 || code == 404 || code in 500..599

    private fun <T> withFallback(model: String, chain: List<String> = FALLBACK_MODELS, call: (String) -> T): T {
        val failures = ArrayList<Pair<String, ApiFail>>()
        for (m in (listOf(model) + chain).distinct()) {
            try { return call(m) }
            catch (e: ApiFail) {
                failures += m to e
                if (!retriable(e.code)) throw e
            }
        }
        val first = failures.first().second
        if (failures.size == 1) throw first
        val rest = failures.drop(1).joinToString("\n") { (m, e) -> "↳ $m: " + (e.message ?: "").lineSequence().first() }
        throw ApiFail(first.code, (first.message ?: "") + "\n\nফলব্যাক মডেলেও ব্যর্থ:\n" + rest)
    }
}
