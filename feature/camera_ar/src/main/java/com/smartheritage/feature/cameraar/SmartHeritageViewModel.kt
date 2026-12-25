package com.smartheritage.feature.cameraar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartheritage.core.airuntime.ModelAssetExtractor
import com.smartheritage.core.citypack.CityPackRepository
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.MerchantCategory
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.citypack.model.OfflineFaq
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.core.inputsource.GpsFix
import com.smartheritage.core.inputsource.InputFrame
import com.smartheritage.core.inputsource.InputSourceRouter
import com.smartheritage.core.inputsource.QdcLaunchConfig
import com.smartheritage.core.inputsource.SensorPose
import com.smartheritage.core.orchestrator.SystemState
import com.smartheritage.core.orchestrator.SystemStateOrchestrator
import com.smartheritage.core.orchestrator.SystemTelemetry
import com.smartheritage.core.orchestrator.pipeline.HardwarePipeline
import com.smartheritage.core.orchestrator.telemetry.QdcTelemetryExporter
import com.smartheritage.core.thermal.ThermalAdaptiveController
import com.smartheritage.feature.georag.GeoRagQuery
import com.smartheritage.feature.georag.GeoRagResult
import com.smartheritage.feature.georag.OfflineGeoRagEngine
import com.smartheritage.feature.timelensar.DepthMapFrame
import com.smartheritage.feature.timelensar.DepthOcclusionRenderer
import com.smartheritage.feature.voiceguide.BilingualVoiceGuide
import com.smartheritage.feature.voiceguide.VoiceGuideState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar
import javax.inject.Inject

data class SmartHeritageUiState(
    val telemetry: SystemTelemetry = SystemTelemetry(),
    val language: AppLanguage = AppLanguage.VI,
    val showTelemetryHud: Boolean = false,
    val isDebugOrDemo: Boolean = BuildConfig.DEBUG,
    val cityPackReady: Boolean = false,
    val modelsExtractedReady: Boolean = false,
    val allMonuments: List<Monument> = emptyList(),
    val lockedMonument: Monument? = null,
    val selectedEra: TimelineEra = TimelineEra.PRESENT,
    val activeGlbFile: File? = null,
    val sensorPose: SensorPose = SensorPose(),
    val gpsFix: GpsFix = GpsFix(),
    val latestFrame: InputFrame? = null,
    val frozenSnapshotFrame: InputFrame? = null,
    val depthMapFrame: DepthMapFrame? = null,
    val depthOcclusionPreview: Boolean = false,
    val isQdcReplayMode: Boolean = false,
    val activeFeedName: String = "live_camera",
    val isRadarSheetOpen: Boolean = false,
    val radarQueryText: String = "",
    val radarCategoryFilter: MerchantCategory? = null,
    val geoRagResult: GeoRagResult? = null,
    val voiceAnswerText: String = "",
    val voiceGuideState: VoiceGuideState = VoiceGuideState(),
    val availableFaqs: List<OfflineFaq> = emptyList(),
    val isScanningAnimation: Boolean = false,
)

