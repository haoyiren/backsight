package com.example.vlocguide.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFFF6CF40)
val Mint = Color(0xFF7FFFD4)
val Warn = Color(0xFFFFB74D)
val Danger = Color(0xFFFF8A80)
val Panel = Color(0xCC1C1C1E)
val Card = Color(0xFF26262A)
val SubText = Color(0x99FFFFFF)
val TechText = Color(0x99A0A0A0)

private val scheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color.Black,
    secondary = Mint,
    background = Color.Black,
    surface = Card,
    onBackground = Color.White,
    onSurface = Color.White,
)

@Composable
fun VlocTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
