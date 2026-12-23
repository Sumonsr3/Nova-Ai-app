package com.novaai.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

// Colors taken from the reference app's resources (bg, green); accents estimated from screenshots.
val Bg = Color(0xFF070B09)
val CardBg = Color(0xFF0D1512) // Archer Panel
val Green = Color(0xFF00E676)
val Cyan = Color(0xFF5FE1FF) // Archer Cyan
val Panel = Color(0xFF0D1512)
val Line = Color(0xFF1E3A2E)
val Dim = Color(0xFF8FA89B)
val Orange = Color(0xFFFF9100)
val Gray = Color(0xFFB0BEC5)
val Red = Color(0xFFFF5252)
val GridLine = Color(0xFF14505A)
val Gold = Color(0xFFFFC400)
val GreenBright = Color(0xFF00FF66)
val PanelAlt = Color(0xFF0A1416)
val DeepGreen = Color(0xFF16301F)

@Composable
fun NovaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Green, onPrimary = Color.Black,
            background = Bg, onBackground = Color.White,
            surface = CardBg, onSurface = Color.White
        ),
        typography = Typography(
            bodyLarge = TextStyle(fontSize = 13.sp, lineHeight = 17.sp),
            bodyMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
            bodySmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp),
            labelLarge = TextStyle(fontSize = 11.sp, lineHeight = 14.sp),
            labelMedium = TextStyle(fontSize = 11.sp, lineHeight = 14.sp),
            titleMedium = TextStyle(fontSize = 14.sp, lineHeight = 18.sp)
        ),
        content = content
    )
}

// Settings premium palette (midnight navy)
val SetBgTop = Color(0xFF071A1D)
val SetBgBottom = Color(0xFF070B09)
val SetCard = Color(0xF00D1512)
val SetLine = Color(0x5200E5FF)
val SetIcon = Color(0xFF0A1416)

/** Lets a screen recolor shared cards and inputs: card color to border color. */
val LocalSurface = androidx.compose.runtime.staticCompositionLocalOf<Pair<Color, Color>?> { null }
