package com.novaai.app.ui.features

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.ui.theme.*
import com.novaai.app.ui.home.HudCyan
import com.novaai.app.ui.home.HudPanel
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt


/** Archer Consciousness: golden neural core, status, START/MUTE/TRANSCRIPT, live transcript. */
@Composable
fun ConsciousnessScreen(vm: AppViewModel, nav: NavController) {
    val messages by vm.messages.collectAsState()
    val liveState by vm.liveState.collectAsState()
    val liveStatus by vm.liveStatus.collectAsState()
    val liveOn = liveStatus == AppViewModel.LiveStatus.CONNECTING ||
        liveStatus == AppViewModel.LiveStatus.LISTENING ||
        liveStatus == AppViewModel.LiveStatus.SPEAKING
    var showTranscript by remember { mutableStateOf(true) }
    val muted by vm.micMuted.collectAsState()
    val transition = rememberInfiniteTransition(label = "core")
    val angle by transition.animateFloat(0f, 360f,
        infiniteRepeatable(tween(30000, easing = LinearEasing), RepeatMode.Restart), label = "spin")
    val pulse by transition.animateFloat(0.9f, 1.08f,
        infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Reverse), label = "pulse")
    Column(Modifier.fillMaxSize().background(Color(0xFF0A0800)).statusBarsPadding().padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = Gold, fontSize = 26.sp,
                modifier = Modifier.clickable { nav.popBackStack() }.padding(end = 12.dp))
            Text("CONSCIOUSNESS", color = Gold, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        Spacer(Modifier.height(10.dp))
        Canvas(Modifier.size(300.dp)) {
            val center = Offset(size.width / 2, size.height / 2)
            val maxR = size.minDimension / 2
            for ((i, frac) in listOf(1f, 0.78f, 0.56f).withIndex()) {
                drawCircle(Gold.copy(alpha = 0.5f - i * 0.12f), maxR * frac, center, style = Stroke(2f))
                val ticks = 24 + i * 12
                for (t in 0 until ticks) {
                    val a = Math.toRadians(angle * (if (i % 2 == 0) 1 else -1) + t * 360.0 / ticks)
                    val r1 = maxR * frac; val r2 = r1 - if (t % 4 == 0) 16f else 8f
                    drawLine(Gold.copy(alpha = 0.8f),
                        Offset(center.x + (r1 * cos(a)).toFloat(), center.y + (r1 * sin(a)).toFloat()),
                        Offset(center.x + (r2 * cos(a)).toFloat(), center.y + (r2 * sin(a)).toFloat()), 2f)
                }
            }
            val seed = kotlin.random.Random(42)
            repeat(220) {
                val theta = seed.nextDouble() * Math.PI * 2
                val phi = acos(2 * seed.nextDouble() - 1)
                val r = maxR * 0.42f * pulse
                drawCircle(Gold.copy(alpha = 0.75f), 2.2f, Offset(
                    center.x + (r * sin(phi) * cos(theta + Math.toRadians(angle.toDouble()))).toFloat(),
                    center.y + (r * cos(phi)).toFloat()))
            }
            drawCircle(Gold, maxR * 0.1f * pulse, center)
            drawCircle(Color.White, maxR * 0.045f, center)
        }
        Text(when { !liveOn -> "STANDBY"; muted -> "MUTED"; else -> "LISTENING" },
            color = Gold, fontSize = 13.sp, letterSpacing = 3.sp)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { if (liveOn) vm.stopLive() else vm.startLive() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (liveOn) Color(0xFF5A1414) else Gold,
                    contentColor = if (liveOn) Color.White else Color.Black),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                Text(if (liveOn) "TERMINATE AI" else "START AI", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Button(onClick = { if (liveOn) vm.toggleMute() },
                colors = ButtonDefaults.buttonColors(containerColor = HudPanel, contentColor = Gold),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) { Text(if (muted) "UNMUTE" else "MUTE", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            Button(onClick = { showTranscript = !showTranscript },
                colors = ButtonDefaults.buttonColors(containerColor = HudPanel, contentColor = Gold),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) { Text("TRANSCRIPT", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(12.dp))
        if (showTranscript) {
            Column(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(12.dp))
                .background(HudPanel).border(1.dp, Gold.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                .padding(12.dp)) {
                Text("LIVE TRANSCRIPT", color = Gold, fontSize = 10.sp, letterSpacing = 2.sp)
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(messages.takeLast(20)) { m ->
                        Text((if (m.role == "user") "YOU: " else "NOVA: ") + m.content,
                            color = if (m.role == "user") Color.White else Gold,
                            fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

/** Archer World Monitor: rotating globe canvas + global headlines. */
@Composable
fun WorldMonitorScreen(vm: AppViewModel, nav: NavController) {
    val headlines by vm.headlines.collectAsState()
    val state by vm.headlinesState.collectAsState()
    LaunchedEffect(Unit) { vm.refreshHeadlines() }
    val transition = rememberInfiniteTransition(label = "globe")
    val angle by transition.animateFloat(0f, 360f,
        infiniteRepeatable(tween(40000, easing = LinearEasing), RepeatMode.Restart), label = "rotate")
    Box(Modifier.fillMaxSize().background(Bg)) {
        com.novaai.app.ui.components.PremiumBackground()
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = Green, fontSize = 26.sp,
                modifier = Modifier.clickable { nav.popBackStack() }.padding(end = 12.dp))
            Text("WORLD MONITOR", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        Spacer(Modifier.height(10.dp))
        Canvas(Modifier.fillMaxWidth().height(240.dp)) {
            val center = Offset(size.width / 2, size.height / 2)
            val r = size.minDimension / 2 - 8f
            val rot = Math.toRadians(angle.toDouble())
            val rnd = kotlin.random.Random(42)
            repeat(900) {
                val y = rnd.nextFloat() * 2f - 1f
                val th = rnd.nextFloat() * 2f * Math.PI.toFloat()
                val rr = sqrt(maxOf(0f, 1f - y * y))
                val x0 = cos(th) * rr; val z0 = sin(th) * rr
                val x1 = (x0 * cos(rot) + z0 * sin(rot)).toFloat()
                val z1 = (-x0 * sin(rot) + z0 * cos(rot)).toFloat()
                if (z1 > -0.15f) {
                    val depth = (z1 + 1f) / 2f
                    drawCircle(
                        if (rnd.nextFloat() > 0.82f) Color(0xFFFFD600) else HudCyan,
                        1.2f + 2.2f * depth,
                        Offset(center.x + x1 * r, center.y - y * r),
                        alpha = 0.25f + 0.75f * depth
                    )
                }
            }
            val spots = listOf(0.3f to -0.2f, -0.5f to 0.1f, 0.1f to 0.45f, 0.65f to 0.3f, -0.2f to -0.55f)
            for ((fx, fy) in spots) drawCircle(Red, 5f,
                Offset(center.x + r * fx, center.y + r * fy))
        }
        Text("GLOBAL HEADLINES", color = Gray, fontSize = 11.sp, letterSpacing = 2.sp)
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (headlines.isEmpty()) item { Text(state.ifBlank { "Loading…" }, color = Gray, fontSize = 13.sp) }
            items(headlines) { h ->
                Text("• ${h.title}",
                    color = Color.White, fontSize = 13.sp)
            }
        }
        }
    }
}

/** Archer LOG page: voice status, last heard, service states, models — read-only. */
@Composable
fun LogScreen(vm: AppViewModel, nav: NavController) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val liveStatus by vm.liveStatus.collectAsState()
    val liveState by vm.liveState.collectAsState()
    val micMuted by vm.micMuted.collectAsState()
    val log by vm.log.collectAsState()
    val messages by vm.messages.collectAsState()
    val model by vm.model.collectAsState()
    val liveModel by vm.liveModel.collectAsState()
    val liveVoice by vm.liveVoice.collectAsState()
    val persona by vm.persona.collectAsState()
    val wakeEnabled by vm.wakeEnabled.collectAsState()
    val lastHeard = messages.lastOrNull { it.role == "user" }?.content ?: "—"
    val accOn = remember {
        val enabled = android.provider.Settings.Secure.getString(
            ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        enabled.contains(ctx.packageName)
    }
    val camPerm = remember {
        androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    val micPerm = remember {
        androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    fun onOff(v: Boolean) = if (v) "ON" else "OFF"
    val rows = listOf(
        "Voice status" to liveStatus.name,
        "Live state" to liveState.ifBlank { "—" },
        "Mic" to if (micMuted) "mute" else "ON",
        "Last heard" to lastHeard,
        "Accessibility" to onOff(accOn),
        "Screen share" to onOff(com.novaai.app.voice.ScreenShareService.running),
        "Camera permission" to onOff(camPerm),
        "Mic permission" to onOff(micPerm),
        "Wake word" to onOff(wakeEnabled),
        "Avatar" to persona,
        "Chat model" to model,
        "Live model" to liveModel,
        "Live voice" to liveVoice,
    )
    Column(Modifier.fillMaxSize().background(Bg).statusBarsPadding().padding(horizontal = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = Green, fontSize = 26.sp,
                modifier = Modifier.clickable { nav.popBackStack() }.padding(end = 12.dp))
            Text("LOG", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
                modifier = Modifier.weight(1f))
            Text("Share", color = Cyan, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable {
                    val text = (rows.map { "${it.first}: ${it.second}" } + listOf("", "RECENT LOG") + log.takeLast(50))
                        .joinToString("\n")
                    val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_SUBJECT, "Nova AI debug log")
                        putExtra(android.content.Intent.EXTRA_TEXT,
                            com.novaai.app.data.LogRedactor.redact(text))
                    }
                    runCatching { ctx.startActivity(android.content.Intent.createChooser(share, "Share log")) }
                }.padding(6.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        Spacer(Modifier.height(10.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(rows) { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(k, color = Dim, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text(v, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1.4f))
                }
            }
            item {
                Spacer(Modifier.height(12.dp))
                Text("RECENT LOG", color = Green, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Spacer(Modifier.height(8.dp))
            }
            if (log.isEmpty()) item { Text("Empty", color = Dim, fontSize = 12.sp) }
            items(log.takeLast(50)) { line ->
                Text(line, color = Color.White, fontSize = 12.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    modifier = Modifier.padding(vertical = 2.dp))
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}
