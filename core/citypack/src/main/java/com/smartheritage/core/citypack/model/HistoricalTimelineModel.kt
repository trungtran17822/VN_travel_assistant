package com.smartheritage.core.citypack.model

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Piecewise Non-Linear Historical Timeline covering Vietnam's deep history from
 * **1000 BCE (TCN) → Present (2026)** without squishing modern centuries.
 *
 * Years are represented internally as signed integers:
 *  - Negative integers = BCE / TCN (e.g. `-258` -> `"258 TCN"` / `"258 BCE"`)
 *  - Positive integers = CE / CN (e.g. `1010`, `1880`, `1925`, `1975`)
 *  - `2026` ([CURRENT_YEAR]) -> `"Hiện tại"` / `"Present"`
 */
enum class HistoricalEpoch(
    val id: String,
    val startYear: Int,
    val endYear: Int,
    val startFraction: Float,
    val endFraction: Float,
    val anchorYear: Int,
    val shortTickVi: String,
    val shortTickEn: String,
    val epochNameVi: String,
    val epochNameEn: String,
    val preFoundingLandscapeVi: String,
    val preFoundingLandscapeEn: String,
) {
    VAN_LANG_AU_LAC(
        id = "au_lac",
        startYear = -1000,
        endYear = -179,
        startFraction = 0.00f,
        endFraction = 0.16f,
        anchorYear = -258,
        shortTickVi = "TCN",
        shortTickEn = "BCE",
        epochNameVi = "Văn Lang – Âu Lạc",
        epochNameEn = "Van Lang – Au Lac",
        preFoundingLandscapeVi = "Trước khi xây dựng di tích — Vùng châu thổ sông Hồng sơ khai, làng cổ ven đầm nước và thành đất Âu Lạc.",
        preFoundingLandscapeEn = "Before monument construction — Early Red River Delta marshes, riverine settlements, and Au Lac earthen ramparts.",
    ),
    BAC_THUOC_TU_CHU(
        id = "tu_chu",
        startYear = -179,
        endYear = 1009,
        startFraction = 0.16f,
        endFraction = 0.30f,
        anchorYear = 938,
        shortTickVi = "938",
        shortTickEn = "938",
        epochNameVi = "Thời Tự Chủ & Đại La",
        epochNameEn = "Autonomy & Dai La",
        preFoundingLandscapeVi = "Trước khi xây dựng di tích — Vùng đất thành Đại La – Cổ Loa và khúc uốn sông Nhị Hà trước khi định đô Thăng Long.",
        preFoundingLandscapeEn = "Before monument construction — The terrain of Dai La citadel and Red River oxbow lakes preceding Thang Long capital.",
    ),
    DAI_VIET_LY_TRAN_LE(
        id = "dai_viet",
        startYear = 1010,
        endYear = 1801,
        startFraction = 0.30f,
        endFraction = 0.48f,
        anchorYear = 1428,
        shortTickVi = "1428",
        shortTickEn = "1428",
        epochNameVi = "Đại Việt Lý – Trần – Lê",
        epochNameEn = "Dai Viet Imperial Era",
        preFoundingLandscapeVi = "Trước khi dựng công trình hiện tại — Không gian kinh đô Thăng Long – Đầm Lục Thủy (Hồ Gươm xưa) thời Lý – Trần – Lê.",
        preFoundingLandscapeEn = "Before the standing structure — Imperial Thang Long and Luc Thuy (Emerald) Lake during the Ly, Tran, and Le dynasties.",
    ),
    NGUYEN_DYNASTY(
        id = "nguyen",
        startYear = 1802,
        endYear = 1884,
        startFraction = 0.48f,
        endFraction = 0.64f,
        anchorYear = 1880,
        shortTickVi = "1880",
        shortTickEn = "1880",
        epochNameVi = "Triều Nguyễn",
        epochNameEn = "Nguyen Dynasty",
        preFoundingLandscapeVi = "Trước khi xây dựng di tích — Không gian thành cổ Hà Nội và bờ hồ yên ả thời triều Nguyễn.",
        preFoundingLandscapeEn = "Before construction — Tranquil Hanoi citadel grounds and historic lakeside pathways of the Nguyen period.",
    ),
    FRENCH_COLONIAL(
        id = "indochina",
        startYear = 1885,
        endYear = 1945,
        startFraction = 0.64f,
        endFraction = 0.78f,
        anchorYear = 1925,
        shortTickVi = "1925",
        shortTickEn = "1925",
        epochNameVi = "Đông Dương – Đầu thế kỷ XX",
        epochNameEn = "Early 20th Century",
        preFoundingLandscapeVi = "Không gian đô thị chuyển mình đầu thế kỷ XX với đại lộ cây xanh và tuyến tàu điện leng keng.",
        preFoundingLandscapeEn = "Early 20th-century urban transformation with tree-lined boulevards and clanging electric streetcars.",
    ),
    MODERN_HISTORY(
        id = "modern",
        startYear = 1946,
        endYear = 1999,
        startFraction = 0.78f,
        endFraction = 0.90f,
        anchorYear = 1975,
        shortTickVi = "1975",
        shortTickEn = "1975",
        epochNameVi = "Lịch sử Hiện đại",
        epochNameEn = "Modern History",
        preFoundingLandscapeVi = "Giai đoạn lịch sử cận đại với những ký ức ảnh tư liệu màu phim trầm ấm.",
        preFoundingLandscapeEn = "Modern historical period captured in muted documentary film tones.",
    ),
    CONTEMPORARY(
        id = "present",
        startYear = 2000,
        endYear = HistoricalTimeline.CURRENT_YEAR,
        startFraction = 0.90f,
        endFraction = 1.00f,
        anchorYear = HistoricalTimeline.CURRENT_YEAR,
        shortTickVi = "Nay",
        shortTickEn = "Now",
        epochNameVi = "Đương đại",
        epochNameEn = "Contemporary",
        preFoundingLandscapeVi = "Không gian di sản hôm nay giữa lòng đô thị đương đại.",
        preFoundingLandscapeEn = "Today's living heritage space within the contemporary city.",
    );

    fun epochName(language: AppLanguage): String = if (language == AppLanguage.VI) epochNameVi else epochNameEn
    fun shortTick(language: AppLanguage): String = if (language == AppLanguage.VI) shortTickVi else shortTickEn
    fun preFoundingLandscape(language: AppLanguage): String =
        if (language == AppLanguage.VI) preFoundingLandscapeVi else preFoundingLandscapeEn
}

