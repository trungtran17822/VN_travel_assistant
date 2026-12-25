package com.smartheritage.feature.voiceguide

import android.content.Context
import android.media.MediaPlayer
import android.util.Log
import com.smartheritage.core.citypack.CityPackRepository
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.TimelineEra
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Offline Audio Narration Cache Player.
 * Looks up pre-recorded studio narrations for `(monumentId, era, language)` inside:
 *  1) Extracted CityPack `city_pack_hanoi_v1/audio_cache/`
 *  2) App assets `assets/audio_cache/`
 * Returns `false` on cache miss so [BilingualVoiceGuide] smoothly falls back to [LocalTtsEngine].
 */
@Singleton
class OfflineAudioCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cityPackRepository: CityPackRepository,
) {
    private var mediaPlayer: MediaPlayer? = null

    fun playIfCached(
        monumentId: String,
        era: TimelineEra,
        language: AppLanguage,
        onComplete: () -> Unit = {},
    ): Boolean {
        stop()

        val diskFile: File? = cityPackRepository.resolveAudioCacheFile(
            monumentId = monumentId,
            eraCode = era.code,
            languageCode = language.code,
        )
        if (diskFile != null) {
            return playFromFile(diskFile, onComplete)
        }

        val lang = language.code.lowercase()
        val eraKey = era.code.lowercase()
        val assetCandidates = listOf(
            "audio_cache/${monumentId}_${eraKey}_${lang}.ogg",
            "audio_cache/${monumentId}_${eraKey}_${lang}.mp3",
            "audio_cache/${monumentId}_${eraKey}_${lang}.wav",
        )
        for (assetPath in assetCandidates) {
            val played = playFromAsset(assetPath, onComplete)
            if (played) return true
        }
        return false
    }

    fun stop() {
        runCatching {
            mediaPlayer?.let { mp ->
                if (mp.isPlaying) mp.stop()
                mp.release()
            }
        }
        mediaPlayer = null
    }

    private fun playFromFile(file: File, onComplete: () -> Unit): Boolean {
        return try {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    stop()
                    onComplete()
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            Log.i(TAG, "Playing cached audio narration: ${file.name}")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to play cached audio file ${file.name}: ${t.message}")
            stop()
            false
        }
    }

    private fun playFromAsset(assetPath: String, onComplete: () -> Unit): Boolean {
        return try {
            val afd = context.assets.openFd(assetPath)
            val mp = MediaPlayer().apply {
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                setOnCompletionListener {
                    stop()
                    onComplete()
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            Log.i(TAG, "Playing bundled audio cache asset: $assetPath")
            true
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        private const val TAG = "OfflineAudioCache"
    }
}
