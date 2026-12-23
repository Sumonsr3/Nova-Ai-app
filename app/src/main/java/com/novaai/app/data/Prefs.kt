package com.novaai.app.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val Context.ds by preferencesDataStore("settings")

/** API keys live in SecureStore (Keystore AES-GCM), Archer-style; plain DataStore values migrate once. */
/** Archer SO.java-র বাতিল-তালিকা + পুরোনো ডিফল্ট (gemini-3.5-flash-lite আগে একমাত্র ডিফল্ট ছিল; এখন চেইনের শেষে)। */
val RETIRED_CHAT_MODELS = setOf("gemini-4-hydrogen", "gemini-3.1-flash", "gemini-3.5-flash", "gemini-2.0-flash",
    "gemini-2.0-flash-exp", "gemini-1.5-flash", "gemini-1.5-pro", "gemini-3.1-flash-live-preview")
const val DEFAULT_LIVE_MODEL = "gemini-4-live" // Archer-এর ডিফল্ট; ব্যর্থ হলে 3.1-flash-live-preview ইত্যাদিতে ফলব্যাক
const val DEFAULT_MODEL = "gemini-3.5-flash-lite" // Archer-এর ডিফল্ট চ্যাট মডেল
const val DEFAULT_FEED = "https://feeds.bbci.co.uk/bengali/rss.xml"

fun cleanKey(v: String?): String =
    v.orEmpty().trim().replace("\"", "").replace("'", "").filter { !it.isWhitespace() && !it.isISOControl() }

class Prefs(private val ctx: Context) {
    private val kApi = stringPreferencesKey("api_key")
    private val kModel = stringPreferencesKey("model")
    private val kSoul = stringPreferencesKey("soul")
    private val kPersona = stringPreferencesKey("persona")
    private val kFeed = stringPreferencesKey("feed_url")
    private val kLive = stringPreferencesKey("live_model")
    private val kVoice = stringPreferencesKey("live_voice")
    private val kWake = stringPreferencesKey("wake_words")
    private val kWakeOn = booleanPreferencesKey("wake_enabled")
    private val kLang = stringPreferencesKey("lang")
    private val kAutoMode = stringPreferencesKey("auto_mode")
    private val kAutoApps = stringPreferencesKey("auto_apps")
    private val kAutoSign = stringPreferencesKey("auto_sign")
    private val kName = stringPreferencesKey("user_name")
    private val kAiName = stringPreferencesKey("ai_name")
    private val kOnboarded = booleanPreferencesKey("onboarded")
    private val kVoiceKey = stringPreferencesKey("voice_api_key")
    private val kGroqKey = stringPreferencesKey("groq_api_key")
    private val kGrounding = booleanPreferencesKey("grounding")
    private val kSfx = booleanPreferencesKey("sfx")
    private val kSpeechRate = stringPreferencesKey("speech_rate")
    private val kSpeechPitch = stringPreferencesKey("speech_pitch")
    private val kSpeechPause = stringPreferencesKey("speech_pause")
    private val kUpdateUrl = stringPreferencesKey("update_url")
    private val kShotConsent = booleanPreferencesKey("screenshot_consent")
    private val kFinLimit = stringPreferencesKey("financial_limit")
    private val kBetaKey = stringPreferencesKey("beta_api_key")
    private val kVoiceBeta = booleanPreferencesKey("voice_beta")
    private val kClapOn = booleanPreferencesKey("clap_enabled")
    private val kRespLen = stringPreferencesKey("response_length")
    private val kAutoStart = booleanPreferencesKey("auto_start_voice")
    private val kSpeakResp = booleanPreferencesKey("speak_responses")
    private val kAutoUpdate = booleanPreferencesKey("auto_update")
    private val kHeadCount = stringPreferencesKey("headline_count")
    private val kHeadQuery = stringPreferencesKey("headline_query")
    private val kHeadLang = stringPreferencesKey("headline_lang")
    private val kCallAnnounce = booleanPreferencesKey("call_announce")
    private val kDrivingUntil = stringPreferencesKey("driving_until")
    private val kDrivingReply = stringPreferencesKey("driving_reply")
    private val kMood = stringPreferencesKey("mood")

    private val secure = SecureStore(ctx)
    private val _apiKey = MutableStateFlow(secure.get("api_key"))
    private val _voiceKey = MutableStateFlow(secure.get("voice_api_key"))
    private val _groqKey = MutableStateFlow(secure.get("groq_api_key"))
    private val _betaKey = MutableStateFlow(secure.get("beta_api_key"))
    val apiKey: Flow<String> = _apiKey

