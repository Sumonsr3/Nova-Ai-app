package com.novaai.app.ui.soul
import com.novaai.app.ui.theme.*

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.data.Souls
import com.novaai.app.ui.home.AvatarFigure

private val PageBg = Color(0xFF0A0D0C)
private val ChipBg = Panel
private val ChipBorder = Line
private val SelBg = DeepGreen
private val Accent = Color(0xFF69E285)
private val LabelGray = Color(0xFF8A9A93)
private val IdleGray = Color(0xFFA9B6B0)

@Composable
private fun Section(text: String) {
    Text(text, color = LabelGray, fontSize = 11.sp, letterSpacing = 2.sp,
        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
}

@Composable
private fun Text(text: String, modifier: Modifier = Modifier, color: Color, fontSize: androidx.compose.ui.unit.TextUnit,
                 letterSpacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
                 fontWeight: FontWeight? = null, textAlign: TextAlign? = null) =
    androidx.compose.material3.Text(text, modifier, color = color, fontSize = fontSize, letterSpacing = letterSpacing,
        fontWeight = fontWeight, textAlign = textAlign)

@Composable
private fun Chip(text: String, selected: Boolean, idle: Color, modifier: Modifier = Modifier, height: Int = 40, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier.height(height.dp).clip(shape)
            .background(if (selected) SelBg else ChipBg)
            .border(BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) Accent else ChipBorder), shape)
            .clickable(onClick = onClick).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (selected) Accent else idle, fontSize = 13.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun NameRow(label: String, saved: String, hint: String, onSave: (String) -> Unit) {
    var v by remember(saved) { mutableStateOf(saved) }
    Section(label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        val shape = RoundedCornerShape(14.dp)
        Box(
            Modifier.weight(1f).height(40.dp).clip(shape).background(com.novaai.app.ui.theme.Panel).border(1.dp, com.novaai.app.ui.theme.Line, shape).padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (v.isEmpty()) Text(hint, color = LabelGray, fontSize = 14.sp)
            BasicTextField(
                v, { v = it }, singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                cursorBrush = SolidColor(Accent), modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.height(40.dp).clip(RoundedCornerShape(50)).background(Accent)
                .clickable { onSave(v) }.padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center
        ) { Text("Save", color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
fun SoulScreen(vm: AppViewModel, nav: NavController) {
    val soul by vm.soulId.collectAsState()
    val avatar by vm.persona.collectAsState()
    val voice by vm.liveVoice.collectAsState()
    val userName by vm.userName.collectAsState()
    val aiName by vm.aiName.collectAsState()

    Column(
        Modifier.fillMaxSize().background(PageBg)
            .statusBarsPadding().navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = Green, fontSize = 26.sp, modifier = Modifier.clickable { nav.popBackStack() }.padding(end = 12.dp))
            Text("Soul Persona Core", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        Spacer(Modifier.height(10.dp))

        // বাছাই করা avatar-এর ছবি, বদলালে ডট transition
        Box(Modifier.fillMaxWidth(0.27f).aspectRatio(1f)) {
            AvatarFigure(avatar, false, Modifier.fillMaxSize())
        }

        NameRow("AI NAME", aiName, "Nova") { vm.setAiName(it) }
        NameRow("YOUR NAME", userName, "Your name") { vm.setUserName(it) }

        Section("HERO VISUAL AVATAR MODE")
        Text("Choose how Nova AI appears on the main screen.", color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((id, label) in listOf("orb" to "Orb", "female" to "Female", "male" to "Male"))
                Chip(label, avatar == id, IdleGray, Modifier.weight(1f), 40) { vm.setPersona(id) }
        }

        Section("ORB VOICE IDENTITY GENDER")
        Text("The Orb can speak with any Male or Female persona.", color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Chip("FEMALE", voice !in Souls.all.filter { it.gender == com.novaai.app.data.SoulGender.MALE }.map { it.voice } + "Charon", IdleGray, Modifier.weight(1f), 40) { vm.setVoice("Aoede") }
            Chip("MALE", voice in Souls.all.filter { it.gender == com.novaai.app.data.SoulGender.MALE }.map { it.voice } + "Charon", IdleGray, Modifier.weight(1f), 40) { vm.setVoice("Charon") }
        }

        // পুরুষ persona-দের যেকোনো voice মানেই MALE
        val maleVoices = Souls.all.filter { it.gender == com.novaai.app.data.SoulGender.MALE }.map { it.voice }.toSet() + "Charon"
        val femaleList = when (avatar) { "female" -> true; "male" -> false; else -> voice !in maleVoices }
        Section(when (avatar) {
            "female" -> "SELECT FEMALE PERSONA"
            "male" -> "SELECT MALE PERSONA"
            else -> if (femaleList) "SELECT FEMALE ORB PERSONA" else "SELECT MALE ORB PERSONA"
        })
        val want = if (femaleList) com.novaai.app.data.SoulGender.FEMALE else com.novaai.app.data.SoulGender.MALE
        Souls.all.filter { it.gender == want || it.gender == com.novaai.app.data.SoulGender.NEUTRAL }.forEach { s ->
            val sel = soul == s.id
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(shape)
                    .background(if (sel) SelBg else ChipBg)
                    .border(BorderStroke(if (sel) 1.5.dp else 1.dp, if (sel) Accent else ChipBorder), shape)
                    .clickable {
                        val v = if (s.gender == want) s.voice else if (femaleList) "Aoede" else "Charon"
                        vm.setSoul(s.id, keepAvatar = avatar, keepVoice = v)
                    }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s.label, color = if (sel) Accent else Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (s.description.isNotBlank()) Text(s.description, color = LabelGray, fontSize = 12.sp)
                }
                if (sel) Text("Active", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}
