package com.smartheritage.feature.timelensar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.HistoricalEpoch
import com.smartheritage.core.citypack.model.HistoricalTimeline
import com.smartheritage.core.citypack.model.Monument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bounded 8 MB LRU Cache for verified public-domain archival historical plates
 * under `assets/archival/<monument_id>/` (WebP format) decoded off the Main Thread.
 */
object ArchivalPlateCache {
    private const val MAX_CACHE_KB = 8 * 1024

    private data class Entry(val image: ImageBitmap, val sizeKb: Int)

    private val cache = object : LruCache<String, Entry>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: Entry): Int = value.sizeKb.coerceAtLeast(1)
    }

    fun clear() = cache.evictAll()

    fun loadPlate(context: Context, assetPath: String, maxW: Int = 1080, maxH: Int = 1080): ImageBitmap? {
        cache.get(assetPath)?.let { return it.image }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.assets.open(assetPath).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while ((bounds.outWidth / (sample * 2)) >= maxW && (bounds.outHeight / (sample * 2)) >= maxH) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inJustDecodeBounds = false
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = context.assets.open(assetPath).use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null
            val img = bmp.asImageBitmap()
            cache.put(assetPath, Entry(img, (bmp.allocationByteCount / 1024).coerceAtLeast(1)))
            img
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * Interactive viewing sub-mode inside `PHOTO_TIME_TRAVEL`.
 */
enum class PhotoCompareMode {
    ORIGINAL,
    SPLIT_CURTAIN,
    ERA_GRADE,
}

/**
 * Tier-1 Real-Time 60 FPS Temporal Visual Profile calibrated per historical epoch.
 * Always runs smoothly on GPU/Compose ColorMatrix even during `>42°C` thermal throttling.
 */
@Immutable
data class TemporalVisualProfile(
    val epoch: HistoricalEpoch,
    val colorMatrixValues: FloatArray,
    val hazeTopColor: Color,
    val hazeBottomColor: Color,
    val vignetteAlpha: Float,
    val grainAlpha: Float,
    val badgeLabelVi: String,
    val badgeLabelEn: String,
) {
    fun badgeLabel(language: AppLanguage): String =
        if (language == AppLanguage.VI) badgeLabelVi else badgeLabelEn
}

/**
 * Tier-2 Optional On-Device Neural Style/Restoration Hook (invoked ONLY on timeline settle
 * when thermals are COOL and Hexagon HTP is free — never blocks 60 FPS scrubbing).
 */
interface NeuralEraStyleHook {
    val isNeuralStylizerAvailable: Boolean
    suspend fun stylizeOnSettle(source: Bitmap, targetYear: Int): Bitmap?
}

object PassthroughNeuralEraStyleHook : NeuralEraStyleHook {
    override val isNeuralStylizerAvailable: Boolean = false
    override suspend fun stylizeOnSettle(source: Bitmap, targetYear: Int): Bitmap? = null
}

/**
 * 2-Tier On-Device Temporal Image Processor for `PHOTO_TIME_TRAVEL` mode:
 *  - Preserves the EXACT real scanned/landmark photo (NEVER pastes a cartoon 3D sticker on top).
 *  - Applies historically calibrated era grading across BCE -> 1880 -> 1925 -> 1975 -> Present.
 *  - Honestly labels Tier-1 output as `"Tái hiện sắc thái thời kỳ"` / `"Era Visual Grade"`.
 */
object TemporalImageProcessor {

    /**
     * Checks average sampled luminance of a captured [Bitmap] so pitch-black/covered QDC rack
     * frames (`meanLuma < 10`) are NEVER mistakenly used as a frozen snapshot.
     */
    fun isBitmapVisuallyUsable(bitmap: Bitmap?, minMeanLuma: Int = 10): Boolean {
        if (bitmap == null || bitmap.isRecycled || bitmap.width < 32 || bitmap.height < 32) return false
        return try {
            val stepX = (bitmap.width / 8).coerceAtLeast(1)
            val stepY = (bitmap.height / 8).coerceAtLeast(1)
            var sum = 0L
            var count = 0
            var y = stepY / 2
            while (y < bitmap.height) {
                var x = stepX / 2
                while (x < bitmap.width) {
                    val px = bitmap.getPixel(x, y)
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    sum += (r * 299 + g * 587 + b * 114) / 1000
                    count++
                    x += stepX
                }
                y += stepY
            }
            count > 0 && (sum / count) >= minMeanLuma
        } catch (_: Throwable) {
            false
        }
    }

    fun profileForYear(year: Int): TemporalVisualProfile {
        val epoch = HistoricalTimeline.epochForYear(year)
        return when (epoch) {
            HistoricalEpoch.VAN_LANG_AU_LAC -> TemporalVisualProfile(
                epoch = epoch,
                colorMatrixValues = floatArrayOf(
                    0.82f, 0.28f, 0.10f, 0f, 8f,
                    0.22f, 0.74f, 0.12f, 0f, 2f,
                    0.12f, 0.22f, 0.52f, 0f, -6f,
                    0f, 0f, 0f, 1f, 0f,
                ),
                hazeTopColor = Color(0x706B4A23),
                hazeBottomColor = Color(0x8814100C),
                vignetteAlpha = 0.42f,
                grainAlpha = 0.10f,
                badgeLabelVi = "Tái hiện sắc thái tiền sử",
                badgeLabelEn = "Ancient Era Grade",
            )
            HistoricalEpoch.BAC_THUOC_TU_CHU -> TemporalVisualProfile(
                epoch = epoch,
                colorMatrixValues = floatArrayOf(
                    0.76f, 0.30f, 0.14f, 0f, 4f,
                    0.24f, 0.76f, 0.16f, 0f, 4f,
                    0.16f, 0.26f, 0.62f, 0f, 2f,
                    0f, 0f, 0f, 1f, 0f,
                ),
                hazeTopColor = Color(0x66494B40),
                hazeBottomColor = Color(0x80101412),
                vignetteAlpha = 0.38f,
                grainAlpha = 0.09f,
                badgeLabelVi = "Tái hiện sắc thái cổ đại",
                badgeLabelEn = "Early Historic Grade",
            )
            HistoricalEpoch.DAI_VIET_LY_TRAN_LE -> TemporalVisualProfile(
                epoch = epoch,
                colorMatrixValues = floatArrayOf(
                    0.96f, 0.20f, 0.06f, 0f, 10f,
                    0.16f, 0.84f, 0.08f, 0f, 4f,
                    0.06f, 0.14f, 0.64f, 0f, -4f,
                    0f, 0f, 0f, 1f, 0f,
                ),
                hazeTopColor = Color(0x5A7E5A28),
                hazeBottomColor = Color(0x7A120E0A),
                vignetteAlpha = 0.34f,
                grainAlpha = 0.08f,
                badgeLabelVi = "Tái hiện sắc thái Đại Việt",
                badgeLabelEn = "Dynastic Era Grade",
            )
            HistoricalEpoch.NGUYEN_DYNASTY -> TemporalVisualProfile(
                epoch = epoch,
                colorMatrixValues = floatArrayOf(
                    0.46f, 0.68f, 0.16f, 0f, 10f,
                    0.38f, 0.60f, 0.14f, 0f, 4f,
                    0.28f, 0.44f, 0.14f, 0f, -6f,
                    0f, 0f, 0f, 1f, 0f,
                ),
                hazeTopColor = Color(0x55735531),
                hazeBottomColor = Color(0x85110D09),
                vignetteAlpha = 0.44f,
                grainAlpha = 0.12f,
                badgeLabelVi = "Sắc thái minh họa thế kỷ XIX",
                badgeLabelEn = "19th-Century Illustrative Tone",
            )
            HistoricalEpoch.FRENCH_COLONIAL -> TemporalVisualProfile(
                epoch = epoch,
                colorMatrixValues = floatArrayOf(
                    0.56f, 0.50f, 0.12f, 0f, 6f,
                    0.32f, 0.66f, 0.14f, 0f, 4f,
                    0.22f, 0.42f, 0.40f, 0f, 2f,
                    0f, 0f, 0f, 1f, 0f,
                ),
                hazeTopColor = Color(0x4C465249),
                hazeBottomColor = Color(0x780E1412),
                vignetteAlpha = 0.34f,
                grainAlpha = 0.09f,
                badgeLabelVi = "Sắc thái minh họa đầu TK XX",
                badgeLabelEn = "Early 20th-C. Illustrative Tone",
            )
            HistoricalEpoch.MODERN_HISTORY -> TemporalVisualProfile(
                epoch = epoch,
                colorMatrixValues = floatArrayOf(
                    0.92f, 0.10f, 0.04f, 0f, 2f,
                    0.06f, 0.90f, 0.08f, 0f, 2f,
                    0.08f, 0.12f, 0.78f, 0f, 4f,
                    0f, 0f, 0f, 1f, 0f,
                ),
                hazeTopColor = Color(0x3D31434F),
                hazeBottomColor = Color(0x6E0B1114),
                vignetteAlpha = 0.24f,
                grainAlpha = 0.06f,
                badgeLabelVi = "Sắc thái minh họa 1975",
                badgeLabelEn = "1975 Illustrative Tone",
            )
            HistoricalEpoch.CONTEMPORARY -> TemporalVisualProfile(
                epoch = epoch,
                colorMatrixValues = floatArrayOf(
                    1f, 0f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f, 0f,
                    0f, 0f, 1f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                ),
                hazeTopColor = Color(0x280A1412),
                hazeBottomColor = Color(0x75070B0A),
                vignetteAlpha = 0.12f,
                grainAlpha = 0f,
                badgeLabelVi = "Ảnh thực tế hiện tại",
                badgeLabelEn = "Present True Color",
            )
        }
    }
}

/**
 * Full-bleed `PHOTO_TIME_TRAVEL` Stage for `STILL_EXISTS` / `PARTIAL_RUINS` landmarks.
 *
 * Strictly preserves the real scanned snapshot (or verified offline landmark `.webp` photo),
 * NEVER pasting a 3D building sticker over the photograph.
 *
 * When scrubbing into historical years (< Present):
 *  - `SPLIT_CURTAIN`: interactive Before/After vertical gold hairline curtain dividing
 *    Historical Era (Left) vs Present Day (Right).
 *  - `ERA_GRADE`: full-screen era-calibrated visual transformation.
 *  - `ORIGINAL`: untouched real photograph.
 *  - When `selectedYear < monument.foundingYear`: smoothly transitions to a contextual
 *    pre-founding atmospheric landscape haze so the modern monument isn't falsely shown in BCE!
 */
@Composable
fun PhotoTimeTravelStage(
    monument: Monument,
    selectedYear: Int,
    scannedSnapshot: Bitmap?,
    compareMode: PhotoCompareMode,
    language: AppLanguage,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val profile = remember(selectedYear) { TemporalImageProcessor.profileForYear(selectedYear) }
    val colorFilter = remember(profile) { ColorFilter.colorMatrix(ColorMatrix(profile.colorMatrixValues)) }
    val isBeforeFounding = !monument.existedByYear(selectedYear)
    val isPresent = selectedYear >= HistoricalTimeline.CURRENT_YEAR

    // Look up genuine verified archival photo / EFEO drawing for this monument & year
    val visualState = remember(monument.id, selectedYear) { monument.visualStateForYear(selectedYear) }
    val archivalAssetPath = if (visualState?.isAuthenticArchivalPlate == true) visualState.assetPath else null
    val archivalPlateImage by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = archivalAssetPath,
    ) {
        value = if (archivalAssetPath != null) {
            withContext(Dispatchers.IO) {
                ArchivalPlateCache.loadPlate(context, archivalAssetPath)
            }
        } else {
            null
        }
    }
    val hasGenuineArchivalPlate = archivalPlateImage != null

    var splitFraction by remember(monument.id) { mutableFloatStateOf(0.55f) }
    var stageWidthPx by remember { mutableFloatStateOf(1f) }

    val usableSnapshotImage: ImageBitmap? = remember(scannedSnapshot) {
        if (TemporalImageProcessor.isBitmapVisuallyUsable(scannedSnapshot)) {
            scannedSnapshot?.asImageBitmap()
        } else {
            null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { stageWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .then(
                if (compareMode == PhotoCompareMode.SPLIT_CURTAIN && !isPresent && !isBeforeFounding) {
                    Modifier.pointerInput(monument.id) {
                        detectHorizontalDragGestures { change, dragAmount ->
                            change.consume()
                            splitFraction = (splitFraction + dragAmount / stageWidthPx).coerceIn(0.12f, 0.88f)
                        }
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        if (isBeforeFounding) {
            // Contextual pre-founding historical terrain artwork (honestly labeled, zero fake photo claim!)
            HeritageEnvironmentBackdrop(
                monument = null,
                selectedYear = selectedYear,
                forcePainterlyTerrain = true,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 114.dp, start = 16.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xC20E1513))
                    .border(0.75.dp, Color(0x66D9B36C), RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = if (language == AppLanguage.VI) "Minh họa cảnh quan cổ đại" else "Ancient Landscape Illustration",
                    color = Color(0xFFD9B36C),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            return@Box
        }

        // Base Present / Real Photo Layer (captured real snapshot -> fallback to verified landmark `.webp`)
        if (usableSnapshotImage != null) {
            Image(
                bitmap = usableSnapshotImage,
                contentDescription = monument.shortName(language),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            HeritageEnvironmentBackdrop(
                monument = monument,
                selectedYear = HistoricalTimeline.CURRENT_YEAR,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Historical Layer: GENUINE Archival Plate if verified for this era; otherwise honest mood grade
        val showHistoricalLayer = !isPresent && compareMode != PhotoCompareMode.ORIGINAL
        if (showHistoricalLayer) {
            val clipFrac = if (compareMode == PhotoCompareMode.SPLIT_CURTAIN) splitFraction else 1f
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        clipRect(right = size.width * clipFrac) {
                            this@drawWithContent.drawContent()
                        }
                    },
            ) {
                val plate = archivalPlateImage
                if (plate != null) {
                    // Genuine Public-Domain Archival Photograph / EFEO Drawing (ZERO fake sepia filter!)
                    Image(
                        bitmap = plate,
                        contentDescription = visualState?.captureYearLabel ?: "Archival Plate",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Gentle top/bottom legibility vignette only
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color(0x96070B0A),
                                        0.20f to Color.Transparent,
                                        0.72f to Color.Transparent,
                                        1.0f to Color(0xCC070B0A),
                                    ),
                                ),
                            ),
                    )
                } else {
                    // No authentic historical plate for this exact year -> honest illustrative color tone
                    if (usableSnapshotImage != null) {
                        Image(
                            bitmap = usableSnapshotImage,
                            contentDescription = "Illustrative Era Tone",
                            contentScale = ContentScale.Crop,
                            colorFilter = colorFilter,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        HeritageEnvironmentBackdrop(
                            monument = monument,
                            selectedYear = selectedYear,
                            imageColorFilter = colorFilter,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to profile.hazeTopColor,
                                        0.5f to Color.Transparent,
                                        1.0f to profile.hazeBottomColor,
                                    ),
                                ),
                            ),
                    )
                }
            }

            // Sleek Before/After Vertical Hairline Curtain + Circular Gold Handle
            if (compareMode == PhotoCompareMode.SPLIT_CURTAIN) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val splitX = size.width * splitFraction
                    drawLine(
                        color = Color(0xE6D9B36C),
                        start = Offset(splitX, 0f),
                        end = Offset(splitX, size.height),
                        strokeWidth = 1.6.dp.toPx(),
                    )
                    val cy = size.height * 0.42f
                    drawCircle(
                        color = Color(0xD90E1513),
                        radius = 18.dp.toPx(),
                        center = Offset(splitX, cy),
                    )
                    drawCircle(
                        color = Color(0xFFD9B36C),
                        radius = 18.dp.toPx(),
                        center = Offset(splitX, cy),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx()),
                    )
                    val chevronW = 4.dp.toPx()
                    val chevronH = 5.dp.toPx()
                    drawLine(Color(0xFFF5F2EB), Offset(splitX - 3.dp.toPx(), cy - chevronH), Offset(splitX - 3.dp.toPx() - chevronW, cy), 1.6.dp.toPx())
                    drawLine(Color(0xFFF5F2EB), Offset(splitX - 3.dp.toPx() - chevronW, cy), Offset(splitX - 3.dp.toPx(), cy + chevronH), 1.6.dp.toPx())
                    drawLine(Color(0xFFF5F2EB), Offset(splitX + 3.dp.toPx(), cy - chevronH), Offset(splitX + 3.dp.toPx() + chevronW, cy), 1.6.dp.toPx())
                    drawLine(Color(0xFFF5F2EB), Offset(splitX + 3.dp.toPx() + chevronW, cy), Offset(splitX + 3.dp.toPx(), cy + chevronH), 1.6.dp.toPx())
                }

                // Compact Left/Right Honest Provenance Labels near top of curtain
                val leftBadgeText = if (hasGenuineArchivalPlate && visualState != null) {
                    "${visualState.captureYearLabel} · ${visualState.confidenceLevel.badgeLabel(language)}"
                } else {
                    val yr = HistoricalTimeline.formatYear(selectedYear, language)
                    if (language == AppLanguage.VI) "$yr · Minh họa" else "$yr · Tone"
                }

                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxSize()
                        .padding(top = 114.dp, start = 16.dp, end = 16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xC80E1513))
                            .border(
                                0.75.dp,
                                if (hasGenuineArchivalPlate) Color(0x9935C292) else Color(0x66D9B36C),
                                RoundedCornerShape(999.dp),
                            )
                            .padding(horizontal = 9.dp, vertical = 3.5.dp),
                    ) {
                        Text(
                            text = leftBadgeText,
                            color = if (hasGenuineArchivalPlate) Color(0xFF35C292) else Color(0xFFD9B36C),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xC80E1513))
                            .border(0.75.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                            .padding(horizontal = 9.dp, vertical = 3.5.dp),
                    ) {
                        Text(
                            text = if (language == AppLanguage.VI) "Hiện tại" else "Present",
                            color = Color(0xFFF5F2EB),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Slim refined 3-option pill bar with honest labeling:
 *  - When verified archival plate exists: `Ảnh gốc` | `Tư liệu` | `Toàn ảnh`
 *  - When no archival plate exists: `Ảnh gốc` | `So sánh` | `Minh họa`
 */
@Composable
fun PhotoCompareModePill(
    selectedMode: PhotoCompareMode,
    hasArchivalPlate: Boolean,
    language: AppLanguage,
    onModeSelected: (PhotoCompareMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xD40E1513))
            .border(0.75.dp, Color(0x28FFFFFF), RoundedCornerShape(999.dp))
            .padding(3.dp),
    ) {
        CompareChip(
            icon = Icons.Rounded.Photo,
            label = if (language == AppLanguage.VI) "Ảnh gốc" else "Now",
            selected = selectedMode == PhotoCompareMode.ORIGINAL,
            onClick = { onModeSelected(PhotoCompareMode.ORIGINAL) },
        )
        CompareChip(
            icon = Icons.Rounded.Compare,
            label = when {
                hasArchivalPlate && language == AppLanguage.VI -> "Tư liệu"
                hasArchivalPlate -> "Archive"
                language == AppLanguage.VI -> "So sánh"
                else -> "Split"
            },
            selected = selectedMode == PhotoCompareMode.SPLIT_CURTAIN,
            onClick = { onModeSelected(PhotoCompareMode.SPLIT_CURTAIN) },
        )
        CompareChip(
            icon = Icons.Rounded.AutoAwesome,
            label = when {
                hasArchivalPlate && language == AppLanguage.VI -> "Toàn ảnh"
                hasArchivalPlate -> "Full Plate"
                language == AppLanguage.VI -> "Minh họa"
                else -> "Tone"
            },
            selected = selectedMode == PhotoCompareMode.ERA_GRADE,
            onClick = { onModeSelected(PhotoCompareMode.ERA_GRADE) },
        )
    }
}

@Composable
private fun CompareChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Color(0xFFF5F2EB) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) Color(0xFF0F1714) else Color(0xFFA8B3AF),
            modifier = Modifier.size(12.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = if (selected) Color(0xFF0F1714) else Color(0xFFF5F2EB),
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}
