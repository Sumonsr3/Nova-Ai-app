package com.novaai.app.ui.settings

import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.novaai.app.ui.components.pageTransition
import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.access.NovaAccessibilityService
import com.novaai.app.ui.components.HudButton
import com.novaai.app.ui.components.HudTextField
import com.novaai.app.ui.components.ScreenScaffold
import com.novaai.app.ui.theme.*
import com.novaai.app.voice.WakeService


/** Archer-এর SettingsScreen-এর সেকশন হুবহু; Nova-র নিজের ফিচার/permission গুছিয়ে রাখা। */
@Composable
fun SettingsScreen(vm: AppViewModel, nav: NavController) {
    val cctx = androidx.compose.ui.platform.LocalContext.current
    val ctx = LocalContext.current
    val savedKey by vm.apiKey.collectAsState()
    val savedVoiceKey by vm.voiceKey.collectAsState()
    val savedGroqKey by vm.groqKey.collectAsState()
    val savedBetaKey by vm.betaKey.collectAsState()
    val voiceBeta by vm.voiceBeta.collectAsState()
    val savedModel by vm.model.collectAsState()
    val savedLive by vm.liveModel.collectAsState()
    val savedVoice by vm.liveVoice.collectAsState()
    val savedFeed by vm.feedUrl.collectAsState()
    val savedUpdateUrl by vm.updateUrl.collectAsState()
    val savedWake by vm.wakeWords.collectAsState()
    val wakeEnabled by vm.wakeEnabled.collectAsState()
    val clapEnabled by vm.clapEnabled.collectAsState()
    val lang by vm.lang.collectAsState()
    val messages by vm.messages.collectAsState()

    var chatKey by remember(savedKey) { mutableStateOf(savedKey) }
    var voiceKey by remember(savedVoiceKey) { mutableStateOf(savedVoiceKey) }
    var groqKey by remember(savedGroqKey) { mutableStateOf(savedGroqKey) }
    var betaKey by remember(savedBetaKey) { mutableStateOf(savedBetaKey) }
    var model by remember(savedModel) { mutableStateOf(savedModel) }
    var liveModel by remember(savedLive) { mutableStateOf(savedLive) }
    var voice by remember(savedVoice) { mutableStateOf(savedVoice) }
    var feed by remember(savedFeed) { mutableStateOf(savedFeed) }
    var updateUrl by remember(savedUpdateUrl) { mutableStateOf(savedUpdateUrl) }
    var updateStatus by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var wake by remember(savedWake) { mutableStateOf(savedWake) }
    var saved by remember { mutableStateOf(false) }
    var orbOn by remember { mutableStateOf(com.novaai.app.overlay.OrbOverlayService.enabled(ctx) && com.novaai.app.overlay.OrbOverlayService.running) }
    var accOn by remember { mutableStateOf(NovaAccessibilityService.instance != null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { accOn = NovaAccessibilityService.instance != null }

    // wake/clap টগল: mic permission পেলে সেভ + service; দুটোই off হলে service বন্ধ।
    var pendingWake by remember { mutableStateOf<Boolean?>(null) }
    var pendingClap by remember { mutableStateOf<Boolean?>(null) }
    fun applyWakeClap(wakeOn: Boolean, clapOn: Boolean) {
        vm.applyWake(wake, wakeOn, clapOn)
    }
    val wakePerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.RECORD_AUDIO] == true) {
            applyWakeClap(pendingWake ?: wakeEnabled, pendingClap ?: clapEnabled)
        }
        pendingWake = null; pendingClap = null
    }
    fun toggleWakeClap(wakeOn: Boolean, clapOn: Boolean) {
        if (!wakeOn && !clapOn) { applyWakeClap(false, false); return }
        pendingWake = wakeOn; pendingClap = clapOn
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        wakePerms.launch(perms.toTypedArray())
    }
    val callPerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    val allPerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    val overlayLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (android.provider.Settings.canDrawOverlays(ctx)) {
            com.novaai.app.overlay.OrbOverlayService.setEnabled(ctx, true)
            orbOn = true; com.novaai.app.overlay.OrbOverlayService.start(ctx)
        }
    }

    var page by rememberSaveable { mutableStateOf("hub") }
    // প্রতিটি page-এর scroll জায়গা মনে থাকে: back করলে ওই জায়গাতেই ফেরে
    val pageStates = rememberSaveableStateHolder()
    var history by rememberSaveable { mutableStateOf("") } // parent pages, comma separated
    fun goPage(next: String) { history = if (history.isEmpty()) page else "$history,$page"; page = next }
    fun backPage() { page = history.substringAfterLast(',').ifEmpty { "hub" }; history = history.substringBeforeLast(',', "") }
    BackHandler(enabled = page != "hub") { backPage() }
    val acctEmail = com.novaai.app.data.AccountSync.currentEmail()
    val versionName = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
    val saveButton: @Composable () -> Unit = {
        Button(
            onClick = {
                vm.setApiKey(chatKey); vm.setVoiceKey(voiceKey); vm.setGroqKey(groqKey)
                vm.setModel(model); vm.setLive(liveModel, voice); vm.setFeedUrl(feed); vm.setWakeWords(wake)
                saved = true
            },
            colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.Black),
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(12.dp),
        ) { Text(if (saved) "Saved ✓" else "Save Keys", fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(12.dp))

    }

    androidx.compose.runtime.CompositionLocalProvider(LocalSurface provides (SetCard to SetLine)) {
    AnimatedContent(
        targetState = (if (history.isEmpty()) 0 else history.count { it == ',' } + 1) to page,
        transitionSpec = { pageTransition(targetState.first > initialState.first) },
        contentKey = { it.second }, label = "settings",
    ) { target ->
    val shown = target.second
    pageStates.SaveableStateProvider(shown) {
    val pageTitle = when (shown) {
        "voice" -> "Voice & Speech"; "keys" -> "Gemini Intelligence Keys"; "phone" -> "Phone Control"
        "account" -> "Google Account"; "about" -> "About & Updates"
        "health" -> "Health Check"; "backup" -> "Backup & Restore"
        "voiceguardian" -> "Voice Guardian"; "faces" -> "Faces"; "facelock" -> "Face Lock & Safety"
        "skills" -> "Skills"; "subagents" -> "Sub-agents"; "connectors" -> "Connectors"; "groupb" -> "Group B Features"; "groupc" -> "Group C Features"; else -> "Settings Hub"
    }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    BackHandler(enabled = searchOpen && shown == "hub") { searchOpen = false; query = "" }
    ScreenScaffold(pageTitle, { if (shown == "hub") nav.popBackStack() else backPage() }, scrollable = true,
        background = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(SetBgTop, SetBgBottom)),
        actions = {
            if (shown == "hub") Text(if (searchOpen) "✕" else "🔍", color = Cyan, fontSize = 20.sp,
                modifier = Modifier.clickable { searchOpen = !searchOpen; query = "" }.padding(8.dp))
        }) {
        when (shown) {
            "voice" -> {
            com.novaai.app.ui.components.MCard {
            // ── LANGUAGE & RESPONSE STYLE (Archer) ──
            SectionTitle("LANGUAGE & RESPONSE STYLE")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                listOf("auto" to "Auto", "bn" to "Bangla", "en" to "English", "hi" to "Hindi", "ur" to "Urdu").forEach { (code, label) ->
                    val selected = lang == code
                    Box(
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                            .background(if (selected) Green.copy(alpha = 0.18f) else SetCard)
                            .border(1.dp, if (selected) Green else SetLine, RoundedCornerShape(10.dp))
                            .clickable { vm.setLang(code) }
                            .heightIn(min = 36.dp)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(label, color = if (selected) Green else Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                }
            }
            Text("Replies, voice and transcript follow the saved language; Auto follows your language.",
                color = Dim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(14.dp))
            }
            com.novaai.app.ui.components.MCard {
            SectionTitle("RESPONSE LENGTH")
            val respLen by vm.responseLength.collectAsState()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                listOf("short" to "SHORT", "balanced" to "BALANCED", "detailed" to "DETAILED").forEach { (code, label) ->
                    val selected = respLen == code
                    Box(
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                            .background(if (selected) Green.copy(alpha = 0.18f) else SetCard)
                            .border(1.dp, if (selected) Green else SetLine, RoundedCornerShape(10.dp))
                            .clickable { vm.setResponseLength(code) }
                            .heightIn(min = 36.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(label, color = if (selected) Green else Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                }
            }
            Spacer(Modifier.height(14.dp))
            val autoStart by vm.autoStartVoice.collectAsState()
            ToggleRow("Auto-start voice", autoStart) { vm.setAutoStartVoice(it) }
            val speakResp by vm.speakResponses.collectAsState()
            ToggleRow("Speak responses", speakResp) { vm.setSpeakResponses(it) }
            val autoUpd by vm.autoUpdate.collectAsState()
            ToggleRow("Auto-update check", autoUpd) { vm.setAutoUpdate(it) }
            Spacer(Modifier.height(8.dp))
            val rate by vm.speechRate.collectAsState()
            val pitch by vm.speechPitch.collectAsState()
            Text("Speech rate: ${"%.2f".format(rate)}", color = Dim, fontSize = 12.sp)
            androidx.compose.material3.Slider(
                value = rate, onValueChange = { vm.setSpeech(it, pitch) },
                valueRange = 0.5f..2.0f)
            Text("Speech pitch: ${"%.2f".format(pitch)}", color = Dim, fontSize = 12.sp)
            androidx.compose.material3.Slider(
                value = pitch, onValueChange = { vm.setSpeech(rate, it) },
                valueRange = 0.5f..2.0f)
            Spacer(Modifier.height(14.dp))
                saveButton()
            // ── WAKE PHRASE & DOUBLE CLAP (Archer; default OFF — mic নিয়ম) ──
            }
            com.novaai.app.ui.components.MCard {
            SectionTitle("Wake Phrase & Double Clap")
            ToggleRow("Wake phrase (only answer when called by name)", wakeEnabled) { toggleWakeClap(it, clapEnabled) }
            ToggleRow("Double clap to wake", clapEnabled) { toggleWakeClap(wakeEnabled, it) }
            ToggleRow("Floating orb over other apps", orbOn) { on ->
                if (on) {
                    if (android.provider.Settings.canDrawOverlays(ctx)) {
                        com.novaai.app.overlay.OrbOverlayService.setEnabled(ctx, true)
                        orbOn = true; com.novaai.app.overlay.OrbOverlayService.start(ctx)
                    } else {
                        overlayLauncher.launch(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:${ctx.packageName}")))
                    }
                } else {
                    com.novaai.app.overlay.OrbOverlayService.setEnabled(ctx, false)
                    com.novaai.app.overlay.OrbOverlayService.stop(ctx); orbOn = false
                }
            }
            HudTextField(wake, { wake = it; saved = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Wake word (comma separated)") })
            Spacer(Modifier.height(8.dp))
            Text("On-device TFLite wake model: say Hey Jarvis to wake, works offline. The phrase above is only a fallback. While on, the mic stays always on.",
                color = Dim, fontSize = 11.sp)
            val lastHeard = messages.lastOrNull { it.role == "user" }?.content.orEmpty()
            if (lastHeard.isNotBlank()) {
                Text("Last heard: $lastHeard", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            }
            Spacer(Modifier.height(12.dp))

            }
            }
            "keys" -> {
            com.novaai.app.ui.components.MCard {
            // ── GEMINI INTELLIGENCE KEYS (Archer) ──
            SectionTitle("GEMINI INTELLIGENCE KEYS")
            Text("Keys stay only on this phone. Never share them in chat.", color = Dim, fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 6.dp))
            Text("Get your own key from aistudio.google.com/apikey. If Voice/Groq/Beta keys are empty, the Chat key is used.",
                color = Dim, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            KeyField("Chat Gemini API Key", chatKey) { chatKey = it; saved = false }
            Spacer(Modifier.height(8.dp))
            KeyField("Voice Gemini API Key (Phase 2)", voiceKey) { voiceKey = it; saved = false }
            Spacer(Modifier.height(8.dp))
            KeyField("Groq API Key (deep research)", groqKey) { groqKey = it; saved = false }
            Spacer(Modifier.height(8.dp))
            KeyField("Voice Beta API Key (separate quota)", betaKey) { betaKey = it; vm.setBetaKey(it) }
            ToggleRow("Voice Beta Mode (natural human tone)", voiceBeta) { vm.setVoiceBeta(it) }
            val sfxOn by vm.sfxOn.collectAsState()
            ToggleRow("SFX sound (avatar change & actions)", sfxOn) { vm.setSfx(it) }
            HudTextField(model, { model = it; saved = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Chat model") })
            val keyTest by vm.keyTest.collectAsState()
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { vm.testChatKey(chatKey, model) },
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.Black),
                modifier = Modifier.fillMaxWidth().height(44.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("Test Chat key", fontWeight = FontWeight.Bold) }
            if (keyTest.isNotBlank()) Text(keyTest, color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(8.dp))
            HudTextField(liveModel, { liveModel = it; saved = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Live model (blank = auto)") })
            Spacer(Modifier.height(8.dp))
            HudTextField(voice, { voice = it; saved = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Live voice name (e.g. Kore, Puck)") })
            Spacer(Modifier.height(8.dp))
            HudTextField(feed, { feed = it; saved = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Headlines RSS (https)") })
            Spacer(Modifier.height(14.dp))

                saveButton()
            }
            }
            "phone" -> {
            com.novaai.app.ui.components.MCard {
            // ── PHONE CONTROL (PHASE 3) (Archer) ──
            SectionTitle("PHONE CONTROL")
            Text(
                "Accessibility: " + if (accOn) "ON" else "OFF - needed for WhatsApp/Telegram messages, screen reading, tap/type",
                color = Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp),
            )
            Spacer(Modifier.height(8.dp))
            HudButton("Open Accessibility settings", Modifier.fillMaxWidth(), Green) {
                runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }
            Spacer(Modifier.height(8.dp))
            HudButton("Open Notification access settings", Modifier.fillMaxWidth(), Green) {
                runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }
            Spacer(Modifier.height(8.dp))
            HudButton("Enable call & contact control", Modifier.fillMaxWidth(), Cyan) {
                callPerms.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.ANSWER_PHONE_CALLS))
            }
            Spacer(Modifier.height(8.dp))
            Text("Say a name to find the number from contacts, and answer/decline calls by voice. You still tap to place calls or send SMS.",
                color = Dim, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            val callAnnounce by vm.callAnnounce.collectAsState()
            ToggleRow("Call announcement (কে কল করছে বলা)", callAnnounce) { vm.setCallAnnounce(it) }
            val drivingUntil by vm.drivingUntil.collectAsState()
            ToggleRow("Driving mode (১ ঘণ্টা কল reject + SMS)", drivingUntil > System.currentTimeMillis()) {
                vm.setDriving(it) }
            Spacer(Modifier.height(8.dp))
            HudButton("Auto-reply settings →", color = Orange) { nav.navigate("autoreply") { launchSingleTop = true } }
            Spacer(Modifier.height(8.dp))
            HudButton("System Permissions", Modifier.fillMaxWidth(), Green) { nav.navigate("permissions") { launchSingleTop = true } }
            Spacer(Modifier.height(8.dp))
            Spacer(Modifier.height(12.dp))

            }
            }
            "account" -> {
            com.novaai.app.ui.components.MCard {
            // ── ACCOUNT (লগইন + ক্লাউড ব্যাকআপ) ──
            SectionTitle("ACCOUNT & SYNC")
            AccountSection()
            Spacer(Modifier.height(16.dp))

            }
            }
            "about" -> {
            com.novaai.app.ui.components.MCard {
            // ── ABOUT (Archer) ──
            SectionTitle("ABOUT & UPDATES")
            Text(
                "About & Updates\nVersion $versionName\nNova — Gemini Live voice + phone actions (open apps, call, alarm…).\n" +
                    "Free, for personal use. No account, no license.\n" +
                    "Phone control (Accessibility), screen share, camera.",
                color = Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
            )
            HudTextField(updateUrl, { updateUrl = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Update manifest URL (https JSON)") })
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    vm.setUpdateUrl(updateUrl)
                    updateStatus = "Update খোঁজা হচ্ছে…"
                    scope.launch {
                        val m = com.novaai.app.data.Updater.fetchManifest(updateUrl.trim())
                        val mine = com.novaai.app.data.Updater.currentCode(ctx)
                        updateStatus = when {
                            updateUrl.isBlank() -> "আগে update manifest URL দিন"
                            m == null -> "Manifest পড়া যায়নি (URL/ইন্টারনেট দেখুন)"
                            m.versionCode <= mine -> "✓ সর্বশেষ version-ই চলছে ($versionName)"
                            m.apkUrl.isBlank() -> "নতুন version আছে (${m.versionCode}), কিন্তু manifest-এ apkUrl নেই"
                            else -> {
                                updateStatus = "নতুন version ${m.versionName.ifBlank { m.versionCode.toString() }} ডাউনলোড ও যাচাই হচ্ছে…"
                                com.novaai.app.data.Updater.downloadAndInstall(ctx, m)
                            }
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.Black),
                modifier = Modifier.fillMaxWidth().height(44.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("Check for updates", fontWeight = FontWeight.Bold) }
            if (updateStatus.isNotBlank()) Text(updateStatus, color = Dim, fontSize = 12.sp,
                modifier = Modifier.padding(top = 8.dp, bottom = 24.dp))
            }
            }
            "health" -> {
            com.novaai.app.ui.components.MCard {
            // Maya-ধাঁচের health check: কারণ + এক-ট্যাপ fix
            var refresh by remember { mutableStateOf(0) }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
            key(refresh) {
                SectionTitle("WAKE HEALTH")
                com.novaai.app.health.Health.wakeItems(ctx, wakeEnabled, clapEnabled).forEach { item ->
                    HealthRow(item) { com.novaai.app.health.Health.fixIntent(ctx, item.fix)
                        ?.let { runCatching { ctx.startActivity(it) } } }
                }
                Spacer(Modifier.height(14.dp))
                SectionTitle("ACCESSIBILITY HEALTH")
                com.novaai.app.health.Health.accessibilityItems(ctx).forEach { item ->
                    HealthRow(item) { com.novaai.app.health.Health.fixIntent(ctx, item.fix)
                        ?.let { runCatching { ctx.startActivity(it) } } }
                }
            }
            // তালিকা ২ (Maya-মিলিয়ে): payment app-এর জন্য সাময়িক বন্ধ + এক-ট্যাপ fix
            var a11yStatus by remember { mutableStateOf("") }
            Spacer(Modifier.height(14.dp))
            SectionTitle("PAYMENT APP / ONE-TAP FIX")
            Text(com.novaai.app.health.A11yHealth.statusLine(ctx),
                color = Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HudButton("সাময়িক বন্ধ (payment)", Modifier.weight(1f), Red) {
                    a11yStatus = com.novaai.app.health.A11yHealth.selfSet(ctx, false); refresh++ }
                HudButton("আবার চালু করো", Modifier.weight(1f), Green) {
                    a11yStatus = com.novaai.app.health.A11yHealth.selfSet(ctx, true); refresh++ }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HudButton("ADB command copy", Modifier.weight(1f), Cyan) {
                    a11yStatus = com.novaai.app.health.A11yHealth.copyAdb(ctx) }
                HudButton("Root grant চেষ্টা", Modifier.weight(1f), Cyan) {
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        a11yStatus = com.novaai.app.health.A11yHealth.rootGrant(ctx); refresh++ } }
            }
            Text("Accessibility চালু করতে না পারলে: App info → ⋮ → Allow restricted settings " +
                "(Android 13+), তারপর Accessibility থেকে Nova চালু। Xiaomi-তে Autostart চালু আর " +
                "Battery → No restrictions রাখলে ফোন service মারবে না।",
                color = Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            if (a11yStatus.isNotBlank()) Text(a11yStatus, color = Cyan, fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(12.dp))
            HudButton("আবার চেক করো", Modifier.fillMaxWidth(), Green) { refresh++ }
            Spacer(Modifier.height(12.dp))
            }
            }
            "voiceguardian" -> {
            VoiceGuardianPage()
            Spacer(Modifier.height(12.dp))
            }
            "faces" -> {
            FacesPage { goPage("facelock") }
            Spacer(Modifier.height(12.dp))
            }
            "facelock" -> {
            FaceLockPage()
            Spacer(Modifier.height(12.dp))
            }
            "groupb" -> {
            com.novaai.app.ui.components.MCard {
            var gbStatus by remember { mutableStateOf("") }
            val gbScope = androidx.compose.runtime.rememberCoroutineScope()
            SectionTitle("VOICE GUARDIAN")
            Text("Enroll: ২.৫ সেকেন্ড কথা বলো। Verify: আবার বলে মিল দেখো।",
                color = Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HudButton("Enroll", Modifier.weight(1f), Green) {
                    gbScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        gbStatus = com.novaai.app.groupb.VoiceGuardian.enroll(ctx) } }
                HudButton("Verify", Modifier.weight(1f), Cyan) {
                    gbScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        gbStatus = com.novaai.app.groupb.VoiceGuardian.verify(ctx) } }
            }
            Text(com.novaai.app.groupb.SpeakerModel.status(ctx),
                color = Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HudButton("মডেল ডাউনলোড (~26MB)", Modifier.weight(1f), Green) {
                    gbStatus = "ডাউনলোড হচ্ছে…"
                    gbScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        gbStatus = com.novaai.app.groupb.SpeakerModel.download(ctx) } }
            }
            var gate by remember { mutableStateOf(com.novaai.app.groupb.VoiceGuardian.gateOn(ctx)) }
            ToggleRow("Voice gate", gate) { gate = it
                com.novaai.app.groupb.GroupB.putBool(ctx, "voice_gate", it) }

            if (gbStatus.isNotBlank()) Text(gbStatus, color = Cyan, fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(12.dp))
            }
            }
            "skills" -> {
            SkillsPage()
            Spacer(Modifier.height(12.dp))
            }
            "subagents" -> {
            SubAgentsPage()
            Spacer(Modifier.height(12.dp))
            }
            "triggers" -> {
            com.novaai.app.ui.components.MCard {
            var gbStatus by remember { mutableStateOf("") }
            val gbScope = androidx.compose.runtime.rememberCoroutineScope()
            SectionTitle("EVENT TRIGGERS")
            listOf("trigger_battery_low" to "Battery low হলে জানাও",
                "trigger_charger" to "Charger লাগালে/খুললে জানাও",
                "trigger_wifi" to "Wi-Fi বদলালে জানাও").forEach { (k, label) ->
                var on by remember(k) { mutableStateOf(com.novaai.app.groupb.GroupB.getBool(ctx, k)) }
                ToggleRow(label, on) { on = it; com.novaai.app.groupb.GroupB.putBool(ctx, k, it) }
            }

            if (gbStatus.isNotBlank()) Text(gbStatus, color = Cyan, fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(12.dp))
            }
            }
            "support" -> {
            com.novaai.app.ui.components.MCard {
            var gbStatus by remember { mutableStateOf("") }
            val gbScope = androidx.compose.runtime.rememberCoroutineScope()
            SectionTitle("SUPPORT MODE")
            var supportOn by remember { mutableStateOf(com.novaai.app.groupb.SupportMode.on(ctx)) }
            ToggleRow("Support mode", supportOn) { supportOn = it
                com.novaai.app.groupb.GroupB.putBool(ctx, "support_on", it) }
            var supportInfo by remember { mutableStateOf(
                com.novaai.app.groupb.GroupB.getStr(ctx, "support_info")) }
            HudTextField(supportInfo, { supportInfo = it
                com.novaai.app.groupb.GroupB.putStr(ctx, "support_info", it) },
                Modifier.fillMaxWidth(), label = { Text("Business info (নাম, দাম, সময়)") })

            if (gbStatus.isNotBlank()) Text(gbStatus, color = Cyan, fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(12.dp))
            }
            }
            "macros" -> {
            com.novaai.app.ui.components.MCard {
            var gbStatus by remember { mutableStateOf("") }
            val gbScope = androidx.compose.runtime.rememberCoroutineScope()
            SectionTitle("MACROS & DECISION LOG")
            HudButton("Macro তালিকা", Modifier.fillMaxWidth(), Cyan) {
                gbStatus = com.novaai.app.groupb.Macros.list(ctx) }
            Spacer(Modifier.height(8.dp))
            HudButton("Decision log দেখো", Modifier.fillMaxWidth(), Cyan) {
                gbStatus = com.novaai.app.groupb.DecisionLog.read(ctx) }
            if (gbStatus.isNotBlank()) Text(gbStatus, color = Cyan, fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(12.dp))
            }
            }
            "groupc" -> {
            com.novaai.app.ui.components.MCard {
            var gcStatus by remember { mutableStateOf("") }
            val gcScope = androidx.compose.runtime.rememberCoroutineScope()
            SectionTitle("FACE / APP LOCK (মডেল ডাউনলোড হয়)")
            Text("আগে মুখ enroll করো, তারপর কোন অ্যাপ লক হবে বেছে দাও।",
                color = Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            HudButton("মুখ Enroll করো", Modifier.fillMaxWidth(), Green) {
                ctx.startActivity(android.content.Intent(ctx,
                    com.novaai.app.groupc.FaceLockActivity::class.java)
                    .putExtra("mode", "enroll")) }
            Spacer(Modifier.height(8.dp))
            var appLockOn by remember { mutableStateOf(
                com.novaai.app.groupc.SecPrefs.bool(ctx, "app_lock_on")) }
            ToggleRow("App lock চালু", appLockOn) { appLockOn = it
                com.novaai.app.groupc.SecPrefs.putBool(ctx, "app_lock_on", it) }
            listOf("com.whatsapp" to "WhatsApp", "com.facebook.katana" to "Facebook",
                "com.instagram.android" to "Instagram", "com.google.android.apps.photos" to "Photos",
                "com.bKash.customerapp" to "bKash").forEach { (pkg, label) ->
                var on by remember(pkg) { mutableStateOf(
                    pkg in com.novaai.app.groupc.AppLock.lockedApps(ctx)) }
                ToggleRow("Lock: $label", on) { on = it
                    com.novaai.app.groupc.AppLock.setLocked(ctx, pkg, it) }
            }
            var lockPin by remember { mutableStateOf(
                com.novaai.app.groupc.SecPrefs.str(ctx, "lock_pin")) }
            HudTextField(lockPin, { lockPin = it
                com.novaai.app.groupc.SecPrefs.putStr(ctx, "lock_pin", it) },
                Modifier.fillMaxWidth(), singleLine = true, label = { Text("Fallback PIN") })
            HudButton("Lock চেষ্টার log", Modifier.fillMaxWidth(), Cyan) {
                gcStatus = com.novaai.app.groupc.AppLock.attempts(ctx) }

            if (gcStatus.isNotBlank()) Text(gcStatus, color = Cyan, fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(12.dp))
            }
            }
            "safety" -> {
            com.novaai.app.ui.components.MCard {
            var gcStatus by remember { mutableStateOf("") }
            val gcScope = androidx.compose.runtime.rememberCoroutineScope()
            SectionTitle("FIND PHONE / SOS")
            Spacer(Modifier.height(8.dp))
            var findOn by remember { mutableStateOf(
                com.novaai.app.groupc.SecPrefs.bool(ctx, "find_phone_on")) }
            ToggleRow("Find phone (SMS keyword)", findOn) { findOn = it
                com.novaai.app.groupc.SecPrefs.putBool(ctx, "find_phone_on", it) }
            var findKw by remember { mutableStateOf(
                com.novaai.app.groupc.SecPrefs.str(ctx, "find_keyword", "nova find")) }
            HudTextField(findKw, { findKw = it
                com.novaai.app.groupc.SecPrefs.putStr(ctx, "find_keyword", it) },
                Modifier.fillMaxWidth(), singleLine = true, label = { Text("Find keyword") })
            var sosContacts by remember { mutableStateOf(
                com.novaai.app.groupc.SecPrefs.str(ctx, "sos_contacts")) }
            HudTextField(sosContacts, { sosContacts = it
                com.novaai.app.groupc.SecPrefs.putStr(ctx, "sos_contacts", it) },
                Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("SOS contacts (কমা দিয়ে নম্বর)") })

            if (gcStatus.isNotBlank()) Text(gcStatus, color = Cyan, fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(12.dp))
            }
            }
            "connectors" -> {
            ConnectorsPage()
            Spacer(Modifier.height(12.dp))
            }
            "coding" -> {
            com.novaai.app.ui.components.MCard {
            var gcStatus by remember { mutableStateOf("") }
            var refresh by remember { mutableStateOf(0) }
            SectionTitle("WEBSITE / CODING")
            Text("Nova তোমার জন্য যেসব website আর code লিখেছে। দেখতে Kholo, পুরো project ZIP-এ পাঠাতে Share।",
                color = Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            val projects = com.novaai.app.groupc.Coding.root(ctx).listFiles()
                ?.filter { it.isDirectory }?.map { it.name } ?: emptyList()
            if (projects.isEmpty()) Text("এখনো কিছু নেই। Nova-কে বলো: \"আমার জন্য একটা portfolio website বানিয়ে দাও\"।",
                color = Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
            projects.forEach { name ->
                Text(name, color = Color.White, fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HudButton("Kholo", Modifier.weight(1f), Green) {
                        gcStatus = com.novaai.app.groupc.Coding.preview(ctx, name) }
                    HudButton("Share ZIP", Modifier.weight(1f), Cyan) {
                        gcStatus = com.novaai.app.groupc.Coding.shareZip(ctx, name) }
                    HudButton("মুছো", Modifier.weight(1f), Red) {
                        com.novaai.app.ui.components.confirmDelete(cctx, "এই project") { gcStatus = com.novaai.app.groupc.Coding.delete(ctx, name); refresh++ } }
                }
            }
            Spacer(Modifier.height(10.dp))
            androidx.compose.material3.HorizontalDivider(color = Dim.copy(alpha = 0.35f))
            Spacer(Modifier.height(6.dp))
            SectionTitle("CODE CHAT")
            Text("Project নিয়ে প্রশ্ন করো, error paste করো — coding agent উত্তর দেবে, ঠিক করা code ফাইলে লিখবে।",
                color = Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            var codeProject by remember { mutableStateOf(projects.firstOrNull() ?: "") }
            var codeQ by remember { mutableStateOf("") }
            var codeAns by remember { mutableStateOf("") }
            val codeScope = androidx.compose.runtime.rememberCoroutineScope()
            HudTextField(codeProject, { codeProject = it }, Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("Project নাম") })
            HudTextField(codeQ, { codeQ = it }, Modifier.fillMaxWidth(),
                label = { Text("প্রশ্ন / error paste করো") })
            HudButton("Coding agent-কে জিজ্ঞেস করো", Modifier.fillMaxWidth(), Green) {
                codeAns = "Coding…"
                com.novaai.app.groupc.CodingPillService.show(ctx, true)
                codeScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val app = ctx.applicationContext as com.novaai.app.App
                    val key = app.prefs.apiKey.first()
                    val code = com.novaai.app.groupc.Coding.read(ctx, codeProject.trim())
                    val r = app.gemini.generateJson(key, "gemini-3.5-flash-lite",
                        "তুমি Nova-র coding agent। বাংলায় উত্তর দাও। ঠিক করা পুরো HTML দিলে ```html ব্লকে দাও।",
                        "Project: $codeProject\nCode:\n$code\n\nপ্রশ্ন: $codeQ")
                    com.novaai.app.groupc.CodingPillService.show(ctx, false)
                    codeAns = r.getOrElse { "হয়নি: ${it.message}" }
                    val fixed = Regex("```html\\n([\\s\\S]*?)```").find(codeAns)
                        ?.groupValues?.get(1)
                    if (fixed != null && codeProject.isNotBlank()) {
                        com.novaai.app.groupc.Coding.create(ctx, codeProject.trim(), fixed)
                        codeAns += "\n\n✅ ঠিক করা code ফাইলে লেখা হলো"
                    }
                } }
            if (codeAns.isNotBlank()) Text(codeAns, color = Cyan, fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(10.dp))
            androidx.compose.material3.HorizontalDivider(color = Dim.copy(alpha = 0.35f))
            Spacer(Modifier.height(6.dp))
            SectionTitle("TERMUX")
            HudButton("Termux অবস্থা", Modifier.fillMaxWidth(), Cyan) {
                gcStatus = com.novaai.app.groupc.Coding.termuxStatus(ctx) }
            if (gcStatus.isNotBlank()) Text(gcStatus, color = Cyan, fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(12.dp))
            }
            }
            "marketing" -> {
            com.novaai.app.ui.components.MCard {
            var gcStatus by remember { mutableStateOf("") }
            val gcScope = androidx.compose.runtime.rememberCoroutineScope()
            SectionTitle("MARKETING / LEADS / MARKETS")
            var mktProfile by remember { mutableStateOf(
                com.novaai.app.groupc.Marketing.profile(ctx)) }
            HudTextField(mktProfile, { mktProfile = it
                com.novaai.app.groupc.Marketing.setProfile(ctx, it) },
                Modifier.fillMaxWidth(), label = { Text("Business profile") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HudButton("Leads", Modifier.weight(1f), Cyan) {
                    gcStatus = com.novaai.app.groupc.Leads.list(ctx) }
                HudButton("Watchlist দাম", Modifier.weight(1f), Cyan) {
                    gcScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        gcStatus = com.novaai.app.groupc.Markets.watchlist(ctx) } }
            }
            if (gcStatus.isNotBlank()) Text(gcStatus, color = Cyan, fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(12.dp))
            }
            }
            "backup" -> BackupPage(vm)

            "sec_safety" -> {
            HubSection("SAFETY & ACCESS")
            val secShape = RoundedCornerShape(14.dp)
            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(secShape)
                .background(SetCard).border(1.dp, SetLine, secShape)) {
            HubRow("Voice Guardian", "শুধু তোমার গলার জবাব দেবে", grouped = true, last = false) { goPage("voiceguardian") }
            HubRow("Faces", "তোমাকে আর তোমার লোকদের চিনবে, শুধু এই ফোনে", grouped = true, last = false) { goPage("faces") }
            HubRow("Face Lock & Safety", "App lock, Find Phone, SOS, কে চেষ্টা করেছে", grouped = true, last = false) { goPage("facelock") }
            HubRow("Permissions", "Nova-র features-এর জন্য দরকারি access", grouped = true, last = true) { nav.navigate("permissions") { launchSingleTop = true } }
            }
            }
            "sec_system" -> {
            HubSection("SYSTEM")
            val secShape = RoundedCornerShape(14.dp)
            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(secShape)
                .background(SetCard).border(1.dp, SetLine, secShape)) {
            HubRow("Event Triggers", "নিজে থেকে কী জানাবে", grouped = true, last = false) { goPage("triggers") }
            HubRow("Health Check", "Wake/accessibility কেন চলছে না — কারণ ও fix", grouped = true, last = false) { goPage("health") }
            HubRow("Phone Control", "Accessibility, notification, call, driving", grouped = true, last = false) { goPage("phone") }
            HubRow("Auto Reply", "Notification assistant ও reply rules", grouped = true, last = false) { nav.navigate("autoreply") { launchSingleTop = true } }
            HubRow("Awareness", "Selective attention, decision log", grouped = true, last = false) { goPage("macros") }
            HubRow("Macros & Skills", "এক কথায় ধাপ, skill store", grouped = true, last = false) { goPage("skills") }
            HubRow("Sub-agents", "ভূমিকা-ভিত্তিক সহকারী ও custom provider", grouped = true, last = false) { goPage("subagents") }
            HubRow("Support Mode", "Business-এর জন্য auto-reply", grouped = true, last = false) { goPage("support") }
            HubRow("Connectors", "GitHub, Notion, Telegram আরো", grouped = true, last = false) { goPage("connectors") }
            HubRow("Coding / Website / Termux", "Project বানানো, publish, command", grouped = true, last = false) { goPage("coding") }
            HubRow("Marketing / Leads / Markets", "Content calendar, lead, দাম", grouped = true, last = false) { goPage("marketing") }
            HubRow("Backup & Restore", "Memories, notes, tasks, settings ফাইলে", grouped = true, last = true) { goPage("backup") }
            }
            }
            "sec_speech" -> {
            HubSection("SPEECH & COGNITION")
            val secShape = RoundedCornerShape(14.dp)
            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(secShape)
                .background(SetCard).border(1.dp, SetLine, secShape)) {
            HubRow("Voice & Speech", "Neural engine, language ও wake detection", grouped = true, last = false) { goPage("voice") }
            HubRow("Soul Persona", "Voice identity ও personality style", grouped = true, last = false) { nav.navigate("soul") { launchSingleTop = true } }
            HubRow("Memory Core", "Preferences, habits ও context facts", grouped = true, last = false) { nav.navigate("memory") { launchSingleTop = true } }
            HubRow("Gemini API Key", "Intelligence keys ও test", grouped = true, last = true) { goPage("keys") }
            }
            }
            "sec_tools" -> {
            HubSection("TOOLS & AGENTS")
            val secShape = RoundedCornerShape(14.dp)
            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(secShape)
                .background(SetCard).border(1.dp, SetLine, secShape)) {
            HubRow("Today Headlines", "Latest news, saved stories", grouped = true, last = false) { nav.navigate("headlines") { launchSingleTop = true } }
            HubRow("Browser Agent", "Hands-free web tasks", grouped = true, last = false) { nav.navigate("browser") { launchSingleTop = true } }
            HubRow("Routines", "Scheduled voice ও phone actions", grouped = true, last = false) { nav.navigate("routines") { launchSingleTop = true } }
            HubRow("Aliases", "Apps ও contacts-এর নিজের নাম", grouped = true, last = false) { nav.navigate("aliases") { launchSingleTop = true } }
            HubRow("Web Search", "Live search ও news grounding", grouped = true, last = false) { nav.navigate("search") { launchSingleTop = true } }
            HubRow("World Monitor", "Live world ও news overview", grouped = true, last = false) { nav.navigate("world") { launchSingleTop = true } }
            HubRow("Ledger", "Income, expenses ও balance", grouped = true, last = false) { nav.navigate("ledger") { launchSingleTop = true } }
            HubRow("Invoice", "Receivables ও unpaid bills", grouped = true, last = false) { nav.navigate("invoice") { launchSingleTop = true } }
            HubRow("Voice History", "আগের voice conversations", grouped = true, last = true) { nav.navigate("voicehistory") { launchSingleTop = true } }
            }
            }
            "sec_account" -> {
            HubSection("ACCOUNT & SYSTEM")
            val secShape = RoundedCornerShape(14.dp)
            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(secShape)
                .background(SetCard).border(1.dp, SetLine, secShape)) {
            HubRow("Google Account", if (acctEmail != null) "Signed in: $acctEmail" else "Sign in to sync & personalize", grouped = true, last = false) { goPage("account") }
            HubRow("About & Updates", "Version $versionName", grouped = true, last = true) { goPage("about") }
            }
            }
            "hub" -> {
            if (searchOpen) {
                val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                HudTextField(query, { query = it }, Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = true, search = true, placeholder = { Text("Settings খুঁজুন") })
                Spacer(Modifier.height(4.dp))
            }
            val groups: List<Pair<String, List<Triple<String, String, () -> Unit>>>> = listOf(
                "ACCOUNT" to listOf(
                    Triple("Google Account", if (acctEmail != null) "Signed in: $acctEmail" else "Sign in to sync & personalize") { goPage("account") },
                    Triple("Gemini API Key", "Intelligence keys ও test") { goPage("keys") },
                ),
                "ASSISTANT" to listOf(
                    Triple("Soul Persona", "Voice identity ও personality style") { nav.navigate("soul") { launchSingleTop = true } },
                    Triple("Voice & Speech", "Neural engine, language ও wake detection") { goPage("voice") },
                    Triple("Macros & Skills", "এক কথায় ধাপ, skill store") { goPage("skills") },
                    Triple("Sub-agents", "ভূমিকা-ভিত্তিক সহকারী ও custom provider") { goPage("subagents") },
                ),
                "কাজ ও মেসেজ" to listOf(
                    Triple("Auto Reply", "Notification assistant ও reply rules") { nav.navigate("autoreply") { launchSingleTop = true } },
                    Triple("Support Mode", "Business-এর জন্য auto-reply") { goPage("support") },
                    Triple("Event Triggers", "নিজে থেকে কী জানাবে") { goPage("triggers") },
                    Triple("Routines", "Scheduled voice ও phone actions") { nav.navigate("routines") { launchSingleTop = true } },
                    Triple("Marketing / Leads / Markets", "Content calendar, lead, দাম") { goPage("marketing") },
                ),
                "যুক্ত ACCOUNT" to listOf(
                    Triple("Connectors", "GitHub, Notion, Telegram আরো") { goPage("connectors") },
                ),
                "PRIVACY ও নিরাপত্তা" to listOf(
                    Triple("Face Lock & Safety", "App lock, Find Phone, SOS, কে চেষ্টা করেছে") { goPage("facelock") },
                    Triple("Voice Guardian", "শুধু তোমার গলার জবাব দেবে") { goPage("voiceguardian") },
                    Triple("Faces", "তোমাকে আর তোমার লোকদের চিনবে, শুধু এই ফোনে") { goPage("faces") },
                    Triple("Permissions", "Nova-র features-এর জন্য দরকারি access") { nav.navigate("permissions") { launchSingleTop = true } },
                ),
                "স্মৃতি ও DATA" to listOf(
                    Triple("Memory Core", "Preferences, habits ও context facts") { nav.navigate("memory") { launchSingleTop = true } },
                    Triple("Voice History", "আগের voice conversations") { nav.navigate("voicehistory") { launchSingleTop = true } },
                    Triple("Backup & Restore", "Memories, notes, tasks, settings ফাইলে") { goPage("backup") },
                ),
                "TOOLS" to listOf(
                    Triple("Browser Agent", "Hands-free web tasks") { nav.navigate("browser") { launchSingleTop = true } },
                    Triple("Web Search", "Live search ও news grounding") { nav.navigate("search") { launchSingleTop = true } },
                    Triple("Today Headlines", "Latest news, saved stories") { nav.navigate("headlines") { launchSingleTop = true } },
                    Triple("World Monitor", "Live world ও news overview") { nav.navigate("world") { launchSingleTop = true } },
                    Triple("Coding / Website / Termux", "Project বানানো, publish, command") { goPage("coding") },
                    Triple("Aliases", "Apps ও contacts-এর নিজের নাম") { nav.navigate("aliases") { launchSingleTop = true } },
                    Triple("Ledger", "Income, expenses ও balance") { nav.navigate("ledger") { launchSingleTop = true } },
                    Triple("Invoice", "Receivables ও unpaid bills") { nav.navigate("invoice") { launchSingleTop = true } },
                ),
                "SYSTEM" to listOf(
                    Triple("Phone Control", "Accessibility, notification, call, driving") { goPage("phone") },
                    Triple("Awareness", "Selective attention, decision log") { goPage("macros") },
                    Triple("Health Check", "Wake/accessibility কেন চলছে না — কারণ ও fix") { goPage("health") },
                    Triple("About & Updates", "Version $versionName") { goPage("about") },
                ),
            )
            val keywords = mapOf(
                "Voice & Speech" to "wake clap language voice speech orb ভাষা গলা ডাক তালি",
                "Gemini API Key" to "key api model live voice feed",
                "Phone Control" to "accessibility notification call driving announce কল গাড়ি",
                "Health Check" to "wake accessibility battery autostart payment health",
                "Backup & Restore" to "backup restore export import memory",
                "Voice Guardian" to "voice guardian speaker গলা কণ্ঠ enroll model",
                "Faces" to "face chehre মুখ পরিবার বন্ধু enroll live test",
                "Face Lock & Safety" to "app lock find phone sos intruder পাহারা মুখ লক",
                "Sub-agents" to "sub agent researcher writer coder planner critic provider",
                "Connectors" to "github telegram drive gmail notion todoist vercel token",
                "Google Account" to "account sync login google",
                "About & Updates" to "about update version",
            )
            val q = query.trim().lowercase()
            var found = false
            groups.forEach { (name, items) ->
                val shownRows = items.filter { (t, sub, _) ->
                    q.isEmpty() || q in t.lowercase() || q in sub.lowercase() || q in keywords[t].orEmpty() }
                if (shownRows.isNotEmpty()) {
                    found = true
                    HubSection(name)
                    val shape = RoundedCornerShape(20.dp)
                    Column(Modifier.fillMaxWidth().clip(shape).background(SetCard).border(1.dp, SetLine, shape)) {
                        shownRows.forEachIndexed { i, (t, sub, go) ->
                            HubRow(t, sub, grouped = true, last = i == shownRows.lastIndex, onClick = go)
                        }
                    }
                }
            }
            if (!found) Text("কিছু পাওয়া যায়নি", color = Dim, fontSize = 12.sp,
                modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(12.dp))
            }
        }
    }
    }
    }
    }
}

@Composable
private fun HealthRow(item: com.novaai.app.health.Health.Item, onFix: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(shape).background(SetCard)
        .border(1.dp, if (item.ok) SetLine else Red, shape).padding(12.dp)) {
        Text((if (item.ok) "✓ " else "✗ ") + item.title,
            color = if (item.ok) Green else Red, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(item.detail, color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        if (!item.ok && item.fix.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            HudButton("Fix খুলুন", color = Orange) { onFix() }
        }
    }
}

@Composable
private fun MayaCard(title: String, desc: String, content: @Composable () -> Unit) {
    com.novaai.app.ui.components.MCard {
        com.novaai.app.ui.components.MHeader(iconFor(title), title, desc)
        content()
    }
}

@Composable
private fun HubSection(title: String) {
    Text(title, color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
}

/** Archer-এর SettingsHubRow: শিরোনাম + ছোট বর্ণনা + ডানে › */
@Composable
private fun HubRow(title: String, subtitle: String, grouped: Boolean = false, last: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column {
    Row(
        if (grouped) Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp)
        else Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(shape).background(SetCard)
            .border(1.dp, SetLine, shape).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = when (title) {
            "Voice & Speech" -> "🎙"; "Soul Persona" -> "✦"; "Memory Core" -> "💡"
            "System Permissions" -> "🛡"; "Gemini API Key" -> "🔑"; "Awareness" -> "👁"
            "Phone Control" -> "📱"; "Auto Reply" -> "↩"; "Browser Agent" -> "🌐"
            "Routines" -> "⏰"; "Aliases" -> "🏷"; "Web Search" -> "🔍"
            "World Monitor" -> "🌍"; "Ledger" -> "📒"; "Invoice" -> "🧾"
            "Voice History" -> "🎧"; "Google Account" -> "G"
            "Faces" -> "🙂"; "Face Lock & Safety" -> "🔒"; "Sub-agents" -> "🧠"; "Connectors" -> "🔌"
            "Find Phone" -> "📍"; "Emergency SOS" -> "🆘"; "Screen Lock" -> "🔒"
            "Voice Guardian" -> "🗣"; "Permissions" -> "🛡"; "Event Triggers" -> "⚡"
            "Health Check" -> "❤"; "Macros & Skills" -> "🧩"; "Support Mode" -> "💼"
            "Coding / Website / Termux" -> "💻"; "Marketing / Leads / Markets" -> "📈"; "Backup & Restore" -> "💾"
            "Today Headlines" -> "📰"; "About & Updates" -> "ℹ"
            "SAFETY & ACCESS" -> "🛡"; "SYSTEM" -> "⚙"
            "SPEECH & COGNITION" -> "🎙"; "TOOLS & AGENTS" -> "🧰"; "ACCOUNT & SYSTEM" -> "👤"
            else -> "ⓘ"
        }
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(SetIcon)
            .border(1.dp, SetLine, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Text(icon, color = Cyan, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = Dim, fontSize = 12.sp)
        }
        Text("›", color = Cyan, fontSize = 24.sp, modifier = Modifier.padding(start = 8.dp))
    }
    if (grouped && !last) Box(Modifier.fillMaxWidth().padding(start = 64.dp, end = 14.dp)
        .height(1.dp).background(SetLine))
    }
}

@Composable
private fun SectionTitle(text: String) {
    com.novaai.app.ui.components.MHeader(iconFor(text), text)
}

@Composable
private fun KeyField(label: String, value: String, onChange: (String) -> Unit) {
    HudTextField(
        value, onChange, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(label) }, visualTransformation = PasswordVisualTransformation(),
    )
}

@Composable
private fun ToggleRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    com.novaai.app.ui.components.MToggle(label, "", on, onChange)
}


@Composable
private fun AccountSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var linkedEmail by remember { mutableStateOf(com.novaai.app.data.AccountSync.currentEmail()) }
    var status by remember {
        mutableStateOf(linkedEmail?.let { "Signed in: $it" } ?: "Sign in to sync & personalize")
    }
    var busy by remember { mutableStateOf(false) }
    fun run(block: suspend () -> String) {
        if (busy) return
        busy = true; status = "CONNECTING…"
        scope.launch {
            status = try { block() } catch (e: Exception) { "Sign-in failed: " + (e.message ?: "error") }
            linkedEmail = com.novaai.app.data.AccountSync.currentEmail()
            busy = false
        }
    }
    Text("Google Account\nSign in to sync & personalize. Your API keys stay on this phone and are never uploaded.",
        color = Dim, fontSize = 11.sp)
    Spacer(Modifier.height(8.dp))
    if (linkedEmail == null) {
        HudButton(if (busy) "CONNECTING…" else "G  CONTINUE WITH GOOGLE", Modifier.fillMaxWidth(), Cyan) {
            run { com.novaai.app.data.AccountSync.signInWithGoogle(ctx) }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudButton("SAVE TO ACCOUNT", Modifier.weight(1.4f), Gold) {
                run { com.novaai.app.data.AccountSync.upload(ctx); "Settings saved to your account." }
            }
            HudButton("RESTORE", Modifier.weight(1f), Green) {
                run { com.novaai.app.data.AccountSync.restore(ctx) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudButton("SWITCH ACCOUNT", Modifier.weight(1.4f), Cyan) {
                run {
                    com.novaai.app.data.AccountSync.signOut(ctx)
                    com.novaai.app.data.AccountSync.signInWithGoogle(ctx)
                }
            }
            HudButton("LOGOUT", Modifier.weight(1f), Red) {
                run { com.novaai.app.data.AccountSync.signOut(ctx); "Signed out" }
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Text(status, color = Cyan, fontSize = 12.sp)
}

/** প্রতিটা বিভাগের আলাদা, রঙিন আইকন (শিরোনাম দেখে)। */
private fun iconFor(title: String): String {
    val t = title.uppercase()
    return listOf(
        "LANGUAGE" to "🌐", "LENGTH" to "📏", "WAKE HEALTH" to "💓", "WAKE" to "👏",
        "KEY" to "🔑", "PHONE CONTROL" to "📱", "ACCOUNT" to "👤", "ABOUT" to "ℹ️", "UPDATE" to "⬆️",
        "ACCESSIBILITY" to "♿", "PAYMENT" to "💳", "GUARDIAN" to "🛡️", "TRIGGER" to "⏰",
        "SUPPORT" to "🤝", "MACRO" to "📜", "LOCK" to "🔒", "SOS" to "🆘",
        "CODE CHAT" to "⌨️", "CODING" to "💻", "TERMUX" to "🖥️", "MARKET" to "📈",
        "VOICE" to "🎙️", "MEMORY" to "🧠", "BACKUP" to "💾", "NOTIF" to "🔔", "CAMERA" to "📷",
        "SEARCH" to "🔍", "BROWSER" to "🧭", "REPLY" to "💬",
    ).firstOrNull { it.first in t }?.second ?: "⚙️"
}
