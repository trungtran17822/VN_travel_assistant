package com.smartheritage.core.citypack

import android.database.sqlite.SQLiteDatabase
import com.smartheritage.core.citypack.model.GeoVectorTable
import com.smartheritage.core.citypack.model.MerchantCategory
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.citypack.model.OfflineFaq
import com.smartheritage.core.citypack.model.TimelineEntry
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.core.citypack.model.VerifiedMerchant
import com.smartheritage.core.citypack.model.VisionIndexTable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 100% Offline repository backed by the extracted `city_pack_hanoi_v1` directory:
 *  - SQLite `knowledge.db` (monuments, 4 timeline eras/monument, 12 verified merchants, FAQs)
 *  - Binary `geo_vectors.bin` (loaded into contiguous FloatArray for <15ms CPU cosine search)
 *  - Binary `models_3d/<prefix>_<lod>.glb` (resolved directly to local filesystem for Filament)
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

    fun getMonumentById(id: String?): Monument? =
        cachedMonuments.firstOrNull { it.id == id || it.code == id }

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

    /**
     * Resolves local `.glb` file path for a demolished monument and LOD suffix (`_high.glb`, `_med.glb`, `_low.glb`).
     */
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

            val monuments = mutableListOf<Monument>()
            database.rawQuery(
                """
                SELECT id, code, name_vi, name_en, short_name_vi, short_name_en, is_demolished,
                       latitude, longitude, model_prefix, default_heading_deg, distance_hint_m,
                       summary_vi, summary_en
                FROM monuments
                """.trimIndent(),
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    monuments.add(
                        Monument(
                            id = id,
                            code = cursor.getString(1),
                            nameVi = cursor.getString(2),
                            nameEn = cursor.getString(3),
                            shortNameVi = cursor.getString(4),
                            shortNameEn = cursor.getString(5),
                            isDemolished = cursor.getInt(6) == 1,
                            latitude = cursor.getDouble(7),
                            longitude = cursor.getDouble(8),
                            modelPrefix = cursor.getString(9),
                            defaultHeadingDeg = cursor.getFloat(10),
                            distanceHintMeters = cursor.getFloat(11),
                            summaryVi = cursor.getString(12),
                            summaryEn = cursor.getString(13),
                            timelines = timelinesByMonument[id].orEmpty(),
                        ),
                    )
                }
            }
            cachedMonuments = monuments

            val merchants = mutableListOf<VerifiedMerchant>()
            database.rawQuery(
                """
                SELECT id, name, category, signature_dish_vi, signature_dish_en, price_range_vnd,
                       open_minute, close_minute, opening_hours_label, off_peak_vi, off_peak_en,
                       anti_seeding_score, helpful_warning_vi, helpful_warning_en,
                       latitude, longitude, address, tags, near_monument_id
                FROM merchants
                """.trimIndent(),
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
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
