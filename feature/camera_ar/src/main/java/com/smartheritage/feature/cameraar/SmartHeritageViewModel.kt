package com.smartheritage.feature.cameraar

import android.graphics.Bitmap
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartheritage.core.airuntime.ModelAssetExtractor
import com.smartheritage.core.airuntime.RuntimeMemoryMonitor
import com.smartheritage.core.citypack.CityPackRepository
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.HeritageViewMode
import com.smartheritage.core.citypack.model.HistoricalTimeline
import com.smartheritage.core.citypack.model.MerchantCategory
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.citypack.model.OfflineFaq
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.core.citypack.model.VerifiedMerchant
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
import com.smartheritage.feature.cameraar.components.OfflinePoiImageCache
import com.smartheritage.feature.cameraar.ui.AssistantResponseCard
import com.smartheritage.feature.georag.GeoRagQuery
import com.smartheritage.feature.georag.GeoRagResult
import com.smartheritage.feature.georag.OfflineGeoRagEngine
import com.smartheritage.feature.timelensar.ArchivalPlateCache
import com.smartheritage.feature.timelensar.DepthMapFrame
import com.smartheritage.feature.timelensar.DepthOcclusionRenderer
import com.smartheritage.feature.timelensar.HeritageBackdropCache
import com.smartheritage.feature.timelensar.PhotoCompareMode
import com.smartheritage.feature.timelensar.TemporalImageProcessor
import com.smartheritage.feature.voiceguide.BilingualVoiceGuide
import com.smartheritage.feature.voiceguide.VoiceGuideState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import javax.inject.Inject

/**
 * Root UI state with strict 2-mode separation (`PHOTO_TIME_TRAVEL` vs `RECONSTRUCTION_3D`),
 * BCE-to-Present signed year timeline, adaptive Regional Radar theme override, and isolated
 * high-frequency flows (`sensorPoseFlow`, `latestFrameFlow`, `depthMapFlow`, `isCameraDarkFlow`).
 */
@Stable
data class SmartHeritageUiState(
    val telemetry: SystemTelemetry = SystemTelemetry(),
    val language: AppLanguage = AppLanguage.VI,
    val showTelemetryHud: Boolean = false,
    val isDebugOrDemo: Boolean = BuildConfig.DEBUG,
    val cityPackReady: Boolean = false,
    val modelsExtractedReady: Boolean = false,
    val allMonuments: List<Monument> = emptyList(),
    val lockedMonument: Monument? = null,
    val viewMode: HeritageViewMode = HeritageViewMode.PHOTO_TIME_TRAVEL,
    val photoCompareMode: PhotoCompareMode = PhotoCompareMode.SPLIT_CURTAIN,
    val selectedYear: Int = HistoricalTimeline.CURRENT_YEAR,
    val selectedEra: TimelineEra = TimelineEra.PRESENT,
    val activeGlbFile: File? = null,
    val gpsFix: GpsFix = GpsFix(),
    val scannedSnapshotBitmap: Bitmap? = null,
    val frozenSnapshotFrame: InputFrame? = null,
    val depthOcclusionPreview: Boolean = false,
    val isQdcReplayMode: Boolean = false,
    val activeFeedName: String = "live_camera",
    val isRadarSheetOpen: Boolean = false,
    val radarRegionOverrideId: String? = null,
    val radarQueryText: String = "",
    val radarCategoryFilter: MerchantCategory? = null,
    val geoRagResult: GeoRagResult? = null,
    val voiceAnswerText: String = "",
    val assistantResponse: AssistantResponseCard? = null,
    val voiceGuideState: VoiceGuideState = VoiceGuideState(),
    val availableFaqs: List<OfflineFaq> = emptyList(),
    val isScanningAnimation: Boolean = false,
    val thermalBannerDismissed: Boolean = false,
    val reconstructionToastText: String? = null,
)

