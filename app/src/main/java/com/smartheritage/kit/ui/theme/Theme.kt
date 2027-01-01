package com.smartheritage.kit.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val HeritageObsidian = Color(0xFF0A0E0D)
val HeritageGlassSurface = Color(0xFF101916)
val HeritageIvory = Color(0xFFF5F2EB)
val HeritageJade = Color(0xFF35C292)
val HeritageGold = Color(0xFFD9B36C)

private val SmartHeritageColorScheme = darkColorScheme(
    primary = HeritageIvory,
    onPrimary = HeritageObsidian,
    secondary = HeritageJade,
    onSecondary = HeritageObsidian,
    tertiary = HeritageGold,
    background = HeritageObsidian,
    onBackground = HeritageIvory,
    surface = HeritageGlassSurface,
    onSurface = HeritageIvory,
)

@Composable
fun SmartHeritageTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SmartHeritageColorScheme,
        content = content,
    )
}
