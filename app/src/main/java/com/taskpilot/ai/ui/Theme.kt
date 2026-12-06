package com.taskpilot.ai.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

val Bg = Color(0xFF0B1220)
val Surface1 = Color(0xFF111B2E)
val Surface2 = Color(0xFF18253F)
val Outline = Color(0xFF2B3D63)
val Accent = Color(0xFF3B82F6)
val Mint = Color(0xFF7CF7C4)
val Muted = Color(0xFF8FA3C8)
val Danger = Color(0xFFE5484D)
val BrandGradient = Brush.linearGradient(listOf(Color(0xFF2563EB), Color(0xFF22D3EE)))

@Composable
fun TaskPilotTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Accent, secondary = Mint, background = Bg, surface = Surface1,
        onPrimary = Color.White, onSurface = Color(0xFFE8EEFB), onBackground = Color(0xFFE8EEFB),
        surfaceVariant = Surface2, outline = Outline),
    content = content)
