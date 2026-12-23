package com.novaai.app.ui.autoreply

import android.content.Intent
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
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.notify.AutoReplyLog
import com.novaai.app.ui.components.HudButton
import com.novaai.app.ui.components.HudCard
import com.novaai.app.ui.components.ScreenScaffold
import com.novaai.app.ui.theme.*

private val APPS = listOf(
    "WhatsApp" to "com.whatsapp", "WhatsApp Business" to "com.whatsapp.w4b", "Telegram" to "org.telegram.messenger",
    "Messenger" to "com.facebook.orca", "Google Messages (SMS)" to "com.google.android.apps.messaging",
    "Samsung Messages" to "com.samsung.android.messaging"
)

@Composable
fun AutoReplyScreen(vm: AppViewModel, nav: NavController) {
    val ctx = LocalContext.current
    val mode by vm.autoMode.collectAsState()
    val apps by vm.autoApps.collectAsState()
    val sign by vm.autoSign.collectAsState()
    val log by AutoReplyLog.items.collectAsState()
    fun hasAccess() = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
    var access by remember { mutableStateOf(hasAccess()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { access = hasAccess() }
    val enabledApps = apps.split(",").filter { it.isNotBlank() }.toSet()

    ScreenScaffold("AUTO REPLY", { nav.popBackStack() }) {
        HudCard(Modifier.fillMaxWidth()) {
            Text(
                "When on, Nova reads your chat notifications (from apps you choose), sends that text to Gemini (Google) and drafts a reply. " +
                    "It skips group chats and OTP/password messages, and replies to the same person at most once in 10 minutes. Default: off.",
                color = Gray, fontSize = 12.sp
            )
            Spacer(Modifier.height(8.dp))
            Text(if (access) "Notification access: ON ✅" else "Notification access: OFF", color = if (access) Green else Orange, fontSize = 13.sp)
            if (!access) {
                Spacer(Modifier.height(8.dp))
                HudButton("OPEN NOTIFICATION ACCESS SETTINGS", color = Orange) {
                    ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                Spacer(Modifier.height(8.dp))
                Text("On Android 13+, a sideloaded app may first need App info → ⋮ → \"Allow restricted settings\".", color = Gray, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Mode", color = Color.White, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudButton(if (mode == "off") "✓ Off" else "Off", color = if (mode == "off") Green else Gray) { vm.setAutoMode("off") }
            HudButton(if (mode != "off") "✓ Draft, I will send" else "Draft, I will send", color = if (mode != "off") Green else Gray) { vm.setAutoMode("ask") }
        }
        Spacer(Modifier.height(8.dp))
        HudButton(if (sign) "✓ Add AI signature to replies" else "No AI signature (not recommended)", color = if (sign) Green else Orange) { vm.setAutoSign(!sign) }
        Spacer(Modifier.height(8.dp))
        Text("Which apps", color = Color.White, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        APPS.forEach { (label, pkg) ->
            val on = pkg in enabledApps
            HudButton(if (on) "✓ $label" else label, color = if (on) Green else Gray) {
                vm.setAutoApps((if (on) enabledApps - pkg else enabledApps + pkg).joinToString(","))
            }
            Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text("Recent activity", color = Color.White, fontSize = 13.sp)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(log.reversed()) { Text(it, color = Gray, fontSize = 12.sp) }
        }
    }
}
