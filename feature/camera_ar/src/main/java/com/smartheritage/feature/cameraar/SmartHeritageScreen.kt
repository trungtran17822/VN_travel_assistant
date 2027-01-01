package com.smartheritage.feature.cameraar

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.citypack.model.HeritageViewMode
import com.smartheritage.core.citypack.model.HistoricalTimeline
import com.smartheritage.core.citypack.model.Monument
import com.smartheritage.core.citypack.model.TimelineEra
import com.smartheritage.core.orchestrator.SystemState
import com.smartheritage.feature.cameraar.components.FullScreenCameraFeed
import com.smartheritage.feature.cameraar.components.InteractQaSheet
import com.smartheritage.feature.cameraar.components.QvicTelemetryHud
import com.smartheritage.feature.cameraar.components.RadarFoodFunBottomSheet
import com.smartheritage.feature.cameraar.components.TimelineSlider
import com.smartheritage.feature.cameraar.ui.HeritageDimens
import com.smartheritage.feature.cameraar.ui.HeritagePalette
import com.smartheritage.feature.cameraar.ui.RegionalHeritageThemes
import com.smartheritage.feature.cameraar.ui.TabularNumberStyle
import com.smartheritage.feature.cameraar.ui.TelemetryMonoStyle
import com.smartheritage.feature.timelensar.PhotoCompareMode
import com.smartheritage.feature.timelensar.PhotoCompareModePill
import com.smartheritage.feature.timelensar.TemporalImageProcessor
import com.smartheritage.feature.timelensar.TimeLensArViewport
import java.util.Locale

/**
 * Spatial Full-Bleed Heritage Editorial Screen (SmartHeritageKit — QVIC 2027).
 *
 * Key Architectural Upgrades:
 *  - **Strict 2-Mode Separation (`PHOTO_TIME_TRAVEL` vs `RECONSTRUCTION_3D`)**: standing landmarks
 *    preserve the real scanned/landmark photo with Before/After curtain + explicit `Phục dựng 3D`
 *    toggle into the dedicated grounded fixed-pivot 3D stage.
 *  - **Non-Linear BCE (`TCN`) -> Present Timeline** with pre-founding context handling.
 *  - **Zero Overlapping Chrome**: Top Bar + compact amber thermal-saver pill sit in a clean vertical
 *    `Column` with `includeFontPadding = false` so `Offline · HTP` is never clipped.
 *  - **Regional Heritage Identity Radar**: dynamically adapts to Hà Nội / Huế / Hội An / Sài Gòn / Tây Bắc.
 */
