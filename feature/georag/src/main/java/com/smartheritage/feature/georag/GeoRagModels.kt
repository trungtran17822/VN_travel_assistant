package com.smartheritage.feature.georag

import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.MerchantCategory
import com.smartheritage.core.citypack.model.VerifiedMerchant

data class GeoRagQuery(
    val userLatitude: Double,
    val userLongitude: Double,
    val queryText: String = "",
    val maxRadiusMeters: Double = 800.0,
    val currentMinuteOfDay: Int = 10 * 60, // e.g., 10:00 AM
    val onlyOpenNow: Boolean = true,
    val categoryFilter: MerchantCategory? = null,
    val topK: Int = 5,
    val language: AppLanguage = AppLanguage.VI,
)

data class RankedMerchant(
    val merchant: VerifiedMerchant,
    val distanceMeters: Double,
    val cosineSimilarity: Float,
    val compositeScore: Float,
    val isOpenNow: Boolean,
)

data class GeoRagResult(
    val places: List<RankedMerchant>,
    val compressedLlmContext: String,
    val estimatedTokens: Int,
    val queryLatencyMs: Double,
    val totalCandidatesScanned: Int,
    val usedRelaxedRadius: Boolean,
)
