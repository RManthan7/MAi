package com.mai.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object MaiColors {
    val Background = Color(0xFF0E1416)
    val Bar = Color(0xFF0B1012)
    val Card = Color(0xFF161F22)
    val CardElevated = Color(0xFF1C272B)
    val Border = Color(0xFF233036)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextMuted = Color(0xFF94A3B8)
    val Cyan = Color(0xFF4CD7F6)
    val CyanDeep = Color(0xFF06B6D4)
    val CyanSoft = Color(0x1F4CD7F6)
    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFFBBF24)
    val Danger = Color(0xFFF87171)
}

private val MaiColorScheme = darkColorScheme(
    primary = MaiColors.Cyan,
    onPrimary = Color(0xFF061014),
    secondary = MaiColors.CyanDeep,
    background = MaiColors.Background,
    onBackground = MaiColors.TextPrimary,
    surface = MaiColors.Card,
    onSurface = MaiColors.TextPrimary,
    surfaceVariant = MaiColors.Bar,
    onSurfaceVariant = MaiColors.TextMuted,
    outline = MaiColors.Border,
    error = MaiColors.Danger,
)

@Composable
fun MaiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MaiColorScheme,
        content = content,
    )
}
