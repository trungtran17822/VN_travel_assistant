package com.smartheritage.feature.timelensar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.smartheritage.core.citypack.model.HistoricalEpoch
import com.smartheritage.core.citypack.model.HistoricalTimeline
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.citypack.model.TimelineEra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bounded 6 MB LruCache for full-bleed offline heritage backdrop `.webp` photos
 * (`assets/backdrops/kinh_thien_courtyard.webp`, `thap_rua_lake.webp`, `bo_dong_ho_guom.webp`).
 */
object HeritageBackdropCache {
    private const val MAX_CACHE_KB = 6 * 1024

    private data class Entry(val image: ImageBitmap, val sizeKb: Int)

    private val cache = object : LruCache<String, Entry>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: Entry): Int = value.sizeKb.coerceAtLeast(1)
    }

    fun clear() = cache.evictAll()

    fun loadBackdrop(context: Context, assetPath: String, maxW: Int = 900, maxH: Int = 1600): ImageBitmap? {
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

    fun assetPathForMonument(monumentId: String?): String = when (monumentId) {
        "thap_rua" -> "backdrops/thap_rua_lake.webp"
        "bo_dong_ho_guom" -> "backdrops/bo_dong_ho_guom.webp"
        else -> "backdrops/kinh_thien_courtyard.webp"
    }
}

/**
 * Full-bleed edge-to-edge Heritage Environment Backdrop (zero black void on QDC / dark rooms).
 *
 * Supports:
 *  - Verified offline `.webp` landmark photos for `PHOTO_TIME_TRAVEL` and Live fallback
 *  - Atmospheric sky-and-courtyard / misty-lake procedural environment for `RECONSTRUCTION_3D`
 *    and pre-founding BCE eras (`forcePainterlyTerrain = true`), reactive to signed year (-1000 BCE -> Present).
 */
