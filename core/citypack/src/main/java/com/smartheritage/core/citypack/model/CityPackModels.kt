package com.smartheritage.core.citypack.model

enum class AppLanguage(val code: String) {
    VI("VI"),
    EN("EN"),
}

enum class TimelineEra(val code: String, val labelVi: String, val labelEn: String) {
    ERA_1880("1880", "1880", "1880"),
    ERA_1925("1925", "1925", "1925"),
    ERA_1975("1975", "1975", "1975"),
    PRESENT("PRESENT", "Hiện tại", "Present");

    fun label(language: AppLanguage): String = if (language == AppLanguage.VI) labelVi else labelEn

    companion object {
        fun fromCode(code: String): TimelineEra =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: PRESENT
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
) {
    fun name(language: AppLanguage): String = if (language == AppLanguage.VI) nameVi else nameEn
    fun shortName(language: AppLanguage): String =
        if (language == AppLanguage.VI) shortNameVi else shortNameEn

    fun summary(language: AppLanguage): String =
        if (language == AppLanguage.VI) summaryVi else summaryEn

    fun timelineFor(era: TimelineEra): TimelineEntry? = timelines.firstOrNull { it.era == era }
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
) {
    fun signatureDish(language: AppLanguage): String =
        if (language == AppLanguage.VI) signatureDishVi else signatureDishEn

    fun offPeak(language: AppLanguage): String =
        if (language == AppLanguage.VI) offPeakVi else offPeakEn

    fun helpfulWarning(language: AppLanguage): String =
        if (language == AppLanguage.VI) helpfulWarningVi else helpfulWarningEn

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
    val vectors: FloatArray, // Contiguous row-major [count * dim] for zero-GC CPU SIMD dot products
) {
    val count: Int get() = merchantIds.size
}

data class VisionIndexTable(
    val dim: Int,
    val monumentIds: List<String>,
    val descriptors: FloatArray, // Contiguous row-major [count * dim] L2-normalized monument descriptors
) {
    val count: Int get() = monumentIds.size
}