@Composable
fun SmartHeritageScreen(
    viewModel: SmartHeritageViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        hasCameraPermission = grants[Manifest.permission.CAMERA] == true || hasCameraPermission
    }

    LaunchedEffect(state.isQdcReplayMode) {
        if (!state.isQdcReplayMode && !hasCameraPermission) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                ),
            )
        }
    }

    var tapCount by remember { mutableIntStateOf(0) }
    var lastTapMs by remember { mutableLongStateOf(0L) }
    var showEraDetailDialog by remember { mutableStateOf(false) }

    val activeRegionTheme = remember(
        state.radarRegionOverrideId,
        state.lockedMonument?.regionId,
        state.gpsFix.latitude,
        state.gpsFix.longitude,
    ) {
        RegionalHeritageThemes.resolve(
            regionId = state.radarRegionOverrideId ?: state.lockedMonument?.regionId,
            latitude = state.gpsFix.latitude,
            longitude = state.gpsFix.longitude,
        )
    }
    val isPreviewRegion = activeRegionTheme.regionId != RegionalHeritageThemes.HANOI

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HeritagePalette.ObsidianCanvas),
    ) {
        // LAYER 0 (Isolated Leaf): Full-bleed CameraX + Heritage Environment Backdrop
        CameraBackdropLayer(
            viewModel = viewModel,
            isQdcReplayMode = state.isQdcReplayMode,
            hasCameraPermission = hasCameraPermission,
            targetFps = state.telemetry.targetArFps,
            monument = state.lockedMonument,
            selectedYear = state.selectedYear,
            modifier = Modifier.fillMaxSize(),
        )

        // LAYER 1 (Isolated Leaf): Strict 2-Mode TimeLens Stage (`PHOTO_TIME_TRAVEL` vs `RECONSTRUCTION_3D`)
        val isArActive = state.telemetry.state == SystemState.EXPLORE ||
            state.telemetry.state == SystemState.INTERACT
        if (isArActive && state.lockedMonument != null) {
            ArStageLayer(
                viewModel = viewModel,
                monument = state.lockedMonument,
                viewMode = state.viewMode,
                selectedYear = state.selectedYear,
                photoCompareMode = state.photoCompareMode,
                activeLod = state.telemetry.activeLod,
                glbModelFile = state.activeGlbFile,
                depthOcclusionPreview = state.depthOcclusionPreview,
                snapshotArMode = state.telemetry.snapshotArMode,
                scannedSnapshotBitmap = state.scannedSnapshotBitmap,
                frozenBackdropFrame = state.frozenSnapshotFrame,
                language = state.language,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // LAYER 2: Minimalist SCAN Viewfinder Reticle (GPU-friendly scanning beam)
        AnimatedVisibility(
            visible = state.telemetry.state == SystemState.SCAN,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            MinimalistScanReticle(
                language = state.language,
                isScanning = state.isScanningAnimation,
            )
        }

        // LAYER 3: Non-Overlapping Vertical Top Column (Top Bar + Optional Sleek Thermal Saver Pill)
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            FloatingTopChrome(
                monument = state.lockedMonument,
                language = state.language,
                runtimeBackendLabel = state.telemetry.runtimeBackendLabel,
                actualFps = state.telemetry.actualFps,
                showTelemetryHud = state.showTelemetryHud,
                onLandmarkBadgeTap = {
                    val now = System.currentTimeMillis()
                    tapCount = if (now - lastTapMs <= 700L) tapCount + 1 else 1
                    lastTapMs = now
                    if (tapCount >= 3) {
                        tapCount = 0
                        viewModel.toggleTelemetryHud()
                    }
                },
                onToggleLanguage = viewModel::toggleLanguage,
                onToggleTelemetryHud = viewModel::toggleTelemetryHud,
            )

            // Non-overlapping, non-intrusive compact thermal saver pill (replaces screaming overlapping red box!)
            AnimatedVisibility(
                visible = state.telemetry.snapshotArMode && !state.thermalBannerDismissed,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(160)),
            ) {
                ThermalSaverPill(
                    tempCelsius = state.telemetry.temperatureCelsius,
                    language = state.language,
                    onTapInfo = viewModel::toggleTelemetryHud,
                    onDismiss = viewModel::dismissThermalBanner,
                )
            }

            // Smooth year auto-jump toast pill when opening Phục dựng 3D from BCE / post-demolition
            AnimatedVisibility(
                visible = !state.reconstructionToastText.isNullOrBlank(),
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(220)),
            ) {
                state.reconstructionToastText?.let { toastText ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                            .background(Color(0xE00E1B18))
                            .border(
                                HeritageDimens.HairlineWidth,
                                HeritagePalette.HeritageGold.copy(alpha = 0.55f),
                                RoundedCornerShape(HeritageDimens.PillRadius),
                            )
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AccountBalance,
                            contentDescription = null,
                            tint = HeritagePalette.HeritageGold,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = toastText,
                            color = HeritagePalette.IvoryPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                        )
                    }
                }
            }
        }

        // LAYER 4: Floating Bottom Spatial Chrome (Mode Controls + Era Story + BCE Timeline + Single Pill Dock)
        Column(
            verticalArrangement = Arrangement.spacedBy(9.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            val lockedMonument = state.lockedMonument

            // Mode A: EXPLORE — Contextual Mode Switcher + Era Story Card + BCE Timeline
            AnimatedVisibility(
                visible = state.telemetry.state == SystemState.EXPLORE && lockedMonument != null,
                enter = fadeIn(tween(200)) + slideInVertically { it / 4 },
                exit = fadeOut(tween(160)) + slideOutVertically { it / 4 },
            ) {
                if (lockedMonument != null) {
                    val isBeforeFounding = !lockedMonument.existedByYear(state.selectedYear)
                    val isHistoricalYear = state.selectedYear < HistoricalTimeline.CURRENT_YEAR
                    val activeVisualState = remember(lockedMonument.id, state.selectedYear) {
                        lockedMonument.visualStateForYear(state.selectedYear)
                    }
                    val hasArchivalPlate = activeVisualState?.isAuthenticArchivalPlate == true
                    val showComparePill = state.viewMode == HeritageViewMode.PHOTO_TIME_TRAVEL &&
                        isHistoricalYear && !isBeforeFounding
                    val show3DButton = state.viewMode == HeritageViewMode.PHOTO_TIME_TRAVEL &&
                        lockedMonument.has3DReconstruction

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Unclipped Mode Controls: separate prominent `🏛 Phục dựng 3D` pill cleanly from
                        // the 3-segment compare control so NOTHING ever truncates to "Phục" on 360dp!
                        if (show3DButton) {
                            Row(
                                horizontalArrangement = Arrangement.End,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                                        .background(HeritagePalette.IvoryPrimary)
                                        .clickable { viewModel.setViewMode(HeritageViewMode.RECONSTRUCTION_3D) }
                                        .padding(horizontal = 13.dp, vertical = 7.5.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AccountBalance,
                                        contentDescription = null,
                                        tint = HeritagePalette.ObsidianInk,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = if (state.language == AppLanguage.VI) "Phục dựng 3D" else "3D Reconstruction",
                                        color = HeritagePalette.ObsidianInk,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }

                        if (showComparePill) {
                            Row(
                                horizontalArrangement = Arrangement.Start,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                PhotoCompareModePill(
                                    selectedMode = state.photoCompareMode,
                                    hasArchivalPlate = hasArchivalPlate,
                                    language = state.language,
                                    onModeSelected = viewModel::setPhotoCompareMode,
                                )
                            }
                        } else if (state.viewMode == HeritageViewMode.RECONSTRUCTION_3D) {
                            Row(
                                horizontalArrangement = Arrangement.Start,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                                        .background(HeritagePalette.GlassSurface)
                                        .border(
                                            HeritageDimens.HairlineWidth,
                                            HeritagePalette.HairlineBorderStrong,
                                            RoundedCornerShape(HeritageDimens.PillRadius),
                                        )
                                        .clickable { viewModel.setViewMode(HeritageViewMode.PHOTO_TIME_TRAVEL) }
                                        .padding(horizontal = 12.dp, vertical = 7.5.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = null,
                                        tint = HeritagePalette.IvoryPrimary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = if (state.language == AppLanguage.VI) "Quay lại ảnh hiện tại" else "Back to Photo",
                                        color = HeritagePalette.IvoryPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }

                        // Compact Context-Aware Era Story Card (handles pre-founding BCE gracefully!)
                        CompactEraStoryCard(
                            monument = lockedMonument,
                            viewMode = state.viewMode,
                            selectedYear = state.selectedYear,
                            selectedEra = state.selectedEra,
                            language = state.language,
                            onOpenDetail = { showEraDetailDialog = true },
                            onPlayAudio = viewModel::narrateCurrentEraNow,
                        )

                        // Non-Linear BCE -> Present Glass Timeline Bar
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(HeritagePalette.GlassSurface)
                                .border(
                                    HeritageDimens.HairlineWidth,
                                    HeritagePalette.HairlineBorder,
                                    RoundedCornerShape(20.dp),
                                )
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                        ) {
                            TimelineSlider(
                                selectedYear = state.selectedYear,
                                monument = lockedMonument,
                                language = state.language,
                                onYearSelected = viewModel::selectYear,
                                autoNarrationEnabled = state.voiceGuideState.isAutoNarrationEnabled,
                                isSpeaking = state.voiceGuideState.isSpeaking,
                                onToggleAutoNarration = viewModel::toggleAutoTimelineNarration,
                            )
                        }
                    }
                }
            }

            // Mode B: INTERACT — Perplexity / Apple Intelligence Style Structured Q&A Sheet
            AnimatedVisibility(
                visible = state.telemetry.state == SystemState.INTERACT,
                enter = fadeIn(tween(200)) + slideInVertically { it / 3 },
                exit = fadeOut(tween(160)) + slideOutVertically { it / 3 },
            ) {
                InteractQaSheet(
                    response = state.assistantResponse,
                    fallbackAnswerText = state.voiceAnswerText,
                    voiceGuideState = state.voiceGuideState,
                    language = state.language,
                    onQuickPromptClick = viewModel::askQuickPrompt,
                    onToggleMicCapture = viewModel::toggleMicCaptureInsideInteract,
                    onJumpToEra = viewModel::jumpToEraFromQa,
                    onSpeakMerchantDish = viewModel::speakMerchantDish,
                    onCloseInteract = viewModel::toggleVoiceInteract,
                )
            }

            // Mode C: IDLE — Calm Editorial Welcome Pill
            AnimatedVisibility(
                visible = state.telemetry.state == SystemState.IDLE,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(150)),
            ) {
                IdleOnboardingPill(
                    language = state.language,
                    onStartScan = { viewModel.triggerScanFlow() },
                )
            }

            // Sleek Single Floating Bottom Navigation Pill Dock (`Quét` · `Radar` · `Hỏi đáp`)
            FloatingNavigationPillDock(
                language = state.language,
                isScanActive = state.telemetry.state == SystemState.SCAN ||
                    (state.telemetry.state == SystemState.EXPLORE && !state.isRadarSheetOpen),
                isRadarActive = state.isRadarSheetOpen,
                isAskActive = state.telemetry.state == SystemState.INTERACT,
                onScanClick = { viewModel.triggerScanFlow() },
                onRadarClick = { viewModel.toggleRadarSheet(true) },
                onAskClick = { viewModel.toggleVoiceInteract() },
            )
        }

        // LAYER 5: Collapsible QVIC Telemetry Inspector
        AnimatedVisibility(
            visible = state.showTelemetryHud,
            enter = fadeIn(tween(180)) + slideInVertically { -it / 5 },
            exit = fadeOut(tween(150)) + slideOutVertically { -it / 5 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 64.dp, start = 14.dp, end = 14.dp),
        ) {
            QvicTelemetryHud(
                telemetry = state.telemetry,
                voiceGuideState = state.voiceGuideState,
                depthOcclusionPreview = state.depthOcclusionPreview,
                isDebugOrDemo = state.isDebugOrDemo,
                isQdcReplayMode = state.isQdcReplayMode,
                activeFeedName = state.activeFeedName,
                monuments = state.allMonuments,
                language = state.language,
                onToggleDepthPreview = viewModel::toggleDepthOcclusionPreview,
                onSimulateTemperature = viewModel::setSimulatedTemperature,
                onSelectMonument = viewModel::switchMonumentDirectly,
                onResetIdle = viewModel::returnToIdle,
                onClose = viewModel::toggleTelemetryHud,
            )
        }

        // LAYER 6: Regional Cultural Journal Radar Bottom Sheet
        if (state.isRadarSheetOpen) {
            RadarFoodFunBottomSheet(
                result = state.geoRagResult,
                regionTheme = activeRegionTheme,
                isPreviewRegion = isPreviewRegion,
                queryText = state.radarQueryText,
                selectedCategory = state.radarCategoryFilter,
                language = state.language,
                onSelectRegion = viewModel::selectRadarRegion,
                onQueryChange = viewModel::updateRadarSearch,
                onCategorySelected = viewModel::selectRadarCategory,
                onSpeakMerchantDish = viewModel::speakMerchantDish,
                onDismiss = { viewModel.toggleRadarSheet(false) },
            )
        }

        // LAYER 7: Historical Era Full Detail Dialog
        val detailMonument = state.lockedMonument
        if (showEraDetailDialog && detailMonument != null) {
            HistoricalEraDetailDialog(
                monument = detailMonument,
                selectedYear = state.selectedYear,
                selectedEra = state.selectedEra,
                language = state.language,
                onPlayNarration = {
                    viewModel.narrateCurrentEraNow()
                    showEraDetailDialog = false
                },
                onDismiss = { showEraDetailDialog = false },
            )
        }
    }
}