@HiltViewModel
class SmartHeritageViewModel @Inject constructor(
    private val orchestrator: SystemStateOrchestrator,
    private val hardwarePipeline: HardwarePipeline,
    private val thermalController: ThermalAdaptiveController,
    private val cityPackRepository: CityPackRepository,
    private val modelAssetExtractor: ModelAssetExtractor,
    private val memoryMonitor: RuntimeMemoryMonitor,
    private val geoRagEngine: OfflineGeoRagEngine,
    private val depthOcclusionRenderer: DepthOcclusionRenderer,
    private val voiceGuide: BilingualVoiceGuide,
    val inputSourceRouter: InputSourceRouter,
    private val qdcTelemetryExporter: QdcTelemetryExporter,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SmartHeritageUiState())
    val uiState: StateFlow<SmartHeritageUiState> = _uiState.asStateFlow()

    // High-frequency isolated flows (collected only in leaf composables -> 0 Hz root recomposition)
    private val _sensorPoseFlow = MutableStateFlow(SensorPose())
    val sensorPoseFlow: StateFlow<SensorPose> = _sensorPoseFlow.asStateFlow()

    private val _latestFrameFlow = MutableStateFlow<InputFrame?>(null)
    val latestFrameFlow: StateFlow<InputFrame?> = _latestFrameFlow.asStateFlow()

    private val _depthMapFlow = MutableStateFlow<DepthMapFrame?>(null)
    val depthMapFlow: StateFlow<DepthMapFrame?> = _depthMapFlow.asStateFlow()

    // Default true until live camera proves it has bright non-black frames (zero QDC black void!)
    private val _isCameraDarkFlow = MutableStateFlow(true)
    val isCameraDarkFlow: StateFlow<Boolean> = _isCameraDarkFlow.asStateFlow()

    private var scanCycleIndex = 0
    private var eraNarrationDebounceJob: Job? = null
    private var toastClearJob: Job? = null
    private var lastTelemetryUiCommitMs = 0L

    init {
        memoryMonitor.registerCacheCleanupHook {
            OfflinePoiImageCache.clear()
            HeritageBackdropCache.clear()
            ArchivalPlateCache.clear()
        }
        bootstrapCityPackAndStreams()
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
            runGeoRagQuery()

            runCatching { modelAssetExtractor.ensureModelsExtracted() }
                .onSuccess {
                    _uiState.update { it.copy(modelsExtractedReady = true) }
                }
        }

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

        // Observe orchestrator telemetry with smart ~3 Hz throttling & instant structural updates
        viewModelScope.launch(Dispatchers.Default) {
            orchestrator.telemetry.collectLatest { telemetry ->
                val prev = _uiState.value.telemetry
                val monumentChanged = telemetry.lockedMonumentId != prev.lockedMonumentId
                val structuralChange =
                    telemetry.state != prev.state ||
                        monumentChanged ||
                        telemetry.thermalTier != prev.thermalTier ||
                        telemetry.activeLod != prev.activeLod ||
                        telemetry.snapshotArMode != prev.snapshotArMode ||
                        telemetry.targetArFps != prev.targetArFps ||
                        telemetry.runtimeBackendLabel != prev.runtimeBackendLabel

                val nowMs = System.currentTimeMillis()
                if (!structuralChange && (nowMs - lastTelemetryUiCommitMs) < TELEMETRY_UI_THROTTLE_MS) {
                    return@collectLatest
                }
                lastTelemetryUiCommitMs = nowMs

                val monument = cityPackRepository.getMonumentById(telemetry.lockedMonumentId)
                val glbFile = if (monument != null && monument.has3DReconstruction) {
                    cityPackRepository.resolveGlbModelFile(
                        monument.modelPrefix,
                        telemetry.activeLod.suffix,
                    )
                } else {
                    null
                }

                _uiState.update { cur ->
                    // NEVER freeze a pitch-black/covered QDC rack frame as SnapshotAR backdrop!
                    val candidateFrame = _latestFrameFlow.value
                    val usableCandidate = candidateFrame?.takeIf {
                        it.sourceTag != "QDC_ASSET_FALLBACK" &&
                            TemporalImageProcessor.isBitmapVisuallyUsable(it.bitmap)
                    }
                    val snapshotFrame = when {
                        telemetry.snapshotArMode && cur.frozenSnapshotFrame == null -> usableCandidate
                        !telemetry.snapshotArMode -> null
                        else -> cur.frozenSnapshotFrame
                    }
                    val nextViewMode = if (monumentChanged && monument != null) {
                        monument.defaultViewMode()
                    } else {
                        cur.viewMode
                    }
                    cur.copy(
                        telemetry = telemetry,
                        lockedMonument = monument,
                        viewMode = nextViewMode,
                        activeGlbFile = glbFile,
                        frozenSnapshotFrame = snapshotFrame,
                        thermalBannerDismissed = if (!telemetry.snapshotArMode) false else cur.thermalBannerDismissed,
                        availableFaqs = cityPackRepository.getFaqsForMonument(monument?.id),
                    )
                }
            }
        }

        viewModelScope.launch {
            depthOcclusionRenderer.previewEnabled.collectLatest { enabled ->
                _uiState.update { it.copy(depthOcclusionPreview = enabled) }
            }
        }
        viewModelScope.launch {
            depthOcclusionRenderer.latestDepthMap.collectLatest { depthFrame ->
                _depthMapFlow.value = depthFrame
            }
        }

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
                        _sensorPoseFlow.value = pose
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
     * Thermally disciplined on-device AI pipeline:
     *  - Vision INT8 on Hexagon NPU executes ONLY during active `SCAN`.
     *  - Depth INT8 on Hexagon NPU executes ONLY during `EXPLORE` when `RECONSTRUCTION_3D` is active
     *    and Radar is closed (pausing background depth in `PHOTO_TIME_TRAVEL` / `Radar` / `SnapshotAR`
     *    keeps SM8650 cool without dropping off HTP!).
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

        val needsDepth = state == SystemState.EXPLORE &&
            cur.viewMode == HeritageViewMode.RECONSTRUCTION_3D &&
            !cur.isRadarSheetOpen &&
            !cur.telemetry.snapshotArMode

        val monumentDist = cur.lockedMonument?.distanceHintMeters ?: 18f
        val depthFrame = if (needsDepth) {
            hardwarePipeline.runDepthOnFrame(
                frame = frame,
                monumentDistanceMeters = monumentDist,
            ) ?: _depthMapFlow.value
        } else {
            _depthMapFlow.value
        }

        _latestFrameFlow.value = frame
        if (depthFrame !== _depthMapFlow.value) {
            _depthMapFlow.value = depthFrame
        }
    }

    fun onCameraDarknessChanged(isDark: Boolean) {
        if (_isCameraDarkFlow.value != isDark) {
            _isCameraDarkFlow.value = isDark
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

    fun dismissThermalBanner() {
        _uiState.update { it.copy(thermalBannerDismissed = true) }
    }

    fun toggleDepthOcclusionPreview() {
        depthOcclusionRenderer.togglePreview()
    }

    fun setSimulatedTemperature(tempCelsius: Float?) {
        thermalController.setSimulatedTemperature(tempCelsius)
    }

    fun setViewMode(mode: HeritageViewMode) {
        val cur = _uiState.value
        val monument = cur.lockedMonument ?: return
        if (mode == HeritageViewMode.RECONSTRUCTION_3D) {
            if (!monument.has3DReconstruction) return
            val isYearEmptyFor3D = !monument.existedByYear(cur.selectedYear) ||
                (monument.demolishedYear != null && cur.selectedYear >= monument.demolishedYear!!)
            if (isYearEmptyFor3D) {
                val targetYear = monument.primaryReconstructionYear()
                val targetEra = TimelineEra.nearestForYear(targetYear)
                val yearLabel = HistoricalTimeline.formatYear(targetYear, cur.language)
                val targetName = monument.reconstructionTargetName(cur.language) ?: monument.shortName(cur.language)
                val toast = if (cur.language == AppLanguage.VI) {
                    "Đang chuyển tới năm $yearLabel để xem phục dựng $targetName"
                } else {
                    "Jumping to $yearLabel to inspect $targetName 3D"
                }
                _uiState.update {
                    it.copy(
                        viewMode = mode,
                        selectedYear = targetYear,
                        selectedEra = targetEra,
                        reconstructionToastText = toast,
                    )
                }
                toastClearJob?.cancel()
                toastClearJob = viewModelScope.launch {
                    delay(3800L)
                    _uiState.update { it.copy(reconstructionToastText = null) }
                }
                return
            }
        }
        _uiState.update { it.copy(viewMode = mode, reconstructionToastText = null) }
    }

    fun setPhotoCompareMode(mode: PhotoCompareMode) {
        _uiState.update { it.copy(photoCompareMode = mode) }
    }

    fun selectRadarRegion(regionId: String?) {
        _uiState.update { it.copy(radarRegionOverrideId = regionId) }
    }

    /**
     * Smooth 60 FPS Non-Linear BCE-to-Present Timeline scrubbing:
     * Updates signed [selectedYear] & [selectedEra] immediately while debouncing heavy TTS
     * narration by 260 ms so rapid dragging never stutters.
     */
    fun selectYear(year: Int) {
        val clamped = year.coerceIn(HistoricalTimeline.MIN_YEAR, HistoricalTimeline.CURRENT_YEAR)
        val nearestEra = TimelineEra.nearestForYear(clamped)
        if (_uiState.value.selectedYear == clamped) return

        _uiState.update { cur ->
            val monument = cur.lockedMonument
            // Auto-reveal comparison split when user drags back from Present into a historical year
            val nextCompare = if (
                cur.selectedYear >= HistoricalTimeline.CURRENT_YEAR &&
                clamped < HistoricalTimeline.CURRENT_YEAR &&
                cur.photoCompareMode == PhotoCompareMode.ORIGINAL
            ) {
                PhotoCompareMode.SPLIT_CURTAIN
            } else {
                cur.photoCompareMode
            }
            cur.copy(
                selectedYear = clamped,
                selectedEra = nearestEra,
                photoCompareMode = nextCompare,
                // Keep PHOTO_TIME_TRAVEL cleanly for standing monuments; only DEMOLISHED auto-3Ds
                viewMode = if (monument != null && monument.preservationStatus == com.smartheritage.core.citypack.model.PreservationStatus.DEMOLISHED && monument.has3DReconstruction) {
                    HeritageViewMode.RECONSTRUCTION_3D
                } else {
                    cur.viewMode
                },
            )
        }

        eraNarrationDebounceJob?.cancel()
        eraNarrationDebounceJob = viewModelScope.launch {
            delay(260L)
            val cur = _uiState.value
            voiceGuide.narrateTimelineEra(cur.lockedMonument, nearestEra, cur.language)
        }
    }

    fun selectEra(era: TimelineEra) {
        selectYear(era.representativeYear)
    }

    fun narrateCurrentEraNow() {
        val cur = _uiState.value
        voiceGuide.narrateTimelineEra(cur.lockedMonument, cur.selectedEra, cur.language)
    }

    fun toggleAutoTimelineNarration() {
        voiceGuide.setAutoNarrationEnabled(!_uiState.value.voiceGuideState.isAutoNarrationEnabled)
    }

    fun onTouchOrbitDelta(deltaYawDeg: Float, deltaPitchDeg: Float) {
        inputSourceRouter.activeSource.applyTouchOrbitDelta(deltaYawDeg, deltaPitchDeg)
    }

    /**
     * Button 1: "Quét" / "Scan"
     * Captures a bright real scanned snapshot (if live camera has real bright imagery) BEFORE
     * transitioning SCAN -> EXPLORE (calling `releaseVisionBuffer()` immediately).
     */
    fun triggerScanFlow(explicitFeedHint: String? = null) {
        viewModelScope.launch(Dispatchers.Default) {
            voiceGuide.stopAll()
            _uiState.update { it.copy(isScanningAnimation = true, isRadarSheetOpen = false) }
            orchestrator.transitionTo(SystemState.SCAN)

            delay(280L)

            val latestFrame = _latestFrameFlow.value
            val capturedBrightBmp = latestFrame?.takeIf {
                it.sourceTag != "QDC_ASSET_FALLBACK" &&
                    TemporalImageProcessor.isBitmapVisuallyUsable(it.bitmap)
            }?.bitmap?.let { src ->
                runCatching { src.copy(Bitmap.Config.RGB_565, false) }.getOrNull()
            }

            // Cycle across the 3 primary Hanoi pilot monuments during interactive demo scans
            val pilotMonuments = _uiState.value.allMonuments.filter {
                it.id in setOf("kinh_thien", "thap_rua", "bo_dong_ho_guom")
            }.ifEmpty { _uiState.value.allMonuments }

            val feedHint = explicitFeedHint ?: latestFrame?.feedName ?: when {
                pilotMonuments.isNotEmpty() -> {
                    val chosen = pilotMonuments[scanCycleIndex % pilotMonuments.size]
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

            val matchedMonument = cityPackRepository.getMonumentById(visionMatch.monumentId)
            _uiState.update { cur ->
                cur.copy(
                    isScanningAnimation = false,
                    scannedSnapshotBitmap = capturedBrightBmp,
                    viewMode = matchedMonument?.defaultViewMode() ?: HeritageViewMode.PHOTO_TIME_TRAVEL,
                    selectedYear = HistoricalTimeline.CURRENT_YEAR,
                    selectedEra = TimelineEra.PRESENT,
                    radarRegionOverrideId = null,
                )
            }
            runGeoRagQuery()
        }
    }

    fun switchMonumentDirectly(monumentId: String) {
        viewModelScope.launch {
            voiceGuide.stopPlayback()
            val target = cityPackRepository.getMonumentById(monumentId)
            if (_uiState.value.isQdcReplayMode) {
                val code = target?.code ?: monumentId
                inputSourceRouter.switchReplayFeed(code)
            }
            orchestrator.transitionTo(SystemState.EXPLORE, monumentId = monumentId)
            _uiState.update { cur ->
                cur.copy(
                    scannedSnapshotBitmap = null, // Use verified landmark photo when manually switching sites
                    viewMode = target?.defaultViewMode() ?: HeritageViewMode.PHOTO_TIME_TRAVEL,
                    selectedYear = HistoricalTimeline.CURRENT_YEAR,
                    selectedEra = TimelineEra.PRESENT,
                    radarRegionOverrideId = null,
                )
            }
            runGeoRagQuery()
        }
    }

    fun returnToIdle() {
        viewModelScope.launch {
            voiceGuide.stopAll()
            depthOcclusionRenderer.clear()
            orchestrator.transitionTo(SystemState.IDLE)
            _uiState.update {
                it.copy(
                    isRadarSheetOpen = false,
                    voiceAnswerText = "",
                    assistantResponse = null,
                    scannedSnapshotBitmap = null,
                )
            }
        }
    }

    fun onGpuVramReleasedByFilament() = Unit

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

    fun speakMerchantDish(merchant: VerifiedMerchant) {
        val lang = _uiState.value.language
        val speechText = if (lang == AppLanguage.VI) {
            "${merchant.name}. Món đặc trưng: ${merchant.signatureDishVi}. Địa chỉ: ${merchant.address}."
        } else {
            "${merchant.name}. Signature dish: ${merchant.signatureDishEn}. Vietnamese name: ${merchant.signatureDishVi}."
        }
        voiceGuide.speakDirect(speechText, lang)
    }

    fun runGeoRagQuery(
        overrideQueryText: String? = null,
        overrideCategory: MerchantCategory? = null,
        useOverrideCategory: Boolean = false,
    ) {
        viewModelScope.launch(Dispatchers.Default) {
            val result = executeGeoRagSync(
                queryText = overrideQueryText ?: _uiState.value.radarQueryText,
                categoryFilter = if (useOverrideCategory) overrideCategory else _uiState.value.radarCategoryFilter,
            )
            _uiState.update { it.copy(geoRagResult = result) }
        }
    }

    private fun executeGeoRagSync(
        queryText: String,
        categoryFilter: MerchantCategory?,
        topK: Int = 26,
    ): GeoRagResult {
        val cur = _uiState.value
        val anchorLat = cur.lockedMonument?.latitude ?: cur.gpsFix.latitude
        val anchorLon = cur.lockedMonument?.longitude ?: cur.gpsFix.longitude
        val cal = Calendar.getInstance()
        val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

        val result = geoRagEngine.query(
            GeoRagQuery(
                userLatitude = anchorLat,
                userLongitude = anchorLon,
                queryText = queryText,
                maxRadiusMeters = 1800.0,
                currentMinuteOfDay = minuteOfDay,
                onlyOpenNow = false,
                categoryFilter = categoryFilter,
                topK = topK,
                language = cur.language,
            ),
        )
        orchestrator.reportGeoRagLatency(result.queryLatencyMs)
        return result
    }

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
                val freshGeo = withContext(Dispatchers.Default) {
                    executeGeoRagSync(queryText = "", categoryFilter = null, topK = 5)
                }

                val recordingStarted = voiceGuide.startVoiceQuestionRecording(cur.language)
                val monument = _uiState.value.lockedMonument
                val welcomeLead = if (cur.language == AppLanguage.VI) {
                    if (monument != null) {
                        "Bạn muốn tìm hiểu lịch sử ${monument.shortNameVi} hay khám phá quán ngon quanh đây?"
                    } else {
                        "Chạm gợi ý bên dưới hoặc nói trực tiếp để tra cứu di tích & quán ngon offline."
                    }
                } else {
                    if (monument != null) {
                        "Ask about ${monument.shortNameEn}'s history or explore verified local spots nearby."
                    } else {
                        "Tap a quick prompt below or speak to explore heritage stories and local food offline."
                    }
                }

                val initialCard = AssistantResponseCard(
                    userPrompt = "",
                    leadSummary = welcomeLead,
                    latencyMs = freshGeo.queryLatencyMs,
                    verifiedOffline = true,
                    poiCards = freshGeo.places.take(3),
                )
                _uiState.update {
                    it.copy(
                        geoRagResult = freshGeo,
                        voiceAnswerText = welcomeLead,
                        assistantResponse = initialCard,
                    )
                }
                if (!recordingStarted) {
                    voiceGuide.speakDirect(welcomeLead, cur.language)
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
                val transcript = voiceGuide.state.value.lastTranscript
                val structured = buildStructuredCardForQuestion(
                    question = transcript,
                    rawReply = reply,
                    monument = cur.lockedMonument,
                    selectedEra = cur.selectedEra,
                    geoRag = cur.geoRagResult,
                    language = cur.language,
                )
                _uiState.update {
                    it.copy(
                        voiceAnswerText = reply,
                        assistantResponse = structured,
                    )
                }
            } else {
                voiceGuide.startVoiceQuestionRecording(cur.language)
            }
        }
    }

    fun askOfflineFaq(faq: OfflineFaq) {
        viewModelScope.launch {
            val cur = _uiState.value
            val question = faq.question(cur.language)
            val reply = voiceGuide.answerQuestion(
                question = question,
                monument = cur.lockedMonument,
                selectedEra = cur.selectedEra,
                geoRagResult = cur.geoRagResult,
                language = cur.language,
            )
            val card = buildHistoricalCard(
                question = question,
                rawAnswer = faq.answer(cur.language).ifBlank { reply },
                monument = cur.lockedMonument,
                selectedEra = cur.selectedEra,
                latencyMs = cur.geoRagResult?.queryLatencyMs,
                language = cur.language,
            )
            _uiState.update { it.copy(voiceAnswerText = reply, assistantResponse = card) }
        }
    }

    fun askOfflineFoodRecommendation() {
        val lang = _uiState.value.language
        val q = if (lang == AppLanguage.VI) "Ăn gì gần đây?" else "Best verified food nearby?"
        askQuickPrompt(q)
    }

    fun askQuickPrompt(prompt: String) {
        viewModelScope.launch {
            val cur = _uiState.value
            val lang = cur.language
            val lower = prompt.lowercase()
            val isCoffee = lower.contains("cà phê") || lower.contains("coffee") || lower.contains("trà") || lower.contains("tea")
            val isFood = isCoffee || lower.contains("ăn") || lower.contains("food") || lower.contains("phở") ||
                lower.contains("quán") || lower.contains("gần đây") || lower.contains("nearby")

            if (isFood) {
                val category = if (isCoffee) MerchantCategory.COFFEE else null
                val searchHint = if (isCoffee) (if (lang == AppLanguage.VI) "cà phê trà" else "coffee tea") else ""
                val freshGeo = withContext(Dispatchers.Default) {
                    executeGeoRagSync(queryText = searchHint, categoryFilter = category, topK = 4)
                }
                val reply = voiceGuide.answerQuestion(
                    question = prompt,
                    monument = cur.lockedMonument,
                    selectedEra = cur.selectedEra,
                    geoRagResult = freshGeo,
                    language = lang,
                )
                val lead = if (lang == AppLanguage.VI) {
                    if (isCoffee) {
                        "Gợi ý ${freshGeo.places.size} quán cà phê & trà yên tĩnh, xác thực gần bạn:"
                    } else {
                        "Gợi ý ${freshGeo.places.size} điểm ăn uống bản địa xác thực trong bán kính 800m:"
                    }
                } else {
                    if (isCoffee) {
                        "Here are ${freshGeo.places.size} quiet, verified coffee & tea spots nearby:"
                    } else {
                        "Top ${freshGeo.places.size} verified local food spots within 800m:"
                    }
                }
                val card = AssistantResponseCard(
                    userPrompt = prompt,
                    leadSummary = lead,
                    latencyMs = freshGeo.queryLatencyMs,
                    verifiedOffline = true,
                    poiCards = freshGeo.places,
                )
                _uiState.update {
                    it.copy(
                        geoRagResult = freshGeo,
                        voiceAnswerText = reply,
                        assistantResponse = card,
                    )
                }
            } else {
                val reply = voiceGuide.answerQuestion(
                    question = prompt,
                    monument = cur.lockedMonument,
                    selectedEra = cur.selectedEra,
                    geoRagResult = cur.geoRagResult,
                    language = lang,
                )
                val card = buildHistoricalCard(
                    question = prompt,
                    rawAnswer = reply,
                    monument = cur.lockedMonument,
                    selectedEra = cur.selectedEra,
                    latencyMs = cur.geoRagResult?.queryLatencyMs,
                    language = lang,
                )
                _uiState.update {
                    it.copy(
                        voiceAnswerText = reply,
                        assistantResponse = card,
                    )
                }
            }
        }
    }

    fun jumpToEraFromQa(era: TimelineEra) {
        viewModelScope.launch {
            voiceGuide.stopAll()
            _uiState.update {
                it.copy(
                    selectedEra = era,
                    selectedYear = era.representativeYear,
                )
            }
            val monumentId = _uiState.value.lockedMonument?.id
                ?: _uiState.value.allMonuments.firstOrNull()?.id
                ?: "kinh_thien"
            orchestrator.transitionTo(SystemState.EXPLORE, monumentId = monumentId)
        }
    }

    private fun buildStructuredCardForQuestion(
        question: String,
        rawReply: String,
        monument: Monument?,
        selectedEra: TimelineEra,
        geoRag: GeoRagResult?,
        language: AppLanguage,
    ): AssistantResponseCard {
        val lower = "$question $rawReply".lowercase()
        val isFoodIntent = lower.contains("ăn") || lower.contains("phở") || lower.contains("cà phê") ||
            lower.contains("xôi") || lower.contains("food") || lower.contains("coffee") || lower.contains("quán")

        return if (isFoodIntent && geoRag != null && geoRag.places.isNotEmpty()) {
            val lead = if (language == AppLanguage.VI) {
                "Gợi ý ${geoRag.places.size} địa điểm xác thực quanh vị trí hiện tại:"
            } else {
                "Top ${geoRag.places.size} verified local spots around you:"
            }
            AssistantResponseCard(
                userPrompt = question,
                leadSummary = lead,
                latencyMs = geoRag.queryLatencyMs,
                verifiedOffline = true,
                poiCards = geoRag.places.take(4),
            )
        } else {
            buildHistoricalCard(
                question = question,
                rawAnswer = rawReply,
                monument = monument,
                selectedEra = selectedEra,
                latencyMs = geoRag?.queryLatencyMs,
                language = language,
            )
        }
    }

    private fun buildHistoricalCard(
        question: String,
        rawAnswer: String,
        monument: Monument?,
        selectedEra: TimelineEra,
        latencyMs: Double?,
        language: AppLanguage,
    ): AssistantResponseCard {
        val sentences = rawAnswer
            .replace("\n", " ")
            .split(Regex("""(?<=[.!?])\s+"""))
            .map { it.trim() }
            .filter { it.length >= 8 }

        val headline = sentences.firstOrNull()
            ?: monument?.timelineFor(selectedEra)?.title(language)
            ?: rawAnswer.take(120)

        val bullets = if (sentences.size > 1) {
            sentences.drop(1).take(3)
        } else {
            val eraDesc = monument?.timelineFor(selectedEra)?.description(language)
            val summary = monument?.summary(language)
            listOfNotNull(eraDesc, summary).distinct().take(2)
        }

        val combined = "$question $rawAnswer"
        val jumpEra = when {
            combined.contains("1886") || combined.contains("1880") || combined.contains("nhà Lê") ||
                combined.contains("Lê") || combined.contains("phá hủy") || combined.contains("demolished") ->
                TimelineEra.ERA_1880
            combined.contains("1925") || combined.contains("Pháp") || combined.contains("colonial") ->
                TimelineEra.ERA_1925
            combined.contains("1975") || combined.contains("1954") || combined.contains("chiến tranh") ->
                TimelineEra.ERA_1975
            else -> TimelineEra.ERA_1880
        }

        val lead = if (language == AppLanguage.VI) {
            "Tóm tắt di sản ${monument?.shortNameVi ?: "Hà Nội"} (dữ liệu offline):"
        } else {
            "Offline heritage brief for ${monument?.shortNameEn ?: "Hanoi"}:"
        }

        return AssistantResponseCard(
            userPrompt = question,
            leadSummary = lead,
            latencyMs = latencyMs,
            verifiedOffline = true,
            historicalHeadline = headline,
            historicalBullets = bullets,
            jumpToEra = jumpEra,
        )
    }

    override fun onCleared() {
        super.onCleared()
        eraNarrationDebounceJob?.cancel()
        toastClearJob?.cancel()
        OfflinePoiImageCache.clear()
        HeritageBackdropCache.clear()
        ArchivalPlateCache.clear()
        qdcTelemetryExporter.stop()
        inputSourceRouter.stopAll()
        thermalController.stopMonitoring()
        voiceGuide.shutdown()
    }

    companion object {
        private const val TELEMETRY_UI_THROTTLE_MS = 320L
    }
}
