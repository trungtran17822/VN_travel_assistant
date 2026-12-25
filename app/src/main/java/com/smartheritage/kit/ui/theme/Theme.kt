package com.smartheritage.kit.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val HeritageForestDeep = Color(0xFF0A2920)
val HeritageForestSurface = Color(0xFF10382C)
val HeritageWhite = Color(0xFFFFFFFF)
val HeritageMint = Color(0xFF6EE7B7)
val HeritageGold = Color(0xFFD8B36A)

private val SmartHeritageColorScheme = darkColorScheme(
    primary = HeritageWhite,
    onPrimary = HeritageForestDeep,
    secondary = HeritageMint,
    onSecondary = HeritageForestDeep,
    tertiary = HeritageGold,
    background = HeritageForestDeep,
    onBackground = HeritageWhite,
    surface = HeritageForestSurface,
    onSurface = HeritageWhite,
)

@Composable
fun SmartHeritageTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SmartHeritageColorScheme,
        content = content,
    )
}
