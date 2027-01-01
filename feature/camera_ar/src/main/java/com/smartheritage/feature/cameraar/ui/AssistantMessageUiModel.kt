package com.smartheritage.feature.cameraar.ui

import androidx.compose.runtime.Immutable
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.feature.georag.RankedMerchant

/**
 * Structured, scannable UI model for INTERACT / Voice Q&A responses (Perplexity / Apple Intelligence style).
 * Eliminates raw text walls by rendering typed blocks:
 *  - Lead 1-2 line conversational summary + verified offline latency chip
 *  - Optional interactive POI photo card carousel (for food/coffee/local discovery queries)
 *  - Optional historical answer block (1-line direct headline + 2-3 bullets + clickable Year Jump pill)
 */
@Immutable
data class AssistantResponseCard(
    val userPrompt: String = "",
    val leadSummary: String = "",
    val latencyMs: Double? = null,
    val verifiedOffline: Boolean = true,
    val poiCards: List<RankedMerchant> = emptyList(),
    val historicalHeadline: String? = null,
    val historicalBullets: List<String> = emptyList(),
    val jumpToEra: TimelineEra? = null,
)