    init {
        // One-time migration: move any plain DataStore keys into SecureStore, then erase plain copies.
        CoroutineScope(Dispatchers.IO).launch {
            val p = ctx.ds.data.first()
            listOf(
                Triple(kApi, "api_key", _apiKey), Triple(kVoiceKey, "voice_api_key", _voiceKey),
                Triple(kGroqKey, "groq_api_key", _groqKey), Triple(kBetaKey, "beta_api_key", _betaKey),
            ).forEach { (prefKey, name, flow) ->
                val plain = p[prefKey].orEmpty()
                if (plain.isNotBlank() && flow.value.isBlank()) {
                    secure.put(name, plain.trim()); flow.value = plain.trim()
                }
            }
            ctx.ds.edit { it.remove(kApi); it.remove(kVoiceKey); it.remove(kGroqKey); it.remove(kBetaKey) }
        }
    }
    val model: Flow<String> = ctx.ds.data.map { val v = it[kModel]; if (v.isNullOrBlank() || v.startsWith("gemini-2.5") || v in RETIRED_CHAT_MODELS) DEFAULT_MODEL else v }
    val soul: Flow<String> = ctx.ds.data.map { it[kSoul] ?: "assistant" }
    val persona: Flow<String> = ctx.ds.data.map { it[kPersona] ?: "orb" } // orb | female | male
    val userName: Flow<String> = ctx.ds.data.map { it[kName] ?: "" }
    val aiName: Flow<String> = ctx.ds.data.map { it[kAiName] ?: "Nova" }
    suspend fun setAiName(v: String) { ctx.ds.edit { it[kAiName] = v.trim() } }
    /** null হতে পারে না; প্রথম চালুর অনবোর্ডিং শেষ হয়েছে কি না। */
    val onboarded: Flow<Boolean> = ctx.ds.data.map { it[kOnboarded] ?: false }
    suspend fun setOnboarded(v: Boolean) { ctx.ds.edit { it[kOnboarded] = v } }

    val feedUrl: Flow<String> = ctx.ds.data.map { it[kFeed] ?: DEFAULT_FEED }
    suspend fun feedUrlValue(): String = feedUrl.first()
    val grounding: Flow<Boolean> = ctx.ds.data.map { it[kGrounding] ?: true }
    val sfx: Flow<Boolean> = ctx.ds.data.map { it[kSfx] ?: true }
    val speechRate: Flow<Float> = ctx.ds.data.map { it[kSpeechRate]?.toFloatOrNull() ?: 1f }
    val speechPitch: Flow<Float> = ctx.ds.data.map { it[kSpeechPitch]?.toFloatOrNull() ?: 1f }
    val speechPauseMs: Flow<Long> = ctx.ds.data.map { it[kSpeechPause]?.toLongOrNull() ?: 250L }
    val updateUrl: Flow<String> = ctx.ds.data.map { it[kUpdateUrl] ?: "" }
    suspend fun updateUrlValue(): String = updateUrl.first()
    suspend fun setUpdateUrl(v: String) { ctx.ds.edit { it[kUpdateUrl] = v.trim() } }
    val screenshotConsent: Flow<Boolean> = ctx.ds.data.map { it[kShotConsent] ?: false }
    suspend fun screenshotConsentValue(): Boolean = screenshotConsent.first()
    val financialLimit: Flow<Double> = ctx.ds.data.map { it[kFinLimit]?.toDoubleOrNull() ?: 1000.0 }
    suspend fun setGrounding(v: Boolean) = ctx.ds.edit { it[kGrounding] = v }
    suspend fun setSfx(v: Boolean) = ctx.ds.edit { it[kSfx] = v }
    suspend fun setSpeech(rate: Float, pitch: Float, pauseMs: Long) = ctx.ds.edit {
        it[kSpeechRate] = rate.toString(); it[kSpeechPitch] = pitch.toString(); it[kSpeechPause] = pauseMs.toString() }
    suspend fun setFeedUrl(v: String) { ctx.ds.edit { it[kFeed] = v.trim().ifEmpty { DEFAULT_FEED } } }

    val liveModel: Flow<String> = ctx.ds.data.map { val v = it[kLive]; if (v.isNullOrBlank()) DEFAULT_LIVE_MODEL else v }
    val liveVoice: Flow<String> = ctx.ds.data.map { it[kVoice] ?: "Kore" }
    suspend fun setLiveModel(v: String) { ctx.ds.edit { it[kLive] = v.trim().ifEmpty { DEFAULT_LIVE_MODEL } } }
    suspend fun setLiveVoice(v: String) { ctx.ds.edit { it[kVoice] = v.trim().ifEmpty { "Kore" } } }

