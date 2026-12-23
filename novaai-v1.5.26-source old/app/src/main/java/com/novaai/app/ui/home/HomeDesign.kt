package com.novaai.app.ui.home
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import com.novaai.app.ui.theme.*


import androidx.compose.ui.draw.scale
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.novaai.app.R
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Two opposite corners cut (top-start, bottom-end), as in the reference app. */
val HudCutShape = CutCornerShape(topStart = 10.dp, topEnd = 0.dp, bottomEnd = 10.dp, bottomStart = 0.dp)

/** Corner-cut shape for the side nodes (Archer HomeDesign.kt). */
val NodeCutShape = androidx.compose.foundation.shape.GenericShape { size, _ ->
    val c = 10f
    moveTo(c, 0f)
    lineTo(size.width - c, 0f)
    lineTo(size.width, c)
    lineTo(size.width, size.height - c)
    lineTo(size.width - c, size.height)
    lineTo(c, size.height)
    lineTo(0f, size.height - c)
    lineTo(0f, c)
    close()
}

/** Corner-cut HUD shape (all four corners, c=12) for START AI (Archer CutShape). */
val ArcherCutShape = androidx.compose.foundation.shape.GenericShape { size, _ ->
    val c = 12f
    moveTo(c, 0f)
    lineTo(size.width - c, 0f)
    lineTo(size.width, c)
    lineTo(size.width, size.height - c)
    lineTo(size.width - c, size.height)
    lineTo(c, size.height)
    lineTo(0f, size.height - c)
    lineTo(0f, c)
    close()
}

val HudCyan = Cyan
val HudDim = Dim
val HudPanel = Color(0xFF0A1318)
val HudBorder = Color(0xFF1B3B45)

/** Line icons drawn from 24x24 SVG path data (no icon library needed). */
enum class HudIconKind(val d: String, val filled: Boolean = false) {
    MENU("M4 6h16 M4 12h16 M4 18h10"),
    NHOME("M4 11l8-7 8 7v9h-5v-6H9v6H4z"),
    NCHAT("M4 5h16v11H9l-5 4z"),
    NMEM("M9 18h6 M10 21h4 M12 3a6 6 0 0 1 3 11v1H9v-1a6 6 0 0 1 3-11z"),
    NSOUL("M12 20s-8-5-8-11a4 4 0 0 1 8-1 4 4 0 0 1 8 1c0 6-8 11-8 11z"),
    NSTAR("M12 3l2 7 7 2-7 2-2 7-2-7-7-2 7-2z"),
    NTASK("M4 4h16v16H4z M8 12l3 3 5-6"),
    NNOTE("M6 3h9l4 4v14H6z M9 11h7 M9 15h7"),
    NCLOCK("M12 3a9 9 0 1 0 .01 0z M12 7v5l3 2"),
    NBOT("M5 8h14v11H5z M12 8V4 M9 13v1 M15 13v1"),
    NREPLY("M10 7L4 12l6 5 M4 12h10a6 6 0 0 1 6 6"),
    NUSERS("M12 4a4 4 0 1 0 .01 0z M4 20a8 6 0 0 1 16 0"),
    NSEARCH("M10 4a6 6 0 1 0 .01 0z M15 15l5 5"),
    NGLOBE("M12 3a9 9 0 1 0 .01 0z M3 12h18 M12 3c-5 5-5 13 0 18 M12 3c5 5 5 13 0 18"),
    NNEWS("M4 5h16v14H4z M7 9h10 M7 13h10 M7 16h6"),
    NCHART("M4 4v16h16 M7 15l4-5 3 3 5-7"),
    NGEAR("M4 7h16 M4 17h16 M9 4v6 M15 14v6"),
    NSHIELD("M12 3l8 3v6c0 5-4 8-8 9-4-1-8-4-8-9V6z"),
    NMIC("M9 6a3 3 0 0 1 6 0v5a3 3 0 0 1-6 0z M5 11a7 7 0 0 0 14 0 M12 18v3"),
    NLOG("M4 5h16v14H4z M7 9l3 3-3 3 M12 15h5"),
    HISTORY("M1 4v6h6 M3.51 15a9 9 0 1 0 2.13-9.36L1 10 M12 7v5l3 2"),
    ROBOT("M6 8h12a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2z M12 8V4.5 M11 4.5h2 M9 13v1.5 M15 13v1.5 M2 12.5v3 M22 12.5v3 M9.5 17h5"),
    PIP("M3 5h18v14H3z M12 12h6v5h-6z"),
    BOLT("M13 2L4 14h7l-1 8 9-12h-7z"),
    BUG("M9 7.5a3 3 0 0 1 6 0 M8 10h8v5a4 4 0 0 1-8 0z M12 10v9 M4 13h4 M16 13h4 M5 7l3 2.5 M19 7l-3 2.5 M5 20l3-2.5 M19 20l-3-2.5"),
    CAMERA(
        "M9 3L7.2 5.5H4a2 2 0 0 0-2 2V18a2 2 0 0 0 2 2H20a2 2 0 0 0 2-2V7.5a2 2 0 0 0-2-2H16.8L15 3Z " +
            "M7.8 12.75a4.2 4.2 0 1 0 8.4 0a4.2 4.2 0 1 0-8.4 0Z",
        filled = true,
    ),
    SCREEN("M3 5.5h18v11.5H3z M12 14V9 M9.8 11l2.2-2.2L14.2 11 M8 21h8 M12 17v4"),
    BULB("M9.5 17.5h5 M10.5 21h3 M12 3a6 6 0 0 0-3.7 10.7c.5.4.7.9.7 1.5v.8h6v-.8c0-.6.2-1.1.7-1.5A6 6 0 0 0 12 3z"),
    CHAT("M5 4h14a1.5 1.5 0 0 1 1.5 1.5v10A1.5 1.5 0 0 1 19 17H9.5L5 20.5V17a1.5 1.5 0 0 1-1.5-1.5v-10A1.5 1.5 0 0 1 5 4z M8 9h8 M8 12.5h5"),
    MEDITATE("M10.3 5.2a1.7 1.7 0 1 0 3.4 0a1.7 1.7 0 1 0-3.4 0 M12 9v4.5 M6.5 10.5l5.5 2 5.5-2 M3.5 19c2.5-.8 5-1.2 8.5-1.2s6 .4 8.5 1.2 M7 15c1.8-.8 3.2-1.2 5-1.2s3.2.4 5 1.2"),
    GEAR(
        "M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0 " +
            "M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1 0 2.83 2 2 0 0 1-2.83 0l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-2 2 2 2 0 0 1-2-2v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83 0 2 2 0 0 1 0-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1-2-2 2 2 0 0 1 2-2h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 0-2.83 2 2 0 0 1 2.83 0l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 2-2 2 2 0 0 1 2 2v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 0 2 2 0 0 1 0 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 2 2 2 2 0 0 1-2 2h-.09a1.65 1.65 0 0 0-1.51 1z",
    ),
    MIC("M12 3.5a3 3 0 0 0-3 3V12a3 3 0 0 0 6 0V6.5a3 3 0 0 0-3-3z M6 11a6 6 0 0 0 12 0 M12 17.5V21 M9 21h6"),
    MIC_OFF("M12 3.5a3 3 0 0 0-3 3V12a3 3 0 0 0 6 0V6.5a3 3 0 0 0-3-3z M6 11a6 6 0 0 0 12 0 M12 17.5V21 M9 21h6 M4 4l16 16"),
    CHEVRON("M9 6l6 6-6 6"),
    NOTE("M6 3h9l4 4v14H6z M15 3v4h4 M9 12h6 M9 16h6"),
    SWITCH("M17 1l4 4-4 4 M3 11V9a4 4 0 0 1 4-4h14 M7 23l-4-4 4-4 M21 13v2a4 4 0 0 1-4 4H3"),
}

