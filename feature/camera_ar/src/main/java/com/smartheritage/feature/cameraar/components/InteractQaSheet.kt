package com.smartheritage.feature.cameraar.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.core.citypack.model.VerifiedMerchant
import com.smartheritage.feature.cameraar.ui.AssistantResponseCard
import com.smartheritage.feature.cameraar.ui.HeritageDimens
import com.smartheritage.feature.cameraar.ui.HeritagePalette
import com.smartheritage.feature.cameraar.ui.TabularNumberStyle
import com.smartheritage.feature.cameraar.ui.TelemetryMonoStyle
import com.smartheritage.feature.georag.RankedMerchant
import com.smartheritage.feature.voiceguide.VoiceGuideState
import java.util.Locale
import kotlin.math.sin

/**
 * Perplexity / Apple Intelligence style Offline Assistant Sheet for `INTERACT` mode.
 *
 * Key Phase 5 Craft:
 *  - ZERO walls of text: renders typed [AssistantResponseCard] blocks (Lead Summary + Interactive
 *    POI Photo Carousel for food/coffee queries, OR Direct Headline + 2-3 Bullets + Year Jump Pill
 *    for heritage history queries).
 *  - Full readable Quick Prompt Chips in horizontal [LazyRow] (zero ugly truncation).
 *  - Sleek GPU-accelerated (`graphicsLayer`) waveform + circular Stop/Mic action pill.
 *  - Technical telemetry (`NS:ON / AEC:ON`, `AR 18 FPS`, `Offline RAG Bridge`) lives cleanly in
 *    the collapsible QVIC Telemetry Inspector instead of cluttering tourist UI.
 */