    val wakeEnabled: Flow<Boolean> = ctx.ds.data.map { it[kWakeOn] ?: false }
    suspend fun setWakeEnabled(v: Boolean) { ctx.ds.edit { it[kWakeOn] = v } }
    val wakeWords: Flow<String> = ctx.ds.data.map { it[kWake] ?: "hey nova, নোভা" }
    suspend fun setWakeWords(v: String) { ctx.ds.edit { it[kWake] = v.trim().ifEmpty { "hey nova, নোভা" } } }

    /** "bn" (default) | "en" | "auto" (mirror): language of AI replies, voice output and speech recognition. */
    val lang: Flow<String> = ctx.ds.data.map { it[kLang] ?: "bn" }
    suspend fun setLang(v: String) { ctx.ds.edit { it[kLang] = if (v in setOf("en", "auto", "hi", "ur", "mix")) v else "bn" } }
    val responseLength: Flow<String> = ctx.ds.data.map { it[kRespLen] ?: "balanced" }
    suspend fun setResponseLength(v: String) { ctx.ds.edit { it[kRespLen] = v } }
    val autoStartVoice: Flow<Boolean> = ctx.ds.data.map { it[kAutoStart] ?: false }
    suspend fun setAutoStartVoice(v: Boolean) { ctx.ds.edit { it[kAutoStart] = v } }
    val speakResponses: Flow<Boolean> = ctx.ds.data.map { it[kSpeakResp] ?: false }
    suspend fun setSpeakResponses(v: Boolean) { ctx.ds.edit { it[kSpeakResp] = v } }
    val autoUpdate: Flow<Boolean> = ctx.ds.data.map { it[kAutoUpdate] ?: true }
    suspend fun setAutoUpdate(v: Boolean) { ctx.ds.edit { it[kAutoUpdate] = v } }
    val headlineCount: Flow<Int> = ctx.ds.data.map { it[kHeadCount]?.toIntOrNull()?.coerceIn(3, 50) ?: 15 }
    suspend fun setHeadlineCount(v: Int) { ctx.ds.edit { it[kHeadCount] = v.coerceIn(3, 50).toString() } }
    val headlineQuery: Flow<String> = ctx.ds.data.map { it[kHeadQuery] ?: "" }
    suspend fun setHeadlineQuery(v: String) { ctx.ds.edit { it[kHeadQuery] = v.trim() } }
    val headlineLang: Flow<String> = ctx.ds.data.map { it[kHeadLang] ?: "bn" }
    suspend fun setHeadlineLang(v: String) { ctx.ds.edit { it[kHeadLang] = v } }

    /** Maya-ধাঁচের call announcement: কল এলে কে কল করছে মুখে বলা (default চালু, আগের আচরণই)। */
    val callAnnounce: Flow<Boolean> = ctx.ds.data.map { it[kCallAnnounce] ?: true }
    suspend fun setCallAnnounce(v: Boolean) { ctx.ds.edit { it[kCallAnnounce] = v } }

    /** Driving mode: এই সময় (epoch ms) পর্যন্ত কল reject + SMS auto-reply; সর্বোচ্চ ১ ঘণ্টা। */
    val drivingUntil: Flow<Long> = ctx.ds.data.map { it[kDrivingUntil]?.toLongOrNull() ?: 0L }
    suspend fun setDrivingUntil(v: Long) { ctx.ds.edit { it[kDrivingUntil] = v.toString() } }
    val drivingReply: Flow<String> = ctx.ds.data.map {
        it[kDrivingReply] ?: "আমি এখন গাড়ি চালাচ্ছি, পরে কল করছি।" }
    suspend fun setDrivingReply(v: String) { ctx.ds.edit { it[kDrivingReply] = v.trim() } }

    /** হোমের mood কার্ড: happy | loving | sulky | angry (Maya-র mood ধারণা)। */
    val mood: Flow<String> = ctx.ds.data.map { it[kMood] ?: "happy" }
    suspend fun setMood(v: String) { ctx.ds.edit { it[kMood] = v } }

    /** Notification auto-reply: "off" (default) | "ask" (draft, you approve) | "auto". */
    val autoMode: Flow<String> = ctx.ds.data.map { it[kAutoMode] ?: "off" }
    val autoApps: Flow<String> = ctx.ds.data.map {
        it[kAutoApps] ?: "com.whatsapp,com.whatsapp.w4b,org.telegram.messenger,com.facebook.orca,com.google.android.apps.messaging,com.samsung.android.messaging"
    }
    val autoSign: Flow<Boolean> = ctx.ds.data.map { (it[kAutoSign] ?: "1") == "1" }
    suspend fun setAutoMode(v: String) { ctx.ds.edit { it[kAutoMode] = v } }
    suspend fun setAutoApps(v: String) { ctx.ds.edit { it[kAutoApps] = v } }
    suspend fun setAutoSign(v: Boolean) { ctx.ds.edit { it[kAutoSign] = if (v) "1" else "0" } }

