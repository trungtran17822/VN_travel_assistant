package com.smartheritage.core.citypack

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

sealed interface CityPackInstallState {
    data object Idle : CityPackInstallState
    data class Extracting(val currentFile: String, val progress: Float) : CityPackInstallState
    data class Ready(val packDir: File, val version: String, val totalBytes: Long) : CityPackInstallState
    data class Error(val message: String) : CityPackInstallState
}

/**
 * Extracts `assets/city_pack_hanoi_v1/` to internal storage (`filesDir/city_pack_hanoi_v1/`)
 * on first launch (or whenever asset manifest version upgrades). 100% Offline, zero network I/O.
 */
@Singleton
class CityPackExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val _state = MutableStateFlow<CityPackInstallState>(CityPackInstallState.Idle)
    val state: StateFlow<CityPackInstallState> = _state.asStateFlow()

    val packDirectory: File
        get() = File(context.filesDir, PACK_ID)

    suspend fun ensureExtracted(): File = withContext(Dispatchers.IO) {
        val targetDir = packDirectory
        val assetManifestJson = readAssetManifest()
        val assetVersion = assetManifestJson?.optString("version", "1.0.0") ?: "1.0.0"
        val markerFile = File(targetDir, ".extracted_version")
        val dbFile = File(targetDir, "knowledge.db")

        if (markerFile.exists() && dbFile.exists() && markerFile.readText().trim() == assetVersion) {
            val totalSize = computeDirSize(targetDir)
            _state.value = CityPackInstallState.Ready(targetDir, assetVersion, totalSize)
            return@withContext targetDir
        }

        try {
            if (targetDir.exists()) {
                targetDir.deleteRecursively()
            }
            targetDir.mkdirs()

            val assetFiles = collectAssetFiles(PACK_ID)
            val total = assetFiles.size.coerceAtLeast(1)

            assetFiles.forEachIndexed { index, relativeAssetPath ->
                val relInsidePack = relativeAssetPath.removePrefix("$PACK_ID/")
                _state.value = CityPackInstallState.Extracting(
                    currentFile = relInsidePack,
                    progress = (index + 1).toFloat() / total.toFloat(),
                )
                val outFile = File(targetDir, relInsidePack)
                outFile.parentFile?.mkdirs()
                context.assets.open(relativeAssetPath).use { input ->
                    outFile.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                }
            }

            markerFile.writeText(assetVersion)
            val totalSize = computeDirSize(targetDir)
            _state.value = CityPackInstallState.Ready(targetDir, assetVersion, totalSize)
            targetDir
        } catch (e: Exception) {
            _state.value = CityPackInstallState.Error(e.message ?: "CityPack extraction failed")
            throw e
        }
    }

    private fun readAssetManifest(): JSONObject? = try {
        context.assets.open("$PACK_ID/manifest.json").bufferedReader().use {
            JSONObject(it.readText())
        }
    } catch (_: Exception) {
        null
    }

    private fun collectAssetFiles(rootAssetPath: String): List<String> {
        val result = mutableListOf<String>()
        fun walk(path: String) {
            val children = context.assets.list(path) ?: emptyArray()
            if (children.isEmpty()) {
                result.add(path)
            } else {
                children.forEach { child -> walk("$path/$child") }
            }
        }
        walk(rootAssetPath)
        return result
    }

    private fun computeDirSize(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object {
        const val PACK_ID = "city_pack_hanoi_v1"
    }
}
