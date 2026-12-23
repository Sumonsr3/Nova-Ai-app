package com.novaai.app.ui.features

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
import com.novaai.app.ui.components.HudCard
import com.novaai.app.ui.components.HudTextField
import com.novaai.app.ui.components.ScreenScaffold
import com.novaai.app.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun fmt(t: Long) = SimpleDateFormat("dd MMM, hh:mm a", Locale.ENGLISH).format(Date(t))

@Composable
fun LedgerScreen(vm: AppViewModel, nav: NavController) {
    val cctx = androidx.compose.ui.platform.LocalContext.current
    val items by vm.ledgerItems.collectAsState()
    val income = items.filter { it.amount > 0 }.sumOf { it.amount }
    val expense = items.filter { it.amount < 0 }.sumOf { -it.amount }
    val since30 = System.currentTimeMillis() - 30L * 86_400_000L
    val net30 = items.filter { it.at >= since30 }.sumOf { it.amount }
    var editing by remember { mutableStateOf<com.novaai.app.data.LedgerEntity?>(null) }
    var editTitle by remember { mutableStateOf("") }
    var editAmount by remember { mutableStateOf("") }
    var editDueDays by remember { mutableStateOf("") }
    ScreenScaffold("LEDGER", { nav.popBackStack() }) {
        Text("Income ৳$income · Expense ৳$expense · Net ৳${income - expense}", color = Cyan, fontSize = 13.sp)
        Text("Last 30 days net: ৳$net30", color = Gray, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        if (items.isEmpty()) Text("No entries yet.", color = Gray, fontSize = 13.sp)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.id }) { e ->
                HudCard(Modifier.fillMaxWidth()) {
                    Column {
                        Row {
                            Text(e.title, Modifier.weight(1f), color = Color.White, fontSize = 13.sp)
                            Text("${if (e.amount >= 0) "+" else ""}${e.amount} ${e.currency}",
                                color = if (e.amount >= 0) Green else Red, fontSize = 13.sp)
                        }
                        Text(listOf(e.type, e.clientOrVendor, fmt(e.at),
                            if (!e.settled) "Due" else "Settled",
                            e.dueAt?.let { "due " + fmt(it) } ?: "")
                            .filter { it.isNotBlank() }.joinToString(" · "),
                            color = Gray, fontSize = 11.sp)
                        Row {
                            Text(if (e.settled) "Mark due" else "Mark settled", color = Cyan, fontSize = 12.sp,
                                modifier = Modifier.clickable { vm.toggleLedgerSettled(e) }.padding(6.dp))
                            Text("Edit", color = Green, fontSize = 12.sp,
                                modifier = Modifier.clickable {
                                    editing = e; editTitle = e.title
                                    editAmount = e.amount.toString(); editDueDays = ""
                                }.padding(6.dp))
                            Text("Delete", color = Red, fontSize = 12.sp,
                                modifier = Modifier.clickable { com.novaai.app.ui.components.confirmDelete(cctx, "এই হিসাব") { vm.deleteLedger(e) } }.padding(6.dp))
                        }
                    }
                }
            }
        }
    }
    editing?.let { e ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit entry") },
            text = {
                Column {
                    HudTextField(editTitle, { editTitle = it }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("Title") })
                    Spacer(Modifier.height(8.dp))
                    HudTextField(editAmount, { editAmount = it }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("Amount (+ income / - expense)") })
                    Spacer(Modifier.height(8.dp))
                    HudTextField(editDueDays, { editDueDays = it.filter { c -> c.isDigit() } },
                        Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("Due in days (optional)") })
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    vm.editLedger(e, editTitle, editAmount.toDoubleOrNull() ?: e.amount,
                        editDueDays.toIntOrNull())
                    editing = null
                }) { Text("Save") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { editing = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
fun InvoiceScreen(vm: AppViewModel, nav: NavController) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val items by vm.ledgerItems.collectAsState()
    val dues = items.filter { it.type in setOf("due", "bill", "invoice") }
    ScreenScaffold("INVOICE", { nav.popBackStack() }) {
        if (dues.isEmpty()) Text("No invoices/dues yet. Say by voice: \"Note that Arif owes me 500 taka\".",
            color = Gray, fontSize = 13.sp)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(dues, key = { it.id }) { e ->
                HudCard(Modifier.fillMaxWidth()) {
                    Column {
                        Row {
                            Text(e.clientOrVendor.ifBlank { e.title }, Modifier.weight(1f),
                                color = Color.White, fontSize = 13.sp)
                            Text("${e.amount} ${e.currency}", color = Cyan, fontSize = 13.sp)
                        }
                        Text("${e.type} · ${fmt(e.at)} · ${if (e.settled) "Settled" else "Due"}",
                            color = Gray, fontSize = 11.sp)
                        Text("Share PDF", color = Cyan, fontSize = 12.sp,
                            modifier = Modifier.clickable { shareInvoicePdf(ctx, e) }.padding(6.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun VoiceHistoryScreen(vm: AppViewModel, nav: NavController) {
    val msgs by vm.voiceHistory.collectAsState()
    var query by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf<Long?>(null) }
    var toDelete by remember { mutableStateOf<Long?>(null) }
    val sessions = remember(msgs, query) {
        msgs.groupBy { it.sessionId }.map { (sid, l) -> sid to l.sortedBy { it.timestamp } }
            .filter { (_, l) -> query.isBlank() || l.any { it.content.contains(query.trim(), true) } }
            .sortedByDescending { (_, l) -> l.last().timestamp }
    }
    ScreenScaffold("Voice History", { nav.popBackStack() }) {
        HudTextField(query, { query = it }, Modifier.fillMaxWidth(), search = true, singleLine = true, placeholder = { Text("Search") })
        Spacer(Modifier.height(8.dp))
        if (sessions.isEmpty()) Text(if (msgs.isEmpty()) "No voice conversations yet." else "No voice sessions match your search.", color = Gray, fontSize = 13.sp)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sessions, key = { it.first }) { (sid, l) ->
                HudCard(Modifier.fillMaxWidth().clickable { expanded = if (expanded == sid) null else sid }) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(l.firstOrNull { it.role == "user" }?.content ?: l.first().content, color = Color.White, fontSize = 13.sp,
                                    maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                Text("${fmt(l.first().timestamp)} · ${l.size} messages", color = Gray, fontSize = 10.sp)
                            }
                            Text("✕", color = Red, fontSize = 16.sp, modifier = Modifier.clickable { toDelete = sid }.padding(6.dp))
                        }
                        if (expanded == sid) {
                            Spacer(Modifier.height(8.dp))
                            l.forEach { m ->
                                Text(if (m.role == "user") "You" else "Nova", color = Cyan, fontSize = 11.sp)
                                Text(m.content, color = Color.White, fontSize = 13.sp)
                                Spacer(Modifier.height(6.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    toDelete?.let { sid ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete Voice Session") },
            text = { Text("Delete this voice conversation? This cannot be undone.") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.deleteVoiceSession(sid); toDelete = null }) { Text("Delete") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { toDelete = null }) { Text("Cancel") } },
        )
    }
}

/** Invoice PDF বানিয়ে Share sheet (Archer generate_invoice_pdf + share)। */
private fun shareInvoicePdf(ctx: android.content.Context, e: com.novaai.app.data.LedgerEntity) {
    runCatching {
        val doc = android.graphics.pdf.PdfDocument()
        val page = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val paint = android.graphics.Paint().apply { textSize = 16f }
        val c = page.canvas
        var y = 80f
        fun line(t: String, size: Float = 16f) { paint.textSize = size; c.drawText(t, 48f, y, paint); y += size + 14f }
        line("INVOICE", 26f)
        line("Client: ${e.clientOrVendor.ifBlank { e.title }}")
        line("Item: ${e.title}")
        line("Amount: ${e.amount} ${e.currency}")
        line("Type: ${e.type} · ${if (e.settled) "Settled" else "Due"}")
        line("Date: ${fmt(e.at)}")
        e.dueAt?.let { line("Due date: ${fmt(it)}") }
        if (e.note.isNotBlank()) line("Note: ${e.note}")
        doc.finishPage(page)
        val dir = java.io.File(ctx.cacheDir, "updates").apply { mkdirs() }
        val file = java.io.File(dir, "Nova-invoice-${e.id}.pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(android.content.Intent.createChooser(intent, "Share invoice"))
    }
}