@HiltViewModel
class SmartHeritageViewModel @Inject constructor(
    private val orchestrator: SystemStateOrchestrator,
    private val hardwarePipeline: HardwarePipeline,
    private val thermalController: ThermalAdaptiveController,
    private val cityPackRepository: CityPackRepository,
    private val modelAssetExtractor: ModelAssetExtractor,
    private val geoRagEngine: OfflineGeoRagEngine,
    private val depthOcclusionRenderer: DepthOcclusionRenderer,
    private val voiceGuide: BilingualVoiceGuide,
    val inputSourceRouter: InputSourceRouter,
    private val qdcTelemetryExporter: QdcTelemetryExporter,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SmartHeritageUiState())
    val uiState: StateFlow<SmartHeritageUiState> = _uiState.asStateFlow()

    private var scanCycleIndex = 0

    init {
        bootstrapCityPackAndStreams()
    }

    private fun bootstrapCityPackAndStreams() {
        // 1) Extract CityPack (SQLite, vision_index.bin, geo_vectors.bin, GLBs) + ONNX external-data models
        viewModelScope.launch(Dispatchers.IO) {
            cityPackRepository.initialize()
            val monuments = cityPackRepository.getMonuments()
            _uiState.update {
                it.copy(
                    cityPackReady = true,
                    allMonuments = monuments,
                    availableFaqs = cityPackRepository.getFaqsForMonument(null),
                )
            }
            runGeoRagQuery()

            // Safe external-data extraction: copies assets/models/vision/ & assets/models/depth/ to filesDir
            runCatching { modelAssetExtractor.ensureModelsExtracted() }
                .onSuccess {
                    _uiState.update { it.copy(modelsExtractedReady = true) }
                }
        }

        // 2) Observe BilingualVoiceGuide state (recording, NoiseSuppressor/AEC, TTS engine, LLM backend)
        viewModelScope.launch {
            voiceGuide.state.collectLatest { vg ->
                _uiState.update { cur ->
                    cur.copy(
                        voiceGuideState = vg,
                        voiceAnswerText = vg.lastAnswer.ifBlank { cur.voiceAnswerText },
                    )
                }
            }
        }

        // 3) Observe unified orchestrator telemetry + resolve LOD `.glb` whenever thermal tier or monument changes
        viewModelScope.launch {
            orchestrator.telemetry.collectLatest { telemetry ->
                val monument = cityPackRepository.getMonumentById(telemetry.lockedMonumentId)
                val glbFile = if (monument != null && monument.isDemolished) {
                    cityPackRepository.resolveGlbModelFile(
                        monument.modelPrefix,
                        telemetry.activeLod.suffix,
                    )
                } else {
                    null
                }

                _uiState.update { cur ->
                    val snapshotFrame = when {
                        telemetry.snapshotArMode && cur.frozenSnapshotFrame == null -> cur.latestFrame
                        !telemetry.snapshotArMode -> null
                        else -> cur.frozenSnapshotFrame
                    }
                    cur.copy(
                        telemetry = telemetry,
                        lockedMonument = monument,
                        activeGlbFile = glbFile,
                        frozenSnapshotFrame = snapshotFrame,
                        availableFaqs = cityPackRepository.getFaqsForMonument(monument?.id),
                    )
                }
            }
        }

        // 4) Observe Depth Occlusion preview toggle & latest normalized DepthMapFrame
        viewModelScope.launch {
            depthOcclusionRenderer.previewEnabled.collectLatest { enabled ->
                _uiState.update { it.copy(depthOcclusionPreview = enabled) }
            }
        }
        viewModelScope.launch {
            depthOcclusionRenderer.latestDepthMap.collectLatest { depthFrame ->
                _uiState.update { it.copy(depthMapFrame = depthFrame) }
            }
        }

        // 5) Observe QDC / Live input router switches and pipe EVERY frame through full real ONNX/QNN pipeline
        viewModelScope.launch {
            inputSourceRouter.launchConfig.collectLatest { config ->
                _uiState.update {
                    it.copy(
                        isQdcReplayMode = config.qdcMode,
                        activeFeedName = config.feedName,
                        showTelemetryHud = if (config.showHud) true else it.showTelemetryHud,
                    )
                }

                qdcTelemetryExporter.start(qdcMode = config.qdcMode, feedName = config.feedName)

                val source = inputSourceRouter.activeSource

                launch {
                    source.sensorPose.collectLatest { pose ->
                        _uiState.update { it.copy(sensorPose = pose) }
                    }
                }
                launch {
                    source.gpsFix.collectLatest { gps ->
                        _uiState.update { it.copy(gpsFix = gps) }
                        if (_uiState.value.cityPackReady) {
                            runGeoRagQuery()
                        }
                    }
                }
                launch(Dispatchers.Default) {
                    source.frames.collectLatest { frame ->
                        onIncomingFrameFullPipeline(frame)
                    }
                }

                if (config.qdcMode) {
                    delay(450L)
                    triggerScanFlow(explicitFeedHint = config.feedName)
                }
            }
        }
    }

    /**
     * Mandatory Live + QDC invariant:
     * EVERY frame from either LiveHardwareSource or QdcReplaySource flows through:
     *   Real ONNX/QNN Vision -> Real ONNX/QNN Depth (8/3/0 fps thermal cadence) -> Filament 3D -> Geo-RAG -> VoiceGuide.
     */
    private fun onIncomingFrameFullPipeline(frame: InputFrame) {
        val cur = _uiState.value
        val state = cur.telemetry.state

        if (state == SystemState.SCAN) {
            hardwarePipeline.runVisionOnFrame(
                frame = frame,
                feedHint = frame.feedName,
            )
        }

        val monumentDist = cur.lockedMonument?.distanceHintMeters ?: 18f
        val depthFrame = if (state == SystemState.EXPLORE && !cur.telemetry.snapshotArMode) {
            hardwarePipeline.runDepthOnFrame(
                frame = frame,
                monumentDistanceMeters = monumentDist,
            ) ?: cur.depthMapFrame
        } else {
            cur.depthMapFrame
        }

        _uiState.update {
            it.copy(
                latestFrame = frame,
                depthMapFrame = depthFrame,
            )
        }
    }

    fun applyQdcLaunchConfig(config: QdcLaunchConfig) {
        inputSourceRouter.applyLaunchConfig(config)
    }

    fun toggleLanguage() {
        val nextLang = if (_uiState.value.language == AppLanguage.VI) AppLanguage.EN else AppLanguage.VI
        _uiState.update { it.copy(language = nextLang) }
        voiceGuide.stopPlayback()
        runGeoRagQuery()
    }

    fun toggleTelemetryHud() {
        _uiState.update { it.copy(showTelemetryHud = !it.showTelemetryHud) }
    }

    fun toggleDepthOcclusionPreview() {
        depthOcclusionRenderer.togglePreview()
    }

    fun setSimulatedTemperature(tempCelsius: Float?) {
        thermalController.setSimulatedTemperature(tempCelsius)
    }

    /**
     * Dragging or tapping `TimelineSlider` updates AR era AND triggers bilingual VI/EN narration
     * via `BilingualVoiceGuide` (Audio Cache -> LocalTtsEngine).
     */
    fun selectEra(era: TimelineEra) {
        _uiState.update { it.copy(selectedEra = era) }
        val cur = _uiState.value
        voiceGuide.narrateTimelineEra(cur.lockedMonument, era, cur.language)
    }

    fun toggleAutoTimelineNarration() {
        voiceGuide.setAutoNarrationEnabled(!_uiState.value.voiceGuideState.isAutoNarrationEnabled)
    }

    fun onTouchOrbitDelta(deltaYawDeg: Float, deltaPitchDeg: Float) {
        inputSourceRouter.activeSource.applyTouchOrbitDelta(deltaYawDeg, deltaPitchDeg)
    }

    /**
     * Button 1: "Quét di tích" / "Scan Heritage"
     * Enters SCAN -> runs real `vision_landmark_int8.onnx` on Hexagon NPU (or CPU fallback) ->
     * locks monument -> transitions SCAN -> EXPLORE (immediately calling `releaseVisionBuffer()`!).
     */
    fun triggerScanFlow(explicitFeedHint: String? = null) {
        viewModelScope.launch(Dispatchers.Default) {
            voiceGuide.stopAll()
            _uiState.update { it.copy(isScanningAnimation = true, isRadarSheetOpen = false) }
            orchestrator.transitionTo(SystemState.SCAN)

            delay(300L)

            val latestFrame = _uiState.value.latestFrame
            val monuments = _uiState.value.allMonuments
            val feedHint = explicitFeedHint ?: latestFrame?.feedName ?: when {
                monuments.isNotEmpty() -> {
                    val chosen = monuments[scanCycleIndex % monuments.size]
                    scanCycleIndex++
                    chosen.code
                }
                else -> "dien_kinh_thien"
            }

            val visionMatch = hardwarePipeline.runVisionOnFrame(
                frame = latestFrame,
                feedHint = feedHint,
            )

            // HARD CONSTRAINT: SCAN -> EXPLORE calls releaseVisionBuffer() IMMEDIATELY
            orchestrator.completeScanAndExplore(visionMatch.monumentId)

            _uiState.update { it.copy(isScanningAnimation = false) }
            runGeoRagQuery()
        }
    }

    fun switchMonumentDirectly(monumentId: String) {
        viewModelScope.launch {
            voiceGuide.stopPlayback()
            if (_uiState.value.isQdcReplayMode) {
                val code = cityPackRepository.getMonumentById(monumentId)?.code ?: monumentId
                inputSourceRouter.switchReplayFeed(code)
            }
            orchestrator.transitionTo(SystemState.EXPLORE, monumentId = monumentId)
            runGeoRagQuery()
        }
    }

    fun returnToIdle() {
        viewModelScope.launch {
            voiceGuide.stopAll()
            depthOcclusionRenderer.clear()
            orchestrator.transitionTo(SystemState.IDLE)
            _uiState.update { it.copy(isRadarSheetOpen = false, voiceAnswerText = "") }
        }
    }

    fun onGpuVramReleasedByFilament() = Unit

    /**
     * Button 2: "Radar Ăn-Chơi" / "Food & Fun Radar"
     */
    fun toggleRadarSheet(open: Boolean) {
        _uiState.update { it.copy(isRadarSheetOpen = open) }
        if (open) {
            runGeoRagQuery()
        }
    }

    fun updateRadarSearch(queryText: String) {
        _uiState.update { it.copy(radarQueryText = queryText) }
        runGeoRagQuery()
    }

    fun selectRadarCategory(category: MerchantCategory?) {
        _uiState.update { it.copy(radarCategoryFilter = category) }
        runGeoRagQuery()
    }

    fun runGeoRagQuery() {
        viewModelScope.launch(Dispatchers.Default) {
            val cur = _uiState.value
            val anchorLat = cur.lockedMonument?.latitude ?: cur.gpsFix.latitude
            val anchorLon = cur.lockedMonument?.longitude ?: cur.gpsFix.longitude
            val cal = Calendar.getInstance()
            val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

            val result = geoRagEngine.query(
                GeoRagQuery(
                    userLatitude = anchorLat,
                    userLongitude = anchorLon,
                    queryText = cur.radarQueryText,
                    maxRadiusMeters = 800.0,
                    currentMinuteOfDay = minuteOfDay,
                    onlyOpenNow = true,
                    categoryFilter = cur.radarCategoryFilter,
                    topK = 5,
                    language = cur.language,
                ),
            )
            orchestrator.reportGeoRagLatency(result.queryLatencyMs)
            _uiState.update { it.copy(geoRagResult = result) }
        }
    }

    /**
     * Button 3: "Micro Hỏi đáp" / "Voice Q&A"
     * HARD CONSTRAINT: Entering INTERACT immediately lowers AR target FPS to 15..20 fps.
     * Starts AudioRecord + NoiseSuppressor + AcousticEchoCanceler via [BilingualVoiceGuide].
     */
    fun toggleVoiceInteract() {
        viewModelScope.launch {
            val cur = _uiState.value
            if (cur.telemetry.state == SystemState.INTERACT) {
                voiceGuide.stopAll()
                val next = if (cur.lockedMonument != null) SystemState.EXPLORE else SystemState.IDLE
                orchestrator.transitionTo(next)
            } else {
                _uiState.update { it.copy(isRadarSheetOpen = false) }
                orchestrator.transitionTo(SystemState.INTERACT)
                runGeoRagQuery()

                val recordingStarted = voiceGuide.startVoiceQuestionRecording(cur.language)
                val monument = _uiState.value.lockedMonument
                val greeting = if (cur.language == AppLanguage.VI) {
                    val statusNote = if (recordingStarted) "Đang lắng nghe (lọc ồn + khử vọng)..." else "Chọn câu hỏi hoặc chạm Ghi âm để hỏi đáp!"
                    if (monument != null) {
                        "Đã khóa ${monument.shortNameVi} (AR ${_uiState.value.telemetry.targetArFps} fps). $statusNote"
                    } else {
                        "Trợ lý Di sản 100% Offline sẵn sàng. $statusNote"
                    }
                } else {
                    val statusNote = if (recordingStarted) "Listening (NoiseSuppressor + AEC active)..." else "Tap a prompt or start Mic to ask!"
                    if (monument != null) {
                        "Locked onto ${monument.shortNameEn} (AR ${_uiState.value.telemetry.targetArFps} fps). $statusNote"
                    } else {
                        "100% Offline Heritage Assistant ready. $statusNote"
                    }
                }
                _uiState.update { it.copy(voiceAnswerText = greeting) }
                if (!recordingStarted) {
                    voiceGuide.speakDirect(greeting, cur.language)
                }
            }
        }
    }

    fun toggleMicCaptureInsideInteract() {
        viewModelScope.launch {
            val cur = _uiState.value
            if (cur.voiceGuideState.isRecording) {
                val reply = voiceGuide.stopRecordingAndAnswer(
                    monument = cur.lockedMonument,
                    selectedEra = cur.selectedEra,
                    geoRagResult = cur.geoRagResult,
                    language = cur.language,
                )
                _uiState.update { it.copy(voiceAnswerText = reply) }
            } else {
                voiceGuide.startVoiceQuestionRecording(cur.language)
            }
        }
    }

    fun askOfflineFaq(faq: OfflineFaq) {
        viewModelScope.launch {
            val cur = _uiState.value
            val reply = voiceGuide.answerQuestion(
                question = faq.question(cur.language),
                monument = cur.lockedMonument,
                selectedEra = cur.selectedEra,
                geoRagResult = cur.geoRagResult,
                language = cur.language,
            )
            _uiState.update { it.copy(voiceAnswerText = reply) }
        }
    }

    fun askOfflineFoodRecommendation() {
        viewModelScope.launch {
            val cur = _uiState.value
            val q = if (cur.language == AppLanguage.VI) "Quán ăn ngon gần đây?" else "Best verified food nearby?"
            val reply = voiceGuide.answerQuestion(
                question = q,
                monument = cur.lockedMonument,
                selectedEra = cur.selectedEra,
                geoRagResult = cur.geoRagResult,
                language = cur.language,
            )
            _uiState.update { it.copy(voiceAnswerText = reply) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        qdcTelemetryExporter.stop()
        inputSourceRouter.stopAll()
        thermalController.stopMonitoring()
        voiceGuide.shutdown()
    }
}
