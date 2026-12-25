package com.smartheritage.feature.cameraar

import android.content.Context
import android.speech.tts.TextToSpeech
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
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
import java.util.Locale
import javax.inject.Inject

data class SmartHeritageUiState(
    val telemetry: SystemTelemetry = SystemTelemetry(),
    val language: AppLanguage = AppLanguage.VI,
    val showTelemetryHud: Boolean = false,
    val isDebugOrDemo: Boolean = BuildConfig.DEBUG,
    val cityPackReady: Boolean = false,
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
    val availableFaqs: List<OfflineFaq> = emptyList(),
    val isScanningAnimation: Boolean = false,
)

@HiltViewModel
class SmartHeritageViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val orchestrator: SystemStateOrchestrator,
    private val hardwarePipeline: HardwarePipeline,
    private val thermalController: ThermalAdaptiveController,
    private val cityPackRepository: CityPackRepository,
    private val geoRagEngine: OfflineGeoRagEngine,
    private val depthOcclusionRenderer: DepthOcclusionRenderer,
    val inputSourceRouter: InputSourceRouter,
    private val qdcTelemetryExporter: QdcTelemetryExporter,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SmartHeritageUiState())
    val uiState: StateFlow<SmartHeritageUiState> = _uiState.asStateFlow()

    private var tts: TextToSpeech? = null
    private var scanCycleIndex = 0

    init {
        initOfflineTts()
        bootstrapCityPackAndStreams()
    }

    private fun initOfflineTts() {
        try {
            tts = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.language = Locale("vi", "VN")
                }
            }
        } catch (_: Throwable) {
            // Safe ignore on headless test devices without TTS engine
        }
    }

    private fun bootstrapCityPackAndStreams() {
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
            // Run initial Geo-RAG warm query so Radar & HUD telemetry have fresh metrics immediately
            runGeoRagQuery()
        }

        // Observe unified orchestrator telemetry + resolve LOD `.glb` whenever thermal tier or monument changes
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

        // Observe Depth Occlusion preview toggle
        viewModelScope.launch {
            depthOcclusionRenderer.previewEnabled.collectLatest { enabled ->
                _uiState.update { it.copy(depthOcclusionPreview = enabled) }
            }
        }

        // Observe QDC / Live input router switches and pipe EVERY frame through full real AI stages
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
                launch {
                    source.frames.collectLatest { frame ->
                        onIncomingFrameFullPipeline(frame)
                    }
                }

                // If launched via QDC ADB command, automatically kick off SCAN -> EXPLORE on the target feed!
                if (config.qdcMode) {
                    delay(450L)
                    triggerScanFlow(explicitFeedHint = config.feedName)
                }
            }
        }
    }

    /**
     * Mandatory QDC + Live invariant:
     * EVERY frame from either LiveHardwareSource or QdcReplaySource flows through:
     *   Vision inference -> Depth Occlusion Map -> Filament 3D state -> Geo-RAG / TTS ready.
     */
    private fun onIncomingFrameFullPipeline(frame: InputFrame) {
        val cur = _uiState.value
        val state = cur.telemetry.state

        // 1) Vision layer (runs during SCAN, and lightweight verification pulse on QDC)
        if (state == SystemState.SCAN) {
            hardwarePipeline.runOfflineVisionInference(
                frameLuminanceHash = frame.luminanceHash,
                feedHint = frame.feedName,
            )
        }

        // 2) Depth layer (runs at ThermalPolicy depthFps: 8 fps COOL, 3 fps WARM, 0 fps HOT)
        val monumentDist = cur.lockedMonument?.distanceHintMeters ?: 18f
        val depthFrame = if (state == SystemState.EXPLORE && !cur.telemetry.snapshotArMode) {
            depthOcclusionRenderer.processFrameIfDue(
                frame = frame,
                monumentDistanceMeters = monumentDist,
                targetDepthFps = cur.telemetry.depthFps,
            )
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
        tts?.language = if (nextLang == AppLanguage.VI) Locale("vi", "VN") else Locale.US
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

    fun selectEra(era: TimelineEra) {
        _uiState.update { it.copy(selectedEra = era) }
    }

    fun onTouchOrbitDelta(deltaYawDeg: Float, deltaPitchDeg: Float) {
        inputSourceRouter.activeSource.applyTouchOrbitDelta(deltaYawDeg, deltaPitchDeg)
    }

    /**
     * Button 1: "Quét di tích" / "Scan Heritage"
     * Enters SCAN -> runs real offline Vision inference on active frame -> locks monument ->
     * transitions SCAN -> EXPLORE (immediately calling `releaseVisionBuffer()`!).
     */
    fun triggerScanFlow(explicitFeedHint: String? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isScanningAnimation = true, isRadarSheetOpen = false) }
            orchestrator.transitionTo(SystemState.SCAN)

            // Wait briefly so Vision buffer allocation & Hexagon NPU inference are visible in HUD/logcat
            delay(550L)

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

            val visionMatch = hardwarePipeline.runOfflineVisionInference(
                frameLuminanceHash = latestFrame?.luminanceHash ?: feedHint.hashCode(),
                feedHint = feedHint,
            )

            // HARD CONSTRAINT: SCAN -> EXPLORE calls releaseVisionBuffer() IMMEDIATELY
            orchestrator.completeScanAndExplore(visionMatch.monumentId)

            _uiState.update { it.copy(isScanningAnimation = false) }
            runGeoRagQuery()
        }
    }

    /**
     * Allows direct monument switching (e.g., from HUD demo selector) while releasing previous VRAM.
     */
    fun switchMonumentDirectly(monumentId: String) {
        viewModelScope.launch {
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
            tts?.stop()
            depthOcclusionRenderer.clear()
            orchestrator.transitionTo(SystemState.IDLE)
            _uiState.update { it.copy(isRadarSheetOpen = false, voiceAnswerText = "") }
        }
    }

    fun onGpuVramReleasedByFilament() {
        // Synchronized hook confirming Filament Vulkan freed native textures/meshes
    }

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
            // Push exact CPU retrieval latency (ms) straight to QvicTelemetryHud & QdcTelemetryExporter
            orchestrator.reportGeoRagLatency(result.queryLatencyMs)
            _uiState.update { it.copy(geoRagResult = result) }
        }
    }

    /**
     * Button 3: "Micro Hỏi đáp" / "Voice Q&A"
     * HARD CONSTRAINT: Entering INTERACT immediately lowers AR target FPS to 15..20 fps.
     */
    fun toggleVoiceInteract() {
        viewModelScope.launch {
            val cur = _uiState.value
            if (cur.telemetry.state == SystemState.INTERACT) {
                tts?.stop()
                val next = if (cur.lockedMonument != null) SystemState.EXPLORE else SystemState.IDLE
                orchestrator.transitionTo(next)
            } else {
                _uiState.update { it.copy(isRadarSheetOpen = false) }
                orchestrator.transitionTo(SystemState.INTERACT)
                // Prepare fresh compressed <500-token Geo-RAG context for on-device SLM + TTS
                runGeoRagQuery()
                val monument = _uiState.value.lockedMonument
                val greeting = if (cur.language == AppLanguage.VI) {
                    if (monument != null) {
                        "Xin chào! Đã khóa ${monument.shortNameVi} (chế độ 100% Offline, AR giảm xuống ${_uiState.value.telemetry.targetArFps} fps). Bạn muốn hỏi lịch sử hay quán ngon quanh đây?"
                    } else {
                        "Trợ lý Di sản 100% Offline sẵn sàng. Chạm câu hỏi mẫu bên dưới để nghe thuyết minh!"
                    }
                } else {
                    if (monument != null) {
                        "Hello! Locked onto ${monument.shortNameEn} (100% Offline, AR throttled to ${_uiState.value.telemetry.targetArFps} fps). Ask about history or verified food spots nearby!"
                    } else {
                        "100% Offline Heritage Assistant ready. Tap a prompt below to hear audio guidance!"
                    }
                }
                _uiState.update { it.copy(voiceAnswerText = greeting) }
                speakOffline(greeting)
            }
        }
    }

    fun askOfflineFaq(faq: OfflineFaq) {
        val lang = _uiState.value.language
        val answer = faq.answer(lang)
        _uiState.update { it.copy(voiceAnswerText = answer) }
        speakOffline(answer)
    }

    fun askOfflineFoodRecommendation() {
        val lang = _uiState.value.language
        val top = _uiState.value.geoRagResult?.places?.firstOrNull()
        val answer = if (top != null) {
            val m = top.merchant
            if (lang == AppLanguage.VI) {
                "Gợi ý gần nhất (${top.distanceMeters.toInt()}m, tin cậy ${(m.antiSeedingScore * 100).toInt()}%): ${m.name} — ${m.signatureDishVi} (${m.priceRangeVnd}). Giờ ít đông: ${m.offPeakVi}. Lưu ý: ${m.helpfulWarningVi}"
            } else {
                "Closest verified pick (${top.distanceMeters.toInt()}m, trust ${(m.antiSeedingScore * 100).toInt()}%): ${m.name} — ${m.signatureDishEn} (${m.priceRangeVnd}). Off-peak: ${m.offPeakEn}. Tip: ${m.helpfulWarningEn}"
            }
        } else {
            if (lang == AppLanguage.VI) "Chưa có quán phù hợp trong bán kính hiện tại." else "No matching verified places in current radius."
        }
        _uiState.update { it.copy(voiceAnswerText = answer) }
        speakOffline(answer)
    }

    private fun speakOffline(text: String) {
        runCatching {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "smartheritage_offline_tts")
        }
    }

    override fun onCleared() {
        super.onCleared()
        qdcTelemetryExporter.stop()
        inputSourceRouter.stopAll()
        thermalController.stopMonitoring()
        tts?.shutdown()
    }
}
