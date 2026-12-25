package com.smartheritage.feature.voiceguide

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.smartheritage.core.citypack.model.AppLanguage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Priority hook for **VieNeu TTS (ONNX/QNN)** neural Vietnamese & English offline speech synthesis.
 * When `vieneu_tts_int8.onnx` is present under `filesDir/models/tts/`, implementations synthesize
 * PCM audio directly on Hexagon NPU; otherwise [HybridLocalTtsEngine] smoothly falls back to
 * Android's built-in 100% offline `TextToSpeech` (vi-VN / en-US).
 */
interface VieNeuTtsProvider {
    fun isReady(): Boolean
    fun speak(text: String, language: AppLanguage): Boolean
    fun stop()
}

interface LocalTtsEngine {
    val activeEngineLabel: StateFlow<String>
    val isSpeaking: StateFlow<Boolean>

    fun speak(text: String, language: AppLanguage)
    fun stop()
    fun shutdown()
}

@Singleton
class HybridLocalTtsEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) : LocalTtsEngine {

    private val _activeEngineLabel = MutableStateFlow(LABEL_ANDROID_OFFLINE_TTS)
    override val activeEngineLabel: StateFlow<String> = _activeEngineLabel.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val vieNeuProvider: VieNeuTtsProvider = DefaultVieNeuTtsStub(context)

    @Volatile
    private var androidTts: TextToSpeech? = null

    @Volatile
    private var androidTtsReady: Boolean = false

    init {
        initAndroidOfflineTts()
    }

    private fun initAndroidOfflineTts() {
        try {
            androidTts = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    androidTtsReady = true
                    androidTts?.setOnUtteranceProgressListener(
                        object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                _isSpeaking.value = true
                            }

                            override fun onDone(utteranceId: String?) {
                                _isSpeaking.value = false
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                _isSpeaking.value = false
                            }
                        },
                    )
                    selectOfflineLocale(AppLanguage.VI)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Android TextToSpeech init skipped: ${t.message}")
        }
    }

    override fun speak(text: String, language: AppLanguage) {
        if (text.isBlank()) return

        // 1) Priority: VieNeu TTS ONNX/QNN if neural model weights exist on device
        if (vieNeuProvider.isReady() && vieNeuProvider.speak(text, language)) {
            _activeEngineLabel.value = LABEL_VIENEU_TTS
            _isSpeaking.value = true
            return
        }

        // 2) Guaranteed fallback: Android Offline TextToSpeech (vi-VN / en-US)
        _activeEngineLabel.value = LABEL_ANDROID_OFFLINE_TTS
        val tts = androidTts ?: return
        if (!androidTtsReady) return

        runCatching {
            selectOfflineLocale(language)
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS, "false")
            }
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "smartheritage_tts_${System.nanoTime()}")
        }.onFailure { err ->
            Log.w(TAG, "Offline TTS speak error: ${err.message}")
            _isSpeaking.value = false
        }
    }

    override fun stop() {
        vieNeuProvider.stop()
        runCatching { androidTts?.stop() }
        _isSpeaking.value = false
    }

    override fun shutdown() {
        stop()
        runCatching { androidTts?.shutdown() }
        androidTts = null
        androidTtsReady = false
    }

    private fun selectOfflineLocale(language: AppLanguage) {
        val tts = androidTts ?: return
        val locale = if (language == AppLanguage.VI) Locale("vi", "VN") else Locale.US
        tts.language = locale
        // Prefer an offline-only voice whenever the system TTS engine exposes multiple voices
        runCatching {
            val offlineVoice = tts.voices?.firstOrNull { v ->
                !v.isNetworkConnectionRequired &&
                    v.locale.language.equals(locale.language, ignoreCase = true)
            }
            if (offlineVoice != null) {
                tts.voice = offlineVoice
            }
        }
    }

    companion object {
        private const val TAG = "HybridLocalTtsEngine"
        const val LABEL_VIENEU_TTS = "VieNeu TTS (ONNX/QNN)"
        const val LABEL_ANDROID_OFFLINE_TTS = "Android Offline TTS"
    }
}

private class DefaultVieNeuTtsStub(
    private val context: Context,
) : VieNeuTtsProvider {
    private val modelFile: File
        get() = File(context.filesDir, "models/tts/vieneu_tts_int8.onnx")

    override fun isReady(): Boolean = modelFile.exists() && modelFile.length() > 0L

    override fun speak(text: String, language: AppLanguage): Boolean {
        // Hook ready for VieNeu ONNX/QNN vocoder synthesis once model file is packaged.
        return false
    }

    override fun stop() = Unit
}
