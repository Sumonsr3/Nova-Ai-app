package com.novaai.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.novaai.app.AppViewModel
import com.novaai.app.ui.agent.AgentScreen
import com.novaai.app.ui.autoreply.AutoReplyScreen
import com.novaai.app.ui.chat.ChatScreen
import com.novaai.app.ui.home.HomeScreen
import com.novaai.app.ui.memory.MemoryScreen
import com.novaai.app.ui.notes.NotesScreen
import com.novaai.app.ui.settings.SettingsScreen
import com.novaai.app.ui.settings.PermissionsScreen
import com.novaai.app.ui.soul.SoulScreen
import com.novaai.app.ui.tasks.TasksScreen
import com.novaai.app.ui.routines.RoutinesScreen
import com.novaai.app.ui.contacts.AliasScreen
import com.novaai.app.ui.search.SearchScreen
import com.novaai.app.ui.research.ResearchPanel
import com.novaai.app.ui.browser.BrowserAgentScreen
import com.novaai.app.ui.features.ConsciousnessScreen
import com.novaai.app.ui.features.WorldMonitorScreen
import com.novaai.app.ui.features.LogScreen
import com.novaai.app.ui.features.LedgerScreen
import com.novaai.app.ui.features.InvoiceScreen
import com.novaai.app.ui.features.VoiceHistoryScreen
import com.novaai.app.ui.onboarding.OnboardingScreen
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import com.novaai.app.control.BrowserBus
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import com.novaai.app.ui.theme.Bg

@Composable
fun AppNav(vm: AppViewModel) {
    val onboarded by vm.onboarded.collectAsState()
    val done = onboarded
    val nav = rememberNavController()
    val browserRequest by BrowserBus.request.collectAsState()
    if (done == null) { Box(Modifier.fillMaxSize().background(Bg)); return } // সেটিং লোড হওয়া পর্যন্ত
    LaunchedEffect(browserRequest) {
        if (browserRequest != null && nav.currentDestination?.route != "browser") nav.navigate("browser") { launchSingleTop = true }
    }
    val cameraRequest by com.novaai.app.voice.FrameBus.cameraRequest.collectAsState()
    LaunchedEffect(cameraRequest) {
        if (cameraRequest != null && nav.currentDestination?.route != "home") {
            nav.navigate("home") { launchSingleTop = true }
        }
    }
    Box(Modifier.fillMaxSize()) {
    NavHost(nav, startDestination = if (done) "home" else "onboarding",
        enterTransition = { slideInHorizontally(tween(280)) { it / 3 } + fadeIn(tween(280)) },
        exitTransition = { slideOutHorizontally(tween(280)) { -it / 3 } + fadeOut(tween(280)) },
        popEnterTransition = { slideInHorizontally(tween(280)) { -it / 3 } + fadeIn(tween(280)) },
        popExitTransition = { slideOutHorizontally(tween(280)) { it / 3 } + fadeOut(tween(280)) }) {
        composable("onboarding") { OnboardingScreen(vm, nav) }
        composable("home") { com.novaai.app.ui.home.NovaDrawer(nav) { openMenu -> HomeScreen(vm, nav, openMenu) } }
        composable("chat") { ChatScreen(vm, nav) }
        composable("memory") { MemoryScreen(vm, nav) }
        composable("soul") { SoulScreen(vm, nav) }
        composable("settings") { SettingsScreen(vm, nav) }
        composable("permissions") { PermissionsScreen(nav) }
        composable("notes") { NotesScreen(vm, nav) }
        composable("agent") { AgentScreen(vm, nav) }
        composable("autoreply") { AutoReplyScreen(vm, nav) }
        composable("tasks") { TasksScreen(vm, nav) }
        composable("headlines") { com.novaai.app.ui.headlines.HeadlinesScreen(vm, nav) }
        composable("routines") { RoutinesScreen(vm, nav) }
        composable("aliases") { AliasScreen(vm, nav) }
        composable("search") { SearchScreen(vm, nav) }
        composable("browser") { BrowserAgentScreen(vm, nav) }
        composable("studio") { com.novaai.app.ui.studio.CodeStudioScreen() }
        composable("world") { WorldMonitorScreen(vm, nav) }
        composable("consciousness") { ConsciousnessScreen(vm, nav) }
        composable("log") { LogScreen(vm, nav) }
        composable("ledger") { LedgerScreen(vm, nav) }
        composable("invoice") { InvoiceScreen(vm, nav) }
        composable("voicehistory") { VoiceHistoryScreen(vm, nav) }
    }
    ResearchPanel()
    }
}
