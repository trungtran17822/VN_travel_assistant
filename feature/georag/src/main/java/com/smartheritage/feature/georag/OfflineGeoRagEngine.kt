package com.smartheritage.feature.georag

import com.smartheritage.core.citypack.CityPackRepository
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.GeoVectorTable
import com.smartheritage.core.citypack.model.VerifiedMerchant
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 100% Offline CPU Geo-RAG Retrieval Engine (< 15 ms latency target on Kryo CPU).
 *
 * Pipeline:
 *  1) Haversine spatial filtering within [GeoRagQuery.maxRadiusMeters] (300m–800m pilot radius)
 *  2) Opening-hours eligibility filter (`isOpenAt(currentMinuteOfDay)`)
 *  3) Deterministic 64-dim semantic query encoding + tight-loop Cosine Similarity over `geo_vectors.bin`
 *  4) Anti-seeding & proximity fusion -> returns Top 3–5 verified places + compressed LLM context (< 500 tokens)
 */
@Singleton
class OfflineGeoRagEngine @Inject constructor(
    private val repository: CityPackRepository,
) {
    fun query(request: GeoRagQuery): GeoRagResult {
        return executeQuery(
            request = request,
            merchants = repository.getMerchants(),
            vectorTable = repository.getGeoVectorTable(),
        )
    }

    companion object {
        const val DEFAULT_VECTOR_DIM = 64
        const val MAX_TOKEN_BUDGET = 500
        private const val MAX_CONTEXT_CHARS = 1_650
        private const val EARTH_RADIUS_METERS = 6_371_000.0

        /**
         * Pure CPU entry point (also directly testable in fast JVM unit tests without Android context).
         */
        fun executeQuery(
            request: GeoRagQuery,
            merchants: List<VerifiedMerchant>,
            vectorTable: GeoVectorTable,
        ): GeoRagResult {
            val startNs = System.nanoTime()

            val dim = vectorTable.dim.coerceAtLeast(DEFAULT_VECTOR_DIM)
            val queryVec = encodeSemanticVector(request.queryText, dim)

            // Build O(1) index map from merchantId -> row offset in contiguous FloatArray
            val rowById = HashMap<String, Int>(vectorTable.count * 2)
            for (i in 0 until vectorTable.count) {
                rowById[vectorTable.merchantIds[i]] = i * dim
            }

            val topLimit = request.topK.coerceIn(3, 30)
            var usedRelaxedRadius = false

            fun filterAndRank(radiusMeters: Double, enforceOpen: Boolean): List<RankedMerchant> {
                val ranked = ArrayList<RankedMerchant>(merchants.size)
                for (i in merchants.indices) {
                    val m = merchants[i]
                    if (request.categoryFilter != null && m.category != request.categoryFilter) {
                        continue
                    }
                    val isOpen = m.isOpenAt(request.currentMinuteOfDay)
                    if (enforceOpen && !isOpen) continue

                    val distM = haversineMeters(
                        request.userLatitude,
                        request.userLongitude,
                        m.latitude,
                        m.longitude,
                    )
                    if (distM > radiusMeters) continue

                    val rowOffset = rowById[m.id]
                    val cosine = if (rowOffset != null && rowOffset + dim <= vectorTable.vectors.size) {
                        dotProductNormalized(queryVec, vectorTable.vectors, rowOffset, dim)
                    } else {
                        0.5f
                    }

                    val proximityScore = (1.0 - (distM / radiusMeters).coerceIn(0.0, 1.0)).toFloat()
                    val trustScore = m.antiSeedingScore.toFloat().coerceIn(0f, 1f)
                    val composite = if (request.queryText.isBlank()) {
                        0.55f * proximityScore + 0.45f * trustScore
                    } else {
                        0.55f * cosine.coerceAtLeast(0f) + 0.25f * proximityScore + 0.20f * trustScore
                    }

                    ranked.add(
                        RankedMerchant(
                            merchant = m,
                            distanceMeters = distM,
                            cosineSimilarity = cosine,
                            compositeScore = composite,
                            isOpenNow = isOpen,
                        ),
                    )
                }
                ranked.sortByDescending { it.compositeScore }
                return ranked.take(topLimit)
            }

            var topPlaces = filterAndRank(request.maxRadiusMeters, request.onlyOpenNow)

            // If strict 800m + open returns < 3 (e.g., late-night demo or distant GPS), smoothly expand to 1600m
            if (topPlaces.size < 3 && request.maxRadiusMeters < 1_600.0) {
                val expanded = filterAndRank(1_600.0, request.onlyOpenNow)
                if (expanded.size > topPlaces.size) {
                    topPlaces = expanded
                    usedRelaxedRadius = true
                }
            }
            if (topPlaces.isEmpty() && request.onlyOpenNow) {
                topPlaces = filterAndRank(2_000.0, enforceOpen = false)
                usedRelaxedRadius = true
            }

            val compressedContext = buildCompressedLlmContext(topPlaces.take(5), request.language)
            val estimatedTokens = estimateTokenCount(compressedContext)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            val roundedMs = (elapsedMs * 100.0).toInt() / 100.0

            return GeoRagResult(
                places = topPlaces,
                compressedLlmContext = compressedContext,
                estimatedTokens = estimatedTokens,
                queryLatencyMs = roundedMs,
                totalCandidatesScanned = merchants.size,
                usedRelaxedRadius = usedRelaxedRadius,
            )
        }

        private fun buildCompressedLlmContext(
            places: List<RankedMerchant>,
            language: AppLanguage,
        ): String {
            val sb = StringBuilder(512)
            if (language == AppLanguage.VI) {
                sb.append("[GEO_RAG_OFFLINE | TOP ${places.size} ĐỊA ĐIỂM XÁC THỰC]\n")
            } else {
                sb.append("[GEO_RAG_OFFLINE | TOP ${places.size} VERIFIED LOCAL SPOTS]\n")
            }

            for ((idx, item) in places.withIndex()) {
                val m = item.merchant
                val sourceTag = m.provenanceBadge(language)
                val distInt = item.distanceMeters.toInt()
                val line = if (language == AppLanguage.VI) {
                    "${idx + 1}. ${m.name} (${distInt}m, mở ${m.openingHoursLabel}, ít đông: ${m.offPeakVi}) | Món: ${m.signatureDishVi} | Giá: ${m.priceRangeVnd} | Nguồn: $sourceTag | Lưu ý: ${m.helpfulWarningVi}\n"
                } else {
                    "${idx + 1}. ${m.name} (${distInt}m, open ${m.openingHoursLabel}, off-peak: ${m.offPeakEn}) | Dish: ${m.signatureDishEn} | Price: ${m.priceRangeVnd} | Source: $sourceTag | Tip: ${m.helpfulWarningEn}\n"
                }
                // Enforce strict < 500 token budget (~1,650 chars ceiling)
                if (sb.length + line.length > MAX_CONTEXT_CHARS) break
                sb.append(line)
            }
            return sb.toString().trimEnd()
        }

        private val CONCEPT_GROUPS: List<Pair<Int, List<String>>> = listOf(
            0 to listOf("pho", "phở", "noodle", "beef", "bò", "gà", "chicken", "broth", "súp"),
            1 to listOf("bun", "bún", "cha", "chả", "grilled", "pork", "thịt nướng", "nem"),
            2 to listOf("coffee", "cafe", "cà phê", "ca phe", "trứng", "egg", "cacao", "espresso", "trà", "tea"),
            3 to listOf("banh", "bánh", "cuốn", "cuon", "mì", "mi", "xôi", "xoi", "sticky rice", "breakfast", "sáng"),
            4 to listOf("chả cá", "cha ca", "fish", "cá", "lẩu", "hotpot", "dinner", "tối", "cơm", "rice"),
            5 to listOf("dessert", "chè", "che", "kem", "ice cream", "sweet", "ngọt", "tráng miệng"),
            6 to listOf("quiet", "yên tĩnh", "yen tinh", "view", "hồ", "lake", "balcony", "ban công", "chill", "lịch sử", "heritage"),
            7 to listOf("cheap", "rẻ", "budget", "bình dân", "street", "vỉa hè", "nhanh", "quick", "local"),
            8 to listOf("family", "gia đình", "nhóm", "group", "spacious", "rộng", "ngồi lâu", "aircon", "máy lạnh"),
            9 to listOf("craft", "thủ công", "art", "nghệ thuật", "sách", "book", "văn hóa", "culture", "walk", "chơi", "experience"),
            10 to listOf("hoàng thành", "hoang thanh", "kính thiên", "kinh thien", "ba đình", "citadel", "điện biên"),
            11 to listOf("hoàn kiếm", "hoan kiem", "hồ gươm", "ho guom", "phố cổ", "old quarter", "bờ hồ", "tháp rùa"),
        )

        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val sinLat = sin(dLat * 0.5)
            val sinLon = sin(dLon * 0.5)
            val a = sinLat * sinLat +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sinLon * sinLon
            val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
            return EARTH_RADIUS_METERS * c
        }

        private fun fnv1a32(text: String): Int {
            var h = 0x811C9DC5.toInt()
            val bytes = text.toByteArray(Charsets.UTF_8)
            for (b in bytes) {
                h = h xor (b.toInt() and 0xFF)
                h *= 0x01000193
            }
            return h
        }

        /**
         * Exact Kotlin mirror of `encode_semantic_vector` in `tools/citypack_builder/build_city_pack.py`.
         */
        fun encodeSemanticVector(text: String, dim: Int = DEFAULT_VECTOR_DIM): FloatArray {
            val vec = FloatArray(dim)
            val normalized = text.lowercase(Locale.ROOT).trim()
            if (normalized.isEmpty()) {
                vec[0] = 1.0f
                return vec
            }

            for ((idx, keywords) in CONCEPT_GROUPS) {
                if (idx < dim) {
                    for (kw in keywords) {
                        if (normalized.contains(kw)) {
                            vec[idx] += 2.2f
                        }
                    }
                }
            }

            val hashSpan = (dim - 12).coerceAtLeast(1)
            val tokens = normalized
                .replace(',', ' ')
                .replace('.', ' ')
                .replace('/', ' ')
                .replace('-', ' ')
                .split(' ')
            for (tok in tokens) {
                if (tok.isEmpty()) continue
                val bucket = 12 + ((fnv1a32(tok).toLong() and 0xFFFFFFFFL) % hashSpan).toInt()
                val sign = if ((fnv1a32("$tok#") and 1) == 0) 1.0f else -1.0f
                vec[bucket] += sign
                if (tok.length >= 3) {
                    for (i in 0..tok.length - 3) {
                        val tri = tok.substring(i, i + 3)
                        val tb = 12 + ((fnv1a32(tri).toLong() and 0xFFFFFFFFL) % hashSpan).toInt()
                        vec[tb] += 0.35f
                    }
                }
            }

            var normSq = 0.0
            for (v in vec) normSq += (v * v).toDouble()
            val norm = sqrt(normSq).toFloat()
            if (norm < 1e-8f) {
                vec[0] = 1.0f
                return vec
            }
            for (i in vec.indices) {
                vec[i] /= norm
            }
            return vec
        }

        fun dotProductNormalized(query: FloatArray, matrix: FloatArray, rowOffset: Int, dim: Int): Float {
            var sum = 0f
            for (i in 0 until dim) {
                sum += query[i] * matrix[rowOffset + i]
            }
            return sum
        }

        fun estimateTokenCount(text: String): Int {
            if (text.isBlank()) return 0
            // Conservative BPE estimate (~3.5 chars per token for mixed VI/EN)
            return ((text.length / 3.5) + 1).toInt()
        }
    }
}