data class TimelineMilestonePin(
    val year: Int,
    val fraction: Float,
    val shortLabelVi: String,
    val shortLabelEn: String,
    val isMonumentHighlight: Boolean,
) {
    fun label(language: AppLanguage): String = if (language == AppLanguage.VI) shortLabelVi else shortLabelEn
}

object HistoricalTimeline {
    const val MIN_YEAR = -1000
    const val CURRENT_YEAR = 2026

    /**
     * Compact 6-label scale ticks guaranteed to never overlap on 360dp phones:
     * `TCN` · `1010` · `1880` · `1925` · `1975` · `Hiện tại`
     */
    val DEFAULT_SCALE_YEARS: List<Int> = listOf(-258, 1010, 1880, 1925, 1975, CURRENT_YEAR)

    fun formatYear(year: Int, language: AppLanguage, compactPresent: Boolean = false): String {
        if (year >= CURRENT_YEAR) {
            return if (language == AppLanguage.VI) {
                if (compactPresent) "Nay" else "Hiện tại"
            } else {
                if (compactPresent) "Now" else "Present"
            }
        }
        return if (year < 0) {
            val bce = abs(year)
            if (language == AppLanguage.VI) "$bce TCN" else "$bce BCE"
        } else {
            year.toString()
        }
    }

