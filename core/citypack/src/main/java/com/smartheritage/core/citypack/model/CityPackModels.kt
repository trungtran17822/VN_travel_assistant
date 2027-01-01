package com.smartheritage.core.citypack.model

enum class AppLanguage(val code: String) {
    VI("VI"),
    EN("EN"),
}

/**
 * Real-world architectural preservation state of a heritage landmark.
 */
enum class PreservationStatus(val labelVi: String, val labelEn: String) {
    STILL_EXISTS("Còn nguyên vẹn", "Still Standing"),
    PARTIAL_RUINS("Còn nền tích", "Partial Ruins"),
    DEMOLISHED("Đã phá hủy", "Demolished");

    fun label(language: AppLanguage): String = if (language == AppLanguage.VI) labelVi else labelEn

    companion object {
        fun fromRaw(raw: String?, fallbackDemolished: Boolean): PreservationStatus {
            val normalized = raw?.trim()?.uppercase()
            return entries.firstOrNull { it.name == normalized }
                ?: if (fallbackDemolished) DEMOLISHED else STILL_EXISTS
        }
    }
}

enum class HeritageViewMode {
    PHOTO_TIME_TRAVEL,
    RECONSTRUCTION_3D,
}

enum class EraDisplayMode {
    ARCHIVAL_PHOTO,
    HISTORICAL_DRAWING,
    RECONSTRUCTION_3D,
    MODERN_PHOTO,
    CONTEXTUAL_TERRAIN;

    companion object {
        fun fromRaw(raw: String?): EraDisplayMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: MODERN_PHOTO
    }
}

enum class HistoricalConfidenceLevel(val labelVi: String, val labelEn: String) {
    ARCHIVAL_ORIGINAL("Tư liệu ảnh gốc", "Original Archival Plate"),
    DOCUMENTED_DRAWING("Bản vẽ tư liệu", "Documented Drawing"),
    SCHOLARLY_ESTIMATE("Phục dựng nghiên cứu", "Scholarly Estimate"),
    CONTEXTUAL_ILLUSTRATION("Minh họa cảnh quan cổ đại", "Contextual Illustration");

    fun label(language: AppLanguage): String = if (language == AppLanguage.VI) labelVi else labelEn

    fun badgeLabel(language: AppLanguage): String = label(language)

    companion object {
        fun fromRaw(raw: String?): HistoricalConfidenceLevel =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: CONTEXTUAL_ILLUSTRATION
    }
}

/**
 * Verified provenance-backed visual state for a monument during `startYear..endYear`.
 * Guarantees genuine archival plates are distinguished strictly from illustrations or scholarly 3D estimates.
 */
data class EraVisualState(
    val monumentId: String,
    val eraId: String,
    val startYear: Int,
    val endYear: Int,
    val displayMode: EraDisplayMode,
    val assetPath: String?,
    val structuralChangeNoteVi: String,
    val structuralChangeNoteEn: String,
    val confidenceLevel: HistoricalConfidenceLevel,
    val sourceOrg: String,
    val sourceUrl: String,
    val license: String,
    val captureYearLabel: String,
) {
    fun structuralChangeNote(language: AppLanguage): String =
        if (language == AppLanguage.VI) structuralChangeNoteVi else structuralChangeNoteEn

    val isAuthenticArchivalPlate: Boolean
        get() = (displayMode == EraDisplayMode.ARCHIVAL_PHOTO || displayMode == EraDisplayMode.HISTORICAL_DRAWING) &&
            !assetPath.isNullOrBlank() &&
            (confidenceLevel == HistoricalConfidenceLevel.ARCHIVAL_ORIGINAL ||
                confidenceLevel == HistoricalConfidenceLevel.DOCUMENTED_DRAWING)
}

enum class TimelineEra(val code: String, val labelVi: String, val labelEn: String, val representativeYear: Int) {
    ERA_1880("1880", "1880", "1880", 1880),
    ERA_1925("1925", "1925", "1925", 1925),
    ERA_1975("1975", "1975", "1975", 1975),
    PRESENT("PRESENT", "Hiện tại", "Present", HistoricalTimeline.CURRENT_YEAR);