@Composable
private fun CameraBackdropLayer(
    viewModel: SmartHeritageViewModel,
    isQdcReplayMode: Boolean,
    hasCameraPermission: Boolean,
    targetFps: Int,
    monument: Monument?,
    selectedYear: Int,
    modifier: Modifier = Modifier,
) {
    val latestFrame by viewModel.latestFrameFlow.collectAsStateWithLifecycle()
    val isCameraDark by viewModel.isCameraDarkFlow.collectAsStateWithLifecycle()

    FullScreenCameraFeed(
        isQdcReplayMode = isQdcReplayMode,
        hasCameraPermission = hasCameraPermission,
        targetFps = targetFps,
        monument = monument,
        selectedYear = selectedYear,
        latestFrame = latestFrame,
        isCameraDark = isCameraDark,
        liveHardwareSource = viewModel.inputSourceRouter.liveSource,
        onCameraDarknessChanged = viewModel::onCameraDarknessChanged,
        modifier = modifier,
    )
}

@Composable
private fun ArStageLayer(
    viewModel: SmartHeritageViewModel,
    monument: Monument?,
    viewMode: HeritageViewMode,
    selectedYear: Int,
    photoCompareMode: PhotoCompareMode,
    activeLod: com.smartheritage.core.thermal.ModelLod,
    glbModelFile: java.io.File?,
    depthOcclusionPreview: Boolean,
    snapshotArMode: Boolean,
    scannedSnapshotBitmap: android.graphics.Bitmap?,
    frozenBackdropFrame: com.smartheritage.core.inputsource.InputFrame?,
    language: AppLanguage,
    modifier: Modifier = Modifier,
) {
    val depthMapFrame by viewModel.depthMapFlow.collectAsStateWithLifecycle()

    TimeLensArViewport(
        monument = monument,
        viewMode = viewMode,
        selectedYear = selectedYear,
        photoCompareMode = photoCompareMode,
        activeLod = activeLod,
        glbModelFile = glbModelFile,
        sensorPoseProvider = { viewModel.sensorPoseFlow.value },
        depthMapFrame = depthMapFrame,
        depthOcclusionPreview = depthOcclusionPreview,
        snapshotArMode = snapshotArMode,
        scannedSnapshotBitmap = scannedSnapshotBitmap,
        frozenBackdropFrame = frozenBackdropFrame,
        language = language,
        isActive = true,
        onTouchOrbitDelta = viewModel::onTouchOrbitDelta,
        onGpuVramReleased = viewModel::onGpuVramReleasedByFilament,
        modifier = modifier,
    )
}