    fun formatTickShort(year: Int, language: AppLanguage): String {
        if (year >= CURRENT_YEAR) return if (language == AppLanguage.VI) "Hiện tại" else "Present"
        if (year < 0) return if (language == AppLanguage.VI) "TCN" else "BCE"
        return year.toString()
    }

    fun epochForYear(year: Int): HistoricalEpoch {
        val clamped = year.coerceIn(MIN_YEAR, CURRENT_YEAR)
        return HistoricalEpoch.entries.firstOrNull { clamped in it.startYear..it.endYear }
            ?: HistoricalEpoch.CONTEMPORARY
    }

    /**
     * Piecewise monotonic mapping: normalized slider fraction `[0f..1f]` -> signed historical year.
     */
    fun fractionToYear(fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        if (f >= 0.995f) return CURRENT_YEAR
        val seg = HistoricalEpoch.entries.firstOrNull { f >= it.startFraction && f <= it.endFraction }
            ?: HistoricalEpoch.CONTEMPORARY
        val span = (seg.endFraction - seg.startFraction).coerceAtLeast(1e-4f)
        val localT = ((f - seg.startFraction) / span).coerceIn(0f, 1f)
        return (seg.startYear + (seg.endYear - seg.startYear) * localT).roundToInt()
            .coerceIn(MIN_YEAR, CURRENT_YEAR)
    }

    /**
     * Exact inverse piecewise mapping: signed historical year -> normalized slider fraction `[0f..1f]`.
     */
    fun yearToFraction(year: Int): Float {
        val clamped = year.coerceIn(MIN_YEAR, CURRENT_YEAR)
        if (clamped >= CURRENT_YEAR) return 1f
        val seg = epochForYear(clamped)
        val yearSpan = (seg.endYear - seg.startYear).coerceAtLeast(1)
        val localT = (clamped - seg.startYear).toFloat() / yearSpan.toFloat()
        return (seg.startFraction + (seg.endFraction - seg.startFraction) * localT).coerceIn(0f, 1f)
    }

    /**
     * Snaps smoothly to nearby key monument/scale years when within a small magnetic tolerance
     * so tourists land cleanly on `258 TCN`, `1428`, `1842`, `1880`, `1925`, `1975`, or `Hiện tại`.
     */
    fun snapYear(rawFraction: Float, monument: Monument?): Int {
        val candidateYears = buildSet {
            addAll(DEFAULT_SCALE_YEARS)
            if (monument != null) {
                add(monument.foundingYear.coerceIn(MIN_YEAR, CURRENT_YEAR))
                monument.demolishedYear?.let { add(it.coerceIn(MIN_YEAR, CURRENT_YEAR)) }
            }
        }
        val f = rawFraction.coerceIn(0f, 1f)
        val nearest = candidateYears.minByOrNull { abs(yearToFraction(it) - f) }
        if (nearest != null && abs(yearToFraction(nearest) - f) <= 0.032f) {
            return nearest
        }
        return fractionToYear(f)
    }

    fun milestonePinsFor(monument: Monument?): List<TimelineMilestonePin> {
        val highlights = buildSet {
            if (monument != null) {
                add(monument.foundingYear.coerceIn(MIN_YEAR, CURRENT_YEAR))
                monument.demolishedYear?.let { add(it.coerceIn(MIN_YEAR, CURRENT_YEAR)) }
                add(1880)
                add(1925)
                add(1975)
                add(CURRENT_YEAR)
            }
        }
        return DEFAULT_SCALE_YEARS.map { yr ->
            TimelineMilestonePin(
                year = yr,
                fraction = yearToFraction(yr),
                shortLabelVi = formatTickShort(yr, AppLanguage.VI),
                shortLabelEn = formatTickShort(yr, AppLanguage.EN),
                isMonumentHighlight = yr in highlights || (monument != null && yr >= monument.foundingYear),
            )
        }
    }
}
