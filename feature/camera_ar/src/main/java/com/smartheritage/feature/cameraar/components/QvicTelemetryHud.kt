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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.orchestrator.SystemTelemetry
import com.smartheritage.core.thermal.ThermalTier
import com.smartheritage.feature.cameraar.ui.HeritageDimens
import com.smartheritage.feature.cameraar.ui.HeritagePalette
import com.smartheritage.feature.cameraar.ui.TelemetryMonoStyle
import com.smartheritage.feature.voiceguide.VoiceGuideState
import java.util.Locale

/**
 * Collapsible QVIC 2027 Edge-AI Telemetry Inspector Sheet.
 *
 * Clean for everyday tourists (collapsed to a sleek `60 FPS · NPU` mini-pill by default),
 * instantly expandable in 1 tap (or triple-tap on landmark badge / ADB `--ez show_hud true`)
 * for QVIC judges to verify:
 *  - State, Active Backend (`Hexagon NPU (HTP)` vs `CPU Fallback`), Vision / Depth / Geo-RAG ms
 *  - Real-time AR FPS / Depth FPS, Native+JVM RAM MB + VRAM MB, Thermal Tier + active 3D LOD `.glb`
 *  - Voice Audio DSP flags (`NS`, `AEC`) + Offline TTS & LLM Bridge backend
 *  - Depth Occlusion Preview toggle + Debug Thermal Simulator (32°C–46°C) + Monument/IDLE controls
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QvicTelemetryHud(
    telemetry: SystemTelemetry,
    voiceGuideState: VoiceGuideState,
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
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val thermalColor = when (telemetry.thermalTier) {
        ThermalTier.COOL -> HeritagePalette.VerifiedJade
        ThermalTier.WARM -> HeritagePalette.WarmAmber
        ThermalTier.HOT -> HeritagePalette.CoralRecord
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(HeritagePalette.GlassSurfaceStrong)
            .border(HeritageDimens.HairlineWidth, HeritagePalette.HairlineBorderStrong, RoundedCornerShape(20.dp))
            .padding(14.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "QVIC EDGE-AI INSPECTOR",
                    style = TelemetryMonoStyle,
                    color = HeritagePalette.VerifiedJade,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (isQdcReplayMode) "QDC REPLAY · $activeFeedName" else "LIVE SNAPDRAGON SM8650",
                    style = TelemetryMonoStyle,
                    color = HeritagePalette.MutedMeta,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(HeritagePalette.ControlPill)
                    .clickable(onClick = onClose),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close Inspector",
                    tint = HeritagePalette.SageSecondary,
                    modifier = Modifier.size(15.dp),
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = HeritagePalette.HairlineBorder)
        Spacer(Modifier.height(8.dp))

        MetricRow("State", telemetry.state.name, HeritagePalette.VerifiedJade)
        MetricRow("Active Backend", telemetry.runtimeBackendLabel, HeritagePalette.IvoryPrimary)
        MetricRow(
            "Vision / Depth",
            String.format(
                Locale.US,
                "V:%.2f ms (Rel#%d) | D:%.1f ms",
                telemetry.visionLatencyMs,
                telemetry.visionBufferReleaseCount,
                telemetry.depthLatencyMs,
            ),
            HeritagePalette.IvoryPrimary,
        )
        MetricRow(
            "Geo-RAG (CPU)",
            String.format(Locale.US, "%.2f ms (<15ms target)", telemetry.geoRagLatencyMs),
            HeritagePalette.VerifiedJade,
        )
        MetricRow(
            "AR / Depth FPS",
            "${telemetry.actualFps}/${telemetry.targetArFps} fps  |  Depth ${telemetry.depthFps} fps",
            HeritagePalette.IvoryPrimary,
        )
        MetricRow(
            "RAM / VRAM",
            buildString {
                append("${telemetry.ramMb} MB (N:${telemetry.nativeHeapMb}+J:${telemetry.jvmHeapMb}) | V:${telemetry.vramMb} MB")
                if (telemetry.ramWarningActive) append(" ⚠>2.5GB")
                if (telemetry.cachePurgeCount > 0) append(" P#${telemetry.cachePurgeCount}")
            },
            if (telemetry.ramWarningActive) HeritagePalette.CoralRecord else HeritagePalette.IvoryPrimary,
        )
        MetricRow(
            "Thermal & 3D LOD",
            String.format(
                Locale.US,
                "%s (%.1f°C) · 3D%s.glb%s",
                telemetry.thermalTier.name,
                telemetry.temperatureCelsius,
                telemetry.activeLod.suffix,
                if (telemetry.snapshotArMode) " · SNAPSHOT" else "",
            ),
            thermalColor,
        )
        val audioDsp = buildString {
            append(if (voiceGuideState.noiseSuppressorActive) "NS:ON" else "NS:READY")
            append(" · ")
            append(if (voiceGuideState.aecActive) "AEC:ON" else "AEC:READY")
            append(" · ")
            append(voiceGuideState.activeTtsEngine)
        }
        MetricRow("Audio DSP / TTS", audioDsp, HeritagePalette.SageSecondary)
        MetricRow("RAG / LLM Bridge", voiceGuideState.activeLlmBackend, HeritagePalette.SageSecondary)

        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = HeritagePalette.HairlineBorder)

        // Depth Occlusion Preview Switch
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        ) {
            Text(
                text = "Depth Occlusion Preview",
                color = HeritagePalette.IvoryPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Switch(
                checked = depthOcclusionPreview,
                onCheckedChange = { onToggleDepthPreview() },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = HeritagePalette.ObsidianInk,
                    checkedTrackColor = HeritagePalette.VerifiedJade,
                    uncheckedTrackColor = HeritagePalette.ControlPill,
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
                        "Simulate Temp (32–46°C): %.1f°C",
                        telemetry.temperatureCelsius,
                    ),
                    style = TelemetryMonoStyle,
                    color = thermalColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Reset",
                    color = HeritagePalette.SageSecondary,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                        .background(HeritagePalette.ControlPill)
                        .clickable { onSimulateTemperature(null) }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            Slider(
                value = telemetry.temperatureCelsius.coerceIn(32f, 46f),
                onValueChange = { onSimulateTemperature(it) },
                valueRange = 32f..46f,
                colors = SliderDefaults.colors(
                    thumbColor = HeritagePalette.IvoryPrimary,
                    activeTrackColor = thermalColor,
                    inactiveTrackColor = HeritagePalette.ControlPill,
                ),
                modifier = Modifier.height(28.dp),
            )
        }

        // Quick Judge Monument & IDLE Switcher
        if (monuments.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                monuments.forEach { m ->
                    val selected = telemetry.lockedMonumentId == m.id
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                            .background(if (selected) HeritagePalette.IvoryPrimary else HeritagePalette.ControlPill)
                            .clickable { onSelectMonument(m.id) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = m.shortName(language),
                            color = if (selected) HeritagePalette.ObsidianInk else HeritagePalette.IvoryPrimary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                        .background(HeritagePalette.CoralRecordTint)
                        .border(
                            HeritageDimens.HairlineWidth,
                            HeritagePalette.CoralRecord.copy(alpha = 0.5f),
                            RoundedCornerShape(HeritageDimens.PillRadius),
                        )
                        .clickable { onResetIdle() }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = "IDLE (Free VRAM)",
                        color = HeritagePalette.IvoryPrimary,
                        fontSize = 10.5.sp,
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
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = TelemetryMonoStyle,
            color = HeritagePalette.MutedMeta,
            fontSize = 10.5.sp,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            style = TelemetryMonoStyle,
            color = valueColor,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
