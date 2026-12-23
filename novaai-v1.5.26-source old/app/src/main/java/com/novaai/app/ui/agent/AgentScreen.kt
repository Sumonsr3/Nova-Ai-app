package com.novaai.app.ui.agent

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.access.NovaAccessibilityService
import com.novaai.app.ui.components.HudButton
import com.novaai.app.ui.components.HudTextField
import com.novaai.app.ui.components.HudCard
import com.novaai.app.ui.components.ScreenScaffold
import com.novaai.app.ui.theme.*

@Composable
fun AgentScreen(vm: AppViewModel, nav: NavController) {
    val ctx = LocalContext.current
    val log by vm.agentLog.collectAsState()
    val running by vm.agentRunning.collectAsState()
    var enabled by remember { mutableStateOf(NovaAccessibilityService.instance != null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { enabled = NovaAccessibilityService.instance != null }
    var goal by remember { mutableStateOf("") }
    val lang by vm.lang.collectAsState()
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val t = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (r.resultCode == Activity.RESULT_OK && t != null) { goal = t; if (enabled && !running) vm.startAgent(t) }
    }

    ScreenScaffold("AGENT", { nav.popBackStack() }, tabs = listOf("MEMORY" to { nav.navigate("memory") { launchSingleTop = true } }, "NOTES" to { nav.navigate("notes") { launchSingleTop = true } }, "AGENT" to { nav.navigate("agent") { launchSingleTop = true } }), selectedTab = "AGENT") {
        HudCard(Modifier.fillMaxWidth()) {
            Text("Phone control: type or say a command (open apps, settings, volume, alarm, tap/type inside apps…)", color = Color.White, fontSize = 13.sp, lineHeight = 17.sp)
            Spacer(Modifier.height(8.dp))
            Text(
                "When on, Nova can read on-screen text (except password fields) and that text goes to Google with your Gemini API key. " +
                    "Normal taps/typing need no permission — it acts directly. Only money/payment/order/delete steps ask on screen. Do not use in banking/payment apps.",
                color = Gray, fontSize = 11.sp, lineHeight = 15.sp
            )
            Spacer(Modifier.height(8.dp))
            Text(if (enabled) "Service: ON ✅" else "Service: OFF", color = if (enabled) Green else Orange, fontSize = 13.sp)
            if (!enabled) {
                Spacer(Modifier.height(8.dp))
                HudButton("OPEN ACCESSIBILITY SETTINGS", color = Orange) {
                    ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                Spacer(Modifier.height(8.dp))
                Text("There: Installed apps/Downloaded apps → Nova AI → turn it on.", color = Gray, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        HudTextField(
            goal, { goal = it }, Modifier.fillMaxWidth(), enabled = enabled && !running,
            placeholder = { Text("e.g. Open Settings and turn on Wi-Fi") }, maxLines = 3
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (running) HudButton("STOP", color = Red) { vm.stopAgent() }
            else {
                HudButton("START", color = Green) { if (enabled) vm.startAgent(goal) }
                HudButton("🎤 Speak", color = Cyan) {
                    val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (lang == "en") "en-US" else "bn-BD")
                    }
                    try { speech.launch(i) } catch (e: ActivityNotFoundException) {
                        Toast.makeText(ctx, "No speech recognition on this phone", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(log) { Text(it, color = Color.White, fontSize = 12.sp) }
        }
    }
}