@Composable
fun HudIcon(
    kind: HudIconKind,
    color: Color,
    modifier: Modifier = Modifier.size(20.dp),
    strokeWidth: Float = 1.8f,
) {
    val path = remember(kind) {
        PathParser().parsePathString(kind.d).toPath().also {
            if (kind.filled) it.fillType = PathFillType.EvenOdd
        }
    }
    Canvas(modifier = modifier) {
        val s = size.minDimension / 24f
        withTransform({ scale(s, s, pivot = Offset.Zero) }) {
            if (kind.filled) {
                drawPath(path, color)
            } else {
                drawPath(
                    path, color,
                    style = Stroke(strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}

/** Wide corner-cut button with icon + label (LIVE CAMERA / SHARE SCREEN). */
@Composable
fun HudWideButton(
    icon: HudIconKind,
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier.height(36.dp)
            .clip(ArcherCutShape)
            .background(PanelAlt)
            .border(1.dp, if (active) Red else Color(0xFF1F5A66), ArcherCutShape)
            .clickable { onClick() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        HudIcon(icon, Color.White, Modifier.size(15.dp))
        Spacer(Modifier.width(7.dp))
        Text(
            label, color = Color.White, fontSize = 11.sp,
            fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1,
        )
    }
}

/** Home grid: Archer PremiumBackground logic. */
@Composable
fun HudGridBackground(modifier: Modifier = Modifier) {
    com.novaai.app.ui.components.PremiumBackground(
        modifier.onGloballyPositioned { homeGridTop.floatValue = it.positionInWindow().y })
}

/** হোমের দাগ কোথা থেকে শুরু (px); কার্ড দাগের সাথে মেলাতে লাগে। */
internal val homeGridTop = androidx.compose.runtime.mutableFloatStateOf(0f)

/** Left-side node with icon chip and dot, like MEMORY/CHAT/SOUL/SETTING. */
@Composable
fun SideNode(
    icon: HudIconKind,
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier.height(38.dp)
            .clip(NodeCutShape)
            .background(PanelAlt)
            .border(1.2.dp, color, NodeCutShape)
            .clickable { onClick() }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(23.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(color.copy(alpha = 0.16f))
                .border(1.dp, color.copy(alpha = 0.7f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            HudIcon(icon, color, Modifier.size(14.dp), 2f)
        }
        Spacer(Modifier.width(7.dp))
        Text(
            label, color = color, fontSize = 11.sp, maxLines = 1,
            fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp,
            modifier = Modifier.weight(1f),
        )
        Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(Color.White))
    }
}

@Composable
fun AvatarFigure(avatar: String, active: Boolean, modifier: Modifier = Modifier, avatarScale: Float = 1f) {
    ParticleAvatar(avatar, active, modifier.aspectRatio(1f))
}
