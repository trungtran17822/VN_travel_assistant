package com.smartheritage.feature.cameraar.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.MerchantCategory
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.feature.georag.GeoRagResult
import com.smartheritage.feature.georag.RankedMerchant
import java.util.Locale

private val DeepForest = Color(0xFF0A2920)
private val SoftForest = Color(0xFF133C30)
private val HeritageMint = Color(0xFF6EE7B7)
private val HeritageGold = Color(0xFFD8B36A)

/**
 * 4-milestone Timeline Slider (1880, 1925, 1975, Hiện tại / Present), shown during EXPLORE state.
 * Connected to [com.smartheritage.feature.voiceguide.BilingualVoiceGuide] for automatic VI/EN narration.
 */
@Composable
fun TimelineSlider(
    selectedEra: TimelineEra,
    language: AppLanguage,
    onEraSelected: (TimelineEra) -> Unit,
    autoNarrationEnabled: Boolean = true,
    isSpeaking: Boolean = false,
    onToggleAutoNarration: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val eras = TimelineEra.entries
    val selectedIndex = eras.indexOf(selectedEra).coerceAtLeast(0)

    Column(modifier = modifier.fillMaxWidth()) {
        if (onToggleAutoNarration != null) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
            ) {
                Text(
                    text = if (language == AppLanguage.VI) {
                        if (isSpeaking) "Đang thuyết minh mốc ${selectedEra.labelVi}..." else "Dòng thời gian di sản"
                    } else {
                        if (isSpeaking) "Narrating ${selectedEra.labelEn}..." else "Heritage Timeline"
                    },
                    color = if (isSpeaking) HeritageMint else Color.White.copy(alpha = 0.78f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = if (autoNarrationEnabled) {
                        if (language == AppLanguage.VI) "Thuyết minh: BẬT" else "Voice Guide: ON"
                    } else {
                        if (language == AppLanguage.VI) "Thuyết minh: TẮT" else "Voice Guide: OFF"
                    },
                    color = if (autoNarrationEnabled) HeritageMint else Color.White.copy(alpha = 0.55f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable { onToggleAutoNarration() }
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        Slider(
            value = selectedIndex.toFloat(),
            onValueChange = { raw ->
                val idx = raw.toInt().coerceIn(0, eras.lastIndex)
                if (eras[idx] != selectedEra) {
                    onEraSelected(eras[idx])
                }
            },
            valueRange = 0f..eras.lastIndex.toFloat(),
            steps = eras.size - 2,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                activeTickColor = DeepForest,
                inactiveTickColor = Color.White.copy(alpha = 0.6f),
            ),
            modifier = Modifier.height(28.dp),
        )
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
        ) {
            eras.forEach { era ->
                val isSelected = era == selectedEra
                Text(
                    text = era.label(language),
                    color = if (isSelected) Color.White else Color.White.copy(alpha = 0.62f),
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onEraSelected(era) }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/**
 * Bottom Sheet "Radar Ăn-Chơi" wired directly to `OfflineGeoRagEngine`.
 * Displays Top 3–5 Verified Local Merchants (300m–800m), bilingual VI/EN,
 * with opening hours, off-peak windows, anti-seeding score, helpful local warnings,
 * and exact CPU query latency (ms).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadarFoodFunBottomSheet(
    result: GeoRagResult?,
    queryText: String,
    selectedCategory: MerchantCategory?,
    language: AppLanguage,
    onQueryChange: (String) -> Unit,
    onCategorySelected: (MerchantCategory?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DeepForest,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (language == AppLanguage.VI) "Radar Ăn-Chơi Xác Thực" else "Verified Food & Fun Radar",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                result?.let {
                    Text(
                        text = String.format(Locale.US, "Geo-RAG %.2f ms", it.queryLatencyMs),
                        color = HeritageMint,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.12f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = queryText,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = {
                    Text(
                        text = if (language == AppLanguage.VI) {
                            "Tìm nhanh: phở, cà phê trứng, bún chả, yên tĩnh..."
                        } else {
                            "Quick search: pho, egg coffee, quiet, ice cream..."
                        },
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 13.sp,
                    )
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = HeritageMint,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.3f),
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(10.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                CategoryFilterChip(
                    label = if (language == AppLanguage.VI) "Tất cả" else "All",
                    selected = selectedCategory == null,
                    onClick = { onCategorySelected(null) },
                )
                MerchantCategory.entries.forEach { cat ->
                    CategoryFilterChip(
                        label = cat.label(language),
                        selected = selectedCategory == cat,
                        onClick = { onCategorySelected(cat) },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            val places = result?.places.orEmpty()
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp),
            ) {
                items(places, key = { it.merchant.id }) { item ->
                    MerchantCard(item = item, language = language)
                }
                if (result != null) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black.copy(alpha = 0.28f))
                                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                                .padding(10.dp),
                        ) {
                            Column {
                                Text(
                                    text = "SLM Compressed Context (${result.estimatedTokens} / 500 tokens)",
                                    color = HeritageGold,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = result.compressedLlmContext,
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) Color.White else SoftForest)
            .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = if (selected) DeepForest else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun MerchantCard(item: RankedMerchant, language: AppLanguage) {
    val m = item.merchant
    val trustPct = (m.antiSeedingScore * 100).toInt()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SoftForest)
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
            .padding(12.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = m.name,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "${item.distanceMeters.toInt()}m",
                color = HeritageMint,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(Modifier.height(4.dp))
        Text(
            text = m.signatureDish(language),
            color = Color.White.copy(alpha = 0.92f),
            fontSize = 12.sp,
        )

        Spacer(Modifier.height(6.dp))
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = m.priceRangeVnd,
                color = HeritageGold,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = (if (language == AppLanguage.VI) "Tin cậy: " else "Anti-Seeding: ") + "$trustPct%",
                color = HeritageMint,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Spacer(Modifier.height(4.dp))
        Text(
            text = if (language == AppLanguage.VI) {
                "Mở cửa: ${m.openingHoursLabel}  •  Đỡ đông: ${m.offPeakVi}"
            } else {
                "Hours: ${m.openingHoursLabel}  •  Off-peak: ${m.offPeakEn}"
            },
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 11.sp,
        )

        Spacer(Modifier.height(4.dp))
        Text(
            text = (if (language == AppLanguage.VI) "Lưu ý: " else "Local tip: ") + m.helpfulWarning(language),
            color = Color(0xFFFDE68A),
            fontSize = 11.sp,
            lineHeight = 14.sp,
        )
    }
}
