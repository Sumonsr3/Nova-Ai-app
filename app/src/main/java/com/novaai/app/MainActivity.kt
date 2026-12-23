package com.novaai.app

import kotlinx.coroutines.flow.first
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.novaai.app.ui.AppNav
import com.novaai.app.ui.theme.NovaTheme
import com.novaai.app.voice.WakeBus
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(base.scaledToScreen())


    /** ভয়েস টুল (যেমন লোকেশন) অনুমতি না পেলে PermBus-এ চাওয়া আসে; যেকোনো পেজে থাকলেও এখান থেকে সিস্টেম ডায়ালগ খোলে। */
    private val permLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                com.novaai.app.control.PermBus.request.collect { req ->
                    if (req.isNotEmpty()) {
                        permLauncher.launch(req.toTypedArray())
                        com.novaai.app.control.PermBus.request.value = emptyList()
                    }
                }
            }
        }
        if (intent?.getBooleanExtra("wake", false) == true) WakeBus.request.value = true
        setContent {
            NovaTheme {
                // আগের ক্র্যাশের লেখা থাকলে আগে সেটাই দেখাও (স্ক্রিনশটের জন্য), তারপর অ্যাপে যাও
                var crashText by androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(
                        runCatching { java.io.File(filesDir, "crash.txt").takeIf { it.exists() }?.readText() }.getOrNull())
                }
                val ct = crashText
                if (ct != null) {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier.fillMaxSize()
                            .background(androidx.compose.ui.graphics.Color(0xFF0A0D0C))
                            .padding(16.dp)
                    ) {
                        androidx.compose.material3.Text("Previous crash — send a screenshot of this screen",
                            color = androidx.compose.ui.graphics.Color(0xFFFF5252), fontSize = 16.sp)
                        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(12.dp))
                        androidx.compose.material3.Text(ct.take(6000),
                            color = androidx.compose.ui.graphics.Color.White, fontSize = 11.sp,
                            modifier = androidx.compose.ui.Modifier.weight(1f)
                                .verticalScroll(androidx.compose.foundation.rememberScrollState()))
                        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(12.dp))
                        androidx.compose.foundation.layout.Row {
                            androidx.compose.material3.Button(onClick = {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "Nova AI crash report")
                                    putExtra(Intent.EXTRA_TEXT, ct)
                                }
                                runCatching { startActivity(Intent.createChooser(share, "Crash report পাঠান")) }
                            }) { androidx.compose.material3.Text("Share report") }
                            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.padding(6.dp))
                            androidx.compose.material3.Button(onClick = {
                                runCatching { java.io.File(filesDir, "crash.txt").delete() }
                                crashText = null
                            }) { androidx.compose.material3.Text("Clear and open app") }
                        }
                    }
                } else {
                    val vm: AppViewModel = viewModel()
                    AppNav(vm)
                }
            }
        }
        // avatar cloud আগেই পেছনে তৈরি শুরু (home-এ দেরি/preview নয়)
        val avatarMode = getSharedPreferences("nova_setup", MODE_PRIVATE)
            .getString("avatar_mode", "orb") ?: "orb"
        com.novaai.app.ui.home.prewarmAvatarClouds(resources, when (avatarMode.lowercase()) {
            "female" -> "Female"; "male" -> "Male"; else -> "Orb"
        })
        // আগে চালু থাকলে ভাসমান orb আবার তোলা
        if (com.novaai.app.overlay.OrbOverlayService.enabled(this)) com.novaai.app.overlay.OrbOverlayService.start(this)
    }

    // Archer-এ ArcherOverlayService শুধু HUD বাটন (H4 case 2) চালু করে; MainActivity.onUserLeaveHint আসলে
    // vision-preview-এর PiP-এ ঢোকে (HUD নয়)। তাই এখানে HUD স্বয়ংক্রিয়ভাবে তোলার কোড রাখা হয়নি।

    override fun onStart() {
        super.onStart()
        com.novaai.app.overlay.HudBridge.appForeground = true
        // Archer-এর APP_FOREGROUND-এর মতো: অ্যাপ খুললে wake/clap চালু থাকার কথা হলে সার্ভিস আবার তোলা (prefs main thread-এ নয়)
        val app0 = application as App
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val on = runCatching { app0.prefs.wakeEnabled.first() || app0.prefs.clapEnabled.first() }.getOrDefault(false)
            val mic = androidx.core.content.ContextCompat.checkSelfPermission(
                this@MainActivity, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (on && mic && !com.novaai.app.voice.WakeService.running) com.novaai.app.voice.WakeService.start(this@MainActivity)
        }
        // Nova সামনে থাকলে HUD কার্ড/বাটন কোনোটাই নয় — service নিজে লুকিয়ে থাকে,
        // background-এ গেলে আবার দেখায় (OrbOverlayService-এর foreground নিয়ম)।
    }

    override fun onStop() {
        com.novaai.app.overlay.HudBridge.appForeground = false
        super.onStop()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Archer-এ PiP শুধু vision preview (camera/screen) চালু থাকলে; শুধু Live
        // চললে PiP নয় — তখন HUD overlay-ই দেখায়। পুরো home UI ছোট জানালায় নয়।
        val vision = com.novaai.app.voice.FrameBus.visionActive ||
            com.novaai.app.voice.ScreenShareService.running
        if (vision && android.os.Build.VERSION.SDK_INT >= 26) {
            runCatching {
                enterPictureInPictureMode(
                    android.app.PictureInPictureParams.Builder()
                        .setAspectRatio(android.util.Rational(9, 16)).build())
            }
        } else if (com.novaai.app.voice.LiveService.running) {
            // অন্য অ্যাপে কাজের সময় (যেমন WhatsApp-এ মেসেজ) PiP নয় — NOVA HUD popup।
            // অ্যাপে ফিরলে onStart-এ HUD লুকায় (Settings থেকে চালু থাকলে থাকে)।
            com.novaai.app.overlay.OrbOverlayService.start(this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("wake", false)) WakeBus.request.value = true
    }
}