@Composable
private fun FloatingTopChrome(
    monument: Monument?,
    language: AppLanguage,
    runtimeBackendLabel: String,
    actualFps: Int,
    showTelemetryHud: Boolean,
    onLandmarkBadgeTap: () -> Unit,
    onToggleLanguage: () -> Unit,
    onToggleTelemetryHud: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isCpuFallback = runtimeBackendLabel.contains("CPU Fallback", ignoreCase = true)
    val isHtpOrVulkan = !isCpuFallback && (
        runtimeBackendLabel.contains("HTP", ignoreCase = true) ||
            runtimeBackendLabel.contains("NPU", ignoreCase = true) ||
            runtimeBackendLabel.contains("Vulkan", ignoreCase = true)
        )
    val shortBackend = when {
        isCpuFallback -> "CPU"
        runtimeBackendLabel.contains("HTP", ignoreCase = true) ||
            runtimeBackendLabel.contains("NPU", ignoreCase = true) -> "HTP"
        runtimeBackendLabel.contains("Vulkan", ignoreCase = true) -> "GPU"
        else -> "HTP"
    }

    val noFontPadStyle = remember {
        TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
    }

    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) {
        // Left: Unclipped Landmark Glass Pill (generous bottom padding so Offline · HTP never clips!)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f, fill = false)
                .defaultMinSize(minHeight = 46.dp)
                .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                .background(HeritagePalette.GlassSurface)
                .border(HeritageDimens.HairlineWidth, HeritagePalette.HairlineBorder, RoundedCornerShape(HeritageDimens.PillRadius))
                .clickable(onClick = onLandmarkBadgeTap)
                .padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (monument != null) HeritagePalette.VerifiedJade else HeritagePalette.HeritageGold),
            )
            Spacer(Modifier.width(7.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = monument?.shortName(language)
                        ?: if (language == AppLanguage.VI) "Di Sản Hà Nội" else "Hanoi Heritage",
                    style = noFontPadStyle,
                    color = HeritagePalette.IvoryPrimary,
                    fontSize = 12.5.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Offline · $shortBackend",
                    style = TelemetryMonoStyle.merge(noFontPadStyle),
                    color = if (isHtpOrVulkan) HeritagePalette.VerifiedJade else HeritagePalette.WarmAmber,
                    fontSize = 9.5.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }

        Spacer(Modifier.width(6.dp))

        // Right: Compact Telemetry Pill + Tight VI | EN Switcher
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 36.dp)
                    .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                    .background(
                        if (showTelemetryHud) HeritagePalette.VerifiedJadeTint else HeritagePalette.GlassSurface,
                    )
                    .border(
                        HeritageDimens.HairlineWidth,
                        if (showTelemetryHud) HeritagePalette.VerifiedJade else HeritagePalette.HairlineBorder,
                        RoundedCornerShape(HeritageDimens.PillRadius),
                    )
                    .clickable(onClick = onToggleTelemetryHud)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(if (isHtpOrVulkan) HeritagePalette.VerifiedJade else HeritagePalette.WarmAmber),
                )
                Text(
                    text = "$actualFps·$shortBackend",
                    style = TelemetryMonoStyle.merge(noFontPadStyle),
                    color = if (showTelemetryHud) HeritagePalette.VerifiedJade else HeritagePalette.IvoryPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .defaultMinSize(minHeight = 36.dp)
                    .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                    .background(HeritagePalette.GlassSurface)
                    .border(HeritageDimens.HairlineWidth, HeritagePalette.HairlineBorder, RoundedCornerShape(HeritageDimens.PillRadius))
                    .clickable(onClick = onToggleLanguage)
                    .padding(2.5.dp),
            ) {
                LanguageSegment("VI", language == AppLanguage.VI)
                LanguageSegment("EN", language == AppLanguage.EN)
            }
        }
    }
}

