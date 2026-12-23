package com.novaai.app.ui.chat

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.data.MessageEntity
import com.novaai.app.ui.components.HudButton
import com.novaai.app.ui.components.HudTextField
import com.novaai.app.ui.components.ScreenScaffold
import com.novaai.app.ui.components.MarkdownText
import com.novaai.app.ui.theme.*

@Composable
fun ChatScreen(vm: AppViewModel, nav: NavController) {
    val cctx = androidx.compose.ui.platform.LocalContext.current
    val msgs by vm.messages.collectAsState()
    val busy by vm.busy.collectAsState()
    val pending by vm.pendingImage.collectAsState()
    val pendingPdf by vm.pendingPdf.collectAsState()
    val pdfUploading by vm.pdfUploading.collectAsState()
    var input by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { vm.attachImage(it) }
    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { vm.attachPdf(it) }
    val list = rememberLazyListState()
    val lastLen = msgs.lastOrNull()?.content?.length ?: 0
    LaunchedEffect(msgs.size, lastLen) { if (msgs.isNotEmpty()) list.scrollToItem(msgs.lastIndex) }

    var showHistory by remember { mutableStateOf(false) }
    var historyQuery by remember { mutableStateOf("") }
    val conversations by vm.conversations.collectAsState()
    val currentConv by vm.currentConvId.collectAsState()
    if (showHistory) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showHistory = false },
            title = { Text("Conversations") },
            text = {
                Column {
                    HudTextField(historyQuery, { historyQuery = it }, Modifier.fillMaxWidth(),
search = true,                         singleLine = true, placeholder = { Text("Search chats") })
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val shown = conversations.filter {
                            historyQuery.isBlank() || it.title.contains(historyQuery.trim(), true)
                        }
                        if (shown.isEmpty()) item { Text("No conversations yet.", color = Gray, fontSize = 12.sp) }
                        items(shown, key = { it.id }) { c ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickable {
                                    vm.openConversation(c.id); showHistory = false
                                }.padding(vertical = 4.dp)) {
                                    Text(c.title.ifBlank { "(untitled)" },
                                        color = if (c.id == currentConv) Cyan else Color.White,
                                        fontSize = 13.sp, maxLines = 1)
                                    Text(java.text.SimpleDateFormat("dd MMM, hh:mm a", java.util.Locale.ENGLISH)
                                        .format(java.util.Date(c.updatedAt)), color = Gray, fontSize = 10.sp)
                                }
                                Text("✕", color = Red, fontSize = 16.sp,
                                    modifier = Modifier.clickable { com.novaai.app.ui.components.confirmDelete(cctx, "এই চ্যাট") { vm.deleteConversation(c.id) } }.padding(6.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { showHistory = false }) { Text("Close") }
            },
        )
    }
    ScreenScaffold("NOVA AI", { nav.popBackStack() }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudButton("New Chat", color = Cyan) { vm.newChat() }
            HudButton("History", color = Green) { showHistory = true }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = list,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (msgs.isEmpty()) item {
                Text("Your Personal Living AI Assistant", color = Gray, fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 12.dp))
            }
            items(msgs, key = { it.id }) { Bubble(it) }
        }
        if (busy) Text("NOVA IS THINKING", color = Cyan, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
        if (pdfUploading) Text("PDF আপলোড হচ্ছে…", color = Cyan, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        pendingPdf?.let { p ->
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("📄 ${p.name}", color = Cyan, fontSize = 12.sp, maxLines = 1)
                Text("✕", color = Red, fontSize = 16.sp, modifier = Modifier.clickable { vm.clearPdf() }.padding(6.dp))
            }
        }
        pending?.let { p ->
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Thumb(p.path, 48)
                Text("✕", color = Red, fontSize = 16.sp, modifier = Modifier.clickable { vm.clearImage() }.padding(6.dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("📎", fontSize = 20.sp, modifier = Modifier.clickable {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }.padding(end = 4.dp))
            Text("PDF", color = Cyan, fontSize = 13.sp, modifier = Modifier.clickable {
                pdfPicker.launch(arrayOf("application/pdf"))
            }.padding(end = 8.dp))
            HudTextField(
                value = input, onValueChange = { input = it }, modifier = Modifier.weight(1f),
                placeholder = { Text("Message Nova…") }, maxLines = 4
            )
            Spacer(Modifier.width(8.dp))
            HudButton("SEND", color = Green) { if (!busy) { vm.send(input); input = "" } }
        }
    }
}

@Composable
private fun Thumb(path: String, size: Int) {
    val bmp = remember(path) { BitmapFactory.decodeFile(path)?.asImageBitmap() }
    if (bmp != null) {
        Image(bmp, null, Modifier.size(size.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun Bubble(m: MessageEntity) {
    val mine = m.role == "user"
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(12.dp))
                .background(if (mine) Color(0xFF1A2622) else CardBg).padding(12.dp)
        ) {
            m.imagePath?.let { Thumb(it, 160); Spacer(Modifier.height(8.dp)) }
            m.thinkContent?.takeIf { it.isNotBlank() }?.let { think ->
                var open by remember(m.id) { mutableStateOf(false) }
                Text(if (open) "▾ Thinking..." else "▸ Thinking...", color = Gray, fontSize = 11.sp,
                    modifier = Modifier.clickable { open = !open }.padding(bottom = 4.dp))
                if (open) Text(think, color = Gray, fontSize = 11.sp, lineHeight = 14.sp,
                    modifier = Modifier.padding(bottom = 6.dp))
            }
            MarkdownText(
                m.content,
                color = when { m.isError -> Red; mine -> Color.White; else -> Green },
            )
        }
    }
}
