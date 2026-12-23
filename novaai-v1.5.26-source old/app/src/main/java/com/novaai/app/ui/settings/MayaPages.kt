package com.novaai.app.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novaai.app.App
import com.novaai.app.AppViewModel
import com.novaai.app.data.Backup
import com.novaai.app.ui.components.*
import com.novaai.app.ui.theme.*
import kotlinx.coroutines.launch

@Composable
internal fun BackupPage(vm: AppViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    val memories by vm.memories.collectAsState()
    val conversations by vm.conversations.collectAsState(initial = emptyList())
    val aliases by vm.aliases.collectAsState()
    val app = ctx.applicationContext as App

    fun run(failed: String, block: suspend () -> String) {
        scope.launch { status = runCatching { block() }.getOrElse { "$failed: ${it.message}" } }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) run("Backup হয়নি") {
            val json = Backup.exportJson(app)
            val out = ctx.contentResolver.openOutputStream(uri) ?: error("ফাইল খোলা যায়নি")
            out.use { it.write(json.toByteArray()) }
            "✓ Backup সেভ হলো"
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run("Restore হয়নি") {
            val json = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("ফাইল পড়া যায়নি")
            Backup.importJson(app, json)
        }
    }

    MCard {
        MHeader("☁", "কী কী backup হয়", "Nova আপনার সম্পর্কে যা শিখেছে")
        CountRow("Memories", "Nova-র মনে রাখা কথা", memories.size)
        CountRow("Conversations", "সেভ হওয়া chat", conversations.size)
        CountRow("Aliases", "আপনার দেওয়া ডাকনাম", aliases.size)
        MNote("API key backup ফাইলে থাকে না।", Green)
    }
    MCard {
        MHeader("↗", "Export", "একটা কপি সেভ করুন বা অন্য ফোনে পাঠান")
        MPrimary("Backup ফাইল সেভ করুন") { save.launch("novaai-backup.json") }
        MSecondary("Backup শেয়ার করুন") {
            run("Share হয়নি") {
                val file = java.io.File(ctx.cacheDir, "share/novaai-backup.json")
                file.parentFile?.mkdirs()
                file.writeText(Backup.exportJson(app))
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                val send = Intent(Intent.ACTION_SEND).setType("application/json")
                    .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                ctx.startActivity(Intent.createChooser(send, "Backup শেয়ার"))
                ""
            }
        }
    }
    MCard {
        MHeader("↻", "Restore", "অন্য ডিভাইসের backup এখানে আনুন")
        MPrimary("Backup ফাইল বাছুন") { pick.launch(arrayOf("application/json", "text/plain", "*/*")) }
        MNote("Restore শুধু যোগ করে, আগের কিছু মুছে ফেলে না।", Green)
    }
    if (status.isNotBlank()) Text(status, color = Cyan, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
}

@Composable
private fun CountRow(title: String, sub: String, count: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.sp)
            Text(sub, color = Dim, fontSize = 12.sp)
        }
        Text("$count", color = Cyan, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}