@Composable
private fun ThermalSaverPill(
    tempCelsius: Float,
    language: AppLanguage,
    onTapInfo: () -> Unit,
    onDismiss: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(HeritageDimens.PillRadius))
            .background(Color(0xD92B1B14))
            .border(HeritageDimens.HairlineWidth, HeritagePalette.WarmAmber.copy(alpha = 0.55f), RoundedCornerShape(HeritageDimens.PillRadius))
            .clickable(onClick = onTapInfo)
            .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Thermostat,
            contentDescription = null,
            tint = HeritagePalette.WarmAmber,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = if (language == AppLanguage.VI) {
                String.format(Locale.US, "Tiết kiệm nhiệt · %.0f°C (Snapshot)", tempCelsius)
            } else {
                String.format(Locale.US, "Thermal Saver · %.0f°C (Snapshot)", tempCelsius)
            },
            style = TabularNumberStyle,
            color = HeritagePalette.IvoryPrimary,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.10f))
                .clickable(onClick = onDismiss),
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Dismiss",
                tint = HeritagePalette.SageSecondary,
                modifier = Modifier.size(11.dp),
            )
        }
    }
}

@Composable
private fun LanguageSegment(text: String, selected: Boolean) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(HeritageDimens.PillRadius))
            .background(if (selected) HeritagePalette.IvoryPrimary else Color.Transparent)
            .padding(horizontal = 7.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            color = if (selected) HeritagePalette.ObsidianInk else HeritagePalette.SageSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun CompactEraStoryCard(
    monument: Monument,
    viewMode: HeritageViewMode,
    selectedYear: Int,
    selectedEra: TimelineEra,
    language: AppLanguage,
    onOpenDetail: () -> Unit,
    onPlayAudio: () -> Unit,
) {
    val isBeforeFounding = !monument.existedByYear(selectedYear)
    val epoch = remember(selectedYear) { HistoricalTimeline.epochForYear(selectedYear) }
    val eraEntry = monument.timelineFor(selectedEra)
    val visualState = remember(monument.id, selectedYear) { monument.visualStateForYear(selectedYear) }
    val visualProfile = remember(selectedYear) { TemporalImageProcessor.profileForYear(selectedYear) }

    val subtitleBadge = when {
        isBeforeFounding -> if (language == AppLanguage.VI) {
            "Trước khi dựng (${HistoricalTimeline.formatYear(monument.foundingYear, language)})"
        } else {
            "Pre-construction (${HistoricalTimeline.formatYear(monument.foundingYear, language)})"
        }
        viewMode == HeritageViewMode.RECONSTRUCTION_3D ->
            monument.reconstructionTargetName(language)
                ?: if (language == AppLanguage.VI) "Không gian Phục dựng 3D" else "3D Reconstruction Stage"
        visualState?.isAuthenticArchivalPlate == true ->
            "${visualState.confidenceLevel.badgeLabel(language)} · ${visualState.captureYearLabel}"
        else -> visualProfile.badgeLabel(language)
    }

    val headlineText = when {
        isBeforeFounding -> epoch.preFoundingLandscape(language)
        visualState?.isAuthenticArchivalPlate == true && viewMode == HeritageViewMode.PHOTO_TIME_TRAVEL ->
            visualState.structuralChangeNote(language)
        eraEntry != null -> eraEntry.title(language)
        else -> monument.name(language)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HeritageDimens.CardRadius))
            .background(HeritagePalette.GlassSurface)
            .border(HeritageDimens.HairlineWidth, HeritagePalette.HairlineBorder, RoundedCornerShape(HeritageDimens.CardRadius))
            .clickable(onClick = onOpenDetail)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.weight(1f),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                        .background(HeritagePalette.HeritageGoldTint)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = HistoricalTimeline.formatYear(selectedYear, language),
                        style = TabularNumberStyle,
                        color = HeritagePalette.HeritageGold,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = subtitleBadge,
                    color = if (visualState?.isAuthenticArchivalPlate == true && viewMode == HeritageViewMode.PHOTO_TIME_TRAVEL) {
                        HeritagePalette.VerifiedJade
                    } else {
                        HeritagePalette.SageSecondary
                    },
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = HeritagePalette.MutedMeta,
                    modifier = Modifier.size(13.dp),
                )
            }

            Text(
                text = headlineText,
                color = HeritagePalette.IvoryPrimary,
                fontSize = 12.5.sp,
                lineHeight = 17.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(HeritagePalette.ControlPill)
                .border(HeritageDimens.HairlineWidth, HeritagePalette.HairlineBorder, CircleShape)
                .clickable(onClick = onPlayAudio),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                contentDescription = "Play Audio Guide",
                tint = HeritagePalette.HeritageGold,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun HistoricalEraDetailDialog(
    monument: Monument,
    selectedYear: Int,
    selectedEra: TimelineEra,
    language: AppLanguage,
    onPlayNarration: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isBeforeFounding = !monument.existedByYear(selectedYear)
    val epoch = remember(selectedYear) { HistoricalTimeline.epochForYear(selectedYear) }
    val eraEntry = monument.timelineFor(selectedEra)
    val visualState = remember(monument.id, selectedYear) { monument.visualStateForYear(selectedYear) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 24.dp)
                .clip(RoundedCornerShape(HeritageDimens.SheetTopRadius))
                .background(HeritagePalette.GlassSheet)
                .border(
                    HeritageDimens.HairlineWidth,
                    HeritagePalette.HairlineBorderStrong,
                    RoundedCornerShape(HeritageDimens.SheetTopRadius),
                )
                .padding(18.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                        .background(HeritagePalette.HeritageGoldTint)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "${monument.shortName(language)} · ${HistoricalTimeline.formatYear(selectedYear, language)}",
                        style = TabularNumberStyle,
                        color = HeritagePalette.HeritageGold,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(HeritagePalette.ControlPill)
                        .clickable(onClick = onDismiss),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = HeritagePalette.IvoryPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            if (monument.locationNote(language).isNotBlank()) {
                Text(
                    text = "${monument.preservationStatus.label(language)} · ${monument.locationNote(language)}",
                    color = HeritagePalette.VerifiedJade,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Text(
                text = if (isBeforeFounding) {
                    epoch.epochName(language)
                } else {
                    eraEntry?.title(language) ?: monument.name(language)
                },
                color = HeritagePalette.IvoryPrimary,
                fontSize = 18.sp,
                lineHeight = 25.sp,
                fontWeight = FontWeight.Bold,
            )

            Text(
                text = if (isBeforeFounding) {
                    epoch.preFoundingLandscape(language)
                } else {
                    eraEntry?.description(language) ?: monument.summary(language)
                },
                color = HeritagePalette.IvoryPrimary.copy(alpha = 0.88f),
                fontSize = 13.5.sp,
                lineHeight = 21.sp,
            )

            if (visualState?.isAuthenticArchivalPlate == true) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(HeritagePalette.VerifiedJadeTint.copy(alpha = 0.25f))
                        .border(HeritageDimens.HairlineWidth, HeritagePalette.VerifiedJade.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                ) {
                    Text(
                        text = "${visualState.confidenceLevel.badgeLabel(language)} · ${visualState.captureYearLabel}",
                        color = HeritagePalette.VerifiedJade,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = visualState.structuralChangeNote(language),
                        color = HeritagePalette.IvoryPrimary.copy(alpha = 0.90f),
                        fontSize = 12.sp,
                        lineHeight = 17.5.sp,
                    )
                    Text(
                        text = "${visualState.sourceOrg} · ${visualState.license}",
                        color = HeritagePalette.SageSecondary,
                        fontSize = 10.5.sp,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(HeritagePalette.ElevatedCard)
                    .border(HeritageDimens.HairlineWidth, HeritagePalette.HairlineBorder, RoundedCornerShape(14.dp))
                    .padding(12.dp),
            ) {
                Text(
                    text = monument.summary(language),
                    color = HeritagePalette.SageSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                        .background(HeritagePalette.IvoryPrimary)
                        .clickable(onClick = onPlayNarration)
                        .padding(vertical = 12.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = HeritagePalette.ObsidianInk,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (language == AppLanguage.VI) "Nghe thuyết minh" else "Listen to Guide",
                        color = HeritagePalette.ObsidianInk,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                        .background(HeritagePalette.ControlPill)
                        .clickable(onClick = onDismiss)
                        .padding(vertical = 12.dp, horizontal = 18.dp),
                ) {
                    Text(
                        text = if (language == AppLanguage.VI) "Đóng" else "Close",
                        color = HeritagePalette.IvoryPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun IdleOnboardingPill(
    language: AppLanguage,
    onStartScan: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HeritageDimens.CardRadius))
            .background(HeritagePalette.GlassSurface)
            .border(HeritageDimens.HairlineWidth, HeritagePalette.HairlineBorder, RoundedCornerShape(HeritageDimens.CardRadius))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (language == AppLanguage.VI) "Khám phá Di Sản Việt Nam" else "Explore Vietnam Heritage",
                color = HeritagePalette.IvoryPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (language == AppLanguage.VI) {
                    "Hướng camera vào di tích hoặc chạm Quét để du hành thời gian."
                } else {
                    "Point at a landmark or tap Scan to begin time-travel."
                },
                color = HeritagePalette.SageSecondary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                .background(HeritagePalette.IvoryPrimary)
                .clickable(onClick = onStartScan)
                .padding(horizontal = 14.dp, vertical = 9.dp),
        ) {
            Text(
                text = if (language == AppLanguage.VI) "Quét ngay" else "Scan",
                color = HeritagePalette.ObsidianInk,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun MinimalistScanReticle(
    language: AppLanguage,
    isScanning: Boolean,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "scanBeam")
    val beamProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "beamY",
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(modifier = Modifier.size(236.dp)) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = 2.5.dp.toPx()
                val len = 28.dp.toPx()
                val color = HeritagePalette.HeritageGold
                val w = size.width
                val h = size.height

                drawLine(color, Offset(0f, 0f), Offset(len, 0f), stroke, StrokeCap.Round)
                drawLine(color, Offset(0f, 0f), Offset(0f, len), stroke, StrokeCap.Round)
                drawLine(color, Offset(w, 0f), Offset(w - len, 0f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w, 0f), Offset(w, len), stroke, StrokeCap.Round)
                drawLine(color, Offset(0f, h), Offset(len, h), stroke, StrokeCap.Round)
                drawLine(color, Offset(0f, h), Offset(0f, h - len), stroke, StrokeCap.Round)
                drawLine(color, Offset(w, h), Offset(w - len, h), stroke, StrokeCap.Round)
                drawLine(color, Offset(w, h), Offset(w, h - len), stroke, StrokeCap.Round)
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .height(2.dp)
                    .graphicsLayer {
                        translationY = 18.dp.toPx() + beamProgress * (200.dp.toPx())
                    }
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                HeritagePalette.VerifiedJade,
                                HeritagePalette.HeritageGold,
                                HeritagePalette.VerifiedJade,
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(HeritageDimens.PillRadius))
                .background(HeritagePalette.GlassSurface)
                .border(HeritageDimens.HairlineWidth, HeritagePalette.HairlineBorder, RoundedCornerShape(HeritageDimens.PillRadius))
                .padding(horizontal = 14.dp, vertical = 7.dp),
        ) {
            Text(
                text = if (isScanning) {
                    if (language == AppLanguage.VI) "Đang nhận diện di tích…" else "Identifying landmark…"
                } else {
                    if (language == AppLanguage.VI) "Đưa di tích vào khung hình" else "Align landmark inside frame"
                },
                color = HeritagePalette.IvoryPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun FloatingNavigationPillDock(
    language: AppLanguage,
    isScanActive: Boolean,
    isRadarActive: Boolean,
    isAskActive: Boolean,
    onScanClick: () -> Unit,
    onRadarClick: () -> Unit,
    onAskClick: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HeritageDimens.PillRadius))
            .background(HeritagePalette.GlassSurfaceStrong)
            .border(HeritageDimens.HairlineWidth, HeritagePalette.HairlineBorderStrong, RoundedCornerShape(HeritageDimens.PillRadius))
            .padding(5.dp),
    ) {
        FloatingDockTab(
            icon = Icons.Rounded.CenterFocusStrong,
            label = if (language == AppLanguage.VI) "Quét" else "Scan",
            selected = isScanActive,
            onClick = onScanClick,
            modifier = Modifier.weight(1f),
        )
        FloatingDockTab(
            icon = Icons.Rounded.Explore,
            label = "Radar",
            selected = isRadarActive,
            onClick = onRadarClick,
            modifier = Modifier.weight(1f),
        )
        FloatingDockTab(
            icon = Icons.Rounded.AutoAwesome,
            label = if (language == AppLanguage.VI) "Hỏi đáp" else "Ask",
            selected = isAskActive,
            onClick = onAskClick,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun FloatingDockTab(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(HeritageDimens.PillRadius))
            .background(if (selected) HeritagePalette.IvoryPrimary else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) HeritagePalette.ObsidianInk else HeritagePalette.SageSecondary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = if (selected) HeritagePalette.ObsidianInk else HeritagePalette.IvoryPrimary,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