    fun label(language: AppLanguage): String = if (language == AppLanguage.VI) labelVi else labelEn

    companion object {
        fun fromCode(code: String): TimelineEra =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: PRESENT

        fun nearestForYear(year: Int): TimelineEra = when {
            year <= 1899 -> ERA_1880
            year <= 1945 -> ERA_1925
            year <= 1995 -> ERA_1975
            else -> PRESENT
        }
    }
}

data class TimelineEntry(
    val monumentId: String,
    val era: TimelineEra,
    val titleVi: String,
    val titleEn: String,
    val descriptionVi: String,
    val descriptionEn: String,
    val photoAssetKey: String,
    val modelScale: Float,
    val accentHex: String,
) {
    fun title(language: AppLanguage): String = if (language == AppLanguage.VI) titleVi else titleEn
    fun description(language: AppLanguage): String =
        if (language == AppLanguage.VI) descriptionVi else descriptionEn
}

data class Monument(
    val id: String,
    val code: String,
    val nameVi: String,
    val nameEn: String,
    val shortNameVi: String,
    val shortNameEn: String,
    val isDemolished: Boolean,
    val latitude: Double,
    val longitude: Double,
    val modelPrefix: String,
    val defaultHeadingDeg: Float,
    val distanceHintMeters: Float,
    val summaryVi: String,
    val summaryEn: String,
    val timelines: List<TimelineEntry>,
    val preservationStatus: PreservationStatus =
        if (isDemolished) PreservationStatus.DEMOLISHED else PreservationStatus.STILL_EXISTS,
    val regionId: String = "hanoi_thang_long",
    val foundingYear: Int = 1880,
    val demolishedYear: Int? = null,
    val has3DReconstruction: Boolean = modelPrefix.isNotBlank(),
    val reconstructionTargetNameVi: String? = null,
    val reconstructionTargetNameEn: String? = null,
    val geofenceRadiusMeters: Float = 200f,
    val locationNoteVi: String = "",
    val locationNoteEn: String = "",
    val eraVisualStates: List<EraVisualState> = emptyList(),
) {
    fun name(language: AppLanguage): String = if (language == AppLanguage.VI) nameVi else nameEn
    fun shortName(language: AppLanguage): String =
        if (language == AppLanguage.VI) shortNameVi else shortNameEn

    fun summary(language: AppLanguage): String =
        if (language == AppLanguage.VI) summaryVi else summaryEn

    fun reconstructionTargetName(language: AppLanguage): String? =
        if (language == AppLanguage.VI) reconstructionTargetNameVi else reconstructionTargetNameEn

    fun locationNote(language: AppLanguage): String =
        if (language == AppLanguage.VI) locationNoteVi else locationNoteEn

    fun timelineFor(era: TimelineEra): TimelineEntry? = timelines.firstOrNull { it.era == era }

    fun visualStateForYear(year: Int): EraVisualState? =
        eraVisualStates.firstOrNull { year in it.startYear..it.endYear }

    fun defaultViewMode(): HeritageViewMode = when (preservationStatus) {
        PreservationStatus.STILL_EXISTS, PreservationStatus.PARTIAL_RUINS -> HeritageViewMode.PHOTO_TIME_TRAVEL
        PreservationStatus.DEMOLISHED -> if (has3DReconstruction) HeritageViewMode.RECONSTRUCTION_3D else HeritageViewMode.PHOTO_TIME_TRAVEL
    }

    /**
     * Resolves the canonical historical showcase year when entering `RECONSTRUCTION_3D`
     * (prevents entering 3D trapped in `258 TCN` where a 19th-century monument did not yet exist!).
     */
    fun primaryReconstructionYear(): Int {
        val dem = demolishedYear
        return when {
            id == "bo_dong_ho_guom" -> 1880 // Intact Chùa Báo Ân complex prior to ~1888 demolition
            id == "kinh_thien" -> 1880      // Intact Kinh Thien Palace hall prior to 1886 demolition
            id == "thap_rua" -> 1886        // Turtle Tower founding year
            id == "co_loa" -> -258          // Ancient Au Lac citadel
            dem != null -> (dem - 6).coerceAtLeast(foundingYear)
            else -> foundingYear.coerceIn(HistoricalTimeline.MIN_YEAR, HistoricalTimeline.CURRENT_YEAR)
        }
    }

    fun existedByYear(year: Int): Boolean = year >= foundingYear

    fun stoodIntactInYear(year: Int): Boolean {
        if (year < foundingYear) return false
        val dem = demolishedYear ?: return true
        return year < dem
    }
}

