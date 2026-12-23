package com.novaai.app.ui.contacts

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
import com.novaai.app.ui.components.ScreenScaffold
import com.novaai.app.ui.theme.*

/** ডাকনাম → কন্টাক্ট: "আম্মুকে কল দাও" বললে এই তালিকা থেকে আসল নাম/নম্বর খোঁজা হয়। */
@Composable
fun AliasScreen(vm: AppViewModel, nav: NavController) {
    val cctx = androidx.compose.ui.platform.LocalContext.current
    val list by vm.aliases.collectAsState()
    var alias by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    ScreenScaffold("ALIASES", { nav.popBackStack() }) {
        Text("Give a nickname (e.g. Mom, Boss) and the contact name or a direct number.", color = Gray, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        HudTextField(alias, { alias = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Nickname") })
        Spacer(Modifier.height(8.dp))
        HudTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Contact name or number") })
        Spacer(Modifier.height(8.dp))
        HudButton("SAVE", color = Green) { vm.saveAlias(alias, name); alias = ""; name = "" }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.alias }) { a ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(a.alias, color = Color.White, fontSize = 13.sp)
                        Text(a.contactName, color = Gray, fontSize = 12.sp)
                    }
                    Text("✕", color = Red, fontSize = 16.sp, modifier = Modifier.clickable { com.novaai.app.ui.components.confirmDelete(cctx, "এই alias") { vm.deleteAlias(a.alias) } }.padding(6.dp))
                }
            }
        }
    }
}