@Composable
fun InteractQaSheet(
    response: AssistantResponseCard?,
    fallbackAnswerText: String,
    voiceGuideState: VoiceGuideState,
    language: AppLanguage,
    onQuickPromptClick: (String) -> Unit,
    onToggleMicCapture: () -> Unit,
    onJumpToEra: (TimelineEra) -> Unit,
    onSpeakMerchantDish: (VerifiedMerchant) -> Unit,
    onCloseInteract: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedPoiDetail by remember { mutableStateOf<RankedMerchant?>(null) }

    val quickPrompts = remember(language) {
        if (language == AppLanguage.VI) {
            listOf(
                "Ăn gì gần đây?",
                "Lịch sử Điện Kính Thiên",
                "Quán cà phê yên tĩnh",
                "Kiến trúc thời Lê",
            )
        } else {
            listOf(
                "Best food nearby?",
                "Kinh Thien History",
                "Quiet coffee spots",
                "Le Dynasty Architecture",
            )
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HeritageDimens.SheetTopRadius))
            .background(HeritagePalette.GlassSheet)
            .border(
                HeritageDimens.HairlineWidth,
                HeritagePalette.HairlineBorderStrong,
                RoundedCornerShape(HeritageDimens.SheetTopRadius),
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        // 1. Refined Editorial Header (Sparkle + Title + Verified Offline Chip + Close)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = HeritagePalette.HeritageGold,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = if (language == AppLanguage.VI) "Trợ lý Di sản" else "Heritage Guide",
                    color = HeritagePalette.IvoryPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (response?.verifiedOffline != false) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                            .background(HeritagePalette.VerifiedJadeTint)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Verified,
                            contentDescription = null,
                            tint = HeritagePalette.VerifiedJade,
                            modifier = Modifier.size(10.dp),
                        )
                        val badgeText = response?.latencyMs?.let { ms ->
                            String.format(Locale.US, "%.2f ms · Offline", ms)
                        } ?: "Offline"
                        Text(
                            text = badgeText,
                            style = TelemetryMonoStyle,
                            color = HeritagePalette.VerifiedJade,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(HeritagePalette.ControlPill)
                    .clickable(onClick = onCloseInteract),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close",
                    tint = HeritagePalette.SageSecondary,
                    modifier = Modifier.size(15.dp),
                )
            }
        }

        // 2. Structured Response Content (Lead Summary + POI Carousel OR Historical Card)
        if (response != null) {
            if (response.userPrompt.isNotBlank()) {
                Text(
                    text = "“${response.userPrompt}”",
                    color = HeritagePalette.MutedMeta,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (response.leadSummary.isNotBlank()) {
                Text(
                    text = response.leadSummary,
                    color = HeritagePalette.IvoryPrimary,
                    fontSize = 13.5.sp,
                    lineHeight = 19.5.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (response.poiCards.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(end = 4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(response.poiCards, key = { it.merchant.id }) { ranked ->
                        AssistantPoiCarouselCard(
                            item = ranked,
                            language = language,
                            onClick = { selectedPoiDetail = ranked },
                        )
                    }
                }
            } else if (!response.historicalHeadline.isNullOrBlank()) {
                HistoricalAnswerBlock(
                    headline = response.historicalHeadline,
                    bullets = response.historicalBullets,
                    jumpToEra = response.jumpToEra,
                    language = language,
                    onJumpToEra = onJumpToEra,
                )
            }
        } else if (fallbackAnswerText.isNotBlank()) {
            Text(
                text = fallbackAnswerText,
                color = HeritagePalette.IvoryPrimary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // 3. Full Readable Quick Prompt Chips (LazyRow — zero truncation)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 4.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(quickPrompts) { prompt ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                        .background(HeritagePalette.ControlPill)
                        .border(
                            HeritageDimens.HairlineWidth,
                            HeritagePalette.HairlineBorder,
                            RoundedCornerShape(HeritageDimens.PillRadius),
                        )
                        .clickable { onQuickPromptClick(prompt) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = prompt,
                        color = HeritagePalette.IvoryPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }

        // 4. Sleek Voice Input Bar (GPU-friendly Waveform + Circular Coral Stop / Ivory Mic Pill)
        VoiceCaptureBar(
            isRecording = voiceGuideState.isRecording,
            isSpeaking = voiceGuideState.isSpeaking,
            rmsAmplitude = voiceGuideState.rmsAmplitude,
            language = language,
            onToggleMicCapture = onToggleMicCapture,
        )
    }

    // Reuse the full 16:9 Offline POI Detail Sheet when tapping any recommended food/coffee card
    selectedPoiDetail?.let { detail ->
        MerchantDetailDialog(
            item = detail,
            language = language,
            onSpeakDish = { onSpeakMerchantDish(detail.merchant) },
            onDismiss = { selectedPoiDetail = null },
        )
    }
}

@Composable
private fun AssistantPoiCarouselCard(
    item: RankedMerchant,
    language: AppLanguage,
    onClick: () -> Unit,
) {
    val m = item.merchant
    val compactPrice = formatCompactPriceVnd(m.priceRangeVnd)
    val compactOffPeak = formatCompactOffPeak(m.offPeak(language))

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .width(268.dp)
            .clip(RoundedCornerShape(HeritageDimens.CardRadius))
            .background(HeritagePalette.ElevatedCard)
            .border(
                HeritageDimens.HairlineWidth,
                HeritagePalette.HairlineBorderStrong,
                RoundedCornerShape(HeritageDimens.CardRadius),
            )
            .clickable(onClick = onClick)
            .padding(9.dp),
    ) {
        OfflinePoiPhoto(
            imageAsset = m.imageAsset,
            category = m.category,
            contentDescription = m.name,
            reqWidthDp = 76.dp,
            reqHeightDp = 76.dp,
            iconSize = 22.dp,
            modifier = Modifier
                .size(76.dp)
                .clip(RoundedCornerShape(HeritageDimens.ThumbRadius)),
        )

        Spacer(Modifier.width(10.dp))

        Column(
            verticalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.weight(1f),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = m.name,
                    color = HeritagePalette.IvoryPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                        .background(HeritagePalette.VerifiedJadeTint)
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NorthEast,
                        contentDescription = null,
                        tint = HeritagePalette.VerifiedJade,
                        modifier = Modifier.size(10.dp),
                    )
                    Text(
                        text = "${item.distanceMeters.toInt()}m",
                        style = TabularNumberStyle,
                        color = HeritagePalette.VerifiedJade,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = compactPrice,
                    style = TabularNumberStyle,
                    color = HeritagePalette.HeritageGold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    text = "·",
                    color = HeritagePalette.MutedMeta,
                    fontSize = 11.sp,
                )
                Text(
                    text = (if (language == AppLanguage.VI) "Vắng " else "Calm ") + compactOffPeak,
                    style = TabularNumberStyle,
                    color = HeritagePalette.SageSecondary,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = m.provenanceBadge(language),
                    color = HeritagePalette.VerifiedJade,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(HeritagePalette.HeritageGoldTint)
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lightbulb,
                        contentDescription = null,
                        tint = HeritagePalette.HeritageGold,
                        modifier = Modifier.size(10.dp),
                    )
                    Text(
                        text = m.helpfulWarning(language),
                        color = HeritagePalette.IvoryPrimary.copy(alpha = 0.88f),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoricalAnswerBlock(
    headline: String,
    bullets: List<String>,
    jumpToEra: TimelineEra?,
    language: AppLanguage,
    onJumpToEra: (TimelineEra) -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HeritageDimens.CardRadius))
            .background(HeritagePalette.ElevatedCard)
            .border(
                HeritageDimens.HairlineWidth,
                HeritagePalette.HairlineBorder,
                RoundedCornerShape(HeritageDimens.CardRadius),
            )
            .padding(12.dp),
    ) {
        Text(
            text = headline,
            color = HeritagePalette.IvoryPrimary,
            fontSize = 13.5.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        bullets.take(3).forEach { bullet ->
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(HeritagePalette.HeritageGold),
                )
                Text(
                    text = bullet,
                    color = HeritagePalette.SageSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (jumpToEra != null) {
            Spacer(Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                    .background(HeritagePalette.HeritageGoldTint)
                    .border(
                        HeritageDimens.HairlineWidth,
                        HeritagePalette.HeritageGold.copy(alpha = 0.45f),
                        RoundedCornerShape(HeritageDimens.PillRadius),
                    )
                    .clickable { onJumpToEra(jumpToEra) }
                    .padding(horizontal = 11.dp, vertical = 6.dp),
            ) {
                Text(
                    text = if (language == AppLanguage.VI) {
                        "Xem mốc ${jumpToEra.labelVi}"
                    } else {
                        "Explore ${jumpToEra.labelEn}"
                    },
                    style = TabularNumberStyle,
                    color = HeritagePalette.HeritageGold,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = HeritagePalette.HeritageGold,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}

@Composable
private fun VoiceCaptureBar(
    isRecording: Boolean,
    isSpeaking: Boolean,
    rmsAmplitude: Float,
    language: AppLanguage,
    onToggleMicCapture: () -> Unit,
) {
    val activeAudio = isRecording || isSpeaking
    val infiniteTransition = rememberInfiniteTransition(label = "voiceWave")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 6.2831855f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wavePhase",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HeritageDimens.PillRadius))
            .background(HeritagePalette.ElevatedCard)
            .border(
                HeritageDimens.HairlineWidth,
                if (isRecording) HeritagePalette.CoralRecord.copy(alpha = 0.45f) else HeritagePalette.HairlineBorder,
                RoundedCornerShape(HeritageDimens.PillRadius),
            )
            .padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
    ) {
        // Left: GPU-friendly waveform bars (`graphicsLayer { scaleY }`) + calm hint
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.height(22.dp),
            ) {
                for (i in 0 until 7) {
                    val barColor = when {
                        isRecording -> HeritagePalette.CoralRecord
                        isSpeaking -> HeritagePalette.VerifiedJade
                        else -> HeritagePalette.MutedMeta.copy(alpha = 0.55f)
                    }
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(18.dp)
                            .graphicsLayer {
                                val wave = if (activeAudio) {
                                    val boost = (rmsAmplitude * 1.4f).coerceIn(0.25f, 1.0f)
                                    val osc = 0.5f + 0.5f * sin(phase + i * 0.85f)
                                    (0.24f + osc * 0.76f * boost).coerceIn(0.2f, 1.0f)
                                } else {
                                    0.22f
                                }
                                scaleY = wave
                            }
                            .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                            .background(barColor),
                    )
                }
            }

            Text(
                text = when {
                    isRecording -> if (language == AppLanguage.VI) "Đang nghe… chạm để trả lời" else "Listening… tap to answer"
                    isSpeaking -> if (language == AppLanguage.VI) "Đang đọc câu trả lời…" else "Speaking answer…"
                    else -> if (language == AppLanguage.VI) "Chạm micro để hỏi trực tiếp" else "Tap mic to ask aloud"
                },
                color = if (isRecording) HeritagePalette.IvoryPrimary else HeritagePalette.SageSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Right: Circular 44dp Coral Stop Pill (recording) or Warm Ivory Mic Button (idle)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (isRecording) HeritagePalette.CoralRecord else HeritagePalette.IvoryPrimary)
                .clickable(onClick = onToggleMicCapture),
        ) {
            Icon(
                imageVector = if (isRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                contentDescription = if (isRecording) "Stop and Answer" else "Start Mic",
                tint = if (isRecording) Color.White else HeritagePalette.ObsidianInk,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}
