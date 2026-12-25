package com.smartheritage.feature.cameraar.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.orchestrator.SystemTelemetry
import com.smartheritage.core.thermal.ThermalTier
import java.util.Locale

private val HudForest = Color(0xE60A2920)
private val HudBorder = Color(0x4DFFFFFF)
private val HudAccent = Color(0xFF6EE7B7)
private val HudWarm = Color(0xFFFBBF24)
private val HudHot = Color(0xFFF87171)

/**
 * QVIC / Snapdragon Edge-AI Telemetry HUD (toggled via triple-tap on the top-left Heritage Badge,
 * or auto-enabled by QDC ADB Intent `--ez show_hud true`).
 *
 * Displays:
 *  - State, Active Backend, Vision Latency (ms), Geo-RAG Latency (ms), FPS, Depth FPS,
 *    RAM MB, VRAM MB, Thermal Tier + LOD (`_high`/`_med`/`_low`)
 *  - Toggle: "Depth Occlusion Preview"
 *  - Debug/Demo Slider: "Simulate Temp (32°C - 46°C)" to live-demo COOL/WARM/HOT + SnapshotARMode
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QvicTelemetryHud(
    telemetry: SystemTelemetry,
    depthOcclusionPreview: Boolean,
    isDebugOrDemo: Boolean,
    isQdcReplayMode: Boolean,
    activeFeedName: String,
    monuments: List<Monument>,
    language: AppLanguage,
    onToggleDepthPreview: () -> Unit,
    onSimulateTemperature: (Float?) -> Unit,
    onSelectMonument: (String) -> Unit,
    onResetIdle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val thermalColor = when (telemetry.thermalTier) {
        ThermalTier.COOL -> HudAccent
        ThermalTier.WARM -> HudWarm
        ThermalTier.HOT -> HudHot
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(HudForest)
            .border(1.dp, HudBorder, RoundedCornerShape(16.dp))
            .padding(12.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "QVIC EDGE-AI TELEMETRY HUD",
                color = HudAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = if (isQdcReplayMode) "QDC:$activeFeedName" else "LIVE SNAPDRAGON",
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
            )
        }

        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
        Spacer(Modifier.height(6.dp))

        MetricRow("State", telemetry.state.name, HudAccent)
        MetricRow("Active Backend", telemetry.runtimeBackendLabel, Color.White)
        MetricRow(
            "Vision / Depth ms",
            String.format(
                Locale.US,
                "V:%.2f ms (Rel#%d) | D:%.1f ms",
                telemetry.visionLatencyMs,
                telemetry.visionBufferReleaseCount,
                telemetry.depthLatencyMs,
            ),
            Color.White,
        )
        MetricRow(
            "Geo-RAG Latency",
            String.format(Locale.US, "%.2f ms (CPU <15ms)", telemetry.geoRagLatencyMs),
            HudAccent,
        )
        MetricRow(
            "FPS / Depth FPS",
            "${telemetry.actualFps}/${telemetry.targetArFps} fps  |  Depth ${telemetry.depthFps} fps",
            Color.White,
        )
        MetricRow(
            "RAM (Real) / VRAM",
            buildString {
                append("${telemetry.ramMb} MB (N:${telemetry.nativeHeapMb}+J:${telemetry.jvmHeapMb}) | V:${telemetry.vramMb} MB")
                if (telemetry.ramWarningActive) append(" ⚠>2.5GB")
                if (telemetry.cachePurgeCount > 0) append(" P#${telemetry.cachePurgeCount}")
            },
            if (telemetry.ramWarningActive) HudHot else Color.White,
        )
        MetricRow(
            "Thermal Tier",
            String.format(
                Locale.US,
                "%s (%.1f°C) • LOD %s%s",
                telemetry.thermalTier.name,
                telemetry.temperatureCelsius,
                telemetry.activeLod.suffix,
                if (telemetry.snapshotArMode) " • SNAPSHOT" else "",
            ),
            thermalColor,
        )

        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = Color.White.copy(alpha = 0.14f))

        // Toggle: Depth Occlusion Preview
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        ) {
            Text(
                text = "Depth Occlusion Preview",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            Switch(
                checked = depthOcclusionPreview,
                onCheckedChange = { onToggleDepthPreview() },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFF0A2920),
                    checkedTrackColor = HudAccent,
                    uncheckedTrackColor = Color.White.copy(alpha = 0.2f),
                ),
            )
        }

        // Debug/Demo Temperature Simulator (32°C - 46°C)
        if (isDebugOrDemo) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = String.format(
                        Locale.US,
                        "Simulate Temp (32°C - 46°C): %.1f°C",
                        telemetry.temperatureCelsius,
                    ),
                    color = thermalColor,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Reset",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 10.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable { onSimulateTemperature(null) }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Slider(
                value = telemetry.temperatureCelsius.coerceIn(32f, 46f),
                onValueChange = { onSimulateTemperature(it) },
                valueRange = 32f..46f,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = thermalColor,
                    inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                ),
                modifier = Modifier.height(28.dp),
            )
        }

        // Quick Judge Monument & IDLE Switcher
        if (monuments.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                monuments.forEach { m ->
                    val selected = telemetry.lockedMonumentId == m.id
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) Color.White else Color.White.copy(alpha = 0.12f))
                            .clickable { onSelectMonument(m.id) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = m.shortName(language),
                            color = if (selected) Color(0xFF0A2920) else Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0x55F87171))
                        .clickable { onResetIdle() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "IDLE (Free VRAM)",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String, valueColor: Color) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            color = valueColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
        )
    }
}
