package com.novaai.app.ui.routines

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import com.novaai.app.ui.components.pageTransition
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.control.PhoneControl
import com.novaai.app.data.RoutineEntity
import com.novaai.app.routine.RoutineRunner
import com.novaai.app.routine.RoutineScheduler
import com.novaai.app.ui.components.HudButton
import com.novaai.app.ui.components.HudTextField
import com.novaai.app.ui.components.ScreenScaffold
import com.novaai.app.ui.theme.*
import org.json.JSONArray
import org.json.JSONObject

private val STEP_ACTIONS = listOf("notify", "speak", "headlines", "wait") + PhoneControl.ACTIONS

private class StepDraft(action: String = "notify", target: String = "", value: String = "", text: String = "") {
    var action by mutableStateOf(action); var target by mutableStateOf(target)
    var value by mutableStateOf(value); var text by mutableStateOf(text)
}

@Composable
fun RoutinesScreen(vm: AppViewModel, nav: NavController) {
    val cctx = androidx.compose.ui.platform.LocalContext.current
    val routines by vm.routines.collectAsState()
    var editing by remember { mutableStateOf<RoutineEntity?>(null) }
    var creating by remember { mutableStateOf(false) }

    fun closeEditor() { editing = null; creating = false }
    BackHandler(enabled = creating || editing != null) { closeEditor() }
    AnimatedContent(
        targetState = (creating || editing != null) to editing,
        transitionSpec = { pageTransition(targetState.first) },
        contentKey = { it.first }, label = "routines",
    ) { (editorOpen, entity) ->
    if (editorOpen) {
        RoutineEditor(entity, onSave = { vm.saveRoutine(it); closeEditor() }, onCancel = { closeEditor() })
    } else
    ScreenScaffold("ROUTINES", { nav.popBackStack() }) {
        HudButton("+ NEW ROUTINE", color = Green) { creating = true }
        Spacer(Modifier.height(8.dp))
        Text("Steps run by themselves at the set time (Doze may delay a few minutes). You can also ask the AI to make a routine.", color = Gray, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(routines, key = { it.id }) { r ->
                val steps = RoutineRunner.parseSteps(r.steps)
                Column(Modifier.fillMaxWidth().border(1.dp, GridLine, RoundedCornerShape(8.dp)).padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { editing = r }) {
                            Text(r.name, color = Color.White, fontSize = 14.sp)
                            Text("%02d:%02d · %s · %d steps".format(r.hour, r.minute, RoutineScheduler.daysLabel(r.days), steps.size), color = Gray, fontSize = 12.sp)
                        }
                        Switch(r.enabled, { vm.setRoutineEnabled(r, it) })
                    }
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HudButton("Run now", color = Cyan) { vm.runRoutineNow(r) }
                        HudButton("Delete", color = Red) { com.novaai.app.ui.components.confirmDelete(cctx, "এই routine") { vm.deleteRoutine(r) } }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun RoutineEditor(r: RoutineEntity?, onSave: (RoutineEntity) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf(r?.name ?: "") }
    var hour by remember { mutableStateOf((r?.hour ?: 7).toString()) }
    var minute by remember { mutableStateOf((r?.minute ?: 30).toString().padStart(2, '0')) }
    var days by remember { mutableStateOf(if (r == null || r.days == 0) RoutineScheduler.ALL_DAYS else r.days) }
    val steps = remember {
        mutableStateListOf<StepDraft>().apply {
            val parsed = r?.let { RoutineRunner.parseSteps(it.steps) }.orEmpty()
            if (parsed.isEmpty()) add(StepDraft())
            else parsed.forEach { add(StepDraft(it.optString("action"), it.optString("target"), it.optString("value"), it.optString("text"))) }
        }
    }
    ScreenScaffold("ROUTINE", onCancel, scrollable = true) {
        HudTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") })
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudTextField(hour, { hour = it.filter(Char::isDigit).take(2) }, Modifier.width(80.dp), singleLine = true, label = { Text("Hour") })
            Text(" : ", color = Color.White, fontSize = 16.sp)
            HudTextField(minute, { minute = it.filter(Char::isDigit).take(2) }, Modifier.width(80.dp), singleLine = true, label = { Text("Minute") })
            Text("  (24-hour)", color = Gray, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RoutineScheduler.DAY_LABELS.forEachIndexed { i, label ->
                val on = (days shr i) and 1 == 1
                FilterChip(on, { days = days xor (1 shl i) }, label = { Text(label, fontSize = 11.sp) }, modifier = Modifier.height(36.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Steps", color = Gray, fontSize = 13.sp)
        steps.forEachIndexed { i, s ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).border(1.dp, GridLine, RoundedCornerShape(8.dp)).padding(12.dp)) {
                var open by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        Text("${i + 1}. ${s.action} ▾", color = Cyan, fontSize = 13.sp, modifier = Modifier.clickable { open = true }.padding(6.dp))
                        DropdownMenu(open, { open = false }) {
                            STEP_ACTIONS.forEach { a -> DropdownMenuItem({ Text(a) }, { s.action = a; open = false }) }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (steps.size > 1) Text("✕", color = Red, fontSize = 16.sp, modifier = Modifier.clickable { steps.removeAt(i) }.padding(6.dp))
                }
                HudTextField(s.target, { s.target = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("target (app/name/link)") })
                Spacer(Modifier.height(8.dp))
                HudTextField(s.value, { s.value = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("value (amount/time)") })
                Spacer(Modifier.height(8.dp))
                HudTextField(s.text, { s.text = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("text (message)") })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudButton("+ STEP", color = Cyan) { steps.add(StepDraft()) }
            HudButton("Save", color = Green) {
                val h = hour.toIntOrNull()?.coerceIn(0, 23) ?: 7
                val m = minute.toIntOrNull()?.coerceIn(0, 59) ?: 0
                val arr = JSONArray()
                steps.filter { it.action.isNotBlank() }.forEach {
                    arr.put(JSONObject().put("action", it.action).put("target", it.target).put("value", it.value).put("text", it.text))
                }
                onSave(RoutineEntity(id = r?.id ?: 0, name = name.ifBlank { "Routine" }, steps = arr.toString(), hour = h, minute = m,
                    days = if (days == 0) RoutineScheduler.ALL_DAYS else days, enabled = r?.enabled ?: true, lastRunAt = r?.lastRunAt ?: 0L))
            }
            HudButton("Cancel", color = Gray) { onCancel() }
        }
        Spacer(Modifier.height(12.dp))
    }
}
