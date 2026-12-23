package com.novaai.app.ui.settings

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.novaai.app.access.NovaAccessibilityService
import com.novaai.app.ui.components.HudButton
import com.novaai.app.ui.components.HudCard
import com.novaai.app.ui.components.ScreenScaffold
import com.novaai.app.ui.theme.Cyan
import com.novaai.app.ui.theme.Dim
import com.novaai.app.ui.theme.Green
import com.novaai.app.ui.theme.Red

private data class PermRow(val name: String, val why: String, val perm: String?)

/** Archer v2-র মতো Permissions পেজ: নাম + কেন লাগবে + Allowed/Not allowed + Allow। */
@Composable
fun PermissionsScreen(nav: NavController) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    // লোকেশন সবসময় FINE+COARSE একসাথে (Android 12+ এর নিয়ম)।
    val locLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }

    fun granted(perm: String): Boolean =
        ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED

    val rows = listOf(
        PermRow("Microphone", "Used for voice conversations and voice commands.", Manifest.permission.RECORD_AUDIO),
        PermRow("Phone calls", "Needed only when you ask Nova to place a call.", Manifest.permission.CALL_PHONE),
        PermRow("Contacts", "Resolves contact names for requested calls and messages.", Manifest.permission.READ_CONTACTS),
        PermRow("Read calendar", "Provides events for calendar questions and briefings.", Manifest.permission.READ_CALENDAR),
        PermRow("Change calendar", "Needed only when you request a calendar change.", Manifest.permission.WRITE_CALENDAR),
        PermRow("Location", "Used for location-aware requests when you ask.", Manifest.permission.ACCESS_COARSE_LOCATION),
        PermRow("Camera", "Used only for a camera action you request.", Manifest.permission.CAMERA),
        PermRow("Phone state", "Used for requested phone-related device actions.", Manifest.permission.READ_PHONE_STATE),
        PermRow("Answer calls", "Used only when you explicitly request call answering.", Manifest.permission.ANSWER_PHONE_CALLS),
        PermRow("SMS", "Used only when you ask Nova to send a text message.", Manifest.permission.SEND_SMS),
        PermRow("Notification", "Used to show task and routine notifications.",
            if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null),
    )

    ScreenScaffold("Permissions", { nav.popBackStack() }, scrollable = true) {
        // tick বদলালে অবস্থা আবার পড়া হয় (Allow/system পেজ থেকে ফিরলে)
        @Suppress("UNUSED_EXPRESSION") tick
        Text("App permissions", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text("Each permission is optional. Allow only the features you want to use.",
            color = Dim, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        rows.forEach { row ->
            val ok = row.perm == null || granted(row.perm)
            PermCard(row.name, row.why, ok, if (ok) null else ({ if (row.perm == Manifest.permission.ACCESS_COARSE_LOCATION || row.perm == Manifest.permission.ACCESS_FINE_LOCATION) locLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) else launcher.launch(row.perm!!) }))
            Spacer(Modifier.height(16.dp))
        }

        Spacer(Modifier.height(14.dp))
        Text("Special access", color = Dim, fontSize = 11.sp, letterSpacing = 2.sp)
        Spacer(Modifier.height(16.dp))
        PermCard("Nova accessibility", "Enables screen navigation and automation that you explicitly request. Review Android's disclosure before enabling.",
            NovaAccessibilityService.instance != null) {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        Spacer(Modifier.height(16.dp))
        PermCard("Notification access", "Allows Nova's notification assistant to read notifications. Enable only if you choose to use it. Message text is not stored and replies are never sent automatically.",
            ctx.packageName in NotificationManagerCompat.getEnabledListenerPackages(ctx)) {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }
        Spacer(Modifier.height(16.dp))
        PermCard("Overlay", "Used for the floating orb and screen-share popup.", Settings.canDrawOverlays(ctx)) {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${ctx.packageName}"))) }
        }
        Spacer(Modifier.height(16.dp))
        PermCard("Battery", "Keeps live voice and wake detection running in the background.",
            ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true) {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${ctx.packageName}"))) }
        }
        Spacer(Modifier.height(16.dp))
        PermCard("Write Settings", "Used only when you ask Nova to change brightness.", Settings.System.canWrite(ctx)) {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:${ctx.packageName}"))) }
        }
        Spacer(Modifier.height(16.dp))
        PermCard("Usage Access", "Used to know which app is currently running.", usageAccess(ctx)) {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PermCard(name: String, why: String, allowed: Boolean, onAllow: (() -> Unit)?) {
    HudCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(why, color = Dim, fontSize = 11.sp)
                Text(if (allowed) "Allowed" else "Not allowed",
                    color = if (allowed) Green else Red, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            if (onAllow != null) {
                Spacer(Modifier.width(8.dp))
                HudButton("Allow", color = Cyan) { onAllow() }
            }
        }
    }
}

private fun usageAccess(ctx: Context): Boolean = runCatching {
    val ops = ctx.getSystemService(AppOpsManager::class.java)
    val mode = if (Build.VERSION.SDK_INT >= 29)
        ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
    else @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
    mode == AppOpsManager.MODE_ALLOWED
}.getOrDefault(false)
