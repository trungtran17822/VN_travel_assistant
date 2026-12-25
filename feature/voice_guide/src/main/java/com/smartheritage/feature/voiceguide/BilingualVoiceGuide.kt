package com.smartheritage.feature.voiceguide

import com.smartheritage.core.airuntime.LocalLlmBridge
import com.smartheritage.core.airuntime.RuntimeMemoryMonitor
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.feature.georag.GeoRagResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

data class VoiceGuideState(
    val isRecording: Boolean = false,
    val isSpeaking: Boolean = false,
    val isPlayingAudioCache: Boolean = false,
    val isAutoNarrationEnabled: Boolean = true,
    val noiseSuppressorActive: Boolean = false,
    val aecActive: Boolean = false,
    val rmsAmplitude: Float = 0f,
    val activeTtsEngine: String = HybridLocalTtsEngine.LABEL_ANDROID_OFFLINE_TTS,
    val activeLlmBackend: String = "Offline RAG Bridge (GenieX-Ready)",
    val lastTranscript: String = "",
    val lastAnswer: String = "",
)

/**
 * Bilingual VI/EN Offline Voice Guide coordinating:
 *  1) Timeline Narration on `TimelineSlider` changes (Offline Audio Cache -> smooth fallback to [LocalTtsEngine])
 *  2) Voice Q&A on `Micro Hỏi đáp`: `AudioRecord` (+ `NoiseSuppressor` & `AcousticEchoCanceler`)
 *     -> [LocalWhisperAsr] -> [LocalLlmBridge] (GenieX / DeterministicRagResponder + OfflineGeoRagEngine)
 *     -> [LocalTtsEngine] (VieNeu TTS ONNX/QNN priority -> Android Offline TTS fallback)
 */
@Singleton
class BilingualVoiceGuide @Inject constructor(
    private val audioCache: OfflineAudioCache,
    private val whisperAsr: LocalWhisperAsr,
    private val llmBridge: LocalLlmBridge,
    private val ttsEngine: LocalTtsEngine,
    private val memoryMonitor: RuntimeMemoryMonitor,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(
        VoiceGuideState(activeLlmBackend = llmBridge.backendLabel),
    )
    val state: StateFlow<VoiceGuideState> = _state.asStateFlow()

    init {
        memoryMonitor.registerCacheCleanupHook {
            audioCache.stop()
        }

        combine(
            whisperAsr.captureState,
            ttsEngine.isSpeaking,
            ttsEngine.activeEngineLabel,
        ) { asr, speaking, ttsLabel ->
            Triple(asr, speaking, ttsLabel)
        }.onEach { (asr, speaking, ttsLabel) ->
            _state.update { cur ->
                cur.copy(
                    isRecording = asr.isRecording,
                    noiseSuppressorActive = asr.noiseSuppressorEnabled,
                    aecActive = asr.acousticEchoCancelerEnabled,
                    rmsAmplitude = asr.rmsAmplitude,
                    isSpeaking = speaking || cur.isPlayingAudioCache,
                    activeTtsEngine = ttsLabel,
                    activeLlmBackend = llmBridge.backendLabel,
                )
            }
        }.launchIn(scope)
    }

    fun setAutoNarrationEnabled(enabled: Boolean) {
        _state.update { it.copy(isAutoNarrationEnabled = enabled) }
        if (!enabled) {
            stopPlayback()
        }
    }

    /**
     * Triggered whenever the user drags or taps a milestone on `TimelineSlider` (`1880`, `1925`, `1975`, `Hiện tại`).
     * Tries pre-recorded Audio Cache first; seamlessly falls back to [LocalTtsEngine].
     */
    fun narrateTimelineEra(monument: Monument?, era: TimelineEra, language: AppLanguage) {
        if (!_state.value.isAutoNarrationEnabled || monument == null) return

        stopPlayback()
        val cacheHit = audioCache.playIfCached(monument.id, era, language) {
            _state.update { it.copy(isPlayingAudioCache = false, isSpeaking = false) }
        }
        if (cacheHit) {
            _state.update { it.copy(isPlayingAudioCache = true, isSpeaking = true) }
            return
        }

        val entry = monument.timelineFor(era)
        val narration = if (entry != null) {
            if (language == AppLanguage.VI) {
                "${monument.shortNameVi}, mốc ${era.labelVi}. ${entry.titleVi}. ${entry.descriptionVi}"
            } else {
                "${monument.shortNameEn}, ${era.labelEn}. ${entry.titleEn}. ${entry.descriptionEn}"
            }
        } else {
            monument.summary(language)
        }
        ttsEngine.speak(narration, language)
    }

    fun startVoiceQuestionRecording(language: AppLanguage): Boolean {
        stopPlayback()
        return whisperAsr.startRecording(language)
    }

    suspend fun stopRecordingAndAnswer(
        monument: Monument?,
        selectedEra: TimelineEra,
        geoRagResult: GeoRagResult?,
        language: AppLanguage,
    ): String {
        val asrResult = whisperAsr.stopAndTranscribe(
            language = language,
            fallbackContextHint = monument?.shortName(language),
        )
        val llmReply = llmBridge.generateReply(
            userQuestion = asrResult.transcript,
            monument = monument,
            selectedEra = selectedEra,
            geoRagResult = geoRagResult,
            language = language,
        )
        _state.update {
            it.copy(
                lastTranscript = asrResult.transcript,
                lastAnswer = llmReply.text,
                activeLlmBackend = llmReply.backendLabel,
            )
        }
        ttsEngine.speak(llmReply.text, language)
        return llmReply.text
    }

    suspend fun answerQuestion(
        question: String,
        monument: Monument?,
        selectedEra: TimelineEra,
        geoRagResult: GeoRagResult?,
        language: AppLanguage,
    ): String {
        stopPlayback()
        val llmReply = llmBridge.generateReply(
            userQuestion = question,
            monument = monument,
            selectedEra = selectedEra,
            geoRagResult = geoRagResult,
            language = language,
        )
        _state.update {
            it.copy(
                lastTranscript = question,
                lastAnswer = llmReply.text,
                activeLlmBackend = llmReply.backendLabel,
            )
        }
        ttsEngine.speak(llmReply.text, language)
        return llmReply.text
    }

    fun speakDirect(text: String, language: AppLanguage) {
        stopPlayback()
        _state.update { it.copy(lastAnswer = text) }
        ttsEngine.speak(text, language)
    }

    fun stopPlayback() {
        audioCache.stop()
        ttsEngine.stop()
        _state.update { it.copy(isPlayingAudioCache = false, isSpeaking = false) }
    }

    fun stopAll() {
        whisperAsr.cancelRecording()
        stopPlayback()
    }

    fun shutdown() {
        stopAll()
        ttsEngine.shutdown()
    }
}