@Composable
fun HeritageEnvironmentBackdrop(
    monument: Monument?,
    selectedEra: TimelineEra = TimelineEra.PRESENT,
    selectedYear: Int = selectedEra.representativeYear,
    forcePainterlyTerrain: Boolean = false,
    isWaterIsletStage: Boolean = false,
    imageColorFilter: ColorFilter? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val assetPath = HeritageBackdropCache.assetPathForMonument(monument?.id)
    val epoch = HistoricalTimeline.epochForYear(selectedYear)

    val backdropImage by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = assetPath,
        key2 = forcePainterlyTerrain,
    ) {
        value = if (forcePainterlyTerrain) {
            null
        } else {
            withContext(Dispatchers.IO) {
                HeritageBackdropCache.loadBackdrop(context, assetPath)
            }
        }
    }

    val eraTint = when (epoch) {
        HistoricalEpoch.VAN_LANG_AU_LAC -> Color(0x52734E24)
        HistoricalEpoch.BAC_THUOC_TU_CHU -> Color(0x474C4C3A)
        HistoricalEpoch.DAI_VIET_LY_TRAN_LE -> Color(0x4573552A)
        HistoricalEpoch.NGUYEN_DYNASTY -> Color(0x456E4E26)
        HistoricalEpoch.FRENCH_COLONIAL -> Color(0x3D3A4A43)
        HistoricalEpoch.MODERN_HISTORY -> Color(0x382E4250)
        HistoricalEpoch.CONTEMPORARY -> Color(0x26162D25)
    }

    Box(modifier = modifier.fillMaxSize()) {
        val img = backdropImage
        if (img != null && !forcePainterlyTerrain) {
            Image(
                bitmap = img,
                contentDescription = monument?.shortNameVi ?: "Heritage Environment",
                contentScale = ContentScale.Crop,
                colorFilter = imageColorFilter,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.00f to Color(0xAD080D0C),
                                0.18f to eraTint,
                                0.55f to Color(0x1E0A0E0D),
                                0.80f to Color(0xAD080D0C),
                                1.00f to Color(0xE8070B0A),
                            ),
                        ),
                    ),
            )
        } else {
            PainterlyHeritageEnvironment(
                epoch = epoch,
                isWaterIslet = isWaterIsletStage || monument?.id == "thap_rua",
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Zero-allocation cached atmospheric sky dome, misty horizon, distant citadel/shoreline foliage,
 * and perspective stone terrace or tranquil lake plane (`drawWithCache`) — guarantees dedicated 3D
 * reconstructions and pre-founding BCE eras ALWAYS sit inside a luminous, grounded world.
 */
@Composable
private fun PainterlyHeritageEnvironment(
    epoch: HistoricalEpoch,
    isWaterIslet: Boolean,
    modifier: Modifier = Modifier,
) {
    val skyColors = when (epoch) {
        HistoricalEpoch.VAN_LANG_AU_LAC -> listOf(Color(0xFF211811), Color(0xFF563C24), Color(0xFFA87E4C))
        HistoricalEpoch.BAC_THUOC_TU_CHU -> listOf(Color(0xFF1A1E1B), Color(0xFF3A443C), Color(0xFF7B8572))
        HistoricalEpoch.DAI_VIET_LY_TRAN_LE -> listOf(Color(0xFF1E1A13), Color(0xFF4D3E28), Color(0xFF9C7C4B))
        HistoricalEpoch.NGUYEN_DYNASTY -> listOf(Color(0xFF1F1A14), Color(0xFF4A3927), Color(0xFF8F6E47))
        HistoricalEpoch.FRENCH_COLONIAL -> listOf(Color(0xFF15201F), Color(0xFF2D4541), Color(0xFF667F76))
        HistoricalEpoch.MODERN_HISTORY -> listOf(Color(0xFF131D27), Color(0xFF2B4357), Color(0xFF607B90))
        HistoricalEpoch.CONTEMPORARY -> listOf(Color(0xFF0F2020), Color(0xFF1F423B), Color(0xFF667F6C))
    }
    val horizonGlowColor = when (epoch) {
        HistoricalEpoch.VAN_LANG_AU_LAC, HistoricalEpoch.DAI_VIET_LY_TRAN_LE, HistoricalEpoch.NGUYEN_DYNASTY ->
            Color(0x66E5BC73)
        HistoricalEpoch.FRENCH_COLONIAL -> Color(0x4CB0CEC0)
        HistoricalEpoch.MODERN_HISTORY -> Color(0x48A6C4DA)
        else -> Color(0x52D9B36C)
    }

    Box(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val horizonY = h * 0.56f

            val skyBrush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.00f to skyColors[0],
                    0.32f to skyColors[1],
                    0.56f to skyColors[2],
                    1.00f to Color(0xFF0D1412),
                ),
                startY = 0f,
                endY = h,
            )

            val sunGlow = Brush.radialGradient(
                colors = listOf(horizonGlowColor, Color.Transparent),
                center = Offset(w * 0.5f, horizonY * 0.90f),
                radius = w * 0.72f,
            )

            val groundBrush = if (isWaterIslet) {
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF244340), Color(0xFF162D2C), Color(0xFF0B1514)),
                    startY = horizonY,
                    endY = h,
                )
            } else {
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF33302B), Color(0xFF20221F), Color(0xFF0E1311)),
                    startY = horizonY,
                    endY = h,
                )
            }

            val farMountainPath = Path().apply {
                moveTo(0f, horizonY)
                lineTo(0f, horizonY - h * 0.068f)
                cubicTo(w * 0.14f, horizonY - h * 0.115f, w * 0.28f, horizonY - h * 0.048f, w * 0.44f, horizonY - h * 0.072f)
                cubicTo(w * 0.60f, horizonY - h * 0.098f, w * 0.78f, horizonY - h * 0.042f, w, horizonY - h * 0.082f)
                lineTo(w, horizonY)
                close()
            }

            val midRidgePath = Path().apply {
                moveTo(0f, horizonY)
                lineTo(0f, horizonY - h * 0.044f)
                cubicTo(w * 0.18f, horizonY - h * 0.062f, w * 0.32f, horizonY - h * 0.028f, w * 0.50f, horizonY - h * 0.036f)
                cubicTo(w * 0.68f, horizonY - h * 0.046f, w * 0.84f, horizonY - h * 0.070f, w, horizonY - h * 0.040f)
                lineTo(w, horizonY)
                close()
            }

            val riverShimmerPath = Path().apply {
                moveTo(w * 0.24f, horizonY + h * 0.015f)
                cubicTo(w * 0.42f, horizonY + h * 0.032f, w * 0.58f, horizonY + h * 0.055f, w * 0.76f, horizonY + h * 0.12f)
                lineTo(w * 0.28f, horizonY + h * 0.14f)
                cubicTo(w * 0.38f, horizonY + h * 0.065f, w * 0.28f, horizonY + h * 0.035f, w * 0.24f, horizonY + h * 0.015f)
                close()
            }

            val horizonFog = Brush.verticalGradient(
                colors = listOf(Color.Transparent, horizonGlowColor.copy(alpha = 0.34f), Color.Transparent),
                startY = horizonY - h * 0.09f,
                endY = horizonY + h * 0.09f,
            )

            val topScrim = Brush.verticalGradient(
                colors = listOf(Color(0x96080D0C), Color.Transparent),
                startY = 0f,
                endY = h * 0.16f,
            )
            val bottomScrim = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color(0xCC070B0A)),
                startY = h * 0.74f,
                endY = h,
            )

            onDrawBehind {
                drawRect(brush = skyBrush)
                drawRect(brush = sunGlow)
                // Layered atmospheric Red River Delta hills & misty shoreline silhouettes (zero crude blobs!)
                drawPath(farMountainPath, color = skyColors[1].copy(alpha = 0.65f))
                drawPath(midRidgePath, color = Color(0xFF1A2520).copy(alpha = 0.88f))

                // Ground terrace or tranquil river/lake water plane extending to horizon
                drawRect(
                    brush = groundBrush,
                    topLeft = Offset(0f, horizonY),
                    size = Size(w, h - horizonY),
                )
                if (isWaterIslet || epoch == HistoricalEpoch.VAN_LANG_AU_LAC || epoch == HistoricalEpoch.BAC_THUOC_TU_CHU) {
                    drawPath(riverShimmerPath, color = horizonGlowColor.copy(alpha = 0.18f))
                }

                val lineColor = if (isWaterIslet) Color(0x2299E2D0) else Color.White.copy(alpha = 0.065f)
                for (i in 1..6) {
                    val t = (i / 6f) * (i / 6f)
                    val y = horizonY + (h - horizonY) * t
                    drawLine(lineColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                }
                if (!isWaterIslet) {
                    val vanishX = w * 0.5f
                    for (k in -4..4) {
                        val bottomX = vanishX + k * (w * 0.22f)
                        drawLine(lineColor, Offset(vanishX, horizonY), Offset(bottomX, h), strokeWidth = 1f)
                    }
                }

                // Soft horizon fog blending sky & ground smoothly
                drawRect(
                    brush = horizonFog,
                    topLeft = Offset(0f, horizonY - h * 0.09f),
                    size = Size(w, h * 0.18f),
                )
                drawRect(brush = topScrim, topLeft = Offset.Zero, size = Size(w, h * 0.16f))
                drawRect(brush = bottomScrim, topLeft = Offset(0f, h * 0.74f), size = Size(w, h * 0.26f))
            }
        },
    )
}
