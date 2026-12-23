package com.novaai.app.ui.home

import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import android.app.Activity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.LinearEasing
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.RepeatMode
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.ui.theme.Cyan
import com.novaai.app.ui.theme.Gray
import com.novaai.app.ui.theme.Green
import com.novaai.app.ui.theme.Orange
import com.novaai.app.ui.theme.Red
import com.novaai.app.ui.theme.DeepGreen
import com.novaai.app.ui.theme.PanelAlt
import com.novaai.app.ui.theme.GreenBright
import com.novaai.app.ui.theme.Panel
import com.novaai.app.ui.theme.Line
import com.novaai.app.ui.theme.Dim
import com.novaai.app.ui.theme.Gold
import com.novaai.app.voice.ScreenShareService

/**
 * Home UI design ported from the Archer AI project (HomeDesign.kt + its HomeScreen
 * layout): grid background, HUD top bar, corner-cut buttons, transcript panel,
 * side nodes wired into the avatar circle, headlines/tasks cards.
 * All actions stay NovaAI's own (live voice, camera, share, notes, agent, log).
 */
@Composable
fun HomeScreen(vm: AppViewModel, nav: NavController, onMenu: () -> Unit) {
    val ctx = LocalContext.current
    val tasks by vm.tasks.collectAsState()
    val messages by vm.messages.collectAsState()
    val persona by vm.persona.collectAsState()
    val busy by vm.busy.collectAsState()
    val log by vm.log.collectAsState()
    var showLog by remember { mutableStateOf(false) }
    val liveState by vm.liveState.collectAsState()
    val liveStatus by vm.liveStatus.collectAsState()
    val liveOn = liveStatus == AppViewModel.LiveStatus.CONNECTING ||
        liveStatus == AppViewModel.LiveStatus.LISTENING ||
        liveStatus == AppViewModel.LiveStatus.SPEAKING
    // Archer: START AI-তে মাইক না থাকলে মাইক+কল+ফোন অবস্থা+notification একসঙ্গে চায়, মাইক পেলেই Live।
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants[android.Manifest.permission.RECORD_AUDIO] == true) vm.startLive()
        else Toast.makeText(ctx, "Live voice needs mic permission", Toast.LENGTH_SHORT).show()
    }
    fun launchMicBundle() {
        val perms = mutableListOf(android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.CALL_PHONE, android.Manifest.permission.READ_PHONE_STATE)
        if (android.os.Build.VERSION.SDK_INT >= 33) perms += android.Manifest.permission.POST_NOTIFICATIONS
        micPerm.launch(perms.toTypedArray())
    }
    // Archer: HOME-এ প্রথম এলে কল/SMS/কন্টাক্ট/লোকেশন — যেগুলো নেই শুধু সেগুলো একবারে চায়।
    var launchAsked by rememberSaveable { mutableStateOf(false) }
    val launchPerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    LaunchedEffect(Unit) {
        if (!launchAsked) {
            launchAsked = true
            // Archer-এর LU তালিকা (মাইক, কল, কন্টাক্ট, ক্যালেন্ডার, লোকেশন FINE+COARSE, ক্যামেরা, ফোন-স্টেট, কল ধরা, নোটিফিকেশন) + SMS।
            // Android 12+ এ FINE একা চাইলে সিস্টেম অনুরোধটাই উপেক্ষা করে, তাই COARSE সবসময় সাথে।
            val needed = (listOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CALL_PHONE,
                android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.READ_CALENDAR,
                android.Manifest.permission.WRITE_CALENDAR, android.Manifest.permission.ACCESS_FINE_LOCATION,
                android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.CAMERA,
                android.Manifest.permission.READ_PHONE_STATE, android.Manifest.permission.ANSWER_PHONE_CALLS,
                android.Manifest.permission.SEND_SMS) +
                (if (android.os.Build.VERSION.SDK_INT >= 33) listOf(android.Manifest.permission.POST_NOTIFICATIONS) else emptyList()))
                .filter { androidx.core.content.ContextCompat.checkSelfPermission(ctx, it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
            if (needed.isNotEmpty()) launchPerms.launch(needed.toTypedArray())
        }
    }
    // START AI = আসল Live সেশন। অবস্থা ViewModel-এ থাকে, তাই পেজ বদলালেও বন্ধ হয় না।
    val active = liveOn
    fun soon(name: String) = Toast.makeText(ctx, name, Toast.LENGTH_SHORT).show()

    fun ensureLive() {
        if (liveOn) return
        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO)
            == android.content.pm.PackageManager.PERMISSION_GRANTED) vm.startLive()
        else launchMicBundle()
    }
    var cameraOn by remember { mutableStateOf(false) } // process মরলে camera আসলে বন্ধই থাকে
    var camMinimized by rememberSaveable { mutableStateOf(false) }
    var frontCam by rememberSaveable { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(ScreenShareService.running) }
    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) {
            if (sharing) { ScreenShareService.stop(ctx); sharing = false }
            camMinimized = false; cameraOn = true; ensureLive()
        } else Toast.makeText(ctx, "Needs camera permission", Toast.LENGTH_SHORT).show()
    }
    // notification থেকে share বন্ধ করলেও UI যাতে সত্যি অবস্থা দেখায়।
    LaunchedEffect(Unit) {
        while (true) {
            val nowSharing = ScreenShareService.running
            if (sharing != nowSharing) sharing = nowSharing
            kotlinx.coroutines.delay(1000)
        }
    }
    val projLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        if (r.resultCode == Activity.RESULT_OK && d != null) { cameraOn = false; ScreenShareService.start(ctx, r.resultCode, d); sharing = true; ensureLive() }
    }
    fun startShare() = projLauncher.launch(ctx.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
    val micForShare = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startShare() else Toast.makeText(ctx, "Needs mic permission", Toast.LENGTH_SHORT).show()
    }
    // Archer logic: AI runs in a foreground service; navigating to another page must NOT stop it.
    LaunchedEffect(cameraOn, sharing) {
        com.novaai.app.voice.FrameBus.visionActive = cameraOn || sharing
    }
    // Tool থেকে live camera খোলার অনুরোধ ("লাইভ ক্যামেরা ওপেন করো", "সেলফি তোলো")
    val cameraRequest by com.novaai.app.voice.FrameBus.cameraRequest.collectAsState()
    LaunchedEffect(cameraRequest) {
        val req = cameraRequest ?: return@LaunchedEffect
        frontCam = req.front
        camMinimized = false
        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA)
            == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            cameraOn = true
            ensureLive()
        } else camPerm.launch(android.Manifest.permission.CAMERA)
        com.novaai.app.voice.FrameBus.cameraRequest.value = null
    }
    LaunchedEffect(liveStatus) {
        if (liveStatus == AppViewModel.LiveStatus.OFF || liveStatus == AppViewModel.LiveStatus.ERROR) {
            cameraOn = false
            if (ScreenShareService.running) ScreenShareService.stop(ctx)
            sharing = false
        }
    }
    val wake by com.novaai.app.voice.WakeBus.request.collectAsState()
    LaunchedEffect(wake) {
        if (wake) {
            com.novaai.app.voice.WakeBus.request.value = false
            com.novaai.app.health.WakeHealth.recordWake(ctx)
            if (!liveOn) {
                if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) vm.startLive(greet = true)
                else launchMicBundle()
            }
        }
    }
    var showNews by remember { mutableStateOf(false) }
    val headlines by vm.headlines.collectAsState()
    val newsState by vm.headlinesState.collectAsState()

    val lang by vm.lang.collectAsState()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (r.resultCode == Activity.RESULT_OK && text != null) vm.send(text)
    }
    fun listen() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (lang == "en") "en-US" else "bn-BD")
            putExtra(RecognizerIntent.EXTRA_PROMPT, if (lang == "en") "Speak…" else "বলুন…")
        }
        try { launcher.launch(i) } catch (e: ActivityNotFoundException) {
            Toast.makeText(ctx, "No speech recognition on this phone", Toast.LENGTH_SHORT).show()
        }
    }

    val lastModel = messages.lastOrNull { it.role == "model" }?.content ?: "—"
    val lastUser = messages.lastOrNull { it.role == "user" }?.content ?: "—"
    val open = tasks.filter { !it.done }
    val orange = Color(0xFFFF9800)
    val grayNode = Color(0xFFECEFF1)
    val soulGreen = Green
    val avatarName = when (persona) {
        "female" -> "Female"
        "male" -> "Male"
        else -> "Orb"
    }

    val insetDensity = LocalDensity.current
    val statusBarPx = maxOf(
        WindowInsets.statusBars.getTop(insetDensity),
        WindowInsets.displayCutout.getTop(insetDensity),
    ).toFloat()

    Box(modifier = Modifier.fillMaxSize()) {
        HudGridBackground()
        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding()
        ) {
            HomeTopBar(ctx, statusBarPx, onMenu) { nav.navigate("log") { launchSingleTop = true } }
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(8.dp))
                CameraShareRow(cameraOn, sharing, frontCam, ctx,
                    setCamera = { if (it) camMinimized = false; cameraOn = it }, setSharing = { sharing = it },
                    ensureLive = { ensureLive() }, startShare = { startShare() },
                    launchCamPerm = { camPerm.launch(android.Manifest.permission.CAMERA) },
                    launchMicForShare = { micForShare.launch(android.Manifest.permission.RECORD_AUDIO) })
                val camExpanded = cameraOn && !camMinimized
                TranscriptCard(if (camExpanded) Modifier.weight(1f) else Modifier, cameraOn, camMinimized, frontCam, busy, lastModel, lastUser,
                    setFront = { frontCam = it }, setCamera = { if (it) camMinimized = false; cameraOn = it }, setMinimized = { camMinimized = it })
                CameraCaption(camExpanded, lastUser, lastModel) { camMinimized = true }
                if (!camExpanded) OrbSection(vm, nav, ctx, persona, avatarName, active, liveOn, busy,
                    orange, soulGreen, grayNode, ensureLive = { ensureLive() },
                    launchMicPerm = { launchMicBundle() })
                if (!camExpanded) Spacer(Modifier.weight(1f))
                LiveTasksFixed(liveOn, camExpanded, liveState, active, open.size)
                Spacer(Modifier.height(10.dp))
                HeadlinesTasksRow(nav, headlines, newsState, tasks, open)
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // Archer-style ✅ confirmation banner (task done in another app, back home).
    val confirmation by vm.confirmation.collectAsState()
    if (confirmation.isNotBlank()) {
        Box(modifier = Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
            Row(
                modifier = Modifier.padding(top = 56.dp, start = 14.dp, end = 14.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0C2415))
                    .border(1.dp, Green.copy(alpha = 0.8f), RoundedCornerShape(12.dp))
                    .clickable { vm.clearConfirmation() }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("✅", fontSize = 13.sp)
                Spacer(Modifier.width(7.dp))
                Text(confirmation, color = Color.White, fontSize = 12.5.sp, maxLines = 2)
            }
        }
    }

    // চলমান tool card (Archer OrbToolCard)
    val toolStatus by vm.toolStatus.collectAsState()
    if (toolStatus.isNotBlank()) {
        Box(modifier = Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
            Row(
                modifier = Modifier.padding(top = 104.dp, start = 14.dp, end = 14.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Panel)
                    .border(1.dp, Cyan.copy(alpha = 0.8f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("⚙", color = Cyan, fontSize = 13.sp)
                Spacer(Modifier.width(7.dp))
                Text(toolStatus, color = Color.White, fontSize = 12.5.sp, maxLines = 1)
            }
        }
    }
    // Update banner (Archer UpdateBanner: Available/notes)
    val updateManifest by vm.updateManifest.collectAsState()
    LaunchedEffect(Unit) { vm.checkUpdateBanner() }
    updateManifest?.let { m ->
        Box(modifier = Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier.padding(top = 56.dp, start = 14.dp, end = 14.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Panel)
                    .border(1.dp, Green.copy(alpha = 0.8f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Text("Update available: ${m.versionName.ifBlank { m.versionCode.toString() }}",
                    color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                if (m.notes.isNotBlank()) Text(m.notes, color = Dim, fontSize = 12.sp, maxLines = 4)
                Row {
                    Text("Install", color = Green, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { vm.installUpdate() }.padding(6.dp))
                    Text("Later", color = Gray, fontSize = 13.sp,
                        modifier = Modifier.clickable { vm.dismissUpdateBanner() }.padding(6.dp))
                }
            }
        }
    }
    // System setup checklist (Archer SystemSetupDialog)
    val apiKey by vm.apiKey.collectAsState()
    var setupDismissed by rememberSaveable { mutableStateOf(false) }
    val setupMissing = remember(apiKey) {
        val list = mutableListOf<String>()
        fun granted(perm: String) = androidx.core.content.ContextCompat.checkSelfPermission(ctx, perm) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (apiKey.isBlank()) list += "Gemini API key (Settings → Gemini Intelligence Keys)"
        if (!granted(android.Manifest.permission.RECORD_AUDIO)) list += "Microphone permission"
        if (!granted(android.Manifest.permission.CAMERA)) list += "Camera permission"
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            !granted(android.Manifest.permission.POST_NOTIFICATIONS)) list += "Notification permission"
        val acc = android.provider.Settings.Secure.getString(ctx.contentResolver,
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        if (!acc.contains(ctx.packageName)) list += "Accessibility (Phone Control)"
        if (!android.provider.Settings.canDrawOverlays(ctx)) list += "Display over other apps (floating orb)"
        val notif = android.provider.Settings.Secure.getString(ctx.contentResolver,
            "enabled_notification_listeners") ?: ""
        if (!notif.contains(ctx.packageName)) list += "Notification access (Auto Reply)"
        list
    }
    if (!setupDismissed && setupMissing.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { setupDismissed = true },
            title = { Text("System Setup") },
            text = {
                Column {
                    Text("বাকি আছে:", fontSize = 13.sp)
                    setupMissing.forEach { Text("•  $it", fontSize = 13.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    setupDismissed = true
                    nav.navigate("permissions") { launchSingleTop = true }
                }) { Text("Open Permissions") }
            },
            dismissButton = {
                TextButton(onClick = { setupDismissed = true }) { Text("Later") }
            },
        )
    }
    // Auto-start voice (Archer autoStartVoice)
    val autoStart by vm.autoStartVoice.collectAsState()
    LaunchedEffect(autoStart) {
        if (autoStart && !liveOn &&
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO)
            == android.content.pm.PackageManager.PERMISSION_GRANTED) vm.startLive()
    }

    HomeDialogs(showNews, showLog, headlines, newsState, log, vm, ctx,
        onCloseNews = { showNews = false }, onCloseLog = { showLog = false })
}


@Composable
private fun HomeTopBar(ctx: android.content.Context, statusBarPx: Float, onMenu: () -> Unit, onLog: () -> Unit) {
            // ── Top bar: menu | robot + NOVA AI | battery | LOG ──
            Row(
                modifier = Modifier.fillMaxWidth().height(48.dp)
                    .drawBehind {
                        drawRect(
                            Color(0xFF0B1A10), Offset(0f, -statusBarPx),
                            Size(size.width, size.height + statusBarPx),
                        )
                        drawLine(
                            DeepGreen, Offset(0f, size.height - 1f),
                            Offset(size.width, size.height - 1f), 2f,
                        )
                    }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(34.dp).clickable { onMenu() },
                    contentAlignment = Alignment.CenterStart,
                ) { HudIcon(HudIconKind.MENU, Green, Modifier.size(24.dp), 1.9f) }
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HudIcon(HudIconKind.ROBOT, Color(0xFFBFF5E0), Modifier.size(18.dp), 1.7f)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "NOVA AI", color = Color.White, fontSize = 14.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, maxLines = 1,
                    )
                }
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF2A1012))
                        .border(1.dp, Red.copy(alpha = 0.8f), RoundedCornerShape(8.dp))
                        .height(28.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HudIcon(HudIconKind.BOLT, Color(0xFFFF6B5A), Modifier.size(12.dp), 2.2f)
                    Spacer(Modifier.width(3.dp))
                    Text(
                        batteryPercent(ctx).toString() + "%",
                        color = Color(0xFFFF6B5A), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF0C2415))
                        .border(1.dp, Green.copy(alpha = 0.8f), RoundedCornerShape(8.dp))
                        .clickable { onLog() }
                        .height(28.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HudIcon(HudIconKind.BUG, Green, Modifier.size(13.dp), 2f)
                    Spacer(Modifier.width(4.dp))
                    Text("LOG", color = Green, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.CameraShareRow(
    cameraOn: Boolean, sharing: Boolean, frontCam: Boolean, ctx: android.content.Context,
    setCamera: (Boolean) -> Unit, setSharing: (Boolean) -> Unit,
    ensureLive: () -> Unit, startShare: () -> Unit, launchCamPerm: () -> Unit, launchMicForShare: () -> Unit,
) {
                // ── LIVE CAMERA / SHARE SCREEN ──
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                ) {
                    HudWideButton(HudIconKind.CAMERA, if (cameraOn) "STOP CAMERA" else "LIVE CAMERA", Modifier.weight(1f), active = cameraOn) {
                        if (cameraOn) { setCamera(false) } // camera বন্ধ হলেও কথা চলবে
                        else if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA)
                            == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            if (sharing) { ScreenShareService.stop(ctx); setSharing(false) }
                            setCamera(true); ensureLive()
                        }
                        else launchCamPerm()
                    }
                    HudWideButton(HudIconKind.SCREEN, "SHARE SCREEN", Modifier.weight(1f), active = sharing) {
                        if (sharing) { ScreenShareService.stop(ctx); setSharing(false) }
                        else if (!android.provider.Settings.canDrawOverlays(ctx)) {
                            Toast.makeText(ctx, "Allow display over other apps for the floating popup, then tap SHARE SCREEN again", Toast.LENGTH_LONG).show()
                            runCatching {
                                ctx.startActivity(
                                    Intent(
                                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        android.net.Uri.parse("package:" + ctx.packageName),
                                    )
                                )
                            }
                        }
                        else if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO)
                            == android.content.pm.PackageManager.PERMISSION_GRANTED) startShare()
                        else launchMicForShare()
                    }
                }
                if (cameraOn) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (frontCam) "Front camera is live. Tap SWITCH to change lenses." else "Back camera is live. Tap SWITCH to change lenses.",
                        color = Gray, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    )
                }
                Spacer(Modifier.height(14.dp))
}

