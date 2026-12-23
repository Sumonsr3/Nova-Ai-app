package com.novaai.app.ui.search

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
import kotlinx.coroutines.launch

/** পুরোনো চ্যাট, লাইভ ভয়েসের ট্রান্সক্রিপ্ট ও মেমরিতে খোঁজা (FTS)। */
@Composable
fun SearchScreen(vm: AppViewModel, nav: NavController) {
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<String>?>(null) }
    val scope = rememberCoroutineScope()
    ScreenScaffold("SEARCH", { nav.popBackStack() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudTextField(q, { q = it }, Modifier.weight(1f), search = true, singleLine = true, placeholder = { Text("What are you looking for?") })
            Spacer(Modifier.width(8.dp))
            HudButton("GO", color = Green) { scope.launch { results = vm.searchHistory(q, 30) } }
        }
        Spacer(Modifier.height(8.dp))
        val r = results
        if (r != null && r.isEmpty()) Text("Nothing found", color = Gray, fontSize = 13.sp)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(r.orEmpty()) { line ->
                Text(line, color = Color.White, fontSize = 13.sp)
            }
        }
    }
}
