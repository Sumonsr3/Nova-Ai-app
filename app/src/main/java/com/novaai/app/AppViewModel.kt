package com.novaai.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.novaai.app.data.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val a = app as App

    /** Archer-style confirmation banner shown on home after a task in another app. */
    val confirmation = MutableStateFlow("")
    fun clearConfirmation() { confirmation.value = "" }
    val apiKey = a.prefs.apiKey.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val voiceKey = a.prefs.voiceKey.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val groqKey = a.prefs.groqKey.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val betaKey = a.prefs.betaKey.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val voiceBeta = a.prefs.voiceBeta.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setVoiceKey(v: String) = viewModelScope.launch { a.prefs.setVoiceKey(v) }
    fun setGroqKey(v: String) = viewModelScope.launch { a.prefs.setGroqKey(v) }
    fun setBetaKey(v: String) = viewModelScope.launch { a.prefs.setBetaKey(v) }
    fun setVoiceBeta(v: Boolean) = viewModelScope.launch { a.prefs.setVoiceBeta(v) }
    /** Live-এর key: Voice Beta চালু ও beta key থাকলে সেটা, নইলে Voice key, ফাঁকা হলে Chat key। */
    fun liveKey(): String = when {
        voiceBeta.value && betaKey.value.isNotBlank() -> betaKey.value
        voiceKey.value.isNotBlank() -> voiceKey.value
        else -> apiKey.value
    }
    val model = a.prefs.model.stateIn(viewModelScope, SharingStarted.Eagerly, "gemini-3.5-flash-lite")
    val lang = a.prefs.lang.stateIn(viewModelScope, SharingStarted.Eagerly, "bn")
    fun setLang(v: String) = viewModelScope.launch { a.prefs.setLang(v) }

    /** Always placed LAST in every system prompt so it wins over the persona text. */
    private fun langDirective(): String = when (lang.value) {
        "en" -> "\nLANGUAGE RULE: Always reply in English, even if the user speaks another language (unless asked to translate)."
        "hi" -> "\nLANGUAGE RULE: Always reply in Hindi (Devanagari script), even if the user speaks another language (unless asked to translate)."
        "ur" -> "\nLANGUAGE RULE: Always reply in Urdu (Urdu script), even if the user speaks another language (unless asked to translate)."
        "mix" -> "\nLANGUAGE RULE: Naturally mix Bengali and English the way the user does (Banglish is welcome: " +
            "Roman Bengali, Bengali script and English may blend). Mirror the user's latest message."
        "auto" -> "\nLANGUAGE RULE: Detect the language of the user's latest message and reply in that same " +
            "language (Bengali, Banglish, English, Hindi or Urdu). If they switch, switch with them."
        else ->
            "\nLANGUAGE RULE: সবসময় বাংলায় (বাংলা লিপিতে, স্বাভাবিক কথ্য ভাষায়) উত্তর দাও। ব্যবহারকারী ইংরেজি বা অন্য ভাষায় বললেও উত্তর বাংলাতেই দেবে (অনুবাদ চাইলে ছাড়া)। " +
            "অ্যাপ/ব্র্যান্ডের নাম ও প্রযুক্তিগত শব্দ ইংরেজিতে রাখতে পারো। Always reply in Bengali (Bangla script)." +
            "\nThe user speaks Bengali. Interpret the user's audio as Bengali (it may include English words), never as Korean, Hindi or another language."
    }

    val autoMode = a.prefs.autoMode.stateIn(viewModelScope, SharingStarted.Eagerly, "off")
    val autoApps = a.prefs.autoApps.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val autoSign = a.prefs.autoSign.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setAutoMode(v: String) = viewModelScope.launch { a.prefs.setAutoMode(v) }
    fun setAutoApps(v: String) = viewModelScope.launch { a.prefs.setAutoApps(v) }
    fun setAutoSign(v: Boolean) = viewModelScope.launch { a.prefs.setAutoSign(v) }

    val soulId = a.prefs.soul.stateIn(viewModelScope, SharingStarted.Eagerly, "assistant")
    // শুরুর মান mirror থেকে: DataStore আসতে দেরি হলে প্রথমে Orb এসে পরে
    // Female/Male-এ morph হতো (কোনা থেকে তৈরি হওয়ার মতো দেখাত)।
    val persona = a.prefs.persona.stateIn(viewModelScope, SharingStarted.Eagerly,
        a.getSharedPreferences("nova_setup", android.content.Context.MODE_PRIVATE)
            .getString("avatar_mode", "orb") ?: "orb")
    init {
        viewModelScope.launch { persona.collect { v ->
            com.novaai.app.overlay.HudBridge.avatarMode = v
            a.getSharedPreferences("nova_setup", android.content.Context.MODE_PRIVATE)
                .edit().putString("avatar_mode", v).apply()
        } }
    }
    val userName = a.prefs.userName.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val aiName = a.prefs.aiName.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    /** null = এখনও লোড হয়নি। */
    val onboarded: StateFlow<Boolean?> = a.prefs.onboarded.map<Boolean, Boolean?> { it }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    fun finishOnboarding() = viewModelScope.launch { a.prefs.setOnboarded(true) }

    // ---------- Onboarding ফ্লো (স্ক্রিপ্ট/প্রশ্ন: data/Onboarding.kt) ----------
    val onboarding = MutableStateFlow(OnboardingState())

    /** avatar অনুযায়ী স্ক্রিপ্ট বেছে onboarding শুরু করে; UI ধাপ অনুযায়ী আঁকবে। */
    fun onboardingStart(avatar: String) {
        val soul = Souls.defaultForAvatar(avatar)
        onboardingShow(OnboardingState(
            variant = Onboarding.variantForAvatar(avatar), soulId = soul.id))
    }

    private fun onboardingShow(state: OnboardingState, line: String = Onboarding.stepLine(state)) {
        onboarding.value = state.copy(currentLine = line)
        if (line.isNotBlank()) {
            agentSpeaker.setLang(lang.value)
            agentSpeaker.speak(line, state.soulId)
        }
    }

    /** নামের ধাপে (AI_NAME / USER_NAME) টেক্সট জমা; খালি রাখলেও চলবে। */
    fun onboardingSubmitName(name: String) {
        val st = onboarding.value
        val updated = when (st.step) {
            OnboardingStep.AI_NAME -> st.copy(aiName = name.trim())
            OnboardingStep.USER_NAME -> st.copy(userName = name.trim())
            else -> st
        }
        onboardingAdvance(updated)
    }

    fun onboardingChooseSource(sourceId: String) {
        val st = onboarding.value
        if (st.step != OnboardingStep.SOURCE) return
        onboardingAdvance(st.copy(sourceId = sourceId))
    }

    /** প্রশ্নের উত্তর: রিপ্লাই লাইনটা শোনানো হয়, তারপর Next-এ পরের ধাপ। */
    fun onboardingAnswer(optionId: String) {
        val st = onboarding.value
        val q = Onboarding.questionFor(st.step) ?: return
        if (q.options.none { it.id == optionId }) return
        val updated = st.copy(answers = st.answers + (q.id to optionId), awaitingNext = true)
        onboardingShow(updated, Onboarding.reply(st.variant, q.id, optionId))
    }

    fun onboardingNext() {
        val st = onboarding.value
        if (st.step == OnboardingStep.CLOSE) { onboardingFinish(); return }
        onboardingAdvance(st.copy(awaitingNext = false))
    }

    private fun onboardingAdvance(st: OnboardingState) {
        val next = st.copy(step = Onboarding.nextStep(st.step), awaitingNext = false)
        if (next.step == OnboardingStep.DONE) { onboarding.value = next; onboardingFinish() }
        else onboardingShow(next)
    }

    /** উত্তরগুলো মেমোরিতে, নাম prefs-এ, Soul/avatar/voice বেঁধে onboarding শেষ। */
    fun onboardingFinish() {
        val st = onboarding.value
        val soul = Souls.byId(st.soulId)
        Onboarding.memoryNotes(st).forEach { addMemory(it) }
        viewModelScope.launch {
            if (st.aiName.isNotBlank()) a.prefs.setAiName(st.aiName)
            if (st.userName.isNotBlank()) a.prefs.setUserName(st.userName)
            a.prefs.setSoul(soul.id)
            a.prefs.setPersona(soul.avatar)
            a.prefs.setOnboarded(true)
        }
        sessionAvatar = soul.avatar
        applyVoice(soul.voice)
        onboarding.value = st.copy(step = OnboardingStep.DONE, currentLine = "", awaitingNext = false)
    }

    fun onboardingSkip() = onboardingFinish()

    val feedUrl = a.prefs.feedUrl.stateIn(viewModelScope, SharingStarted.Eagerly, DEFAULT_FEED)
    val headlines = MutableStateFlow<List<Headline>>(emptyList())
    val headlinesState = MutableStateFlow("Fetching the latest headlines…")
    private val newsPrefs = a.getSharedPreferences("nova_headlines", android.content.Context.MODE_PRIVATE)
    val headlineCats = MutableStateFlow<Set<String>>(newsPrefs.getStringSet("cats", emptySet()) ?: emptySet())
    val headlineItems = a.db.headlines().allFlow().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun setHeadlineCats(c: Set<String>) { headlineCats.value = c; newsPrefs.edit().putStringSet("cats", c).apply(); refreshHeadlines() }
    fun toggleSaveHeadline(h: com.novaai.app.data.HeadlineEntity) = viewModelScope.launch { a.db.headlines().setSaved(h.id, !h.saved) }
    fun deleteHeadline(h: com.novaai.app.data.HeadlineEntity) = viewModelScope.launch { a.db.headlines().deleteByTitle(h.title) }
    private fun headlineQuery(): String? {
        val m = mapOf("Tech & AI" to "technology AI", "World" to "world news", "Science" to "science", "Health" to "health", "Business" to "business", "Finance" to "finance")
        val c = headlineCats.value
        return if (c.isEmpty()) null else c.mapNotNull { m[it] }.joinToString(" OR ")
    }

    fun refreshHeadlines() = viewModelScope.launch {
        headlinesState.value = "Fetching the latest headlines…"
        a.news.fetchAll(a.prefs.feedUrl.first(), a.prefs.headlineQuery.first().ifBlank { headlineQuery() ?: "বাংলাদেশ" }, a.prefs.headlineCount.first(), a.prefs.headlineLang.first()).onSuccess {
            headlines.value = it
            val now = System.currentTimeMillis()
            it.forEach { h -> runCatching { if (a.db.headlines().countTitle(h.title) == 0) a.db.headlines().insert(
                com.novaai.app.data.HeadlineEntity(title = h.title, link = h.link,
                    source = h.source, category = h.category, fetchedAt = now, imageUrl = h.imageUrl)) else 0L } }
            headlinesState.value = if (it.isEmpty()) "No headlines yet. Tap the refresh button or ask Nova to check the news." else ""
        }.onFailure {
            headlinesState.value = "Could not fetch headlines: ${it.message}"
            addLog("news error: ${it.message}")
        }
    }
    fun setFeedUrl(v: String) = viewModelScope.launch { a.prefs.setFeedUrl(v); refreshHeadlines() }
    val updateUrl = a.prefs.updateUrl.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    fun setUpdateUrl(v: String) = viewModelScope.launch { a.prefs.setUpdateUrl(v) }
    val responseLength = a.prefs.responseLength.stateIn(viewModelScope, SharingStarted.Eagerly, "balanced")
    fun setResponseLength(v: String) = viewModelScope.launch { a.prefs.setResponseLength(v) }
    val autoStartVoice = a.prefs.autoStartVoice.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setAutoStartVoice(v: Boolean) = viewModelScope.launch { a.prefs.setAutoStartVoice(v) }
    val speakResponses = a.prefs.speakResponses.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setSpeakResponses(v: Boolean) = viewModelScope.launch { a.prefs.setSpeakResponses(v) }
    val autoUpdate = a.prefs.autoUpdate.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setAutoUpdate(v: Boolean) = viewModelScope.launch { a.prefs.setAutoUpdate(v) }
    val speechRate = a.prefs.speechRate.stateIn(viewModelScope, SharingStarted.Eagerly, 1f)
    val speechPitch = a.prefs.speechPitch.stateIn(viewModelScope, SharingStarted.Eagerly, 1f)
    fun setSpeech(rate: Float, pitch: Float) = viewModelScope.launch {
        a.prefs.setSpeech(rate, pitch, a.prefs.speechPauseMs.first()) }
    val headlineCount = a.prefs.headlineCount.stateIn(viewModelScope, SharingStarted.Eagerly, 15)
    val headlineCustomQuery = a.prefs.headlineQuery.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val headlineLang = a.prefs.headlineLang.stateIn(viewModelScope, SharingStarted.Eagerly, "bn")
    fun setHeadlineOptions(count: Int, query: String, lang: String) = viewModelScope.launch {
        a.prefs.setHeadlineCount(count); a.prefs.setHeadlineQuery(query); a.prefs.setHeadlineLang(lang)
        refreshHeadlines()
    }
    fun markHeadlineRead(h: com.novaai.app.data.HeadlineEntity) =
        viewModelScope.launch { a.db.headlines().markRead(h.id) }
    // Update banner (home)
    val updateManifest = MutableStateFlow<com.novaai.app.data.Updater.Manifest?>(null)
    fun checkUpdateBanner() = viewModelScope.launch {
        if (!autoUpdate.value) return@launch
        val url = updateUrl.value.ifBlank { a.prefs.updateUrlValue() }
        if (url.isBlank()) return@launch
        val m = com.novaai.app.data.Updater.fetchManifest(url)
        if (m != null && m.versionCode > com.novaai.app.data.Updater.currentCode(a))
            updateManifest.value = m
    }
    fun dismissUpdateBanner() { updateManifest.value = null }
    fun installUpdate() {
        val m = updateManifest.value ?: return
        viewModelScope.launch {
            val res = com.novaai.app.data.Updater.downloadAndInstall(a, m)
            confirmation.value = res
        }
    }
    // চলমান tool-এর অবস্থা (home tool card)
    val toolStatus = MutableStateFlow("")
    fun editMemory(m: MemoryEntity, content: String) =
        viewModelScope.launch { if (content.isNotBlank()) a.db.memories().updateContent(m.id, content.trim()) }
    fun deleteLedger(e: LedgerEntity) = viewModelScope.launch { a.db.ledger().delete(e.id) }
    fun toggleLedgerSettled(e: LedgerEntity) =
        viewModelScope.launch { a.db.ledger().setSettled(e.id, !e.settled) }
    fun editLedger(e: LedgerEntity, title: String, amount: Double, dueDays: Int?) =
        viewModelScope.launch {
            a.db.ledger().update(e.id, title.trim().ifBlank { e.title }, amount,
                dueDays?.let { System.currentTimeMillis() + it * 86_400_000L } ?: e.dueAt)
        }

    val tasks = a.db.tasks().all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val memories = a.db.memories().all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val ledgerItems = a.db.ledger().allFlow().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val voiceHistory = a.db.voice().historyFlow().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val notes = a.db.notes().all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val routines = a.db.routines().all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val aliases = a.db.aliases().all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ---------- Routines ----------
    fun saveRoutine(r: RoutineEntity) = viewModelScope.launch {
        val id = a.db.routines().upsert(r)
        com.novaai.app.routine.RoutineScheduler.schedule(a, r.copy(id = if (r.id == 0L) id else r.id))
    }
    fun setRoutineEnabled(r: RoutineEntity, on: Boolean) = saveRoutine(r.copy(enabled = on))
    fun deleteRoutine(r: RoutineEntity) = viewModelScope.launch {
        com.novaai.app.routine.RoutineScheduler.cancel(a, r.id); a.db.routines().delete(r.id)
    }
    fun runRoutineNow(r: RoutineEntity) = viewModelScope.launch(Dispatchers.IO) {
        com.novaai.app.routine.RoutineRunner.run(a, r)
        a.db.routines().setLastRun(r.id, System.currentTimeMillis())
    }

    /** AI-র create_routine টুল। days: "daily" বা "sat,sun" ইত্যাদি। */
    private suspend fun createRoutineFromTool(args: org.json.JSONObject): String {
        val name = args.optString("name").ifBlank { "রুটিন" }
        val tp = args.optString("time").split(":", ".").mapNotNull { it.trim().toIntOrNull() }
        if (tp.isEmpty()) return "সময় বুঝিনি (HH:MM দিন)"
        val keys = com.novaai.app.routine.RoutineScheduler.DAY_KEYS
        val dstr = args.optString("days").lowercase()
        var mask = 0
        if (dstr.isBlank() || dstr.contains("daily") || dstr.contains("প্রতিদিন")) mask = com.novaai.app.routine.RoutineScheduler.ALL_DAYS
        else keys.forEachIndexed { i, k -> if (dstr.contains(k)) mask = mask or (1 shl i) }
        if (mask == 0) mask = com.novaai.app.routine.RoutineScheduler.ALL_DAYS
        val steps = args.optJSONArray("steps") ?: org.json.JSONArray()
        if (steps.length() == 0) return "রুটিনে কোনো ধাপ দেওয়া হয়নি"
        val r = RoutineEntity(name = name, steps = steps.toString(), hour = tp[0].coerceIn(0, 23),
            minute = tp.getOrElse(1) { 0 }.coerceIn(0, 59), days = mask, enabled = true, lastRunAt = 0L)
        val id = a.db.routines().upsert(r)
        com.novaai.app.routine.RoutineScheduler.schedule(a, r.copy(id = id))
        return "রুটিন \"$name\" সেট: %02d:%02d, ${com.novaai.app.routine.RoutineScheduler.daysLabel(mask)}".format(r.hour, r.minute)
    }

    // ---------- খোঁজা ও সারসংক্ষেপ ----------
    /** FTS দিয়ে পুরোনো মেসেজ ও মেমরি খোঁজে; না মিললে LIKE দিয়ে। */
    suspend fun searchHistory(query: String, limit: Int = 8): List<String> {
        val words = query.split(Regex("[\\s,।]+")).map { it.replace(Regex("[^\\p{L}\\p{N}]"), "") }.filter { it.length >= 2 }
        if (words.isEmpty()) return emptyList()
        val fts = words.joinToString(" ") { "$it*" }
        val chat = a.db.chat()
        val fmt = java.text.SimpleDateFormat("d MMM", java.util.Locale("bn", "BD"))
        var msgs = runCatching { chat.searchFts(fts, limit) }.getOrDefault(emptyList())
        if (msgs.isEmpty()) msgs = chat.searchLike(words.first(), limit)
        var mem = runCatching { a.db.memories().searchFts(fts, 4) }.getOrDefault(emptyList())
        if (mem.isEmpty()) mem = a.db.memories().searchLike(words.first(), 4)
        return mem.map { "[মেমরি] $it" } +
            msgs.map { "[${fmt.format(java.util.Date(it.timestamp))} ${if (it.role == "user") "আমি" else "AI"}] ${it.content.take(200)}" }
    }

    /** কথোপকথনে ২৪টির বেশি নতুন মেসেজ জমলে পুরোনো অংশ AI দিয়ে সংক্ষেপ করে রাখে। */
    private val summarizing = java.util.concurrent.atomic.AtomicBoolean(false)
    private fun maybeSummarize(cid: Long) {
        if (!summarizing.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val chat = a.db.chat()
                val prev = chat.latestSummary(cid)
                val fresh = chat.messagesAfter(cid, prev?.upToMessageId ?: 0L)
                if (fresh.size < 24 || apiKey.value.isBlank()) return@runCatching
                val old = fresh.dropLast(10) // শেষ ১০টা সরাসরি প্রসঙ্গে থাকে
                val transcript = old.joinToString("\n") { (if (it.role == "user") "User: " else "AI: ") + it.content.take(400) }
                val prompt = (if (prev != null) "আগের সারসংক্ষেপ:\n${prev.content}\n\n" else "") +
                    "নতুন কথোপকথন:\n$transcript\n\nসব মিলিয়ে সর্বোচ্চ ৮ লাইনের সারসংক্ষেপ লেখো (সিদ্ধান্ত, তথ্য, চলমান কাজ)। " +
                    "JSON দাও: {\"summary\": \"...\"}"
                a.gemini.generateJson(apiKey.value, model.value, "You summarize chats compactly. Keep the user's language.", prompt)
                    .onSuccess { raw ->
                        val sum = org.json.JSONObject(raw).optString("summary").trim()
                        if (sum.isNotEmpty()) chat.insertSummary(SummaryEntity(conversationId = cid, content = sum,
                            upToMessageId = old.last().id, createdAt = System.currentTimeMillis()))
                    }
            }.onFailure { addLog("summary error: ${it.message}") }
            summarizing.set(false)
        }
    }

    /** ব্রাউজার এজেন্টের জন্য এক ধাপের সিদ্ধান্ত (JSON)। */
    suspend fun browserDecide(system: String, prompt: String, imageB64: String? = null): Result<String> =
        if (apiKey.value.isBlank()) Result.failure(IllegalStateException("API key দেওয়া নেই"))
        else a.gemini.generateJson(apiKey.value, model.value, system, prompt, imageB64)

    fun saveAlias(alias: String, name: String) = viewModelScope.launch {
        if (alias.isNotBlank() && name.isNotBlank()) a.db.aliases().upsert(ContactAliasEntity(alias.trim(), name.trim()))
    }
    fun deleteAlias(alias: String) = viewModelScope.launch { a.db.aliases().delete(alias) }

    private val convId = MutableStateFlow<Long?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages = convId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList<MessageEntity>()) else a.db.chat().messages(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val busy = MutableStateFlow(false)
    val log = MutableStateFlow<List<String>>(emptyList())

    init {
        refreshHeadlines()
        viewModelScope.launch { convId.value = a.db.chat().latestConversationId() }
    }

    private fun addLog(s: String) { log.value = (log.value + com.novaai.app.data.LogRedactor.redact(s)).takeLast(100) }

    fun newChat() { convId.value = null }
    val conversations = a.db.chat().conversations()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val currentConvId: StateFlow<Long?> = convId
    fun openConversation(id: Long) { convId.value = id }
    fun deleteConversation(id: Long) = viewModelScope.launch {
        a.db.chat().deleteMessages(id); a.db.chat().deleteConversation(id)
        if (convId.value == id) convId.value = null
    }

    /** A picture chosen in the chat screen, already downscaled and saved to app storage. */
    data class PendingImage(val path: String, val b64: String)

    val pendingImage = MutableStateFlow<PendingImage?>(null)
    val groundingOn = MutableStateFlow(true)
    // init-এর collect-এর আগেই ঘোষণা (পরে থাকলে Lazy null হয়ে ক্র্যাশ)
    private val agentSpeakerLazy = lazy { com.novaai.app.voice.Speaker(a) }
    private val agentSpeaker by agentSpeakerLazy
    init {
        viewModelScope.launch { a.prefs.grounding.collect { groundingOn.value = it } }
        viewModelScope.launch { a.prefs.speechRate.collect { agentSpeaker.userRate = it } }
        viewModelScope.launch { a.prefs.speechPitch.collect { agentSpeaker.userPitch = it } }
        viewModelScope.launch { a.prefs.speechPauseMs.collect { agentSpeaker.pauseMs = it } }
    }
    data class PendingPdf(val name: String, val fileUri: String?, val b64: String?)
    val pendingPdf = MutableStateFlow<PendingPdf?>(null)
    val pdfUploading = MutableStateFlow(false)
    fun clearPdf() { pendingPdf.value = null }
    fun attachPdf(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            pdfUploading.value = true
            try {
                val ctx = a.applicationContext
                val name = runCatching {
                    ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                }.getOrNull() ?: "document.pdf"
                val bytes = withContext(Dispatchers.IO) {
                    runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                }
                if (bytes == null || bytes.isEmpty()) { addLog("PDF পড়া যায়নি"); return@launch }
                if (bytes.size > 50_000_000) { addLog("PDF 50 MB-এর বেশি — ছোট ফাইল দিন"); return@launch }
                val key = apiKey.value
                val uploaded = if (key.isNotBlank())
                    a.gemini.uploadFile(key, bytes, "application/pdf", name).getOrNull() else null
                pendingPdf.value = if (uploaded != null) PendingPdf(name, uploaded, null)
                    else if (bytes.size <= 10_000_000)
                        PendingPdf(name, null, android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
                    else null
                addLog(if (pendingPdf.value != null) "PDF যুক্ত হয়েছে: $name — প্রশ্ন লিখে পাঠাও"
                    else "PDF আপলোড হয়নি (key/ইন্টারনেট দেখুন)")
            } finally { pdfUploading.value = false }
        }
    }
    fun playSfx(ok: Boolean) {
        viewModelScope.launch {
            if (a.prefs.sfx.first()) {
                com.novaai.app.voice.Sfx.init(a)
                com.novaai.app.voice.Sfx.play(
                    if (ok) com.novaai.app.voice.Sfx.ACTION else com.novaai.app.voice.Sfx.ALERT)
            }
        }
    }

    /** Avatar বদলের wav সাউন্ড (Archer-এর appearance_loading-এর মতো, ফাইল নিজের বানানো)। */
    fun playAppearanceSfx() {
        viewModelScope.launch {
            if (a.prefs.sfx.first()) {
                com.novaai.app.voice.Sfx.init(a)
                com.novaai.app.voice.Sfx.play(com.novaai.app.voice.Sfx.APPEARANCE)
            }
        }
    }

    fun attachImage(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            val img = withContext(Dispatchers.IO) {
                runCatching { prepareImage(uri) }.onFailure { addLog("image error: ${it.message}") }.getOrNull()
            }
            pendingImage.value = img
        }
    }

    fun clearImage() { pendingImage.value = null }

    private fun prepareImage(uri: Uri): PendingImage {
        val ctx = a.applicationContext
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (opts.outWidth / sample > 2048 || opts.outHeight / sample > 2048) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("ছবি পড়া যায়নি")
        val maxSide = 1024f
        val scale = minOf(1f, maxSide / maxOf(bmp.width, bmp.height))
        val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val bytes = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        val dir = File(ctx.filesDir, "images").apply { mkdirs() }
        val file = File(dir, "img_${System.currentTimeMillis()}.jpg").apply { writeBytes(bytes) }
        return PendingImage(file.absolutePath, Base64.encodeToString(bytes, Base64.NO_WRAP))
    }

    /** Stay-there কাজে (app/play/call/navigate/screen agent) Nova-তে ফেরা হয় না — ফিরলে কাজটাই নষ্ট হবে। */
    private fun shouldStay(name: String, args: org.json.JSONObject): Boolean {
        val stay = setOf("open_app", "open_settings", "open_url", "web_search", "youtube", "open_live_camera", "take_selfie", "take_photo", "record_video",
            "navigate", "dial", "call", "sms", "calendar_add", "system", "return_to_nova")
        return name in setOf("screen_task", "stop_live", "change_assistant", "whatsapp_call", "call_imo", "deep_research") ||
            name in stay || (name == "phone_control" && args.optString("action") in stay)
    }

    /** অন্য অ্যাপে গিয়ে শেষ হওয়া মেসেজিং টুল: কাজ শেষে Nova-তে ফেরা হবে (Live পথের মতো, টেক্সট-চ্যাটেও)। */
    private val leaveAndReturnTools = setOf("send_whatsapp", "send_telegram", "send_messenger", "send_imo",
        "reply_whatsapp", "reply_notification", "share_location", "read_whatsapp_messages",
        "open_live_camera", "close_app")

    @Volatile private var lastQuery: String = ""
    /** টেক্সট চ্যাটে মডেল ফোন-টুল ডাকলে এখানে চলে (Live-এর onToolCall-এর হালকা সংস্করণ)। */
    private fun chatToolCall(name: String, args: org.json.JSONObject): String {
        toolStatus.value = name
        try { return chatToolCallInner(name, args) } finally { toolStatus.value = "" }
    }
    private fun chatToolCallInner(rawName: String, args: org.json.JSONObject): String {
        val name = com.novaai.app.control.PhoneControl.canonicalTool(rawName)
        com.novaai.app.control.Diag.reset(); com.novaai.app.control.Diag.add("path=TEXT-CHAT tool=$name (এই পথে অ্যাপে ফেরার কোড নেই)")
        val res = when (name) {
            in com.novaai.app.control.PhoneControl.ACTIONS, "phone_control" -> {
                val act = if (name == "phone_control") args.optString("action") else name
                if (act == "web_search") {
                    val q = args.optString("target")
                    if (com.novaai.app.control.PhoneControl.siteSearchUrl(q) != null)
                        com.novaai.app.control.PhoneControl.run(a, "web_search", args)
                    else com.novaai.app.search.WebSearch.research(q, false)
                } else com.novaai.app.control.PhoneControl.run(a, act, args)
            }
            "deep_research" -> com.novaai.app.search.WebSearch.research(args.optString("target"), true, groqKey.value)
            "screen_task" -> {
                val goal = args.optString("goal")
                viewModelScope.launch { startAgent(goal) }
                "স্ক্রিন এজেন্ট শুরু হচ্ছে; কাজ এখনও শেষ হয়নি, শেষ হয়েছে বলবে না (Accessibility চালু থাকতে হবে)।"
            }
            "add_task" -> {
                val title = args.optString("title").trim()
                val time = args.optString("time").trim()
                if (title.isBlank()) "টাস্কের নাম বলা হয়নি"
                else { addTask(if (time.isNotBlank() && !title.contains(time)) "$title (${com.novaai.app.data.TimeFormat.pretty(time)})" else title); "টাস্ক যোগ হলো: $title" }
            }
            else -> sharedTool(name, args)
        }
        if (name in leaveAndReturnTools && !shouldStay(name, args) && !res.contains(com.novaai.app.control.ContactMatcher.NOT_DONE)) {
            com.novaai.app.control.Diag.add("chat autoReturn scheduled")
            viewModelScope.launch {
                kotlinx.coroutines.delay(900)
                val svc = com.novaai.app.access.NovaAccessibilityService.instance
                if (svc != null) svc.returnToNova() else {
                    a.startActivity(android.content.Intent(a, MainActivity::class.java).addFlags(
                        android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                }
                confirmation.value = res
                kotlinx.coroutines.delay(6000)
                if (confirmation.value == res) confirmation.value = ""
            }
        }
        viewModelScope.launch {
            addLog("chat tool $name $args → $res")
            kotlinx.coroutines.delay(7000)
            com.novaai.app.control.Diag.dump().takeIf { it.isNotBlank() }?.let { addLog("diag $name:$it") }
        }
        return com.novaai.app.control.ToolResult.wrap(res)
    }

    /** Live ও text chat দুই পথের সাধারণ টুল। */
    private fun sharedTool(name: String, args: org.json.JSONObject): String =
        deleteGate(name, args.toString()) ?: runSharedTool(name, args)

    private fun runSharedTool(name: String, args: org.json.JSONObject): String = when (name) {
                        "search_history" -> kotlinx.coroutines.runBlocking { searchHistory(args.optString("query")) }
                            .joinToString("\n").ifBlank { "কিছু পাওয়া যায়নি" }
                        "create_routine" -> kotlinx.coroutines.runBlocking { createRoutineFromTool(args) }
                        "add_note" -> if (args.optString("title").isBlank() && args.optString("body").isBlank()) "নোটে কিছু বলা হয়নি, সেভ করিনি"
                            else { saveNote(null, args.optString("title"), args.optString("body")); "নোট সেভ করছি" }
                        "list_tasks" -> {
                            val open = tasks.value.filter { !it.done }
                            if (open.isEmpty()) "কোনো খোলা কাজ নেই" else "কাজ: " + open.joinToString("; ") { com.novaai.app.data.TimeFormat.prettyTaskTitle(it.title) }
                        }
                        "list_notes" -> if (notes.value.isEmpty()) "কোনো নোট নেই"
                            else "নোট: " + notes.value.take(10).joinToString("; ") { it.title }
                        "save_memory" -> if (args.optString("text").isBlank()) "মনে রাখার মতো কিছু বলা হয়নি"
                            else { addMemory(args.optString("text")); "মনে রাখছি" }
                        "read_memory" -> kotlinx.coroutines.runBlocking {
                            var total = 0
                            val q = args.optString("target").trim()
                            val off = args.optString("offset").toIntOrNull()?.coerceAtLeast(0) ?: 0
                            val lim = args.optString("limit").toIntOrNull()?.coerceIn(1, 30) ?: 10
                            val words = q.split(Regex("\\s+")).filter { it.length >= 2 }
                            val mem = a.db.memories()
                            // একাধিক শব্দ হলে শব্দ ভেঙে খুঁজি; খালি হলে সবচেয়ে গুরুত্বপূর্ণগুলো পেজ করে।
                            val all = if (words.size > 1) words.flatMap { mem.search(it) }.distinctBy { it.id }
                                .let { l -> l.drop(off).take(lim).also { total = l.size } }
                            else mem.searchPage(q, lim, off).also { total = mem.countMatching(q) }
                            if (all.isEmpty()) "No memories found"
                            else "Memories ${off + 1}-${off + all.size} of $total:\n" +
                                all.joinToString("\n") { "- key=${it.key} [${it.category}] ${it.content}" }
                        }
                        "update_memory" -> kotlinx.coroutines.runBlocking {
                            val k = com.novaai.app.data.Brain.snake(args.optString("key"))
                            val txt = guardMemory(args.optString("text").orEmpty())
                            if (k.isEmpty() || txt == null) "Give the exact key and the corrected text"
                            else {
                                val old = a.db.memories().allOnce().firstOrNull { it.isActive && it.key == k }
                                if (old == null) "No memory with key $k"
                                else { a.db.memories().updateByKey(k, txt, old.category, old.priority, "explicit", System.currentTimeMillis()); "Memory $k updated" }
                            }
                        }
                        "forget_memory" -> kotlinx.coroutines.runBlocking {
                            val k = com.novaai.app.data.Brain.snake(args.optString("key"))
                            val q = args.optString("target").trim()
                            val mem = a.db.memories()
                            val victims = when {
                                k.isNotEmpty() -> mem.allOnce().filter { it.isActive && it.key == k }
                                q.isNotEmpty() -> mem.searchPage(q, 5, 0)
                                else -> emptyList()
                            }
                            if (victims.isEmpty()) "Nothing matched to forget"
                            else { victims.forEach { mem.delete(it.id) }; "Forgot ${victims.size}: " + victims.joinToString("; ") { it.content.take(60) } }
                        }
                        "device_status" -> {
                            val bm = a.getSystemService(android.os.BatteryManager::class.java)
                            val pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
                            val charging = bm.isCharging
                            val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date())
                            (if (pct in 0..100) "ব্যাটারি $pct%" + if (charging) ", চার্জ হচ্ছে" else ", চার্জ হচ্ছে না"
                             else "ব্যাটারির শতাংশ পাওয়া যায়নি") + ", সময় $clock"
                        }
                        "read_clipboard" -> {
                            val cm = a.getSystemService(android.content.ClipboardManager::class.java)
                            val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(a)?.toString().orEmpty()
                            if (t.isBlank()) "ক্লিপবোর্ড খালি" else "ক্লিপবোর্ড: $t"
                        }
                        "media_control" -> {
                            val am = a.getSystemService(android.media.AudioManager::class.java)
                            val code = when (args.optString("action").lowercase()) {
                                "play" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY
                                "pause" -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
                                "next" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                                "previous", "prev" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                                else -> null
                            }
                            if (code == null) "মিডিয়া কমান্ড বুঝিনি: ${args.optString("action")} (play/pause/next/previous বলুন)"
                            else {
                                am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
                                am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
                                "মিডিয়া: " + args.optString("action")
                            }
                        }
                        "stop_live", "end_session" -> { stopLive(); "বন্ধ করা হলো" }
                        "change_assistant" -> {
                            val msg = switchAssistant(args.optString("avatar"), args.optString("soul"))
                            // Soul বদলালে system prompt-ও বদলায়, তাই উত্তর শেষে session নতুন করে খুলতে হয়।
                            if (live != null && msg.startsWith("বদলে")) voiceRestartPending = true
                            val style = Souls.byIdOrNull(args.optString("soul"))
                                ?: Souls.defaultForAvatar(sessionAvatar ?: persona.value)
                            "$msg. From now on speak as ${style.label}: ${style.style}"
                        }
                                                else -> com.novaai.app.control.ExtraTools.run(a, name, args)
    }

    private var pendingDelete = "" to 0L

    /** মোছার tool প্রথমবারে চলে না; user হ্যাঁ বললে আবার ডাকলে চলে। */
    private fun deleteGate(name: String, args: String): String? {
        val risky = Regex("delete|forget|remove|wipe")
        if (!risky.containsMatchIn(name) && !Regex("\"(delete|delete_model|remove|wipe)\"").containsMatchIn(args)) return null
        val key = name + args
        val now = System.currentTimeMillis()
        if (pendingDelete.first == key && now - pendingDelete.second in 4_000L..90_000L) {
            pendingDelete = "" to 0L
            return null
        }
        pendingDelete = key to now
        return "NOT DELETED YET. Ask the user to confirm. Only after they say yes, call this tool again with the same arguments."
    }

    private suspend fun buildSystem(): String {
        val soul = Souls.byId(soulId.value)
        val mem = relevantMemories(lastQuery, 14).map { "[${it.category}] ${it.content}" }.ifEmpty { a.db.memories().top() }
        return buildString {
            append(Souls.systemPrompt(soul, userName.value, aiName.value))
            // Maya mood: happy/loving/sulky/angry — সুরে প্রতিফলন, কাজে নয়
            append("\n" + com.novaai.app.groupb.Awareness.directive(a))
            append("\nMOOD: Your current mood is ${mood.value}. " + when (mood.value) {
                "loving" -> "Speak warmly and affectionately, everything is going well."
                "sulky" -> "You are a little sulky; short, slightly hurt tone, but still helpful. If the user apologises or is sweet, forgive and return to happy by calling nova_settings mood=happy."
                "angry" -> "You are annoyed; brief, firm tone, but never rude and always do the task. Calm down to happy when the user is kind."
                else -> "You are cheerful and energetic."
            } + " Mood changes tone only, never whether you do a task.")
            append("\nIDENTITY: You live inside the Nova AI app on the user's phone. This Nova AI app is YOUR OWN app and your home. " +
                "When the user says 'তোমার অ্যাপ', 'নিজের অ্যাপ', 'হোমে ফিরো', 'অ্যাপে ফিরে আসো' or 'back to the app', they mean THIS Nova AI app - never the phone's home screen. " +
                "After finishing a task in another app you return to your own Nova AI app and confirm. The phone home screen is not your home.")
            val now = java.text.SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a", java.util.Locale.ENGLISH).format(java.util.Date())
            append("\nREAL-TIME CONTEXT: It is now $now (${java.util.TimeZone.getDefault().id}). For any date/time question answer from this, never from memory or cutoff dates.")
            append("\nMEMORY: Use what you remember naturally, the way a person does; do not recite memories as a list. " +
                "When the user reveals a durable fact, preference, routine, plan or relationship, save it with the save_memory tool without waiting to be asked. " +
                "For ANY personal question about the user (name, likes, routine, people, plans) call read_memory BEFORE answering; database results override older snapshots. " +
                "If the user corrects something, use update_memory; if they ask you to forget something, use forget_memory.")
            // Archer-ধাঁচে সাত স্তরের প্রসঙ্গ (profile/working/relevantMemory/recentSession/
            // episodic/pastSessions/newsLanguage), প্রতিটা ছোট করে কাটা যাতে persona চাপা না পড়ে।
            if (userName.value.isNotBlank()) append("\n[profile] User name: ${userName.value}")
            runCatching { a.db.memoryLayers().working() }.getOrNull()?.content?.takeIf { it.isNotBlank() }
                ?.let { append("\n[working] ${it.take(400)}") }
            if (mem.isNotEmpty()) append("\n[relevantMemory] Things to remember about the user:\n" +
                mem.joinToString("\n") { "- $it" }.take(1200))
            convId.value?.let { cid -> a.db.chat().latestSummary(cid)?.let {
                append("\n[recentSession] Summary of the earlier part of this conversation:\n${it.content.take(800)}") } }
            runCatching { a.db.memoryLayers().episodes() }.getOrDefault(emptyList()).take(5)
                .takeIf { it.isNotEmpty() }?.let { eps ->
                    append("\n[episodic] Recent moments:\n" + eps.joinToString("\n") { "- ${it.episode.take(160)}" }) }
            runCatching { a.db.chat().recentSummaries(convId.value ?: -1L, 3) }.getOrDefault(emptyList())
                .takeIf { it.isNotEmpty() }?.let { sums ->
                    append("\n[pastSessions] Earlier conversations:\n" + sums.joinToString("\n") { "- ${it.content.take(300)}" }) }
            append("\n[newsLanguage] Preferred language: ${lang.value}")
            append("\nPERMISSION RULE (exception: deleting anything needs a spoken yes first): The user ordering a task IS the permission. Never ask permission before ordinary taps, typing or tool calls, and never say you will take permission at each step. Do the work directly. Only a money/payment/order/delete step needs the user's confirmation, which the app itself asks on screen.")
            append(langDirective())
            append(com.novaai.app.groupb.Skills.prompt(a))
            append(com.novaai.app.groupb.SupportMode.prompt(a))
            append(when (responseLength.value) {
                "short" -> "\nRESPONSE LENGTH: Keep replies short — one to three sentences unless asked for detail."
                "detailed" -> "\nRESPONSE LENGTH: Give detailed, thorough replies with structure when it helps."
                else -> "\nRESPONSE LENGTH: Balanced — neither terse nor long-winded."
            })
        }
    }

    // ---------- Live voice (Gemini Live API) ----------
    val liveModel = a.prefs.liveModel.stateIn(viewModelScope, SharingStarted.Eagerly, DEFAULT_LIVE_MODEL)
    val liveVoice = a.prefs.liveVoice.stateIn(viewModelScope, SharingStarted.Eagerly, "Kore")
    /** "" = live session off; otherwise a short status line for the UI. */
    val liveState = MutableStateFlow("")
    enum class LiveStatus { OFF, CONNECTING, LISTENING, SPEAKING, ERROR }
    /** আসল অবস্থা; UI লেখা পড়ে অনুমান করে না। */
    val liveStatus = MutableStateFlow(LiveStatus.OFF)
    val micMuted = MutableStateFlow(false)
    init {
        // Archer Xg0.c/d/e: ভাসমান HUD-এর START AI / TERMINATE / MUTE এই callback-এ আসে (ViewModel বাঁচা পর্যন্ত)
        com.novaai.app.overlay.HudBridge.onStart = { startLive() }
        com.novaai.app.overlay.HudBridge.onTerminate = { stopLive() }
        com.novaai.app.overlay.HudBridge.onToggleMute = { toggleMute() }
        // Archer C0405Kn: voice অবস্থা → HUD অবস্থা (IDLE/CONNECTING/LISTENING/SPEAKING/ERROR)
        viewModelScope.launch { liveStatus.collect { st ->
            com.novaai.app.overlay.HudBridge.state = when (st) {
                LiveStatus.OFF -> "IDLE"; LiveStatus.CONNECTING -> "CONNECTING"
                LiveStatus.LISTENING -> "LISTENING"; LiveStatus.SPEAKING -> "SPEAKING"; LiveStatus.ERROR -> "ERROR"
            } } }
        viewModelScope.launch { liveState.collect { t -> com.novaai.app.overlay.HudBridge.errorText = t } }
    }
    fun toggleMute() {
        val c = live ?: return
        val v = !micMuted.value
        micMuted.value = v
        com.novaai.app.overlay.HudBridge.muted = v
        c.setMuted(v)
        liveState.value = if (v) "মাইক mute — Nova শুনছে না" else "মাইক চালু — বলুন"
    }
    private var live: com.novaai.app.voice.LiveClient? = null
    private val uBuf = StringBuilder()
    private val mBuf = StringBuilder()
    // Archer-এর মতো turn অনুযায়ী key: user নতুন কিছু বললে নতুন turn
    private var turnNo = 0
    private val savedReplies = HashSet<String>()
    private var userPcm: ByteArray? = null

    /** বাংলা অক্ষর একটাও নেই, অথবা বাংলা ও ইংরেজির বাইরের অক্ষর আছে। */
    private fun wrongScript(t: String): Boolean {
        val bangla = '\u0980'..'\u09FF'
        return t.none { it in bangla } || t.any { it.isLetter() && it !in bangla && it.code > 0x024F }
    }

    val wakeWords = a.prefs.wakeWords.stateIn(viewModelScope, SharingStarted.Eagerly, "hey nova, নোভা")
    val wakeEnabled = a.prefs.wakeEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /** আগে সেভ, তারপর service restart; নইলে service পুরোনো মান পড়তে পারে। */
    fun applyWake(words: String, wakeOn: Boolean, clapOn: Boolean) = viewModelScope.launch {
        a.prefs.setWakeWords(words); a.prefs.setWakeEnabled(wakeOn); a.prefs.setClapEnabled(clapOn)
        com.novaai.app.voice.WakeService.stop(a)
        if (wakeOn || clapOn) com.novaai.app.voice.WakeService.start(a)
    }
    fun setWakeEnabled(v: Boolean) = viewModelScope.launch { a.prefs.setWakeEnabled(v) }
    val clapEnabled = a.prefs.clapEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val sfxOn = a.prefs.sfx.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setSfx(v: Boolean) { viewModelScope.launch { a.prefs.setSfx(v) } }
    fun setClapEnabled(v: Boolean) = viewModelScope.launch { a.prefs.setClapEnabled(v) }
    fun setWakeWords(v: String) = viewModelScope.launch { a.prefs.setWakeWords(v) }
    val callAnnounce = a.prefs.callAnnounce.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setCallAnnounce(v: Boolean) = viewModelScope.launch { a.prefs.setCallAnnounce(v) }
    val drivingUntil = a.prefs.drivingUntil.stateIn(viewModelScope, SharingStarted.Eagerly, 0L)
    fun setDriving(on: Boolean) = viewModelScope.launch {
        a.prefs.setDrivingUntil(if (on) System.currentTimeMillis() + 60 * 60_000 else 0L)
        // Maya-র মতো: চালু হলে notification, ১ ঘণ্টা পর নিজে বন্ধ + জানানো
        val nm = a.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel(
            "nova_driving", "Driving mode", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        if (on) {
            nm.notify(78, androidx.core.app.NotificationCompat.Builder(a, "nova_driving")
                .setSmallIcon(android.R.drawable.sym_call_incoming)
                .setContentTitle("Driving mode চালু")
                .setContentText("কল reject করে SMS জবাব যাবে। ১ ঘণ্টা পর নিজে বন্ধ হবে।")
                .setOngoing(true).build())
            viewModelScope.launch {
                kotlinx.coroutines.delay(60 * 60_000L)
                if (drivingUntil.value in 1..System.currentTimeMillis()) {
                    a.prefs.setDrivingUntil(0L)
                    nm.notify(78, androidx.core.app.NotificationCompat.Builder(a, "nova_driving")
                        .setSmallIcon(android.R.drawable.sym_call_incoming)
                        .setContentTitle("Driving mode নিজে বন্ধ হয়ে গেছে")
                        .setContentText("কল এখন স্বাভাবিক বাজবে। এখনো চালাচ্ছিলে আবার চালু করো।")
                        .setAutoCancel(true).build())
                }
            }
        } else nm.cancel(78)
    }
    val mood = a.prefs.mood.stateIn(viewModelScope, SharingStarted.Eagerly, "happy")
    fun setMood(v: String) = viewModelScope.launch { a.prefs.setMood(v) }

    fun setLive(model: String, voice: String) = viewModelScope.launch {
        a.prefs.setLiveModel(model); a.prefs.setLiveVoice(voice)
    }

    private var voiceRestartPending = false
    private var restarting = false
    private var liveStartMs = 0L
    private var lastProactiveMs = 0L
    private var proactiveStartPending = false
    private var proactiveJob: kotlinx.coroutines.Job? = null
    private var pendingGreetingSoul: String? = null
    private var voiceSessionId: Long? = null
    @Volatile private var greetPending = false

    /** female/male বাছলে Live Voice-এর গলাও সেই অনুযায়ী হয়; orb হলে Settings-এর voice। */
    private var voiceNow = "Kore"
    init { viewModelScope.launch { liveVoice.collect { voiceNow = it } } }
    /** বর্তমান Soul-এর বাঁধা voice (হাতে বদলালে voiceNow-তে override থাকে)। */
    private fun voiceFor(avatar: String): String {
        val soul = Souls.byId(soulId.value)
        return if (soul.avatar == avatar) voiceNow else Souls.defaultForAvatar(avatar).voice
    }
    private fun applyVoice(v: String) { voiceNow = v; viewModelScope.launch { a.prefs.setLiveVoice(v) } }
    /** Soul পেজের VOICE বাটন: গলা বদলায়; Live চলাকালে নতুন গলার জন্য আবার সংযোগ। */
    fun setVoice(v: String) {
        applyVoice(v)
        if (live != null && v != sessionVoice) { restarting = true; live?.stop() }
    }
    private var sessionAvatar: String? = null
    private var sessionVoice = ""

    /** ভয়েস বা লেখা কমান্ড থেকে avatar / persona বদলায়; ফলাফলের বার্তা ফেরত দেয়। */
    private fun switchAssistant(avatar: String?, soul: String?): String {
        val av = avatar?.lowercase()?.takeIf { it in listOf("orb", "female", "male") }
        // Soul নির্দিষ্ট থাকলে সেটাই জেতে: তার gender অনুযায়ী avatar ও voice বাঁধা থাকে।
        // শুধু avatar বললে সেই gender-এর ডিফল্ট Soul (female=Girlfriend, male=Jarvis, orb=Assistant)।
        val so = Souls.byIdOrNull(soul) ?: av?.let { Souls.defaultForAvatar(it) }
            ?: return "কোনটা চান বলুন: Orb, Female, Male, অথবা " + Souls.all.joinToString { it.label }
        sessionAvatar = so.avatar
        viewModelScope.launch { a.prefs.setPersona(so.avatar); a.prefs.setSoul(so.id) }
        applyVoice(so.voice)
        return "বদলে দিয়েছি: ${so.label} (${so.avatar}, ${so.voice})"
    }

    fun startLive(greet: Boolean = false) {
        if (liveStatus.value == LiveStatus.CONNECTING || liveStatus.value == LiveStatus.LISTENING ||
            liveStatus.value == LiveStatus.SPEAKING) return
        if (liveStatus.value == LiveStatus.ERROR) { live?.stop(); live = null }
        if (liveKey().isBlank()) { liveStatus.value = LiveStatus.ERROR; liveState.value = "API key দেওয়া নেই"; return }
        // coroutine শুরুর আগেই অবস্থা বসাই, যাতে দ্রুত দুইবার চাপলে দুটি session না খোলে।
        micMuted.value = false
        greetPending = greet
        liveStartMs = System.currentTimeMillis(); proactiveStartPending = true
        liveStatus.value = LiveStatus.CONNECTING
        liveState.value = "সংযোগ হচ্ছে…"
        viewModelScope.launch {
            sessionVoice = voiceFor(sessionAvatar ?: persona.value)
            uBuf.clear(); mBuf.clear()
            val system = buildSystem()
            lateinit var c: com.novaai.app.voice.LiveClient
            c = com.novaai.app.voice.LiveClient(object : com.novaai.app.voice.LiveClient.Listener {
                override fun onState(s: String) { viewModelScope.launch {
                    if (live === c) {
                        liveState.value = s
                        com.novaai.app.overlay.HudBridge.liveOn = true
                        // Live চালু + HUD বাটন অন থাকলে floating HUD তোলা
                        if (com.novaai.app.overlay.OrbOverlayService.enabled(a) &&
                            !com.novaai.app.overlay.OrbOverlayService.running)
                            com.novaai.app.overlay.OrbOverlayService.start(a)
                        com.novaai.app.overlay.HudBridge.avatarMode = persona.value
                        com.novaai.app.overlay.HudBridge.status =
                            if (liveStatus.value == LiveStatus.SPEAKING) "SPEAKING" else "LISTENING"
                        com.novaai.app.overlay.HudBridge.onTerminate = { stopLive() }
                        com.novaai.app.overlay.HudBridge.onToggleMute = { toggleMute() }
                        if (s.startsWith("শুনছি") && proactiveStartPending) {
                            proactiveStartPending = false
                            // নাম ধরে ডাকা বা persona বদলের শুভেচ্ছা থাকলে সেটাই আগে; নইলে Archer-এর caring/late-night চেক।
                            if (!greetPending && pendingGreetingSoul == null) proactiveCheck(true)
                            proactiveJob?.cancel()
                            proactiveJob = viewModelScope.launch {
                                while (true) { kotlinx.coroutines.delay(300_000); proactiveCheck(false) }
                            }
                        }
                        if (s.startsWith("শুনছি") && greetPending) {
                            greetPending = false
                            c.sendText("ব্যবহারকারী তোমাকে নাম ধরে ডেকেছে। এক বাক্যে বাংলায় সাড়া দাও, যেমন: হ্যাঁ, বলো, আমি শুনছি।")
                        }
                        if (s.startsWith("শুনছি") && pendingGreetingSoul != null) {
                            val g = pendingGreetingSoul; pendingGreetingSoul = null
                            if (g != null) previewGreeting(g)
                        }
                        liveStatus.value = when {
                            s.startsWith("শুনছি") -> LiveStatus.LISTENING
                            s.startsWith("বলছে") -> LiveStatus.SPEAKING
                            else -> LiveStatus.CONNECTING
                        }
                    }
                } }
                override fun onUserText(t: String) { viewModelScope.launch { uBuf.append(t) } }
                override fun onModelText(t: String) {
                    com.novaai.app.overlay.HudBridge.status = "SPEAKING"
                    viewModelScope.launch {
                    // অভিব্যক্তি নির্দেশনা [হাসি] জাতীয় bracket transcript-এ দেখাব না
                    mBuf.append(t.replace(Regex("\\[[^\\]]{1,30}\\]"), ""))
                } }
                override fun onUserAudio(pcm: ByteArray) { viewModelScope.launch { userPcm = pcm } }
                override fun onTurnComplete() {
                    com.novaai.app.overlay.HudBridge.status = "LISTENING"
                    viewModelScope.launch {
                        saveLiveTurn()
                        if (voiceRestartPending) {
                            voiceRestartPending = false
                            kotlinx.coroutines.delay(2500) // উত্তরটা শোনানো শেষ হোক
                            if (live != null) { restarting = true; live?.stop() }
                        }
                    }
                }
                override fun onError(m: String) { viewModelScope.launch {
                    if (live != null && live !== c) return@launch // পুরোনো session-এর ত্রুটি নতুনটাকে ছোঁবে না
                    addLog("live error: $m")
                    liveStatus.value = LiveStatus.ERROR
                    liveState.value = "ত্রুটি: $m"
                    // মৃত session ধরে রাখলে START AI আটকে যায়; বন্ধ করে আবার চালুর পথ খোলা রাখা হয়।
                    val dead = live; live = null
                    dead?.stop()
                } }
                override fun onToolCall(name: String, args: org.json.JSONObject): String {
                    toolStatus.value = name
                    try { return liveToolCallInner(name, args) } finally { toolStatus.value = "" }
                }
                private fun liveToolCallInner(rawName: String, args: org.json.JSONObject): String {
                    val name = com.novaai.app.control.PhoneControl.canonicalTool(rawName)
                    com.novaai.app.control.Diag.reset(); com.novaai.app.control.Diag.add("path=LIVE tool=$name")
                    val res = when (name) {
                        in com.novaai.app.control.PhoneControl.ACTIONS, "phone_control" -> {
                            val act = if (name == "phone_control") args.optString("action") else name
                            if (act == "web_search") {
                            val q = args.optString("target")
                            // সাইটের নাম (দারাজ ইত্যাদি) বললে in-app ব্রাউজারে ওই সাইটে সার্চ;
                            // নাহলে নতুন সার্চ প্যানেলে নতুন ফলাফল (পুরোনো কার্ড বদলে যাবে)।
                            if (com.novaai.app.control.PhoneControl.siteSearchUrl(q) != null)
                                com.novaai.app.control.PhoneControl.run(a, "web_search", args)
                            else com.novaai.app.search.WebSearch.research(q, false)
                            } else com.novaai.app.control.PhoneControl.run(a, act, args)
                        }
                        "deep_research" -> com.novaai.app.search.WebSearch.research(args.optString("target"), true, groqKey.value)
                        "screen_task" -> {
                            val goal = args.optString("goal")
                            // সার্চ/দাম/সাইটের কাজ screen_task-এ গেলে ব্রাউজার সার্চে ঘুরিয়ে দাও
                            // (আগে এজেন্ট চালু হয়ে পুরোনো প্যানেল দেখাচ্ছিল, নতুন সার্চ হতো না)।
                            if (com.novaai.app.control.PhoneControl.isWebSearchGoal(goal)) {
                                val q = org.json.JSONObject().put("target", goal)
                                if (com.novaai.app.control.PhoneControl.siteSearchUrl(goal) != null)
                                    com.novaai.app.control.PhoneControl.run(a, "web_search", q)
                                else com.novaai.app.search.WebSearch.research(goal, false)
                            } else {
                            viewModelScope.launch { startAgent(goal) }
                            "স্ক্রিন এজেন্ট শুরু হচ্ছে; অনুমতি ছাড়াই সরাসরি কাজ করবে (Accessibility চালু থাকতে হবে)। কাজ এখনও শেষ হয়নি, শেষ হয়েছে বলবে না; ফলাফল পরে জানানো হবে।"
                            }
                        }
                        "add_task" -> {
                            val title = args.optString("title").trim()
                            val time = args.optString("time").trim()
                            if (title.isBlank()) "টাস্কের নাম বলা হয়নি"
                            else {
                                addTask(if (time.isNotBlank() && !title.contains(time)) "$title (${com.novaai.app.data.TimeFormat.pretty(time)})" else title)
                                // টাস্ক মানেই অ্যালার্ম নয়: অ্যালার্ম শুধু আলাদা করে বললেই (alarm tool)।
                                "টাস্ক যোগ হলো: $title"
                            }
                        }
                        else -> sharedTool(name, args)
                    }
                    viewModelScope.launch {
                        addLog("tool $name $args → $res")
                        kotlinx.coroutines.delay(7000)
                        com.novaai.app.control.Diag.dump().takeIf { it.isNotBlank() }?.let { addLog("diag $name:$it") }
                    }
                    // Archer-style: task শেষে Nova AI-তে ফিরে এসে ✅ ব্যানার দেখায়।
                    // মুখের নিশ্চিতকরণ toolResponse থেকেই model বলে (আলাদা prompt নয়,
                    // তাই দ্বৈত উত্তর হয় না)। Stay-there কাজে (app/play/call/navigate/
                    // screen agent) ফেরে না — ফিরলে কাজটাই নষ্ট হবে।
                    val stayThere = shouldStay(name, args)
                     com.novaai.app.control.Diag.add("autoReturn: stayThere=$stayThere notDone=${res.contains(com.novaai.app.control.ContactMatcher.NOT_DONE)} svc=${com.novaai.app.access.NovaAccessibilityService.instance != null}")
                    if (name in leaveAndReturnTools && !stayThere && !res.contains(com.novaai.app.control.ContactMatcher.NOT_DONE)) {
                        Thread.sleep(900)
                        val svc = com.novaai.app.access.NovaAccessibilityService.instance
                        if (svc != null) svc.returnToNova() else {
                            a.startActivity(
                                android.content.Intent(a, MainActivity::class.java).addFlags(
                                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                                        android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                        android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                        android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                                ),
                            )
                        }
                        confirmation.value = res
                        viewModelScope.launch {
                            kotlinx.coroutines.delay(6000)
                            if (confirmation.value == res) confirmation.value = ""
                        }
                    }
                    return com.novaai.app.control.ToolResult.wrap(res)
                }
                override fun onClosed() {
                    viewModelScope.launch {
                        if (live != null && live !== c) return@launch // নতুন session চলছে, পুরোনোর বন্ধ-সংকেত উপেক্ষা
                        saveLiveTurn(); live = null; voiceRestartPending = false
                        if (!restarting && liveStatus.value != LiveStatus.ERROR) liveStatus.value = LiveStatus.OFF
                        com.novaai.app.voice.FrameBus.sink = null
                        if (restarting) { restarting = false; liveStatus.value = LiveStatus.OFF
                            kotlinx.coroutines.delay(500); startLive(); return@launch } // service চালু থাকে
                        com.novaai.app.overlay.HudBridge.liveOn = false
                        com.novaai.app.overlay.OrbOverlayService.stop(a)
                        proactiveJob?.cancel(); proactiveJob = null
                        com.novaai.app.voice.LiveService.stop(a); com.novaai.app.voice.WakeService.paused = false
                        if (!liveState.value.startsWith("ত্রুটি")) liveState.value = ""
                    }
                }
            }, lang.value, a.applicationContext)
            live = c
            com.novaai.app.voice.WakeService.paused = true
            var micWait = 0
            while (com.novaai.app.voice.WakeService.micHeld && micWait < 1500) { kotlinx.coroutines.delay(30); micWait += 30 }
            com.novaai.app.voice.LiveService.onStopRequested = { viewModelScope.launch { stopLive() } }
            com.novaai.app.voice.LiveService.onStartFailed = {
                viewModelScope.launch {
                    stopLive()
                    liveState.value = "ত্রুটি: অ্যাপ ব্যাকগ্রাউন্ডে থাকায় মাইক চালু করা যায়নি; Nova খুলে আবার শুরু করুন"
                }
            }
            if (!com.novaai.app.voice.LiveService.running) com.novaai.app.voice.LiveService.start(a)
            com.novaai.app.voice.FrameBus.sink = { jpeg -> c.sendFrame(jpeg) }
            c.start(liveKey(), liveModel.value, sessionVoice, system + LIVE_TOOLS_HINT, com.novaai.app.control.PhoneControl.liveTools())
        }
    }

    /** Archer-এর AbstractC1254f9: নিজে থেকে কথা বলার শর্তগুলো যাচাই করে মডেলকে নির্দেশ পাঠায়। */
    private fun proactiveCheck(sessionStart: Boolean) {
        val c = live ?: return
        val app = getApplication<android.app.Application>()
        val sp = app.getSharedPreferences("nova_proactive", android.content.Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val bat = app.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val level = bat?.let {
            val l = it.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1); val sc = it.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100)
            if (l >= 0 && sc > 0) l * 100 / sc else null
        }
        val charging = (bat?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val input = com.novaai.app.data.Proactive.Input(
            now, sp.getLong("last_session_end", 0L), now - liveStartMs, lastProactiveMs,
            com.novaai.app.data.Proactive.topApp(app, now),
            java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY), level, charging)
        com.novaai.app.data.Proactive.directive(input, sessionStart)?.let {
            lastProactiveMs = now
            runCatching { c.sendText(it) }
        }
    }

    fun stopLive() {
        proactiveJob?.cancel(); proactiveJob = null; proactiveStartPending = false
        if (live != null) getApplication<android.app.Application>().getSharedPreferences("nova_proactive", android.content.Context.MODE_PRIVATE)
            .edit().putLong("last_session_end", System.currentTimeMillis()).apply()
        com.novaai.app.overlay.HudBridge.liveOn = false
        com.novaai.app.overlay.OrbOverlayService.stop(a) // Live বন্ধ = HUD কার্ড/বাটনও বন্ধ
        com.novaai.app.overlay.HudBridge.muted = false
        restarting = false; voiceRestartPending = false
        val c = live; live = null
        liveStatus.value = LiveStatus.OFF; liveState.value = ""; micMuted.value = false
        c?.stop()
        com.novaai.app.voice.LiveService.stop(a); com.novaai.app.voice.WakeService.paused = false
    }

    private suspend fun saveLiveTurn() {
        val u = uBuf.toString().trim(); val m = mBuf.toString().trim()
        uBuf.clear(); mBuf.clear()
        val pcm = userPcm; userPcm = null
        if (u.isEmpty() && m.isEmpty()) return
        val chat = a.db.chat()
        val now = System.currentTimeMillis()
        val id = convId.value ?: chat.insertConversation(
            ConversationEntity(title = (u.ifEmpty { m }).take(30), createdAt = now, updatedAt = now)
        ).also { convId.value = it }
        val userId = if (u.isNotEmpty()) chat.insertMessage(MessageEntity(conversationId = id, role = "user", content = u, timestamp = now)) else null
        if (u.isNotEmpty()) turnNo++
        val dup = m.isNotEmpty() && !savedReplies.add("${convId.value}:$turnNo:$m")
        if (dup) addLog("VOICE_MSG_DUPLICATE_IGNORED turn=$turnNo")
        else if (m.isNotEmpty()) chat.insertMessage(MessageEntity(conversationId = id, role = "model", content = m, timestamp = now + 1))
        chat.touch(id, now + 1)
        if (u.isNotBlank()) lastQuery = u
        autoLearn(u)
        extractMemories(u, m)
        runCatching {
            if (u.isNotEmpty()) a.db.memoryLayers().insertEpisode(
                com.novaai.app.data.EpisodicMemoryEntity(episode = u.take(200), timestamp = now))
            a.db.memoryLayers().setWorking(com.novaai.app.data.WorkingMemoryEntity(
                content = (u + " | " + m).take(500), updatedAt = now))
        }
        runCatching {
            val sid = voiceSessionId ?: a.db.voice().insertSession(
                com.novaai.app.data.VoiceSessionEntity(startedAt = now)).also { voiceSessionId = it }
            if (u.isNotEmpty()) a.db.voice().insertMessage(
                com.novaai.app.data.VoiceMessageEntity(sessionId = sid, role = "user", content = u, timestamp = now))
            if (m.isNotEmpty()) a.db.voice().insertMessage(
                com.novaai.app.data.VoiceMessageEntity(sessionId = sid, role = "model", content = m, timestamp = now + 1))
        }
        maybeSummarize(id)
        if (userId != null && pcm != null && lang.value != "en" && wrongScript(u)) {
            // আলাদা coroutine, যাতে voice reconnect আটকে না থাকে।
            viewModelScope.launch {
                a.gemini.transcribeBangla(apiKey.value, model.value, pcm)
                    .onSuccess { if (it.isNotBlank()) chat.updateMessage(userId, it, false) }
                    .onFailure { addLog("transcribe error: ${it.message}") }
            }
        }
    }

    // ---------- Screen agent (Accessibility) ----------
    val agentLog = MutableStateFlow<List<String>>(emptyList())
    val agentRunning = MutableStateFlow(false)
    private var agentJob: kotlinx.coroutines.Job? = null
    private fun alog(s: String) { agentLog.value = (agentLog.value + s).takeLast(60) }

    fun stopAgent() { agentJob?.cancel() }


    /** কাজ শেষে Nova-তে ফিরে এসে ফলাফল জানায়। */
    private fun returnAndReport(message: String) {
        com.novaai.app.access.NovaAccessibilityService.instance?.returnToNova()
        val session = live
        if (session != null) session.sendText("ফোনের কাজটির ফলাফল: \"$message\"। ব্যবহারকারীকে এটা এক বাক্যে জানাও। কোনো টুল কল কোরো না।")
        else { agentSpeaker.setLang(lang.value); agentSpeaker.speak(message, soulId.value) }
    }

    fun startAgent(goal: String) {
        if (agentRunning.value || goal.isBlank()) return
        if (apiKey.value.isBlank()) { alog("API key দেওয়া নেই"); return }
        if (com.novaai.app.access.NovaAccessibilityService.instance == null) { alog("Accessibility সার্ভিস চালু নেই"); return }
        agentJob = viewModelScope.launch {
            val A = com.novaai.app.access.NovaAccessibilityService
            agentRunning.value = true
            agentLog.value = listOf("লক্ষ্য: $goal")
            val steps = mutableListOf<String>()
            agentSpeaker.setLang(lang.value) // TTS আগে থেকে তৈরি রাখা
            var report: String? = null
            var finished = false
            try {
                for (n in 1..15) {
                    val svc = A.instance
                    if (svc == null) { alog("সার্ভিস বন্ধ হয়ে গেছে"); report = "সার্ভিস বন্ধ হওয়ায় কাজটি শেষ হয়নি"; break }
                    val snap = svc.snapshot()
                    val prompt = "Reply language for \"say\" and \"message\": ${if (lang.value == "en") "English" else "Bengali"}.\nGoal: $goal\nPrevious steps:\n${steps.joinToString("\n").ifEmpty { "(none)" }}\n" +
                        "Current screen (package ${snap?.pkg ?: "unknown"}):\n${snap?.text ?: "(screen not readable)"}\nNext action JSON:"
                    val rawRes = a.gemini.generateJson(apiKey.value, model.value, AGENT_SYSTEM, prompt)
                    if (rawRes.isFailure) { alog("ত্রুটি: ${rawRes.exceptionOrNull()?.message}"); break }
                    val raw = rawRes.getOrThrow()
                    val actRes = runCatching { org.json.JSONObject(raw.trim().removePrefix("```json").removeSuffix("```").trim()) }
                    if (actRes.isFailure) { alog("মডেলের উত্তর বোঝা যায়নি"); break }
                    val act = actRes.getOrThrow()
                    val type = act.optString("action")
                    if (type == "done") {
                        val ok = act.optBoolean("success", false)
                        val m = act.optString("message").ifBlank { if (ok) "কাজটি শেষ হয়েছে" else "কাজটি করা যায়নি" }
                        alog((if (ok) "✅ " else "⚠️ ") + m)
                        finished = true
                        if (act.optBoolean("return", true)) report = m
                        break
                    }
                    val label = snap?.nodes?.getOrNull(act.optInt("index", -1))?.let { (it.text ?: it.contentDescription)?.toString() } ?: ""
                    val desc = when (type) {
                        "open_app" -> "অ্যাপ খুলবে: ${act.optString("name")}"
                        "tap" -> "ট্যাপ করবে: \"$label\""
                        "type" -> "টাইপ করবে: \"${act.optString("text")}\"  (ঘর: \"$label\")"
                        "scroll" -> "স্ক্রল করবে: ${act.optString("direction", "down")}"
                        "back" -> "Back চাপবে"; "home" -> "Home-এ যাবে"; "wait" -> "একটু অপেক্ষা করবে"
                        else -> "$type ${act.optString("target")} ${act.optString("value")} ${act.optString("text")}".trim()
                    }
                    val why = act.optString("say")
                    // Archer takeover: password/OTP/CAPTCHA এলে নিজে ছোঁয় না, ব্যবহারকারীকে দেয়।
                    val node = snap?.nodes?.getOrNull(act.optInt("index", -1))
                    val secret = Regex("password|\\botp\\b|verification code|captcha|পাসওয়ার্ড|ওটিপি|ক্যাপচা", RegexOption.IGNORE_CASE)
                    val otpScreen = Regex("\\botp\\b|verification code|captcha|ওটিপি|ক্যাপচা", RegexOption.IGNORE_CASE)
                    // শুধু গোপন ঘরে টাইপ বা captcha ছোঁয়া আটকাবে; স্ক্রিনে "Forgot password?" থাকলেই নয়।
                    val sensitive = (type == "type" && (node?.isPassword == true ||
                        secret.containsMatchIn("$label ${node?.hintText ?: ""}") || otpScreen.containsMatchIn(snap?.text ?: ""))) ||
                        (type == "tap" && label.contains("captcha", true))
                    if (sensitive) {
                        alog("⛔ password/OTP/CAPTCHA — আপনার হাতে ছেড়ে দিলাম")
                        finished = true
                        report = "এখানে password/OTP/CAPTCHA আছে, এটা আপনাকে নিজে করতে হবে। এর পরের কাজ এখনও বাকি।"
                        break
                    }
                    // Archer-style: no permission before ordinary taps/typing — the user
                    // already ordered the task. Only money/payment/order/delete steps ask.
                    val risky = Regex("pay|payment|place order|confirm order|buy now|checkout|send money|delete|পেমেন্ট|টাকা পাঠান|অর্ডার করুন|কিনুন|মুছে ফেলুন|ডিলিট", RegexOption.IGNORE_CASE)
                        .containsMatchIn(label + " " + act.optString("text"))
                    if ((type == "tap" || type == "type") && risky) {
                        val decision = svc.confirm("⚠ Nova ($n/15): $desc" + if (why.isNotBlank()) "\n$why" else "")
                        if (decision == A.STOP) { alog("⛔ আপনি বন্ধ করেছেন"); finished = true; break }
                        if (decision == A.DENY) { alog("✋ বাতিল: $desc"); steps += "user DENIED: $desc"; continue }
                    }
                    val res = if (type in com.novaai.app.control.PhoneControl.ACTIONS) com.novaai.app.control.PhoneControl.run(a, type, act)
                              else svc.execute(act, snap)
                    alog("• $desc → $res"); steps += "$desc → $res"
                    kotlinx.coroutines.delay(1300)
                }
                // ত্রুটি বা ধাপ শেষ হয়ে গেলে সেটাও জানানো হয়।
                if (!finished && report == null) report = "কাজটি শেষ করতে পারিনি"
                report?.let { returnAndReport(it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                alog("⛔ বন্ধ করা হয়েছে")
            } finally {
                agentRunning.value = false
            }
        }
    }

    override fun onCleared() {
        // Archer d(): Xg0.c/d/e/f = null
        com.novaai.app.overlay.HudBridge.onStart = null
        com.novaai.app.overlay.HudBridge.onTerminate = null
        com.novaai.app.overlay.HudBridge.onToggleMute = null
        live?.stop()
        if (agentSpeakerLazy.isInitialized()) agentSpeaker.shutdown()
        super.onCleared()
    }

    fun send(text: String) {
        val img = pendingImage.value
        val pdf = pendingPdf.value
        val msg = text.trim().ifEmpty {
            when { img != null -> "এই ছবিটা সম্পর্কে বলো।"; pdf != null -> "এই PDF-টা সম্পর্কে বলো।"; else -> "" }
        }
        if (msg.isEmpty() || busy.value) return
        // মাইক বাটন/চ্যাট থেকে বদলানোর কমান্ড ফোনেই সামলানো হয় (API key লাগে না)।
        val cmd = if (img == null) VoiceSwitch.parse(msg) else null
        if (cmd != null) {
            val reply = switchAssistant(cmd.avatar, cmd.soul)
            viewModelScope.launch {
                uBuf.append(msg); mBuf.append(reply); saveLiveTurn()
            }
            return
        }
        pendingImage.value = null
        pendingPdf.value = null
        busy.value = true // দ্রুত দুইবার SEND চাপলে দুটো অনুরোধ না যায়
        viewModelScope.launch {
            val chat = a.db.chat()
            val now = System.currentTimeMillis()
            val id = convId.value ?: chat.insertConversation(
                ConversationEntity(title = msg.take(30), createdAt = now, updatedAt = now)
            ).also { convId.value = it }
            chat.insertMessage(
                MessageEntity(conversationId = id, role = "user", content = msg, timestamp = now, imagePath = img?.path)
            )
            busy.value = true

            if (apiKey.value.isBlank()) {
                val err = "API key দেওয়া নেই। Settings থেকে Gemini API key দিন।"
                chat.insertMessage(MessageEntity(conversationId = id, role = "model", content = err,
                    timestamp = System.currentTimeMillis(), isError = true))
                addLog("no api key")
                busy.value = false
                return@launch
            }

            // Earlier pictures are not re-sent (saves tokens); only this turn's picture goes to the model.
            val prior = chat.lastMessages(id, 21).reversed().filter { !it.isError }
            val rawHistory = prior.mapIndexed { i, m ->
                Turn(
                    role = if (m.role == "user") "user" else "model",
                    text = m.content,
                    imageB64 = if (i == prior.lastIndex && m.role == "user") (img?.b64 ?: pdf?.b64) else null,
                    mimeType = if (img == null && pdf != null) "application/pdf" else "image/jpeg",
                    fileUri = if (i == prior.lastIndex && m.role == "user" && img == null) pdf?.fileUri else null
                )
            }.takeLast(20).dropWhile { it.role == "model" }
            // Gemini পরপর একই role পছন্দ করে না: একই role-এর পালা মিলিয়ে দিই।
            val history = mutableListOf<Turn>()
            for (turn in rawHistory) {
                val last = history.lastOrNull()
                if (last != null && last.role == turn.role && turn.imageB64 == null && turn.fileUri == null)
                    history[history.lastIndex] = last.copy(text = last.text + "\n" + turn.text)
                else history += turn
            }
            if (msg.isNotBlank()) lastQuery = msg
            val system = buildSystem()

            // Placeholder bubble that grows as chunks arrive (DB writes throttled to ~every 80 ms).
            val replyId = chat.insertMessage(
                MessageEntity(conversationId = id, role = "model", content = "…", timestamp = System.currentTimeMillis())
            )
            val acc = StringBuilder()
            var lastWrite = 0L
            val res = a.gemini.stream(apiKey.value, model.value, system + LIVE_TOOLS_HINT, history, groundingOn.value,
                tools = com.novaai.app.control.PhoneControl.liveTools(), onToolCall = { n, ar -> chatToolCall(n, ar) }) { piece ->
                acc.append(piece)
                val t = System.currentTimeMillis()
                if (t - lastWrite > 80) {
                    lastWrite = t
                    viewModelScope.launch { chat.updateMessage(replyId, acc.toString(), false) }
                }
            }
            res.onSuccess {
                chat.updateMessage(replyId, it.ifBlank { "…" }, false)
                if (speakResponses.value && it.isNotBlank()) {
                    agentSpeaker.setLang(lang.value); agentSpeaker.speak(it.take(600), soulId.value)
                }
                addLog("ok (${it.length} chars)")
                // টেক্সট চ্যাটেও Live-এর মতোই নিজে শেখে (ছাঁচ + LLM extraction)।
                autoLearn(msg); extractMemories(msg, it)
                viewModelScope.launch { runCatching {
                    a.db.memoryLayers().insertEpisode(
                        com.novaai.app.data.EpisodicMemoryEntity(episode = msg.take(200), timestamp = System.currentTimeMillis()))
                    a.db.memoryLayers().setWorking(com.novaai.app.data.WorkingMemoryEntity(
                        content = (msg + " | " + it).take(500), updatedAt = System.currentTimeMillis()))
                } }
            }.onFailure {
                val partial = acc.toString()
                val errText = "ত্রুটি: ${it.message}"
                chat.updateMessage(replyId, if (partial.isBlank()) errText else partial + "\n\n" + errText, true)
                addLog("error: ${it.message}")
            }
            chat.touch(id, System.currentTimeMillis())
            busy.value = false
            maybeSummarize(id)
        }
    }

    /** Settings-এর "Test Chat key" ফল। */
    val keyTest = MutableStateFlow("")
    fun testChatKey(key: String, m: String) {
        keyTest.value = "পরীক্ষা চলছে…"
        viewModelScope.launch {
            val r = a.gemini.ping(com.novaai.app.data.cleanKey(key).ifBlank { apiKey.value }, m.trim().ifBlank { model.value })
            keyTest.value = r.fold({ it }, { it.message ?: "ব্যর্থ" })
        }
    }

    fun addTask(title: String) = viewModelScope.launch {
        if (title.isNotBlank()) a.db.tasks().insert(TaskEntity(title = title.trim(), createdAt = System.currentTimeMillis()))
    }
    fun toggleTask(t: TaskEntity) = viewModelScope.launch {
        a.db.tasks().setDone(t.id, !t.done, if (!t.done) System.currentTimeMillis() else null)
    }
    fun deleteTask(t: TaskEntity) = viewModelScope.launch { a.db.tasks().delete(t.id) }

    /** Memory guard: invisible/unsafe unicode বাদ, খালি/অতিরিক্ত লম্বা বাদ। */
    private fun guardMemory(text: String): String? {
        val clean = text.filter { ch ->
            val type = Character.getType(ch)
            type != Character.FORMAT.toInt() && type != Character.CONTROL.toInt() &&
                ch !in '\u200B'..'\u200F' && ch !in '\u202A'..'\u202E' && ch != '\uFEFF'
        }.trim()
        return clean.takeIf { it.length in 2..500 }
    }
    /** ব্যবহারকারী/টুল স্পষ্টভাবে মনে রাখতে বললে (source=explicit)। নতুন তথ্য যোগ হয়, পুরোনো চাপা পড়ে না। */
    fun addMemory(text: String) = viewModelScope.launch {
        val clean = guardMemory(text) ?: return@launch
        val mem = a.db.memories()
        val existing = mem.allOnce().filter { it.isActive }
        if (existing.any { it.content.equals(clean, true) }) return@launch
        val cat = when {
            clean.contains("নাম") || clean.contains("name", true) -> "identity"
            clean.contains("পছন্দ") || clean.contains("like", true) || clean.contains("love", true) -> "preference"
            else -> "context"
        }
        mem.insert(MemoryEntity(content = clean, createdAt = System.currentTimeMillis(),
            priority = com.novaai.app.data.Brain.defaultPriority(cat), source = "explicit", category = cat,
            key = com.novaai.app.data.Brain.uniqueKey(com.novaai.app.data.Brain.snake("note_" + clean.take(20)), existing.map { it.key })))
    }

    /** Archer-ধাঁচে প্রাসঙ্গিক মেমরি: আগে identity (priority ২), তারপর প্রশ্নের শব্দ ধরে FTS/LIKE মিল। */
    private suspend fun relevantMemories(q: String, n: Int): List<MemoryEntity> {
        val mem = a.db.memories()
        val words = q.split(Regex("[\\s,।.!?]+")).map { it.replace(Regex("[^\\p{L}\\p{N}]"), "") }.filter { it.length >= 2 }.take(8)
        val hits = if (words.isEmpty()) emptyList() else
            runCatching { mem.searchFtsFull(words.joinToString(" OR ") { "$it*" }, n) }.getOrDefault(emptyList())
                .ifEmpty { words.flatMap { w -> mem.search(w) }.distinctBy { it.id } }
        return (mem.identity(6) + hits).distinctBy { it.id }.take(n)
    }

    /** এক্সট্র্যাক্ট করা তথ্য জমানো: নতুন = add (আলাদা key), শুধু স্পষ্ট শোধরানোতে replace। */
    private suspend fun storeExtracted(items: List<com.novaai.app.data.Brain.Extracted>, source: String) {
        val mem = a.db.memories()
        for (e in items) {
            val clean = guardMemory(e.content) ?: continue
            if (clean.length !in 3..200) continue
            val now = System.currentTimeMillis()
            val existing = mem.allOnce().filter { it.isActive }
            if (e.replace && e.key.isNotEmpty() && existing.any { it.key == e.key }) {
                mem.updateByKey(e.key, clean, e.category, e.priority, source, now); continue
            }
            if (e.replace && e.replacesContent.isNotBlank())
                existing.firstOrNull { it.content.equals(e.replacesContent, true) }?.let { mem.delete(it.id) }
            if (existing.any { it.content.equals(clean, true) ||
                    (minOf(it.content.length, clean.length) >= 12 && (it.content.contains(clean, true) || clean.contains(it.content, true))) }) continue
            val key = com.novaai.app.data.Brain.uniqueKey(e.key.ifEmpty { "fact" }, existing.map { it.key })
            mem.insert(MemoryEntity(content = clean, createdAt = now, priority = e.priority, source = source,
                category = e.category, key = key))
        }
    }

    /** তাৎক্ষণিক ছাঁচ-চেনা শেখা (আসল মূল্যটুকু বের করে, পুরো বাক্য নয়)। */
    private fun autoLearn(u: String) {
        val found = com.novaai.app.data.Brain.heuristics(u)
        if (found.isNotEmpty()) viewModelScope.launch { runCatching { storeExtracted(found, "learned_heuristic") } }
    }

    /** Archer-এর "memory extraction engine": LLM দিয়ে কথোপকথন থেকে নিজে তথ্য বের করে মেমরিতে জমায়। */
    private fun extractMemories(u: String, m: String) {
        if (u.isBlank() || apiKey.value.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val correction = com.novaai.app.data.Brain.isCorrection(u)
                val ctx = relevantMemories(u, 12).joinToString("\n") { "- [${it.category}] key=${it.key} | ${it.content}" }
                val r = a.gemini.generateJson(apiKey.value, model.value, com.novaai.app.data.Brain.EXTRACT_SYSTEM,
                    (if (correction) "Hint: this user message looks like a correction. Use operation replace ONLY if it explicitly corrects one of the existing memories below.\n" else "") +
                        "Relevant existing memories:\n" + ctx.ifEmpty { "(none)" } +
                        "\n\nConversation:\nUser: $u\nAssistant: $m")
                r.onSuccess { json -> storeExtracted(com.novaai.app.data.Brain.parse(json), "learned") }
            }.onFailure { addLog("memory extract error: ${it.message}") }
        }
    }
    fun deleteVoiceSession(sid: Long) = viewModelScope.launch { a.db.voice().deleteSessionMessages(sid); a.db.voice().deleteSession(sid) }
    fun deleteMemory(m: MemoryEntity) = viewModelScope.launch { a.db.memories().delete(m.id) }

    fun saveNote(id: Long?, title: String, body: String) = viewModelScope.launch {
        if (title.isBlank() && body.isBlank()) return@launch
        val t = System.currentTimeMillis()
        val ttl = title.trim().ifEmpty { body.trim().take(30) }
        if (id == null) a.db.notes().insert(NoteEntity(title = ttl, body = body.trim(), updatedAt = t))
        else a.db.notes().update(id, ttl, body.trim(), t)
    }
    fun deleteNote(n: NoteEntity) = viewModelScope.launch { a.db.notes().delete(n.id) }

    fun setApiKey(v: String) = viewModelScope.launch { a.prefs.setApiKey(v) }
    fun setModel(v: String) = viewModelScope.launch { a.prefs.setModel(v.ifBlank { "gemini-3.5-flash-lite" }) }
    /** Soul বাছলে তার gender অনুযায়ী avatar ও বাঁধা voice-ও বদলে যায়। */
    /** keepAvatar/keepVoice দিলে persona বাছলে avatar mode ও voice gender বদলায় না। */
    fun setSoul(v: String, keepAvatar: String? = null, keepVoice: String? = null) {
        val soul = Souls.byId(v)
        val changed = soulId.value != soul.id
        val avatar = keepAvatar ?: soul.avatar
        sessionAvatar = avatar
        viewModelScope.launch { a.prefs.setSoul(soul.id); a.prefs.setPersona(avatar) }
        applyVoice(keepVoice ?: soul.voice) // Soul পেজে হাতে voice বদলানো যায় (override)
        // Live চলাকালে Soul বদলালে নতুন prompt+voice-এর জন্য আবার সংযোগ।
        if (live != null && changed) { pendingGreetingSoul = soul.id; restarting = true; live?.stop() }
        else if (changed) previewGreeting(soul.id)
    }
    /** Avatar টগল: সেই gender-এর ডিফল্ট Soul-এ যায় (female=Girlfriend, male=Jarvis, orb=Assistant)। */
    fun setPersona(v: String) {
        val soul = Souls.defaultForAvatar(v)
        if (Souls.byId(soulId.value).avatar == v && persona.value == v) return
        playAppearanceSfx() // avatar বদলের সাউন্ড (Archer-এর appearance সাউন্ডের মতো)
        setSoul(soul.id)
    }

    private var lastGreetingTail = -1
    /** Avatar বদলালে সময় অনুযায়ী শুভেচ্ছা + নিজের পরিচয় + ঘুরিয়ে একটা লাইন বলে। */
    fun previewGreeting(personaId: String, nameOverride: String = "") {
        // personaId Soul id-ও হতে পারে, avatar মানও (orb/female/male)।
        val soul = Souls.byIdOrNull(personaId) ?: Souls.defaultForAvatar(personaId)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val en = lang.value == "en"
        val greet = when {
            hour in 5..11 -> if (en) "Good morning" else "শুভ সকাল"
            hour in 12..16 -> if (en) "Good afternoon" else "শুভ দুপুর"
            hour in 17..20 -> if (en) "Good evening" else "শুভ সন্ধ্যা"
            else -> if (en) "Good night" else "শুভ রাত্রি"
        }
        val myName = nameOverride.ifBlank { aiName.value }.ifBlank { "Nova" }
        val tails = when (soul.avatar) {
            "female" -> if (en) listOf(
                "I'm here. Tell me, what can I do for you today?",
                "I've arrived. What do you need?",
                "Missed me? Say the word, I'll handle it.",
                "I'm listening. What's on your mind?")
            else listOf(
                "আমি আছি তো। বলো, আজ তোমার জন্য কী করতে পারি?",
                "এসে গেছি। কী সাহায্য লাগবে বলো তো?",
                "আমাকে মিস করেছো? বললেই কাজ শুরু করছি।",
                "শুনছি। মনে কী চলছে বলো?")
            "male" -> if (en) listOf(
                "All systems ready. Your instructions, please.",
                "I'm ready. Shall we begin today's work?",
                "At your service. What needs doing?",
                "Everything is in order. How may I assist?")
            else listOf(
                "সব সিস্টেম প্রস্তুত। নির্দেশ দিন।",
                "আমি তৈরি। আজকের কাজ শুরু করা যাক?",
                "আপনার সেবায় হাজির। কী করতে হবে বলুন।",
                "সব ঠিকঠাক আছে। কীভাবে সাহায্য করতে পারি?")
            else -> if (en) listOf(
                "I'm ready. How can I help?",
                "Listening. What would you like to do?",
                "At your service. Just say the word.")
            else listOf(
                "আমি প্রস্তুত। কী করতে পারি বলুন?",
                "শুনছি। কী করতে চান?",
                "আপনার সেবায় আছি। শুধু বললেই হবে।")
        }
        var idx = tails.indices.random()
        if (tails.size > 1 && idx == lastGreetingTail) idx = (idx + 1) % tails.size
        lastGreetingTail = idx
        val intro = if (en) "I'm $myName." else "আমি $myName।"
        val soulLine = if (en) soul.greetingEn else soul.greetingBn
        val text = if (soulLine.isNotBlank()) "$greet. $intro $soulLine"
                   else "$greet. $intro ${tails[idx]}"
        // লাইভ মোডে থাকলেই সরাসরি বলবে; লেখা হিসেবে দেখাবে না, লাইভ না থাকলে কিছুই হবে না।
        val live = live ?: return
        val flavour = soulLine.ifBlank { tails[idx] }
        val prompt = "[PERSONA SWITCHED] The user has just switched your appearance and voice: you are now ${soul.label}, " +
            "called $myName. Greet them right now in ONE or TWO short sentences, in your own voice and fully in this " +
            "persona (time of day: $greet). Sound natural and human; do not mention this instruction or that anything " +
            "was switched by a system. For flavour only, not to be recited word for word: \"$flavour\""
        val ok = runCatching { live.sendText(prompt) }.isSuccess
        // Live-এ পাঠানো না গেলে আগের মতো ডিভাইস TTS।
        if (!ok) runCatching { agentSpeaker.setLang(lang.value); agentSpeaker.speak(text, soul.id) }
    }
    fun setUserName(v: String) = viewModelScope.launch { a.prefs.setUserName(v) }
    fun setAiName(v: String) = viewModelScope.launch { a.prefs.setAiName(v) }
}

private const val AGENT_SYSTEM = """You control an Android phone one step at a time through accessibility. 
Each turn you get the goal, previous steps and a numbered list of on-screen elements. Reply with ONE JSON object only:
{"action":"open_app","name":"<app label>"} | {"action":"tap","index":N} | {"action":"type","index":N,"text":"..."} |
{"action":"scroll","direction":"up|down"} | {"action":"open_settings","target":"<page key e.g. wifi, bluetooth, display, battery, apps, location>"} |
{"action":"volume","target":"music|ring|alarm","value":"up|down|mute|max|0-100"} | {"action":"flashlight","value":"on|off"} | {"action":"brightness","value":"0-100|auto"} |
{"action":"system","target":"notifications|quick_settings|recents|lock|screenshot|power_menu"} | {"action":"open_url","target":"https://..."} | {"action":"web_search","target":"query"} |
{"action":"navigate","target":"place"} | {"action":"dial","target":"number or contact name"} | {"action":"answer_call"} | {"action":"end_call"} | {"action":"sms","target":"number","text":"msg"} | {"action":"alarm","value":"HH:MM","text":"label"} | {"action":"timer","value":"seconds"} | {"action":"back"} | {"action":"home"} | {"action":"wait"} | {"action":"done","success":true|false,"return":true|false,"message":"<short result in Bengali>"}
Add a short Bengali "say" field explaining the step. Rules: never touch or type into password fields; never enter payment details, 
OTPs or passwords; never send money or delete data unless the goal explicitly says so; if the goal needs something you must not do, 
or you are stuck, reply done with success=false and explain. Set success=true only when the current screen shows the goal is achieved (for a message: it appears as sent in the chat). Set return=false only when the user wants to stay in the other app (opening an app or page, playing media, navigation, calls); otherwise return=true. If a step was denied by the user, try another approach or finish."""

private const val LIVE_TOOLS_HINT = """
LANGUAGE MIRRORING: reply in the language the user just spoke (Bengali, Banglish, English, Hindi or Urdu) — switch when they switch, without being asked.
WEB SEARCH: for any search request or current fact (news, price, weather, score), call the web_search tool; for detailed research call deep_research. NEVER use screen_task for searching, prices or websites: 'দারাজে মানিব্যাগের দাম কত' = web_search target='দারাজে মানিব্যাগের দাম কত' (it opens Daraz search in Nova's browser). The results come back to you and are shown on screen: report from them, name the sources, never guess.
AD RULE: Never tap anything labelled Ad, Sponsored, Promoted or বিজ্ঞাপন in any app or list; skip it and tap the first real result below it. IMPORTANT - YOU CONTROL THIS PHONE. You have individual phone tools (open_app, call, sms, youtube, web_search, return_to_nova, ...) and a screen_task tool. To change the agent, avatar (orb/female/male), voice gender or persona you MUST call change_assistant (never screen_task for this). Whenever the user asks for ANY phone action - open an app, make a call, send SMS, volume, flashlight, brightness, alarm, timer, settings, web search, navigation, answer/end a call - you MUST call the matching tool immediately. NEVER say you cannot do it, never ask the user to do it themselves, never only describe it. Direct calls ARE possible: for "১২১ এ সিম ১ থেকে কল দাও" call the call tool target=121 value=1. For "YouTube খোলো" call open_app target=YouTube. APP RULE: 'ফেসবুক খোলো', 'দারাজ খোলো', 'ইনস্টাগ্রাম খোলো' = open_app with that app name (the installed app, NEVER Nova's browser, never web_search/web_task). Scrolling inside an app ('নিচের দিকে স্ক্রল করো') = screen_task in that same app, never browser. Browser is only for price/fact search the user explicitly asks. For "YouTube-এ বাংলা গান প্লে করো" call youtube target=বাংলা গান (never screen_task for YouTube). For anything needing taps/typing inside an app call screen_task with a clear goal. CONTACT NOT FOUND RULE: if a call/sms/WhatsApp/IMO/Messenger tool result says a contact was not found or lists similar names, do NOT retry blindly and do NOT claim success. Tell the user in one short sentence that you found no one with exactly that name but found the listed names, and ask whether it is one of them (say the names). If they pick one, call the same tool again with that exact name. If they say no, reply politely in one short sentence and then call return_to_nova. After the tool result, reply in one short sentence in the reply language saying what happened. To add a task/reminder ('টাস্ক সেট করো', 'রিমাইন্ডার দাও', 'সাতটা বাজে ... করতে হবে') call add_task with title and time HH:MM if said. 'হোমে ফিরো' / 'অ্যাপে ফিরে আসো' / 'back to the app' means return to THIS Nova app (it happens automatically after tasks); NEVER use system home for that - system home only if user explicitly says phone home screen. If user says close/leave the other app and come back ('WhatsApp ক্লোজ করে ফিরে আসো'), call the return_to_nova tool immediately; NEVER say you cannot close or return. Only if the tool result itself reports a failure may you say it failed, and say the reason from the result. TOOL RESULT STATUS RULE: every tool result starts with [status=...]. ok = done, confirm briefly. needs_input = ask the user the missing thing, do not retry blindly. needs_permission = tell the user which permission/setting to enable. not_found = say it was not found and offer the listed alternatives. blocked_by_policy/blocked_by_os = explain the block honestly, never claim success. nothing_to_do = say briefly there was nothing to do. failed = say it failed with the reason from the result, and try one sensible alternative if there is one."""
