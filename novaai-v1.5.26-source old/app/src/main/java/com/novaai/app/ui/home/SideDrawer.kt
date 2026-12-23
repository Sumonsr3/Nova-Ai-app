package com.novaai.app.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.novaai.app.ui.theme.*

private class Item(val icon: HudIconKind, val label: String, val route: String)
private class Section(val title: String, val color: Color, val items: List<Item>)

private val sections = listOf(
    Section("HOME", Cyan, listOf(Item(HudIconKind.NHOME, "Home", "home"))),
    Section("NOVA", Cyan, listOf(
        Item(HudIconKind.NCHAT, "Chat", "chat"), Item(HudIconKind.NMEM, "Memory", "memory"),
        Item(HudIconKind.NSOUL, "Soul", "soul"), Item(HudIconKind.NSTAR, "Consciousness", "consciousness"),
        Item(HudIconKind.NMIC, "Voice History", "voicehistory"))),
    Section("WORK", Orange, listOf(
        Item(HudIconKind.NTASK, "Today Tasks", "tasks"), Item(HudIconKind.NNOTE, "Tasks & Notes", "notes"),
        Item(HudIconKind.NCLOCK, "Routines", "routines"), Item(HudIconKind.NBOT, "Agent", "agent"), Item(HudIconKind.NBOT, "Code Studio", "studio"),
        Item(HudIconKind.NREPLY, "Auto Reply", "autoreply"), Item(HudIconKind.NUSERS, "Aliases", "aliases"),
        Item(HudIconKind.NCHART, "Ledger", "ledger"), Item(HudIconKind.NNOTE, "Invoice", "invoice"))),
    Section("EXPLORE", Green, listOf(
        Item(HudIconKind.NSEARCH, "Search", "search"), Item(HudIconKind.NGLOBE, "Browser", "browser"),
        Item(HudIconKind.NNEWS, "Headlines", "headlines"), Item(HudIconKind.NGLOBE, "World Monitor", "world"))),
    Section("SYSTEM", Gray, listOf(
        Item(HudIconKind.NGEAR, "Settings", "settings"), Item(HudIconKind.NSHIELD, "Permissions", "permissions"),
        Item(HudIconKind.NLOG, "Log", "log"))),
)

@Composable
fun NovaDrawer(nav: NavController, content: @Composable (openMenu: () -> Unit) -> Unit) {
    // নিজের drawer: open=true না হলে panel আঁকাই হয় না, তাই app খুললে কখনো দেখা যাবে না
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        content { open = true }
        AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
                .pointerInput(Unit) { detectTapGestures { open = false } })
        }
        AnimatedVisibility(open, enter = slideInHorizontally { -it }, exit = slideOutHorizontally { -it }) {
            // panel-এর ফাঁকা জায়গার tap যেন পিছনে না যায়
            Box(Modifier.pointerInput(Unit) { detectTapGestures { } }) {
                DrawerPanel { route ->
                    open = false
                    if (route != "home") nav.navigate(route) { launchSingleTop = true }
                }
            }
        }
        BackHandler(enabled = open) { open = false }
    }
}

@Composable
private fun DrawerPanel(onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)
    Column(
        Modifier.fillMaxHeight().fillMaxWidth(0.76f).clip(shape).background(Bg)
            .border(1.dp, DeepGreen, shape).statusBarsPadding().navigationBarsPadding()
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CutCornerShape(8.dp)).background(PanelAlt)
                .border(1.dp, Cyan, CutCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                HudIcon(HudIconKind.ROBOT, Color(0xFFBFF5E0), Modifier.size(26.dp), 1.7f)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text("NOVA AI", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Text("Personal AI Assistant", color = Dim, fontSize = 11.sp)
            }
        }
        Row(
            Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(42.dp).clip(RoundedCornerShape(14.dp))
                .background(Panel).border(1.dp, Line, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("🔍", fontSize = 14.sp)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text("Search menu", color = Dim, fontSize = 13.sp)
                BasicTextField(query, { query = it }, singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                    cursorBrush = SolidColor(Cyan), modifier = Modifier.fillMaxWidth())
            }
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            sections.forEach { section ->
                val shown = section.items.filter { it.label.contains(query.trim(), ignoreCase = true) }
                if (shown.isNotEmpty()) {
                    item { Text(section.title, color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp, modifier = Modifier.padding(start = 6.dp, top = 10.dp)) }
                    shown.forEach { entry -> item { DrawerRow(entry, section.color, entry.route == "home") { onPick(entry.route) } } }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        HorizontalDivider(color = DeepGreen)
        Text("v$version  ·  Nova AI", color = Dim, fontSize = 11.sp, modifier = Modifier.padding(16.dp, 10.dp))
    }
}

@Composable
private fun DrawerRow(item: Item, color: Color, active: Boolean, onClick: () -> Unit) {
    val shape = CutCornerShape(8.dp)
    Row(
        Modifier.fillMaxWidth().height(46.dp).clip(shape)
            .background(if (active) color.copy(alpha = 0.18f) else CardBg)
            .border(1.dp, color.copy(alpha = if (active) 1f else 0.35f), shape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HudIcon(item.icon, color, Modifier.size(19.dp), 1.8f)
        Spacer(Modifier.width(14.dp))
        Text(item.label, color = if (active) color else Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}
