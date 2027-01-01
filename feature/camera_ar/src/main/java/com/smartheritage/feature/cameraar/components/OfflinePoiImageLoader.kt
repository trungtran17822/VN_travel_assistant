package com.smartheritage.feature.cameraar.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.smartheritage.core.citypack.model.MerchantCategory
import com.smartheritage.feature.cameraar.ui.HeritagePalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 100% Offline POI Image Cache with strict RAM budget:
 *  - Decodes ONLY from local APK `assets/poi_images/` (zero network calls).
 *  - Uses 2-pass `inSampleSize` + `RGB_565` off the UI thread (`Dispatchers.IO`).
 *  - Bounded 10 MB [LruCache] keeps QVIC Peak RAM rock-solid.
 */
object OfflinePoiImageCache {
    private const val MAX_CACHE_KB = 10 * 1024 // 10 MB bounded LRU cache

    private data class CachedEntry(
        val imageBitmap: ImageBitmap,
        val sizeKb: Int,
    )

    private val lruCache = object : LruCache<String, CachedEntry>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: CachedEntry): Int = value.sizeKb.coerceAtLeast(1)
    }

    fun get(key: String): ImageBitmap? = lruCache.get(key)?.imageBitmap

    fun clear() {
        lruCache.evictAll()
    }

    fun loadSampledAsset(
        context: Context,
        assetPath: String?,
        reqWidthPx: Int,
        reqHeightPx: Int,
    ): ImageBitmap? {
        if (assetPath.isNullOrBlank()) return null
        val targetW = reqWidthPx.coerceIn(64, 960)
        val targetH = reqHeightPx.coerceIn(64, 720)
        val cacheKey = "$assetPath@${targetW}x$targetH"

        lruCache.get(cacheKey)?.let { return it.imageBitmap }

        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

            val sampleSize = calculateInSampleSize(
                srcWidth = boundsOpts.outWidth,
                srcHeight = boundsOpts.outHeight,
                reqWidth = targetW,
                reqHeight = targetH,
            )

            val decodeOpts = BitmapFactory.Options().apply {
                inJustDecodeBounds = false
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bitmap = context.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val imageBitmap = bitmap.asImageBitmap()
            val kb = (bitmap.allocationByteCount / 1024).coerceAtLeast(1)
            lruCache.put(cacheKey, CachedEntry(imageBitmap, kb))
            imageBitmap
        } catch (_: Throwable) {
            null
        }
    }

    private fun calculateInSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        reqWidth: Int,
        reqHeight: Int,
    ): Int {
        var inSampleSize = 1
        if (srcHeight > reqHeight || srcWidth > reqWidth) {
            val halfHeight = srcHeight / 2
            val halfWidth = srcWidth / 2
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }
}

/**
 * Reusable Compose offline asset image with gentle crossfade & editorial fallback graphic.
 */
@Composable
fun OfflinePoiPhoto(
    imageAsset: String?,
    category: MerchantCategory,
    contentDescription: String,
    reqWidthDp: Dp,
    reqHeightDp: Dp,
    iconSize: Dp = 26.dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val reqWidthPx = with(density) { reqWidthDp.roundToPx() }
    val reqHeightPx = with(density) { reqHeightDp.roundToPx() }

    val loadedBitmap by produceState<ImageBitmap?>(
        initialValue = imageAsset?.let { OfflinePoiImageCache.get("$it@${reqWidthPx}x$reqHeightPx") },
        key1 = imageAsset,
        key2 = reqWidthPx,
        key3 = reqHeightPx,
    ) {
        if (value == null && !imageAsset.isNullOrBlank()) {
            value = withContext(Dispatchers.IO) {
                OfflinePoiImageCache.loadSampledAsset(
                    context = context,
                    assetPath = imageAsset,
                    reqWidthPx = reqWidthPx,
                    reqHeightPx = reqHeightPx,
                )
            }
        }
    }

    Crossfade(
        targetState = loadedBitmap,
        animationSpec = tween(durationMillis = 180),
        label = "poiPhotoCrossfade",
        modifier = modifier,
    ) { bmp ->
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            EditorialCategoryPlaceholder(
                category = category,
                iconSize = iconSize,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun EditorialCategoryPlaceholder(
    category: MerchantCategory,
    iconSize: Dp,
    modifier: Modifier = Modifier,
) {
    val gradientColors = when (category) {
        MerchantCategory.FOOD -> listOf(Color(0xFF223C33), Color(0xFF14251F), Color(0xFF0C1512))
        MerchantCategory.COFFEE -> listOf(Color(0xFF2E2C22), Color(0xFF1B1C16), Color(0xFF0E1210))
        MerchantCategory.EXPERIENCE -> listOf(Color(0xFF1C3536), Color(0xFF102223), Color(0xFF0A1314))
    }
    val iconVector = when (category) {
        MerchantCategory.FOOD -> Icons.Rounded.Restaurant
        MerchantCategory.COFFEE -> Icons.Rounded.LocalCafe
        MerchantCategory.EXPERIENCE -> Icons.Rounded.Explore
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.background(Brush.linearGradient(gradientColors)),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(iconSize + 18.dp)
                .clip(CircleShape)
                .background(HeritagePalette.HeritageGoldTint),
        ) {
            Icon(
                imageVector = iconVector,
                contentDescription = null,
                tint = HeritagePalette.HeritageGold,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}
