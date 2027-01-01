package com.smartheritage.feature.cameraar.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/**
 * Spatial Heritage Editorial Design System (BigTech Craft — VisionOS / Apple Maps / Airbnb / Perplexity).
 * Uses refined obsidian glass alpha surfaces (zero heavy per-frame GPU blur) for sustained 55–60 FPS on SM8650.
 */
@Immutable
object HeritagePalette {
    val ObsidianCanvas = Color(0xFF0A0E0D)
    val GlassSurface = Color(0xCF0E1513)        // rgba(14, 21, 19, 0.81)
    val GlassSurfaceStrong = Color(0xE60C1311)  // rgba(12, 19, 17, 0.90)
    val GlassSheet = Color(0xF20B1210)          // rgba(11, 18, 16, 0.95)
    val ElevatedCard = Color(0x0FFFFFFF)        // rgba(255, 255, 255, 0.06)
    val ControlPill = Color(0x16FFFFFF)         // rgba(255, 255, 255, 0.085)
    val HairlineBorder = Color(0x1AFFFFFF)      // 0.75dp rgba(255, 255, 255, 0.10)
    val HairlineBorderStrong = Color(0x2BFFFFFF)

    val IvoryPrimary = Color(0xFFF5F2EB)
    val ObsidianInk = Color(0xFF0F1714)
    val SageSecondary = Color(0xFFA8B3AF)
    val MutedMeta = Color(0xFF7B8883)

    val HeritageGold = Color(0xFFD9B36C)
    val HeritageGoldTint = Color(0x24D9B36C)    // rgba(217, 179, 108, 0.14)

    val VerifiedJade = Color(0xFF35C292)
    val VerifiedJadeTint = Color(0x2435C292)    // rgba(53, 194, 146, 0.14)

    val CoralRecord = Color(0xFFD9534F)
    val CoralRecordTint = Color(0x2ED9534F)

    val WarmAmber = Color(0xFFE6A957)
}

object HeritageDimens {
    val SheetTopRadius = 24.dp
    val CardRadius = 16.dp
    val ThumbRadius = 12.dp
    val PillRadius = 999.dp
    val HairlineWidth = 0.75.dp
}

val TabularNumberStyle = TextStyle(
    fontFeatureSettings = "tnum",
)

val TelemetryMonoStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontFeatureSettings = "tnum",
)
