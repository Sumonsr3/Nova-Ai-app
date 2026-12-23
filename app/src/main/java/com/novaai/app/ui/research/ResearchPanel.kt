package com.novaai.app.ui.research
import com.novaai.app.ui.theme.*

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novaai.app.search.ResearchBus

private val Sheet = Panel
private val Bar = Color(0xFF161F1A)
private val Card = Color(0xFF19221D)
private val Accent = Color(0xFF00C853)

@Composable
fun ResearchPanel() {
    val current by ResearchBus.state.collectAsState()
    val ctx = LocalContext.current
    var maximized by remember(current?.id) { mutableStateOf(false) }
    val s = current ?: return
    fun minimize(v: Boolean) { ResearchBus.state.value = s.copy(minimized = v) }
    fun close() { ResearchBus.state.value = null }

    if (s.minimized) {
        Box(Modifier.fillMaxSize().navigationBarsPadding().padding(14.dp), contentAlignment = Alignment.BottomCenter) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Bar)
                    .clickable { minimize(false) }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("RESEARCH", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(s.query, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Action("▲") { minimize(false) }
                Action("✕") { close() }
            }
        }
        return
    }

    BackHandler { close() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable { minimize(true) },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(if (maximized) 0.95f else 0.6f)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).background(Sheet)
                .clickable(enabled = true, onClick = {}).navigationBarsPadding().padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (s.deep) "DEEP RESEARCH RESULTS" else "SEARCH RESULTS",
                        color = Color(0xFFE6EEF7), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                    )
                    Text(s.query, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Action("▼") { minimize(true) }
                Action(if (maximized) "❐" else "□") { maximized = !maximized }
                Action("✕") { close() }
            }
            Spacer(Modifier.height(8.dp))
            when {
                s.loading -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Accent)
                }
                s.results.isEmpty() -> Text("No results found", color = Color.Gray, fontSize = 13.sp)
                else -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(s.results) { r ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card)
                                .clickable { ResearchBus.state.value = s.copy(minimized = true); com.novaai.app.control.BrowserBus.begin(r.title + "\n" + r.url) }
                                .padding(12.dp),
                        ) {
                            Text(r.title, color = Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(r.snippet, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp,
                                maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(8.dp))
                            Text(r.url, color = Color.Gray, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Action(label: String, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, fontSize = 16.sp)
    }
}
