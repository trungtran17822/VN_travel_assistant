package com.smartheritage.core.airuntime

import com.smartheritage.core.citypack.CityPackRepository
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.feature.georag.GeoRagResult
import javax.inject.Inject
import javax.inject.Singleton

data class LocalLlmResponse(
    val text: String,
    val backendLabel: String,
    val latencyMs: Double,
    val usedGenieX: Boolean,
)

/**
 * Local LLM Bridge designed for **Qualcomm GenieX (W4A16)** on-device execution.
 * Ships with [DeterministicRagResponder] as the production-safe offline fallback so Voice Q&A
 * responds instantaneously and deterministically from `OfflineGeoRagEngine` + `knowledge.db`
 * whenever heavy W4A16 LLM weight files are not yet bundled on the device.
 */
interface LocalLlmBridge {
    val backendLabel: String
    val isGenieXWeightsLoaded: Boolean

    suspend fun generateReply(
        userQuestion: String,
        monument: Monument?,
        selectedEra: TimelineEra,
        geoRagResult: GeoRagResult?,
        language: AppLanguage,
    ): LocalLlmResponse
}

/**
 * Deterministic Offline RAG Responder reading live context from [OfflineGeoRagEngine] and
 * [CityPackRepository]. Drop-in bridge compatible with future Qualcomm GenieX W4A16 JNI runtime.
 */
@Singleton
class DeterministicRagResponder @Inject constructor(
    private val cityPackRepository: CityPackRepository,
) : LocalLlmBridge {

    override val isGenieXWeightsLoaded: Boolean = false

    override val backendLabel: String
        get() = if (isGenieXWeightsLoaded) "Qualcomm GenieX (W4A16 NPU)" else "Offline RAG Bridge (GenieX-Ready)"

    override suspend fun generateReply(
        userQuestion: String,
        monument: Monument?,
        selectedEra: TimelineEra,
        geoRagResult: GeoRagResult?,
        language: AppLanguage,
    ): LocalLlmResponse {
        val startNs = System.nanoTime()
        val q = userQuestion.lowercase().trim()

        val foodKeywords = listOf(
            "ăn", "quán", "phở", "bún", "cà phê", "cafe", "uống", "chơi", "ngon", "giá",
            "food", "eat", "coffee", "pho", "bun", "drink", "restaurant", "nearby", "cheap", "snack",
        )
        val isFoodIntent = foodKeywords.any { q.contains(it) }

        val replyText = when {
            isFoodIntent && geoRagResult != null && geoRagResult.places.isNotEmpty() -> {
                buildFoodReply(geoRagResult, language)
            }
            else -> {
                val faqs = cityPackRepository.getFaqsForMonument(monument?.id)
                val matchedFaq = faqs.firstOrNull { faq ->
                    val targetQ = faq.question(language).lowercase()
                    q.split(" ").filter { it.length >= 3 }.any { token -> targetQ.contains(token) }
                }
                when {
                    matchedFaq != null -> matchedFaq.answer(language)
                    monument != null -> buildMonumentTimelineReply(monument, selectedEra, geoRagResult, language)
                    geoRagResult != null && geoRagResult.places.isNotEmpty() -> buildFoodReply(geoRagResult, language)
                    language == AppLanguage.VI ->
                        "Trợ lý Di sản 100% Offline đã sẵn sàng. Hãy quét một di tích hoặc hỏi về lịch sử Hoàng Thành Thăng Long, Hồ Hoàn Kiếm và các quán ngon xác thực quanh đây."
                    else ->
                        "100% Offline Heritage Assistant is ready. Scan a monument or ask about Thang Long Imperial Citadel, Hoan Kiem Lake, or verified local food spots nearby."
                }
            }
        }

        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000.0).coerceAtLeast(0.4)
        return LocalLlmResponse(
            text = replyText,
            backendLabel = backendLabel,
            latencyMs = (elapsedMs * 100.0).toInt() / 100.0,
            usedGenieX = false,
        )
    }

    private fun buildFoodReply(geoRagResult: GeoRagResult, language: AppLanguage): String {
        val topTwo = geoRagResult.places.take(2)
        val sb = StringBuilder()
        if (language == AppLanguage.VI) {
            sb.append("Gợi ý xác thực quanh bạn (${geoRagResult.queryLatencyMs} ms offline): ")
            topTwo.forEachIndexed { idx, item ->
                val m = item.merchant
                val trust = (m.antiSeedingScore * 100).toInt()
                sb.append("${idx + 1}) ${m.name} cách ${item.distanceMeters.toInt()}m — ${m.signatureDishVi} (${m.priceRangeVnd}, tin cậy $trust%). Đỡ đông: ${m.offPeakVi}. Lưu ý: ${m.helpfulWarningVi} ")
            }
        } else {
            sb.append("Verified local picks nearby (${geoRagResult.queryLatencyMs} ms offline): ")
            topTwo.forEachIndexed { idx, item ->
                val m = item.merchant
                val trust = (m.antiSeedingScore * 100).toInt()
                sb.append("${idx + 1}) ${m.name} (${item.distanceMeters.toInt()}m) — ${m.signatureDishEn} (${m.priceRangeVnd}, trust $trust%). Off-peak: ${m.offPeakEn}. Tip: ${m.helpfulWarningEn} ")
            }
        }
        return sb.toString().trim()
    }

    private fun buildMonumentTimelineReply(
        monument: Monument,
        era: TimelineEra,
        geoRagResult: GeoRagResult?,
        language: AppLanguage,
    ): String {
        val entry = monument.timelineFor(era)
        val base = if (entry != null) {
            if (language == AppLanguage.VI) {
                "${monument.shortNameVi} mốc ${era.labelVi}: ${entry.titleVi}. ${entry.descriptionVi}"
            } else {
                "${monument.shortNameEn} (${era.labelEn}): ${entry.titleEn}. ${entry.descriptionEn}"
            }
        } else {
            monument.summary(language)
        }
        val topPlace = geoRagResult?.places?.firstOrNull()
        return if (topPlace != null) {
            if (language == AppLanguage.VI) {
                "$base Gần đây có ${topPlace.merchant.name} (${topPlace.distanceMeters.toInt()}m) rất đáng ghé."
            } else {
                "$base Nearby, ${topPlace.merchant.name} (${topPlace.distanceMeters.toInt()}m) is a verified local favorite."
            }
        } else {
            base
        }
    }
}
