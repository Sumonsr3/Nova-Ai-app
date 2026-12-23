package com.novaai.app.ui.notes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.data.NoteEntity
import com.novaai.app.ui.components.HudButton
import com.novaai.app.ui.components.HudTextField
import com.novaai.app.ui.components.HudCard
import com.novaai.app.ui.components.ScreenScaffold
import com.novaai.app.ui.theme.*

@Composable
fun NotesScreen(vm: AppViewModel, nav: NavController) {
    val cctx = androidx.compose.ui.platform.LocalContext.current
    val notes by vm.notes.collectAsState()
    // null = list view; editing with id == null means a new note
    var editing by remember { mutableStateOf<NoteEntity?>(null) }

    val ed = editing
    if (ed != null) {
        var title by remember(ed.id) { mutableStateOf(ed.title) }
        var body by remember(ed.id) { mutableStateOf(ed.body) }
        ScreenScaffold("TASKS & NOTES", { editing = null }, premium = true) {
            HudTextField(title, { title = it }, Modifier.fillMaxWidth(), placeholder = { Text("Title") }, singleLine = true)
            Spacer(Modifier.height(8.dp))
            HudTextField(body, { body = it }, Modifier.fillMaxWidth().weight(1f), placeholder = { Text("Content") })
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HudButton(if (ed.id == 0L) "Add" else "Save", color = Green) {
                    vm.saveNote(if (ed.id == 0L) null else ed.id, title, body); editing = null
                }
                if (ed.id != 0L) HudButton("Delete", color = Red) { com.novaai.app.ui.components.confirmDelete(cctx, "এই নোট") { vm.deleteNote(ed); editing = null } }
            }
        }
        return
    }

    ScreenScaffold("TASKS & NOTES", { nav.popBackStack() }, tabs = listOf("MEMORY" to { nav.navigate("memory") { launchSingleTop = true } }, "NOTES" to { nav.navigate("notes") { launchSingleTop = true } }, "AGENT" to { nav.navigate("agent") { launchSingleTop = true } }), selectedTab = "NOTES", premium = true) {
        val tasks by vm.tasks.collectAsState()
        var taskInput by remember { mutableStateOf("") }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("TASKS", color = Cyan, fontSize = 11.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HudTextField(taskInput, { taskInput = it }, Modifier.weight(1f), placeholder = { Text("New task") }, singleLine = true)
                    Spacer(Modifier.width(8.dp))
                    HudButton("Add", color = Green) { vm.addTask(taskInput); taskInput = "" }
                }
            }
            if (tasks.isEmpty()) item { Text("Nothing saved yet", color = Gray, fontSize = 12.sp) }
            items(tasks, key = { "t${it.id}" }) { t ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(t.done, { vm.toggleTask(t) })
                    Text(
                        com.novaai.app.data.TimeFormat.prettyTaskTitle(t.title), Modifier.weight(1f), fontSize = 13.sp,
                        color = if (t.done) Gray else Color.White,
                        textDecoration = if (t.done) TextDecoration.LineThrough else null
                    )
                    Text("✕", color = Red, fontSize = 16.sp, modifier = Modifier.clickable { com.novaai.app.ui.components.confirmDelete(cctx, "এই টাস্ক") { vm.deleteTask(t) } }.padding(6.dp))
                }
            }
            item {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("NOTES", color = Cyan, fontSize = 11.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    HudButton("+ Add", color = Cyan) { editing = NoteEntity(0, "", "", 0) }
                }
            }
            if (notes.isEmpty()) item { Text("Nothing saved yet", color = Gray, fontSize = 12.sp) }
            items(notes, key = { "n${it.id}" }) { n ->
                HudCard(Modifier.fillMaxWidth().clickable { editing = n }) {
                    Text(n.title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (n.body.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(n.body, color = Gray, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