    suspend fun setApiKey(v: String) { val k = cleanKey(v); secure.put("api_key", k); _apiKey.value = k }

    /** Archer-এর মতো আলাদা key: ফাঁকা থাকলে এক Chat key-ই সব জায়গায় চলবে। */
    val voiceKey: Flow<String> = _voiceKey
    val groqKey: Flow<String> = _groqKey
    val betaKey: Flow<String> = _betaKey
    val voiceBeta: Flow<Boolean> = ctx.ds.data.map { it[kVoiceBeta] ?: false }
    suspend fun setVoiceKey(v: String) { val k = cleanKey(v); secure.put("voice_api_key", k); _voiceKey.value = k }
    suspend fun setGroqKey(v: String) { val k = cleanKey(v); secure.put("groq_api_key", k); _groqKey.value = k }
    suspend fun setBetaKey(v: String) { val k = cleanKey(v); secure.put("beta_api_key", k); _betaKey.value = k }
    suspend fun setVoiceBeta(v: Boolean) { ctx.ds.edit { it[kVoiceBeta] = v } }

    /** Double-clap wake আলাদা টগল; default OFF (mic নিয়ম)। */
    val clapEnabled: Flow<Boolean> = ctx.ds.data.map { it[kClapOn] ?: false }
    suspend fun setClapEnabled(v: Boolean) { ctx.ds.edit { it[kClapOn] = v } }
    suspend fun setModel(v: String) { ctx.ds.edit { it[kModel] = v.trim() } }
    suspend fun setSoul(v: String) { ctx.ds.edit { it[kSoul] = v } }
    suspend fun setPersona(v: String) { ctx.ds.edit { it[kPersona] = v } }
    suspend fun setUserName(v: String) { ctx.ds.edit { it[kName] = v.trim() } }

    /**
     * একাউন্ট সিঙ্ক: শুধু সেটিংস এক JSON-এ। API key এখানে ওঠে না —
     * Google লগইনে পাসওয়ার্ড নেই, তাই key এনক্রিপ্ট করে ক্লাউডে রাখার নিরাপদ
     * উপায়ও নেই; key শুধু এই ফোনের SecureStore-এ থাকে।
     */
    suspend fun exportSettings(): String {
        val p = ctx.ds.data.first()
        val o = org.json.JSONObject()
        p.asMap().forEach { (k, v) ->
            if (k.name.endsWith("_api_key") || k.name == "api_key") return@forEach
            o.put(k.name, v.toString())
        }
        ctx.getSharedPreferences("nova_setup", Context.MODE_PRIVATE).all.forEach { (k, v) ->
            o.put("setup_$k", v.toString())
        }
        return o.toString()
    }

    suspend fun importSettings(json: String) {
        val o = org.json.JSONObject(json)
        val boolKeys = setOf("wake_enabled", "onboarded", "grounding", "sfx", "screenshot_consent",
            "voice_beta", "clap_enabled", "auto_start_voice", "speak_responses", "auto_update", "call_announce")
        ctx.ds.edit { e ->
            o.keys().forEach { k ->
                if (k.startsWith("setup_") || k.endsWith("_api_key") || k == "api_key") return@forEach
                val v = o.optString(k)
                if (k in boolKeys) e[booleanPreferencesKey(k)] = v.toBoolean()
                else e[stringPreferencesKey(k)] = v
            }
        }
        // API key কখনো ক্লাউড থেকে আসে না — পুরোনো ব্যাকআপে থাকলেও উপেক্ষা করা হয়।
        // key শুধু এই ফোনের SecureStore-এ, Settings থেকে হাতে বসাতে হয়।
        val sp = ctx.getSharedPreferences("nova_setup", Context.MODE_PRIVATE).edit()
        o.keys().forEach { k ->
            if (!k.startsWith("setup_")) return@forEach
            val key = k.removePrefix("setup_"); val v = o.optString(k)
            // আসল টাইপেই ফেরত বসাতে হবে: overlay_on Boolean, overlay_x/y Int —
            // String বসালে HUD পড়তে গিয়ে ClassCastException-এ ক্র্যাশ করবে।
            when (key) {
                "overlay_on" -> sp.putBoolean(key, v.toBoolean())
                "overlay_x", "overlay_y" -> v.toIntOrNull()?.let { sp.putInt(key, it) }
                else -> sp.putString(key, v)
            }
        }
        sp.apply()
    }
}
