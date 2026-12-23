package com.novaai.app.ui.memory

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.ui.components.HudButton
import com.novaai.app.ui.components.HudTextField
import com.novaai.app.ui.components.HudCard
import com.novaai.app.ui.components.ScreenScaffold
import com.novaai.app.ui.theme.*

@Composable
fun MemoryScreen(vm: AppViewModel, nav: NavController) {
    val cctx = androidx.compose.ui.platform.LocalContext.current
    val items by vm.memories.collectAsState()
    var input by remember { mutableStateOf("") }
    var keyInput by remember { mutableStateOf("") }
    var limit by remember { mutableStateOf(25) }
    var catFilter by remember { mutableStateOf("all") }
    var search by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<com.novaai.app.data.MemoryEntity?>(null) }
    var editText by remember { mutableStateOf("") }
    var srcFilter by remember { mutableStateOf("all") }
    val cats = listOf("all") + items.map { it.category }.distinct()
    val srcs = listOf("all") + items.map { it.source }.distinct()
    val shown = items.filter { (catFilter == "all" || it.category == catFilter) &&
        (srcFilter == "all" || it.source == srcFilter) &&
        (search.isBlank() || it.content.contains(search.trim(), true) || it.key.contains(search.trim(), true)) }
    fun srcLabel(s: String) = when (s) { "all" -> "All sources"; "explicit" -> "You (manual)"; else -> "Nova (AI)" }
    ScreenScaffold("Memory Settings", { nav.popBackStack() }, tabs = listOf("MEMORY" to { nav.navigate("memory") { launchSingleTop = true } }, "NOTES" to { nav.navigate("notes") { launchSingleTop = true } }, "AGENT" to { nav.navigate("agent") { launchSingleTop = true } }), selectedTab = "MEMORY") {
        Text("Long-term Memory", color = Gray, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        HudTextField(search, { search = it }, Modifier.fillMaxWidth(), search = true, singleLine = true,
            placeholder = { Text("Search memory") })
        Spacer(Modifier.height(8.dp))
        HudTextField(keyInput, { keyInput = it }, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Key (e.g. user_name)") })
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("Content") })
            Spacer(Modifier.width(8.dp))
            HudButton("Add", color = Cyan) {
                val text = if (keyInput.isBlank()) input else "${keyInput.trim()}: $input"
                vm.addMemory(text); input = ""; keyInput = ""
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("${shown.size} matching · ${items.count { it.isActive }} active", color = Cyan, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            cats.forEach { c -> Text(if (c == "all") "All categories" else c,
                color = if (catFilter == c) Cyan else Gray, fontSize = 12.sp,
                modifier = Modifier.clickable { catFilter = c }.padding(4.dp)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            srcs.forEach { s -> Text(srcLabel(s),
                color = if (srcFilter == s) Cyan else Gray, fontSize = 12.sp,
                modifier = Modifier.clickable { srcFilter = s }.padding(4.dp)) }
        }
        Spacer(Modifier.height(6.dp))
        if (shown.isEmpty()) Text(if (items.isEmpty()) "No memories yet. Nova will learn facts and preferences as you talk, or you can add one manually." else "No memories match these search and filter settings.", color = Gray, fontSize = 13.sp)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown.take(limit), key = { it.id }) { m ->
                HudCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(m.content, color = Color.White, fontSize = 13.sp)
                            Text("${m.category} · ${srcLabel(m.source)}", color = Gray, fontSize = 10.sp)
                        }
                        Text("✎", color = Cyan, fontSize = 16.sp, modifier = Modifier.clickable {
                            editing = m; editText = m.content
                        }.padding(6.dp))
                        Text("✕", color = Red, fontSize = 16.sp, modifier = Modifier.clickable { com.novaai.app.ui.components.confirmDelete(cctx, "এই memory") { vm.deleteMemory(m) } }.padding(6.dp))
                    }
                }
            }
            if (shown.size > limit) item { HudButton("Load more memories (${shown.size - limit})", color = Cyan) { limit += 25 } }
        }
    }
    editing?.let { m ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit memory") },
            text = { HudTextField(editText, { editText = it }, Modifier.fillMaxWidth()) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    vm.editMemory(m, editText); editing = null
                }) { Text("Save") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { editing = null }) { Text("Cancel") }
            },
        )
    }
}