/** শুধু পুরো লাইন দেখায়: উপরে বা নীচে কোনো লাইন আধখানা থাকে না। */
@Composable
private fun WholeLines(text: String, color: Color, align: TextAlign, scroll: androidx.compose.foundation.ScrollState, modifier: Modifier) {
    val style = androidx.compose.material3.LocalTextStyle.current.merge(
        androidx.compose.ui.text.TextStyle(color = color, fontSize = 12.sp, lineHeight = 19.sp, textAlign = align))
    // বাংলা ৫টি লাইন আসলে যত উঁচু হয়, বক্স ঠিক ততটাই (অনুমান নয়, মেপে)।
    val five = androidx.compose.ui.text.rememberTextMeasurer().measure("কি\nকি\nকি\nকি\nকি", style).size.height
    val height = with(androidx.compose.ui.platform.LocalDensity.current) { five.toDp() }
    // হাতে স্ক্রল করে ছাড়লে পুরো লাইনে গিয়ে থামে।
    LaunchedEffect(scroll.isScrollInProgress) {
        val line = five / 5f
        if (!scroll.isScrollInProgress && scroll.value < scroll.maxValue)
            scroll.animateScrollTo((Math.round(scroll.value / line) * line).toInt())
    }
    Column(modifier.fillMaxWidth().height(height).verticalScroll(scroll)) {
        Text(text, style = style, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun TranscriptCard(
    modifier: Modifier, cameraOn: Boolean, camMinimized: Boolean, frontCam: Boolean,
    busy: Boolean, lastModel: String, lastUser: String,
    setFront: (Boolean) -> Unit, setCamera: (Boolean) -> Unit, setMinimized: (Boolean) -> Unit,
) {
                // ── TRANSCRIPT: last Nova line left, last user line right ──
                val camPanelScroll = rememberScrollState()
                val camExpanded = cameraOn && !camMinimized
                val aiScroll = rememberScrollState()
                val userScroll = rememberScrollState()
                LaunchedEffect(lastModel, aiScroll.maxValue) { aiScroll.scrollTo(aiScroll.maxValue) }
                LaunchedEffect(lastUser, userScroll.maxValue) { userScroll.scrollTo(userScroll.maxValue) }
                Column(
                    modifier = modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp)).background(HudPanel)
                        .border(1.dp, HudBorder, RoundedCornerShape(12.dp))
                        
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        "TRANSCRIPT", color = Color.White, fontSize = 10.sp, lineHeight = 13.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp,
                    )
                    Spacer(Modifier.height(2.dp))
                    if (cameraOn && !camMinimized) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(if (frontCam) "FRONT CAMERA" else "REAR CAMERA", color = Color.White,
                                fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("1:1", color = HudCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(14.dp))
                            Text("SWITCH", color = Green, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { setFront(!frontCam) }.padding(4.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("STOP", color = Red, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { setCamera(false) }.padding(4.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        Box(modifier = Modifier.fillMaxWidth().weight(1f)
                            .clip(RoundedCornerShape(16.dp)).clickable { setMinimized(true) }) {
                            CameraPreview(frontCam, Modifier.fillMaxSize())
                        }
                    } else if (cameraOn && camMinimized) {
                        Text("Live camera minimized — tap to expand", color = HudCyan, fontSize = 12.sp,
                            modifier = Modifier.clickable { setMinimized(false) }.padding(4.dp))
                        Box(Modifier.size(1.dp)) { CameraPreview(frontCam, Modifier.fillMaxSize()) }
                        Spacer(Modifier.height(8.dp))
                    }
                    if (!cameraOn || camMinimized) Row(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("NOVA", color = Green, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            Spacer(Modifier.height(2.dp))
                            WholeLines(if (busy) "Thinking…" else lastModel, Green, TextAlign.Start, aiScroll, Modifier)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text("YOU", color = Color.White, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            Spacer(Modifier.height(2.dp))
                            WholeLines(lastUser, Color(0xFFB7C9C4), TextAlign.End, userScroll, Modifier)
                        }
                    }
                }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.CameraCaption(
    camExpanded: Boolean, lastUser: String, lastModel: String, onMinimize: () -> Unit,
) {
                if (camExpanded) Spacer(Modifier.height(6.dp)) else Spacer(Modifier.height(21.dp))
                if (camExpanded) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(PanelAlt).border(1.dp, HudBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)) {
                        if (lastUser.isNotBlank()) Text("You: $lastUser", color = Color.White, fontSize = 12.sp, maxLines = 1)
                        if (lastModel.isNotBlank()) Text("Nova: $lastModel", color = Green, fontSize = 12.sp, maxLines = 1)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("Live camera preview (Tap to minimize)", color = Gray, fontSize = 11.sp,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                            .clickable { onMinimize() }.padding(horizontal = 16.dp, vertical = 8.dp))
                }
}

@Composable
private fun OrbSection(
    vm: AppViewModel, nav: NavController, ctx: android.content.Context, persona: String,
    avatarName: String, active: Boolean, liveOn: Boolean, busy: Boolean,
    orange: Color, soulGreen: Color, grayNode: Color,
    ensureLive: () -> Unit, launchMicPerm: () -> Unit,
) {
                // ── Orb / Female / Male toggle (right) ──
                Row(
                    modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Row(
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF0A1A1E))
                            .border(1.dp, HudBorder, RoundedCornerShape(8.dp))
                            .padding(2.dp),
                    ) {
                        for ((id, label) in listOf("orb" to "Orb", "female" to "Female", "male" to "Male")) {
                            val selected = persona == id
                            Box(
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) Color(0xFF0E4A5B) else Color.Transparent)
                                    .clickable { vm.setPersona(id) }
                                    .padding(horizontal = 11.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    label, color = if (selected) HudCyan else HudDim,
                                    fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
                // ── Side nodes wired into the avatar circle ──
                BoxWithConstraints(modifier = Modifier.fillMaxWidth().height(212.dp)) {
                    val nodeW = 111.dp
                    val orb = 208.dp
                    WireFlowCanvas(listOf(HudCyan, orange, soulGreen, grayNode))
                    Column(
                        modifier = Modifier.align(Alignment.CenterStart).width(nodeW),
                        verticalArrangement = Arrangement.spacedBy(11.dp),
                    ) {
                        SideNode(HudIconKind.BULB, "MEMORY", HudCyan, Modifier.fillMaxWidth()) { nav.navigate("memory") { launchSingleTop = true } }
                        SideNode(HudIconKind.CHAT, "CHAT", orange, Modifier.fillMaxWidth()) { nav.navigate("chat") { launchSingleTop = true } }
                        SideNode(HudIconKind.MEDITATE, "SOUL", soulGreen, Modifier.fillMaxWidth()) { nav.navigate("soul") { launchSingleTop = true } }
                        SideNode(HudIconKind.GEAR, "SETTING", grayNode, Modifier.fillMaxWidth()) { nav.navigate("settings") { launchSingleTop = true } }
                    }
                    AvatarFigure(
                        avatar = avatarName, active = active || liveOn || busy, avatarScale = 1.18f,
                        modifier = Modifier.align(Alignment.CenterEnd).offset(x = 10.dp).size(orb).clickable { nav.navigate("consciousness") { launchSingleTop = true } },
                    )
                }
                Spacer(Modifier.height(10.dp))
                // ── START AI + mic ──
                Row(
                    modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Archer-এর আলাদা HUD বাটন (STOP AI-এর বামে সবুজ গোল): ভাসমান প্যানেল অন/অফ
                    var hudOn by androidx.compose.runtime.remember {
                        androidx.compose.runtime.mutableStateOf(
                            com.novaai.app.overlay.OrbOverlayService.enabled(ctx)) }
                    Box(
                        modifier = Modifier.size(32.dp).clip(CircleShape)
                            .background(Color(0xFF051A12))
                            .border(1.2.dp, if (hudOn) GreenBright else Cyan, CircleShape)
                            .clickable {
                                if (hudOn) {
                                    com.novaai.app.overlay.OrbOverlayService.setEnabled(ctx, false)
                                    com.novaai.app.overlay.OrbOverlayService.stop(ctx); hudOn = false
                                } else if (android.provider.Settings.canDrawOverlays(ctx)) {
                                    com.novaai.app.overlay.OrbOverlayService.setEnabled(ctx, true)
                                    hudOn = true // Live চালু হলেই floating আসবে; Live বন্ধ থাকলে নয়
                                    val started = com.novaai.app.overlay.OrbOverlayService.start(ctx)
                                    if (started) {
                                        var c: android.content.Context? = ctx
                                        while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
                                        (c as? android.app.Activity)?.moveTaskToBack(true)
                                    }
                                } else {
                                    runCatching { ctx.startActivity(android.content.Intent(
                                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        android.net.Uri.parse("package:" + ctx.packageName))) }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        HudIcon(HudIconKind.PIP, if (hudOn) GreenBright else Cyan, Modifier.size(15.dp), 2f)
                    }
                    Spacer(Modifier.width(10.dp))
                    // Archer স্ক্রিনশটের মতো কাটা-কোণা বাটন: STOP লাল, START সবুজ।
                    val accent = if (active) Red else Cyan
                    val cutBtn = ArcherCutShape
                    Row(
                        modifier = Modifier.width(108.dp).height(32.dp).clip(cutBtn)
                            .background(PanelAlt)
                            .border(1.2.dp, accent, cutBtn)
                            .clickable { if (liveOn) vm.stopLive() else ensureLive() }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(accent))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (active) "STOP AI" else "START AI",
                            color = Color.White, fontSize = 12.sp,
                            fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1, softWrap = false,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    val micMuted by vm.micMuted.collectAsState()
                    Box(
                        modifier = Modifier.size(32.dp).clip(CircleShape)
                            .background(Color(0xFF051A12))
                            .border(1.2.dp, if (micMuted) Red else GreenBright, CircleShape)
                            .clickable {
                                // sources-এর মতো: Live চললে মাইক বাটন mute/unmute, বন্ধ থাকলে চালু করে।
                                if (liveOn) vm.toggleMute()
                                else if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO)
                                    == android.content.pm.PackageManager.PERMISSION_GRANTED) vm.startLive()
                                else launchMicPerm()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        HudIcon(
                            if (micMuted) HudIconKind.MIC_OFF else HudIconKind.MIC,
                            if (micMuted) Red else GreenBright, Modifier.size(15.dp), 2f,
                        )
                    }
                }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.LiveTasksFixed(
    liveOn: Boolean, camExpanded: Boolean, liveState: String, active: Boolean, openCount: Int,
) {
                // জায়গা সবসময় ফিক্স (দুই লাইন, বাঁয়ে সাজানো): উপরে ● LIVE/এরর,
                // তার নিচে বাম সাইডে Tasks Open চিপ — user-এর মার্ক করা পজিশন।
                // উচ্চতা সবসময় একই, তাই START AI-তে পেজ নড়বে না; transcript
                // কার্ড weight দিয়ে বাকি জায়গা নেয়, bottom cards নিচে fixed থাকে।
                Column(
                    modifier = Modifier.fillMaxWidth().height(62.dp).padding(top = 4.dp, start = 4.dp, end = 4.dp),
                    horizontalAlignment = Alignment.Start,
                ) {
                    Box(modifier = Modifier.height(18.dp), contentAlignment = Alignment.CenterStart) {
                        if (liveOn && !camExpanded) {
                            val dotAlpha by rememberInfiniteTransition(label = "live-dot").animateFloat(
                                initialValue = 0.25f, targetValue = 1f,
                                animationSpec = infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse),
                                label = "live-dot-alpha",
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Green.copy(alpha = dotAlpha)))
                                Spacer(Modifier.width(6.dp))
                                Text("LIVE", color = Green, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    letterSpacing = 2.sp, maxLines = 1)
                            }
                        } else if (liveState.isNotEmpty() && !camExpanded) {
                            Text(liveState, color = Red, fontSize = 11.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(modifier = Modifier.height(32.dp), contentAlignment = Alignment.CenterStart) {
                        if (active && openCount > 0) {
                            // Archer v2 কোডের মাপ: corner 16dp, bg #252525 alpha 0.88,
                            // border 1dp #00C853 alpha 0.45, text 11sp Medium, padding 12x6।
                            val pill = RoundedCornerShape(16.dp)
                            Box(
                                modifier = Modifier.clip(pill).background(Color(0xFF252525).copy(alpha = 0.88f))
                                    .border(1.5.dp, Color(0xFF00C853).copy(alpha = 0.8f), pill)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "✅ ${openCount} Tasks Open", color = Color.White, fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium, maxLines = 1,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                )
                            }
                        }
                    }
                }
}

@Composable
private fun HeadlinesTasksRow(
    nav: NavController, headlines: List<com.novaai.app.data.Headline>, newsState: String,
    tasks: List<com.novaai.app.data.TaskEntity>, open: List<com.novaai.app.data.TaskEntity>,
) {
                // ── TODAY HEADLINES + TODAY TASKS ──
                // কার্ডে ঠিক ৩ লাইনের জায়গা; নীচের কিনারা ব্যাকগ্রাউন্ডের দাগে বসে।
                val density = androidx.compose.ui.platform.LocalDensity.current
                val cardHeight = with(density) { 62.dp + 63.sp.toDp() }
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(cardHeight)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight()
                            .clip(RoundedCornerShape(12.dp)).background(HudPanel)
                            .border(1.dp, HudBorder, RoundedCornerShape(12.dp))
                            .clickable { nav.navigate("headlines") { launchSingleTop = true } }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "TODAY HEADLINES", color = Color.White, fontSize = 10.sp,
                                fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp,
                                maxLines = 1, modifier = Modifier.weight(1f),
                            )
                            ChevronChip()
                        }
                        Spacer(Modifier.height(4.dp))
                        if (headlines.isEmpty()) {
                            Text(if (newsState.isNotEmpty() && newsState != "Fetching the latest headlines…") newsState else "No headlines yet",
                                color = Gray, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        headlines.take(3).forEach { h ->
                            Row(
                                modifier = Modifier.fillMaxWidth().height(26.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(modifier = Modifier.width(2.5.dp).height(14.dp).background(HudCyan))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    h.title, color = Color.White, fontSize = 11.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight()
                            .clip(RoundedCornerShape(12.dp)).background(HudPanel)
                            .border(1.dp, HudBorder, RoundedCornerShape(12.dp))
                            .clickable { nav.navigate("tasks") { launchSingleTop = true } }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "TODAY TASKS", color = Color.White, fontSize = 10.sp,
                                fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, maxLines = 1,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "${open.size} left 🔥", color = HudDim, fontSize = 9.sp,
                                maxLines = 1, modifier = Modifier.weight(1f),
                            )
                            ChevronChip()
                        }
                        val doneFraction =
                            if (tasks.isEmpty()) 0f else tasks.count { it.done }.toFloat() / tasks.size
                        Box(
                            modifier = Modifier.padding(vertical = 5.dp).fillMaxWidth().height(3.dp)
                                .clip(RoundedCornerShape(2.dp)).background(Color(0xFF12303A)),
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth(doneFraction.coerceIn(0.02f, 1f)).height(3.dp)
                                    .clip(RoundedCornerShape(2.dp)).background(HudCyan),
                            )
                        }
                        if (open.isEmpty()) Text("Nothing saved yet", color = Gray, fontSize = 11.sp)
                        open.take(3).forEach { t ->
                            Row(
                                modifier = Modifier.fillMaxWidth().height(26.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier.size(9.dp).clip(CircleShape)
                                        .border(1.3.dp, HudCyan, CircleShape),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    com.novaai.app.data.TimeFormat.prettyTaskTitle(t.title), color = Color.White, fontSize = 11.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
    }
}

@Composable
private fun HomeDialogs(
    showNews: Boolean, showLog: Boolean, headlines: List<com.novaai.app.data.Headline>,
    newsState: String, log: List<String>, vm: AppViewModel, ctx: android.content.Context,
    onCloseNews: () -> Unit, onCloseLog: () -> Unit,
) {
    if (showNews) {
        AlertDialog(
            onDismissRequest = { onCloseNews() },
            confirmButton = { TextButton({ onCloseNews() }) { Text("Close") } },
            dismissButton = { TextButton({ vm.refreshHeadlines() }) { Text("Refresh news") } },
            title = { Text("TODAY HEADLINES") },
            text = {
                LazyColumn {
                    if (headlines.isEmpty()) item { Text(newsState) }
                    items(headlines) { h ->
                        Text(h.title, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().clickable {
                            if (h.link.startsWith("https://")) runCatching {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(h.link)))
                            }
                        }.padding(vertical = 8.dp))
                    }
                }
            }
        )
    }

    if (showLog) {
        AlertDialog(
            onDismissRequest = { onCloseLog() },
            confirmButton = { TextButton({ onCloseLog() }) { Text("OK") } },
            title = { Text("LOG") },
            text = { Text(if (log.isEmpty()) "Empty" else log.takeLast(15).joinToString("\n"), fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
        )
    }
}

@Composable
private fun ChevronChip() {
    Box(
        modifier = Modifier.size(20.dp).clip(CircleShape).border(1.dp, HudBorder, CircleShape),
        contentAlignment = Alignment.Center,
    ) { HudIcon(HudIconKind.CHEVRON, HudDim, Modifier.size(11.dp), 2.4f) }
}

private fun batteryPercent(context: android.content.Context): Int {
    val intent = context.registerReceiver(
        null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED),
    )
    val level = intent?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
    return if (level >= 0) level * 100 / scale else 0
}

/** Archer v2 orb-flow: dash প্রবাহ + আলোর ডট বাটন থেকে avatar-এর দিকে। */
@Composable
private fun WireFlowCanvas(colors: List<Color>) {
    val phase by rememberInfiniteTransition(label = "orb-flow").animateFloat(
        0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "flow-phase",
    )
    Canvas(modifier = Modifier.fillMaxSize()) {
        val cy = size.height / 2f
        // avatar বৃত্ত: 208dp, ডানে 10dp offset — কেন্দ্র ও ব্যাসার্ধ
        val r = 104.dp.toPx()
        val cx = size.width - 94.dp.toPx()
        // Archer v2: শেষ বিন্দু বৃত্তের পরিধিতে, কেন্দ্র থেকে ±19.5 / ±6.5dp উচ্চতায়
        val heights = listOf(-19.5f, -6.5f, 6.5f, 19.5f)
        for (i in 0 until 4) {
            val y = cy + (i - 1.5f) * 46.dp.toPx()
            val x0 = 100.dp.toPx()
            val h = (heights[i].dp.toPx()).coerceIn(-0.85f * r, 0.85f * r)
            val x2 = cx - kotlin.math.sqrt(maxOf(0f, r * r - h * h))
            val y2 = cy + h
            val color = colors[i]
            // Archer v2 elbow: সোজা → তির্যক → শেষ 10px সোজা বৃত্তে
            val path = Path().apply {
                moveTo(x0, y)
                val dy = kotlin.math.abs(y2 - y)
                val dx = x2 - x0
                if (dy < 2f || dx <= 10f) {
                    lineTo(x2, y2)
                } else {
                    val diag = minOf(dy, maxOf(0f, dx - 20f))
                    lineTo(x2 - 10f - diag, y)
                    lineTo(x2 - 10f, y2)
                    lineTo(x2, y2)
                }
            }
            // glow স্তর
            drawPath(path, color.copy(alpha = 0.18f), style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
            drawPath(path, color.copy(alpha = 0.55f), style = Stroke(2.8.dp.toPx(), cap = StrokeCap.Round))
            // dash প্রবাহ মূল লাইন
            val p = (phase + i * 0.25f) % 1f
            drawPath(
                path, color.copy(alpha = 0.88f),
                style = Stroke(
                    1.6.dp.toPx(), cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f), 22f * p),
                ),
            )
            // 3টা আলোর ডট বাটন → avatar
            val measure = PathMeasure().apply { setPath(path, false) }
            for (k in 0 until 3) {
                val t = (p + k * 0.33f) % 1f
                val pos = measure.getPosition(measure.length * t)
                val a = kotlin.math.sin(t * Math.PI).toFloat().coerceIn(0f, 1f)
                drawCircle(color.copy(alpha = 0.55f * a), 4.2.dp.toPx(), pos)
                drawCircle(Color.White.copy(alpha = 0.95f * a), 1.8.dp.toPx(), pos)
            }
            // avatar-এর গায়ে শেষ বিন্দু: glow + রঙিন + সাদা core (Archer v2 মাপ)
            drawCircle(color.copy(alpha = 0.35f), 5.dp.toPx(), Offset(x2, y2))
            drawCircle(color.copy(alpha = 0.85f), 2.8.dp.toPx(), Offset(x2, y2))
            drawCircle(Color.White.copy(alpha = 0.95f), 1.4.dp.toPx(), Offset(x2, y2))
        }
    }
}
