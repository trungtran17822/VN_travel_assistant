package com.smartheritage.core.citypack

import android.database.sqlite.SQLiteDatabase
import com.smartheritage.core.citypack.model.EraDisplayMode
import com.smartheritage.core.citypack.model.EraVisualState
import com.smartheritage.core.citypack.model.GeoVectorTable
import com.smartheritage.core.citypack.model.HistoricalConfidenceLevel
import com.smartheritage.core.citypack.model.MerchantCategory
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.citypack.model.OfflineFaq
import com.smartheritage.core.citypack.model.PreservationStatus
import com.smartheritage.core.citypack.model.TimelineEntry
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.core.citypack.model.VerifiedMerchant
import com.smartheritage.core.citypack.model.VisionIndexTable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 100% Offline repository backed by the extracted `city_pack_hanoi_v1` directory:
 *  - SQLite `knowledge.db` (monuments, `era_visual_states` with archival provenance, timelines,
 *    24+ verified social-backed merchants with `review_sources` & `source_urls`, FAQs)
 *  - Binary `geo_vectors.bin` (contiguous FloatArray for <15ms CPU cosine search)
 *  - Binary `models_3d/<prefix>_<lod>.glb` (resolved directly for Filament)
 */
@Singleton
class CityPackRepository @Inject constructor(
    private val extractor: CityPackExtractor,
) {
    private val initMutex = Mutex()

    @Volatile
    private var initialized = false

    @Volatile
    private var packDir: File? = null

    private var cachedMonuments: List<Monument> = emptyList()
    private var cachedMerchants: List<VerifiedMerchant> = emptyList()
    private var cachedFaqs: List<OfflineFaq> = emptyList()
    private var cachedGeoVectors: GeoVectorTable = GeoVectorTable(64, emptyList(), FloatArray(0))
    private var cachedVisionIndex: VisionIndexTable = VisionIndexTable(64, emptyList(), FloatArray(0))

    suspend fun initialize(): Unit = initMutex.withLock {
        if (initialized) return
        val dir = extractor.ensureExtracted()
        packDir = dir

        withContext(Dispatchers.IO) {
            val dbFile = File(dir, "knowledge.db")
            if (dbFile.exists()) {
                loadFromSqlite(dbFile)
            }
            val geoVecFile = File(dir, "geo_vectors.bin")
            if (geoVecFile.exists()) {
                cachedGeoVectors = parseGeoVectors(geoVecFile)
            }
            val visionIdxFile = File(dir, "vision_index.bin")
            if (visionIdxFile.exists()) {
                cachedVisionIndex = parseVisionIndex(visionIdxFile)
            }
        }
        initialized = true
    }

    fun getMonuments(): List<Monument> = cachedMonuments

    fun getMonumentsByRegion(regionId: String): List<Monument> =
        cachedMonuments.filter { it.regionId.equals(regionId, ignoreCase = true) }

    fun getMonumentById(id: String?): Monument? {
        if (id.isNullOrBlank()) return null
        val normalized = if (id.equals("thap_hoa_phong", ignoreCase = true)) "bo_dong_ho_guom" else id
        return cachedMonuments.firstOrNull {
            it.id.equals(normalized, ignoreCase = true) || it.code.equals(normalized, ignoreCase = true)
        }
    }

    fun getMerchants(): List<VerifiedMerchant> = cachedMerchants

    fun getGeoVectorTable(): GeoVectorTable = cachedGeoVectors

    fun getVisionIndexTable(): VisionIndexTable = cachedVisionIndex

    fun resolveAudioCacheFile(monumentId: String, eraCode: String, languageCode: String): File? {
        val dir = packDir ?: extractor.packDirectory
        val audioDir = File(dir, "audio_cache")
        val lang = languageCode.lowercase()
        val era = eraCode.lowercase()
        val candidates = listOf(
            File(audioDir, "${monumentId}_${era}_${lang}.ogg"),
            File(audioDir, "${monumentId}_${era}_${lang}.mp3"),
            File(audioDir, "${monumentId}_${era}_${lang}.wav"),
        )
        return candidates.firstOrNull { it.exists() && it.length() > 0 }
    }

    fun getFaqsForMonument(monumentId: String?): List<OfflineFaq> {
        if (monumentId == null) return cachedFaqs
        return cachedFaqs.filter { it.monumentId == monumentId }.ifEmpty { cachedFaqs }
    }

    fun resolveGlbModelFile(modelPrefix: String, lodSuffix: String): File? {
        if (modelPrefix.isBlank()) return null
        val dir = packDir ?: extractor.packDirectory
        val file = File(File(dir, "models_3d"), "$modelPrefix$lodSuffix")
        return file.takeIf { it.exists() }
    }

    private fun loadFromSqlite(dbFile: File) {
        val db = SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY,
        )
        db.use { database ->
            val timelinesByMonument = mutableMapOf<String, MutableList<TimelineEntry>>()
            database.rawQuery(
                """
                SELECT monument_id, era_code, title_vi, title_en, description_vi, description_en,
                       photo_asset_key, model_scale, accent_hex
                FROM timeline_entries
                ORDER BY id ASC
                """.trimIndent(),
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val mId = cursor.getString(0)
                    val entry = TimelineEntry(
                        monumentId = mId,
                        era = TimelineEra.fromCode(cursor.getString(1)),
                        titleVi = cursor.getString(2),
                        titleEn = cursor.getString(3),
                        descriptionVi = cursor.getString(4),
                        descriptionEn = cursor.getString(5),
                        photoAssetKey = cursor.getString(6),
                        modelScale = cursor.getFloat(7),
                        accentHex = cursor.getString(8),
                    )
                    timelinesByMonument.getOrPut(mId) { mutableListOf() }.add(entry)
                }
            }

            // Load verified `era_visual_states` provenance table if present (Schema v3.0)
            val visualStatesByMonument = mutableMapOf<String, MutableList<EraVisualState>>()
            if (tableExists(database, "era_visual_states")) {
                database.rawQuery(
                    """
                    SELECT monument_id, era_id, start_year, end_year, display_mode, asset_path,
                           structural_change_note_vi, structural_change_note_en, confidence_level,
                           source_org, source_url, license, capture_year_label
                    FROM era_visual_states
                    ORDER BY start_year ASC
                    """.trimIndent(),
                    null,
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val mId = cursor.getString(0)
                        val state = EraVisualState(
                            monumentId = mId,
                            eraId = cursor.getString(1),
                            startYear = cursor.getInt(2),
                            endYear = cursor.getInt(3),
                            displayMode = EraDisplayMode.fromRaw(cursor.getString(4)),
                            assetPath = if (cursor.isNull(5)) null else cursor.getString(5).takeIf { it.isNotBlank() },
                            structuralChangeNoteVi = cursor.getString(6) ?: "",
                            structuralChangeNoteEn = cursor.getString(7) ?: "",
                            confidenceLevel = HistoricalConfidenceLevel.fromRaw(cursor.getString(8)),
                            sourceOrg = cursor.getString(9) ?: "",
                            sourceUrl = cursor.getString(10) ?: "",
                            license = cursor.getString(11) ?: "",
                            captureYearLabel = cursor.getString(12) ?: "",
                        )
                        visualStatesByMonument.getOrPut(mId) { mutableListOf() }.add(state)
                    }
                }
            }

            val monumentCols = readTableColumns(database, "monuments")
            val hasV2Schema = "preservation_status" in monumentCols

            val monumentSql = if (hasV2Schema) {
                """
                SELECT id, code, name_vi, name_en, short_name_vi, short_name_en, is_demolished,
                       latitude, longitude, model_prefix, default_heading_deg, distance_hint_m,
                       summary_vi, summary_en,
                       preservation_status, region_id, founding_year, demolished_year,
                       has_3d_reconstruction, reconstruction_target_vi, reconstruction_target_en,
                       geofence_radius_m, location_note_vi, location_note_en
                FROM monuments
                """.trimIndent()
            } else {
                """
                SELECT id, code, name_vi, name_en, short_name_vi, short_name_en, is_demolished,
                       latitude, longitude, model_prefix, default_heading_deg, distance_hint_m,
                       summary_vi, summary_en
                FROM monuments
                """.trimIndent()
            }

            val monuments = mutableListOf<Monument>()
            database.rawQuery(monumentSql, null).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val isDemolishedLegacy = cursor.getInt(6) == 1
                    val modelPrefix = cursor.getString(9)
                    val preservation = if (hasV2Schema && !cursor.isNull(14)) {
                        PreservationStatus.fromRaw(cursor.getString(14), isDemolishedLegacy)
                    } else {
                        if (isDemolishedLegacy) PreservationStatus.DEMOLISHED else PreservationStatus.STILL_EXISTS
                    }
                    val regionId = if (hasV2Schema && !cursor.isNull(15)) cursor.getString(15) else "hanoi_thang_long"
                    val foundingYear = if (hasV2Schema && !cursor.isNull(16)) cursor.getInt(16) else 1880
                    val demolishedYear = if (hasV2Schema && !cursor.isNull(17)) cursor.getInt(17) else null
                    val has3D = if (hasV2Schema && !cursor.isNull(18)) cursor.getInt(18) == 1 else modelPrefix.isNotBlank()
                    val recTargetVi = if (hasV2Schema && !cursor.isNull(19)) cursor.getString(19).takeIf { it.isNotBlank() } else null
                    val recTargetEn = if (hasV2Schema && !cursor.isNull(20)) cursor.getString(20).takeIf { it.isNotBlank() } else null
                    val geofenceRadius = if (hasV2Schema && !cursor.isNull(21)) cursor.getFloat(21) else 200f
                    val locNoteVi = if (hasV2Schema && !cursor.isNull(22)) cursor.getString(22) else ""
                    val locNoteEn = if (hasV2Schema && !cursor.isNull(23)) cursor.getString(23) else ""

                    monuments.add(
                        Monument(
                            id = id,
                            code = cursor.getString(1),
                            nameVi = cursor.getString(2),
                            nameEn = cursor.getString(3),
                            shortNameVi = cursor.getString(4),
                            shortNameEn = cursor.getString(5),
                            isDemolished = isDemolishedLegacy,
                            latitude = cursor.getDouble(7),
                            longitude = cursor.getDouble(8),
                            modelPrefix = modelPrefix,
                            defaultHeadingDeg = cursor.getFloat(10),
                            distanceHintMeters = cursor.getFloat(11),
                            summaryVi = cursor.getString(12),
                            summaryEn = cursor.getString(13),
                            timelines = timelinesByMonument[id].orEmpty(),
                            preservationStatus = preservation,
                            regionId = regionId,
                            foundingYear = foundingYear,
                            demolishedYear = demolishedYear,
                            has3DReconstruction = has3D,
                            reconstructionTargetNameVi = recTargetVi,
                            reconstructionTargetNameEn = recTargetEn,
                            geofenceRadiusMeters = geofenceRadius,
                            locationNoteVi = locNoteVi,
                            locationNoteEn = locNoteEn,
                            eraVisualStates = visualStatesByMonument[id].orEmpty(),
                        ),
                    )
                }
            }
            cachedMonuments = monuments

            val merchantCols = readTableColumns(database, "merchants")
            val hasImageAssetCol = "image_asset" in merchantCols
            val hasProvenanceCols = "review_sources" in merchantCols
            val merchantSql = when {
                hasProvenanceCols ->
                    """
                    SELECT id, name, category, signature_dish_vi, signature_dish_en, price_range_vnd,
                           open_minute, close_minute, opening_hours_label, off_peak_vi, off_peak_en,
                           anti_seeding_score, helpful_warning_vi, helpful_warning_en,
                           latitude, longitude, address, tags, near_monument_id, image_asset,
                           review_sources, review_summary_vi, review_summary_en, source_urls,
                           last_verified_date, price_note
                    FROM merchants
                    """.trimIndent()
                hasImageAssetCol ->
                    """
                    SELECT id, name, category, signature_dish_vi, signature_dish_en, price_range_vnd,
                           open_minute, close_minute, opening_hours_label, off_peak_vi, off_peak_en,
                           anti_seeding_score, helpful_warning_vi, helpful_warning_en,
                           latitude, longitude, address, tags, near_monument_id, image_asset
                    FROM merchants
                    """.trimIndent()
                else ->
                    """
                    SELECT id, name, category, signature_dish_vi, signature_dish_en, price_range_vnd,
                           open_minute, close_minute, opening_hours_label, off_peak_vi, off_peak_en,
                           anti_seeding_score, helpful_warning_vi, helpful_warning_en,
                           latitude, longitude, address, tags, near_monument_id
                    FROM merchants
                    """.trimIndent()
            }
            val merchants = mutableListOf<VerifiedMerchant>()
            database.rawQuery(merchantSql, null).use { cursor ->
                while (cursor.moveToNext()) {
                    val imgAsset = if (hasImageAssetCol && !cursor.isNull(19)) {
                        cursor.getString(19).takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                    val revSources = if (hasProvenanceCols && !cursor.isNull(20)) parseJsonStringList(cursor.getString(20)) else emptyList()
                    val revSumVi = if (hasProvenanceCols && !cursor.isNull(21)) cursor.getString(21) else ""
                    val revSumEn = if (hasProvenanceCols && !cursor.isNull(22)) cursor.getString(22) else ""
                    val srcUrls = if (hasProvenanceCols && !cursor.isNull(23)) parseJsonStringList(cursor.getString(23)) else emptyList()
                    val verifiedDate = if (hasProvenanceCols && !cursor.isNull(24)) cursor.getString(24) else "2026-12-31"
                    val priceNote = if (hasProvenanceCols && !cursor.isNull(25)) cursor.getString(25) else ""

                    merchants.add(
                        VerifiedMerchant(
                            id = cursor.getString(0),
                            name = cursor.getString(1),
                            category = MerchantCategory.fromRaw(cursor.getString(2)),
                            signatureDishVi = cursor.getString(3),
                            signatureDishEn = cursor.getString(4),
                            priceRangeVnd = cursor.getString(5),
                            openMinute = cursor.getInt(6),
                            closeMinute = cursor.getInt(7),
                            openingHoursLabel = cursor.getString(8),
                            offPeakVi = cursor.getString(9),
                            offPeakEn = cursor.getString(10),
                            antiSeedingScore = cursor.getDouble(11),
                            helpfulWarningVi = cursor.getString(12),
                            helpfulWarningEn = cursor.getString(13),
                            latitude = cursor.getDouble(14),
                            longitude = cursor.getDouble(15),
                            address = cursor.getString(16),
                            tags = cursor.getString(17),
                            nearMonumentId = cursor.getString(18),
                            imageAsset = imgAsset,
                            reviewSources = revSources,
                            reviewSummaryVi = revSumVi,
                            reviewSummaryEn = revSumEn,
                            sourceUrls = srcUrls,
                            lastVerifiedDate = verifiedDate,
                            priceNote = priceNote,
                        ),
                    )
                }
            }
            cachedMerchants = merchants

            val faqs = mutableListOf<OfflineFaq>()
            database.rawQuery(
                "SELECT monument_id, question_vi, question_en, answer_vi, answer_en FROM offline_faq",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    faqs.add(
                        OfflineFaq(
                            monumentId = cursor.getString(0),
                            questionVi = cursor.getString(1),
                            questionEn = cursor.getString(2),
                            answerVi = cursor.getString(3),
                            answerEn = cursor.getString(4),
                        ),
                    )
                }
            }
            cachedFaqs = faqs
        }
    }

    private fun tableExists(database: SQLiteDatabase, table: String): Boolean {
        database.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(table),
        ).use { c -> return c.moveToFirst() }
    }

    private fun readTableColumns(database: SQLiteDatabase, table: String): Set<String> {
        val cols = mutableSetOf<String>()
        database.rawQuery("PRAGMA table_info($table)", null).use { c ->
            while (c.moveToNext()) {
                cols.add(c.getString(1).lowercase())
            }
        }
        return cols
    }

    private fun parseJsonStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx -> arr.optString(idx) }.filter { it.isNotBlank() }
        }.getOrElse {
            raw.split(",").map { it.trim() }.filter { it.isNotBlank() }
        }
    }

    companion object {
        fun parseGeoVectors(file: File): GeoVectorTable {
            val bytes = file.readBytes()
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4)
            bb.get(magic)
            val magicStr = String(magic, Charsets.US_ASCII)
            require(magicStr == "SHGV") { "Invalid geo_vectors.bin magic: $magicStr" }
            val version = bb.int
            require(version == 1) { "Unsupported geo_vectors.bin version: $version" }
            val count = bb.int
            val dim = bb.int

            val ids = ArrayList<String>(count)
            val vectors = FloatArray(count * dim)
            for (row in 0 until count) {
                val idLen = bb.short.toInt() and 0xFFFF
                val idBytes = ByteArray(idLen)
                bb.get(idBytes)
                ids.add(String(idBytes, Charsets.UTF_8))
                val base = row * dim
                for (c in 0 until dim) {
                    vectors[base + c] = bb.float
                }
            }
            return GeoVectorTable(dim = dim, merchantIds = ids, vectors = vectors)
        }

        fun parseVisionIndex(file: File): VisionIndexTable {
            val bytes = file.readBytes()
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4)
            bb.get(magic)
            val magicStr = String(magic, Charsets.US_ASCII)
            require(magicStr == "SHVI") { "Invalid vision_index.bin magic: $magicStr" }
            val version = bb.int
            require(version == 1) { "Unsupported vision_index.bin version: $version" }
            val count = bb.int
            val dim = bb.int

            val ids = ArrayList<String>(count)
            val descriptors = FloatArray(count * dim)
            for (row in 0 until count) {
                val idLen = bb.short.toInt() and 0xFFFF
                val idBytes = ByteArray(idLen)
                bb.get(idBytes)
                ids.add(String(idBytes, Charsets.UTF_8))
                val base = row * dim
                for (c in 0 until dim) {
                    descriptors[base + c] = bb.float
                }
            }
            return VisionIndexTable(dim = dim, monumentIds = ids, descriptors = descriptors)
        }
    }
}
