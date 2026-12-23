package com.novaai.app.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.animation.core.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.sp
import com.novaai.app.ui.theme.*

/** Rectangle with two cut corners (HUD tag look). */
class CutShape(private val cut: Dp = 12.dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        // Archer CutShape: all four corners cut, c = 12f px
        val c = 12f
        val p = Path().apply {
            moveTo(c, 0f); lineTo(size.width - c, 0f); lineTo(size.width, c)
            lineTo(size.width, size.height - c); lineTo(size.width - c, size.height)
            lineTo(c, size.height); lineTo(0f, size.height - c); lineTo(0f, c); close()
        }
        return Outline.Generic(p)
    }
}

/**
 * Archer 2.1.2 PremiumBackground: radial gradient + 44dp grid
 * (cyan #00E5FF alpha 0.16, 1.25dp line) + 80 ambient drifting particles.
 * Used only on Home, Tasks/Notes and Today Headlines pages.
 */
@Composable
fun PremiumBackground(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "premium-bg")
    val drift by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(60000, easing = LinearEasing), RepeatMode.Restart),
        label = "ambient-drift",
    )
    val seeds = remember { List(80) { i -> ((i * 7919) % 1000) / 1000f to ((i * 104729) % 1000) / 1000f } }
    Canvas(modifier = modifier.fillMaxSize().background(Bg)) {
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFF00222B).copy(alpha = 0.42f), Color.Transparent),
                center = Offset(size.width / 2f, size.height * 0.35f),
                radius = size.maxDimension * 0.75f,
            )
        )
        val step = 44.dp.toPx()
        val line = Color(0xFF00E5FF).copy(alpha = 0.16f)
        val w = 1.25.dp.toPx()
        var x = 0f
        while (x < size.width) { drawLine(line, Offset(x, 0f), Offset(x, size.height), w); x += step }
        var y = 0f
        while (y < size.height) { drawLine(line, Offset(0f, y), Offset(size.width, y), w); y += step }
        seeds.forEachIndexed { i, (sx, sy) ->
            val px = ((sx + drift * 0.03f * (1 + i % 3)) % 1f) * size.width
            val py = ((sy - drift * 0.05f * (1 + i % 4) + 1f) % 1f) * size.height
            drawCircle(Color(0xFF00E5FF).copy(alpha = 0.10f + 0.12f * ((i % 5) / 4f)), 1.5f + (i % 3), Offset(px, py))
        }
    }
}

@Composable
fun HudButton(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Cyan,
    onClick: () -> Unit
) {
    val shape = CutShape(8.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(PanelAlt)
            .border(1.dp, color, shape)
            .clickable(onClick = onClick)
            .heightIn(min = 36.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1)
    }
}

@Composable
fun HudCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(LocalSurface.current?.first ?: Color(0xFF0A1318))
            .border(1.dp, LocalSurface.current?.second ?: Color(0xFF1B3B45), shape)
            .padding(12.dp),
        content = content
    )
}

@Composable
fun ScreenScaffold(title: String, onBack: () -> Unit, scrollable: Boolean = false, scrollState: androidx.compose.foundation.ScrollState? = null, premium: Boolean = false, tabs: List<Pair<String, () -> Unit>>? = null, selectedTab: String = "", background: androidx.compose.ui.graphics.Brush? = null, actions: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Bg).then(if (background != null) Modifier.background(background) else Modifier)) {
        if (premium) PremiumBackground()
        Column(
            Modifier.fillMaxSize()
                .statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = Green, fontSize = 26.sp, modifier = Modifier.clickable(onClick = onBack).padding(end = 12.dp))
            if (tabs == null) {
                Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = 2.sp)
                Spacer(Modifier.weight(1f))
                actions()
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tabs.forEach { (label, go) ->
                        val sel = label == selectedTab
                        Box(
                            Modifier.clip(RoundedCornerShape(10.dp))
                                .background(if (sel) Green.copy(alpha = 0.18f) else Panel)
                                .border(1.dp, if (sel) Green else Line, RoundedCornerShape(10.dp))
                                .clickable(onClick = go)
                                .heightIn(min = 36.dp)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, color = if (sel) Green else Dim, fontSize = 11.sp,
                                fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        Spacer(Modifier.height(10.dp))
        if (scrollable) {
            Column(Modifier.weight(1f).verticalScroll(scrollState ?: rememberScrollState())) { content() }
        } else content()
        }
    }
}


/** All inputs share the Settings Hub search bar look. */
@Composable
fun HudTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    search: Boolean = false
) {
    val shape = RoundedCornerShape(14.dp)
    val surface = LocalSurface.current
    val hintStyle = TextStyle(color = Dim, fontSize = 14.sp)
    Column(modifier) {
        if (label != null) {
            androidx.compose.material3.ProvideTextStyle(hintStyle.copy(fontSize = 11.sp)) { label() }
            Spacer(Modifier.height(4.dp))
        }
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            singleLine = singleLine,
            maxLines = maxLines,
            visualTransformation = visualTransformation,
            textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Cyan),
            decorationBox = { inner ->
                Row(
                    Modifier.fillMaxWidth().clip(shape).background(surface?.first ?: Panel).border(1.dp, surface?.second ?: Line, shape)
                        .heightIn(min = 46.dp).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (search) { Text("🔍", fontSize = 14.sp); Spacer(Modifier.width(10.dp)) }
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty() && placeholder != null) {
                            androidx.compose.material3.ProvideTextStyle(hintStyle) { placeholder() }
                        }
                        inner()
                    }
                }
            }
        )
    }
}
