package com.novaai.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novaai.app.ui.theme.Cyan
import com.novaai.app.ui.theme.PanelAlt

/** হালকা markdown: heading, bold, italic, inline code, code block, bullet/numbered list, link। */
@Composable
fun MarkdownText(text: String, color: Color, fontSize: Int = 13) {
    val blocks = mutableListOf<Pair<Boolean, String>>()
    var inCode = false
    val codeBuf = StringBuilder()
    for (raw in text.lines()) {
        if (raw.trimStart().startsWith("```")) {
            if (inCode) { blocks += true to codeBuf.toString().trimEnd(); codeBuf.clear(); inCode = false }
            else inCode = true
            continue
        }
        if (inCode) codeBuf.appendLine(raw) else blocks += false to raw.trimEnd()
    }
    if (inCode && codeBuf.isNotEmpty()) blocks += true to codeBuf.toString().trimEnd()
    Column {
        for ((isCode, line) in blocks) {
            if (isCode) {
                Text(
                    line, color = Cyan, fontSize = (fontSize - 1).sp,
                    fontFamily = FontFamily.Monospace, lineHeight = (fontSize + 3).sp,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(PanelAlt).padding(8.dp),
                )
                continue
            }
            val t = line.trim()
            when {
                t.isEmpty() -> Text("", fontSize = 6.sp)
                t.startsWith("### ") -> Text(inline(t.drop(4)), color = color,
                    fontSize = (fontSize + 1).sp, fontWeight = FontWeight.Bold)
                t.startsWith("## ") -> Text(inline(t.drop(3)), color = color,
                    fontSize = (fontSize + 2).sp, fontWeight = FontWeight.Bold)
                t.startsWith("# ") -> Text(inline(t.drop(2)), color = color,
                    fontSize = (fontSize + 3).sp, fontWeight = FontWeight.Bold)
                t.startsWith("- ") || t.startsWith("* ") || t.startsWith("• ") ->
                    Text(inline("•  " + t.drop(2)), color = color, fontSize = fontSize.sp,
                        lineHeight = (fontSize + 4).sp, modifier = Modifier.padding(start = 6.dp))
                Regex("^\\d+[.)] ").containsMatchIn(t) ->
                    Text(inline(t), color = color, fontSize = fontSize.sp,
                        lineHeight = (fontSize + 4).sp, modifier = Modifier.padding(start = 6.dp))
                t.startsWith("> ") ->
                    Text(inline(t.drop(2)), color = color.copy(alpha = 0.8f), fontSize = fontSize.sp,
                        fontStyle = FontStyle.Italic, modifier = Modifier.padding(start = 10.dp))
                else -> Text(inline(line), color = color, fontSize = fontSize.sp,
                    lineHeight = (fontSize + 4).sp)
            }
        }
    }
}

private fun inline(s: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < s.length) {
        when {
            s.startsWith("**", i) -> {
                val end = s.indexOf("**", i + 2)
                if (end > i) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(s.substring(i + 2, end)) }
                    i = end + 2
                } else { append(s[i]); i++ }
            }
            s[i] == '`' -> {
                val end = s.indexOf('`', i + 1)
                if (end > i) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = Cyan)) {
                        append(s.substring(i + 1, end))
                    }
                    i = end + 1
                } else { append(s[i]); i++ }
            }
            s[i] == '*' || s[i] == '_' -> {
                val end = s.indexOf(s[i], i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(s.substring(i + 1, end)) }
                    i = end + 1
                } else { append(s[i]); i++ }
            }
            s[i] == '[' -> {
                val close = s.indexOf("](", i)
                val end = if (close > i) s.indexOf(')', close) else -1
                if (close > i && end > close) {
                    withStyle(SpanStyle(color = Cyan)) { append(s.substring(i + 1, close)) }
                    i = end + 1
                } else { append(s[i]); i++ }
            }
            else -> { append(s[i]); i++ }
        }
    }
}
