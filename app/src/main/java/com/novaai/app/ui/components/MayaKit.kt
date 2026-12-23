package com.novaai.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.novaai.app.ui.theme.*

/**
 * Maya-র পেজ কাঠামো (বড় rounded card, ভেতরে raised toggle card, pill, gradient বোতাম,
 * চিপ, nav row, model card, dialog) — Nova-র dark HUD রঙে। সব নতুন settings পেজ এটা ব্যবহার করে।
 */
private val CardShape = RoundedCornerShape(20.dp)
private val InnerShape = RoundedCornerShape(14.dp)

@Composable
fun MCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 4.dp).clip(CardShape).background(Panel)
            .border(1.dp, SetLine, CardShape).padding(12.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        content = content
    )
}

@Composable
fun MHeader(icon: String, title: String, subtitle: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 2.dp)) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(DeepGreen)
                .border(1.dp, Green, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) { Text(icon, color = Color.White, fontSize = 20.sp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            if (subtitle.isNotBlank()) Text(subtitle, color = Dim, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
fun MInner(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(InnerShape).background(PanelAlt)
            .border(1.dp, Line, InnerShape).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        content = content
    )
}

@Composable
fun MToggle(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) {
    MInner {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                if (sub.isNotBlank()) Text(sub, color = Dim, fontSize = 12.sp, lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.width(10.dp))
            Switch(
                checked = on, onCheckedChange = onChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.Black, checkedTrackColor = Green,
                    uncheckedThumbColor = Dim, uncheckedTrackColor = Panel)
            )
        }
    }
}

@Composable
fun MLabel(text: String) {
    Text(text, color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp, start = 4.dp))
}

@Composable
fun MPill(text: String, color: Color = Dim) {
    Text(text, color = color, fontSize = 12.sp,
        modifier = Modifier.padding(end = 6.dp, top = 4.dp).clip(RoundedCornerShape(50)).background(PanelAlt)
            .border(1.dp, Line, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp))
}

@Composable
fun MPrimary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier.fillMaxWidth().padding(vertical = 4.dp).heightIn(min = 48.dp).clip(shape)
            .background(
                if (enabled) Brush.horizontalGradient(listOf(Color(0xFF00B368), Cyan))
                else Brush.horizontalGradient(listOf(Line, Line)), shape)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = if (enabled) Color.Black else Dim, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun MSecondary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier.fillMaxWidth().padding(vertical = 4.dp).heightIn(min = 46.dp).clip(shape)
            .background(PanelAlt).border(1.dp, if (enabled) Cyan else Line, shape)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = if (enabled) Color.White else Dim, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun MAction(text: String, color: Color = Cyan, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(text, color = color, fontSize = 14.sp, fontWeight = FontWeight.Medium,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp))
}

@Composable
fun MChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Text(text, color = if (selected) Color.Black else Color.White, fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(end = 6.dp, top = 2.dp, bottom = 2.dp).clip(shape)
            .background(if (selected) Cyan else PanelAlt)
            .border(1.dp, if (selected) Cyan else Line, shape)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp), maxLines = 1, softWrap = false)
}

/** আইকন + শিরোনাম + বর্ণনা + › (Maya-র nav card)। */
@Composable
fun MNavRow(icon: String, title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(CardShape).background(Panel)
            .border(1.dp, SetLine, CardShape).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(PanelAlt)
            .border(1.dp, Line, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Text(icon, color = Cyan, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            if (sub.isNotBlank()) Text(sub, color = Dim, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Text("›", color = Cyan, fontSize = 24.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

/** রঙিন বিন্দু + নোট (Maya-র গোলাপি/সবুজ ডট notice)। */
@Composable
fun MNote(text: String, dot: Color = Orange) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(InnerShape).background(PanelAlt)
            .border(1.dp, Line, InnerShape).padding(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(10.dp))
        Text(text, color = Color.White, fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium)
    }
}

/** Progress বার (percent<0 হলে indeterminate)। */
@Composable
fun MProgress(percent: Int) {
    if (percent < 0) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp),
        color = Cyan, trackColor = Line)
    else LinearProgressIndicator(progress = { percent.coerceIn(0, 100) / 100f },
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), color = Cyan, trackColor = Line)
}

@Composable
fun MAvatar(text: String) {
    Box(Modifier.size(46.dp).clip(CircleShape)
        .background(Brush.linearGradient(listOf(Color(0xFF00B368), Cyan))),
        contentAlignment = Alignment.Center) {
        Text(text, color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun MDialog(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Panel)
                .border(1.dp, Line, RoundedCornerShape(24.dp)).padding(20.dp),
            content = content
        )
    }
}

@Composable
fun MDialogTitle(text: String) {
    Text(text, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(bottom = 10.dp))
}

@Composable
fun MDialogButtons(cancel: String, ok: String, okEnabled: Boolean = true,
                   onCancel: () -> Unit, onOk: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
        MAction(cancel, Dim, onClick = onCancel)
        Spacer(Modifier.width(8.dp))
        MAction(ok, if (okEnabled) Cyan else Dim) { if (okEnabled) onOk() }
    }
}