enum class MerchantCategory(val labelVi: String, val labelEn: String) {
    FOOD("Ẩm thực", "Food"),
    COFFEE("Cà phê", "Coffee"),
    EXPERIENCE("Trải nghiệm", "Experience");

    fun label(language: AppLanguage): String = if (language == AppLanguage.VI) labelVi else labelEn

    companion object {
        fun fromRaw(raw: String): MerchantCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: FOOD
    }
}

data class VerifiedMerchant(
    val id: String,
    val name: String,
    val category: MerchantCategory,
    val signatureDishVi: String,
    val signatureDishEn: String,
    val priceRangeVnd: String,
    val openMinute: Int,
    val closeMinute: Int,
    val openingHoursLabel: String,
    val offPeakVi: String,
    val offPeakEn: String,
    val antiSeedingScore: Double,
    val helpfulWarningVi: String,
    val helpfulWarningEn: String,
    val latitude: Double,
    val longitude: Double,
    val address: String,
    val tags: String,
    val nearMonumentId: String,
    val imageAsset: String? = null,
    val reviewSources: List<String> = emptyList(),
    val reviewSummaryVi: String = "",
    val reviewSummaryEn: String = "",
    val sourceUrls: List<String> = emptyList(),
    val lastVerifiedDate: String = "2026-12-31",
    val priceNote: String = "",
) {
    fun signatureDish(language: AppLanguage): String =
        if (language == AppLanguage.VI) signatureDishVi else signatureDishEn

    fun offPeak(language: AppLanguage): String =
        if (language == AppLanguage.VI) offPeakVi else offPeakEn

    fun helpfulWarning(language: AppLanguage): String =
        if (language == AppLanguage.VI) helpfulWarningVi else helpfulWarningEn

    fun reviewSummary(language: AppLanguage): String =
        (if (language == AppLanguage.VI) reviewSummaryVi else reviewSummaryEn)
            .ifBlank { helpfulWarning(language) }

    /**
     * Honest provenance badge replacing arbitrary `%` trust numbers:
     * highlights Michelin Bib Gourmand / Selected when verified, or multi-source platform count.
     */
    fun provenanceBadge(language: AppLanguage): String {
        val michelin = reviewSources.firstOrNull { it.contains("Michelin", ignoreCase = true) }
        if (michelin != null) return michelin
        return when {
            reviewSources.size >= 2 -> if (language == AppLanguage.VI) {
                "Đa nguồn · ${reviewSources.size} kênh"
            } else {
                "Multi-source · ${reviewSources.size}"
            }
            reviewSources.size == 1 -> reviewSources.first()
            else -> if (language == AppLanguage.VI) "Cộng đồng gợi ý" else "Local Guide"
        }
    }

    fun isOpenAt(minuteOfDay: Int): Boolean {
        return if (openMinute <= closeMinute) {
            minuteOfDay in openMinute..closeMinute
        } else {
            minuteOfDay >= openMinute || minuteOfDay <= closeMinute
        }
    }
}

data class OfflineFaq(
    val monumentId: String,
    val questionVi: String,
    val questionEn: String,
    val answerVi: String,
    val answerEn: String,
) {
    fun question(language: AppLanguage): String =
        if (language == AppLanguage.VI) questionVi else questionEn

    fun answer(language: AppLanguage): String =
        if (language == AppLanguage.VI) answerVi else answerEn
}

data class GeoVectorTable(
    val dim: Int,
    val merchantIds: List<String>,
    val vectors: FloatArray,
) {
    val count: Int get() = merchantIds.size
}

data class VisionIndexTable(
    val dim: Int,
    val monumentIds: List<String>,
    val descriptors: FloatArray,
) {
    val count: Int get() = monumentIds.size
}
