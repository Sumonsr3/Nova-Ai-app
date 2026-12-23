package com.novaai.app.ui.headlines

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.ui.components.HudButton
import com.novaai.app.ui.components.HudCard
import com.novaai.app.ui.components.ScreenScaffold
import com.novaai.app.ui.components.HudTextField
import com.novaai.app.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val CATEGORIES = listOf("Tech & AI", "World", "Science", "Health", "Business", "Finance")

/** Archer-এর TodayHeadlineScreen: তারিখ, CUSTOMIZE, Refresh news, Save/Unsave, Delete headline। */
@Composable
fun HeadlinesScreen(vm: AppViewModel, nav: NavController) {
    val cctx = androidx.compose.ui.platform.LocalContext.current
    val ctx = LocalContext.current
    val items by vm.headlineItems.collectAsState()
    val state by vm.headlinesState.collectAsState()
    val cats by vm.headlineCats.collectAsState()
    var customize by remember { mutableStateOf(false) }
    val date = remember { SimpleDateFormat("EEEE, d MMMM yyyy", Locale.US).format(Date()) }
    val list = remember(items) { items.distinctBy { it.title } }

    LaunchedEffect(Unit) { if (items.isEmpty()) vm.refreshHeadlines() }

    ScreenScaffold("TODAY HEADLINES", { nav.popBackStack() }) {
        Text(date, color = Gray, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudButton("CUSTOMIZE", color = Cyan) { customize = true }
            HudButton("Refresh news", color = Green) { vm.refreshHeadlines() }
        }
        Spacer(Modifier.height(8.dp))
        if (state.isNotEmpty()) Text(state, color = Gray, fontSize = 12.sp)
        else if (list.isEmpty()) Text("No headlines yet. Tap the refresh button or ask Nova to check the news.", color = Gray, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.id }) { h ->
                HudCard(Modifier.fillMaxWidth().clickable {
                    vm.markHeadlineRead(h)
                    if (h.link.startsWith("https://")) runCatching {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(h.link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }) {
                    Column {
                        if (h.imageUrl.startsWith("http")) {
                            val bmp by produceState<android.graphics.Bitmap?>(null, h.imageUrl) {
                                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    runCatching {
                                        java.net.URL(h.imageUrl).openStream().use {
                                            android.graphics.BitmapFactory.decodeStream(it)
                                        }
                                    }.getOrNull()
                                }
                            }
                            bmp?.let {
                                androidx.compose.foundation.Image(
                                    it.asImageBitmap(), null,
                                    Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(10.dp)),
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                        Text(h.title, color = if (h.read) Gray else Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(h.source.uppercase(Locale.US), color = Cyan, fontSize = 10.sp, letterSpacing = 1.sp,
                                modifier = Modifier.weight(1f))
                            Text(if (h.saved) "Unsave" else "Save", color = if (h.saved) Orange else Green, fontSize = 12.sp,
                                modifier = Modifier.clickable { vm.toggleSaveHeadline(h) }.padding(6.dp))
                            Text("✕", color = Red, fontSize = 16.sp,
                                modifier = Modifier.clickable { com.novaai.app.ui.components.confirmDelete(cctx, "এই headline") { vm.deleteHeadline(h) } }.padding(6.dp))
                        }
                    }
                }
            }
        }
    }

    if (customize) {
        var sel by remember { mutableStateOf(cats) }
        val savedCount by vm.headlineCount.collectAsState()
        val savedQuery by vm.headlineCustomQuery.collectAsState()
        val savedLang by vm.headlineLang.collectAsState()
        var countText by remember(savedCount) { mutableStateOf(savedCount.toString()) }
        var queryText by remember(savedQuery) { mutableStateOf(savedQuery) }
        var langSel by remember(savedLang) { mutableStateOf(savedLang) }
        AlertDialog(
            onDismissRequest = { customize = false },
            title = { Text("Briefing skills") },
            text = {
                Column {
                    Text("Pick the topics you want in your headlines.", fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    CATEGORIES.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { c ->
                                val on = c in sel
                                val shape = RoundedCornerShape(10.dp)
                                Box(
                                    Modifier.weight(1f).clip(shape).background(if (on) DeepGreen else Panel)
                                        .border(1.dp, if (on) Green else Line, shape)
                                        .clickable { sel = if (on) sel - c else sel + c }.padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) { Text(c, color = if (on) Green else Color.White, fontSize = 13.sp) }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    HudTextField(queryText, { queryText = it }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("Custom query (optional)") })
                    Spacer(Modifier.height(8.dp))
                    HudTextField(countText, { countText = it.filter { c -> c.isDigit() } },
                        Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("Headline count (3-50)") })
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("bn" to "Bangla", "en" to "English").forEach { (code, label) ->
                            val on = langSel == code
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                                    .background(if (on) DeepGreen else Panel)
                                    .border(1.dp, if (on) Green else Line, RoundedCornerShape(10.dp))
                                    .clickable { langSel = code }.padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) { Text(label, color = if (on) Green else Color.White, fontSize = 13.sp) }
                        }
                    }
                }
            },
            confirmButton = { TextButton({
                vm.setHeadlineCats(sel)
                vm.setHeadlineOptions(countText.toIntOrNull() ?: 15, queryText, langSel)
                customize = false
            }) { Text("Save") } },
            dismissButton = { TextButton({ customize = false }) { Text("Cancel") } },
        )
    }
}
