package com.example.vlocguide.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Tech blue / white / cyan palette.
val Bg = Color(0xFF050B14)
val BgElevated = Color(0xFF081422)
val Accent = Color(0xFF4CC9F0)
val Mint = Color(0xFF2EE6C5)
val Warn = Color(0xFF60A5FA)
val Danger = Color(0xFFFB7185)
val Panel = Color(0xE60B1A2B)
val Card = Color(0xFF102437)
val Line = Color(0xFF1E3A5F)
val SubText = Color(0xFFB8D2E8)
val TechText = Color(0xFF7FA6C8)
val OnAccent = Color(0xFF03121F)

private val scheme = darkColorScheme(
    primary = Accent,
    onPrimary = OnAccent,
    secondary = Mint,
    background = Bg,
    surface = Card,
    onBackground = Color.White,
    onSurface = Color.White,
)

@Composable
fun VlocTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
