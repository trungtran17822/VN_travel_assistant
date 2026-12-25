package com.smartheritage.feature.cameraar

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Radar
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartheritage.core.citypack.model.AppLanguage
import com.smartheritage.core.orchestrator.SystemState
import com.smartheritage.feature.cameraar.components.FullScreenCameraFeed
import com.smartheritage.feature.cameraar.components.QvicTelemetryHud
import com.smartheritage.feature.cameraar.components.RadarFoodFunBottomSheet
import com.smartheritage.feature.cameraar.components.TimelineSlider
import com.smartheritage.feature.timelensar.TimeLensArViewport

private val HeritageForest = Color(0xFF0A2920)
private val HeritageGlass = Color(0xCC0A2920)
private val HeritageMint = Color(0xFF6EE7B7)
private val HeritageGold = Color(0xFFD8B36A)

/**
 * Single full-screen main screen of SmartHeritageKit.
 *
 * Layout:
 *  - Full-screen live CameraX/Camera2 stream (or QDC replay feed) + Filament TimeLens AR Viewport
 *  - Top-Left  : Locked Heritage Badge + "100% OFFLINE" pill (triple-tap toggles QvicTelemetryHud)
 *  - Top-Right : Quick VI / EN language toggle switch
 *  - Bottom    : Frosted-glass deep forest dock (#0A2920) containing:
 *      * TimelineSlider (1880, 1925, 1975, Hiện tại) when in EXPLORE state
 *      * 3 Action buttons: Quét di tích, Radar Ăn-Chơi, Micro Hỏi đáp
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

    // Triple-tap detector on top-left Heritage Badge (3 taps within 700ms window)
    var tapCount by remember { mutableIntStateOf(0) }
    var lastTapMs by remember { mutableLongStateOf(0L) }

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. Full-screen Camera / QDC Replay background stream
        FullScreenCameraFeed(
            isQdcReplayMode = state.isQdcReplayMode,
            hasCameraPermission = hasCameraPermission,
            targetFps = state.telemetry.targetArFps,
            latestFrame = state.latestFrame,
            liveHardwareSource = viewModel.inputSourceRouter.liveSource,
            modifier = Modifier.fillMaxSize(),
        )

        // 2. TimeLens AR 3D Filament / Historical Comparison / Depth Occlusion Viewport
        TimeLensArViewport(
            monument = state.lockedMonument,
            selectedEra = state.selectedEra,
            activeLod = state.telemetry.activeLod,
            glbModelFile = state.activeGlbFile,
            sensorPose = state.sensorPose,
            depthMapFrame = state.depthMapFrame,
            depthOcclusionPreview = state.depthOcclusionPreview,
            snapshotArMode = state.telemetry.snapshotArMode,
            frozenBackdropFrame = state.frozenSnapshotFrame,
            language = state.language,
            isActive = state.telemetry.state == SystemState.EXPLORE ||
                state.telemetry.state == SystemState.INTERACT,
            onTouchOrbitDelta = viewModel::onTouchOrbitDelta,
            onGpuVramReleased = viewModel::onGpuVramReleasedByFilament,
            modifier = Modifier.fillMaxSize(),
        )

        // 3. Scanning viewfinder frame when in SCAN state
        AnimatedVisibility(
            visible = state.telemetry.state == SystemState.SCAN,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(230.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .border(2.dp, HeritageMint, RoundedCornerShape(24.dp))
                    .background(HeritageForest.copy(alpha = 0.25f)),
            ) {
                Text(
                    text = if (state.language == AppLanguage.VI) {
                        "Đang nhận diện di tích trên NPU..."
                    } else {
                        "Scanning monument on Hexagon NPU..."
                    },
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // 4. Top Bar: Top-Left Heritage Lock Badge (+ 100% OFFLINE) & Top-Right VI/EN Toggle
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            // Top-Left Badge (Triple-tap toggles QvicTelemetryHud)
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(16.dp))
                    .background(HeritageGlass)
                    .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(16.dp))
                    .clickable {
                        val now = System.currentTimeMillis()
                        tapCount = if (now - lastTapMs <= 700L) tapCount + 1 else 1
                        lastTapMs = now
                        if (tapCount >= 3) {
                            tapCount = 0
                            viewModel.toggleTelemetryHud()
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (state.lockedMonument != null) HeritageMint else HeritageGold),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = state.lockedMonument?.shortName(state.language)
                            ?: if (state.language == AppLanguage.VI) "Chưa khóa di tích" else "No Monument Locked",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "100% OFFLINE",
                        color = HeritageForest,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                    Text(
                        text = state.telemetry.state.name,
                        color = HeritageMint,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.width(10.dp))

            // Top-Right Quick Language Switch (VI / EN)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(HeritageGlass)
                    .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(20.dp))
                    .clickable { viewModel.toggleLanguage() }
                    .padding(3.dp),
            ) {
                LanguagePill("VI", state.language == AppLanguage.VI)
                LanguagePill("EN", state.language == AppLanguage.EN)
            }
        }

        // 5. QvicTelemetryHud (visible on triple-tap or ADB `--ez show_hud true`)
        AnimatedVisibility(
            visible = state.showTelemetryHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(top = 74.dp, start = 14.dp, end = 14.dp),
        ) {
            QvicTelemetryHud(
                telemetry = state.telemetry,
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
            )
        }

        // 6. Voice Q&A Offline Overlay when in INTERACT state (AR throttled to 15-20 fps)
        AnimatedVisibility(
            visible = state.telemetry.state == SystemState.INTERACT,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 112.dp, start = 14.dp, end = 14.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(HeritageForest.copy(alpha = 0.90f))
                    .border(1.dp, HeritageMint.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                    .padding(14.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (state.language == AppLanguage.VI) {
                            "Trợ lý Song ngữ Offline (${state.voiceGuideState.activeTtsEngine})"
                        } else {
                            "Bilingual Voice Guide (${state.voiceGuideState.activeTtsEngine})"
                        },
                        color = HeritageMint,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "AR ${state.telemetry.targetArFps} FPS",
                        color = HeritageGold,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val dspTag = buildString {
                        append(if (state.voiceGuideState.noiseSuppressorActive) "NS:ON" else "NS:READY")
                        append(" • ")
                        append(if (state.voiceGuideState.aecActive) "AEC:ON" else "AEC:READY")
                    }
                    Text(
                        text = "$dspTag • ${state.voiceGuideState.activeLlmBackend}",
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (state.voiceGuideState.isRecording) Color(0xFFDC2626) else HeritageMint)
                            .clickable { viewModel.toggleMicCaptureInsideInteract() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = if (state.voiceGuideState.isRecording) {
                                if (state.language == AppLanguage.VI) "Dừng & Trả lời" else "Stop & Answer"
                            } else {
                                if (state.language == AppLanguage.VI) "Ghi âm hỏi" else "Speak Now"
                            },
                            color = if (state.voiceGuideState.isRecording) Color.White else HeritageForest,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = state.voiceAnswerText,
                    color = Color.White,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    state.availableFaqs.firstOrNull()?.let { faq ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.14f))
                                .clickable { viewModel.askOfflineFaq(faq) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = faq.question(state.language),
                                color = Color.White,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White)
                            .clickable { viewModel.askOfflineFoodRecommendation() }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = if (state.language == AppLanguage.VI) "Ăn gì gần đây?" else "Best food nearby?",
                            color = HeritageForest,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        // 7. Bottom Frosted-Glass Edge Dock (Deep Forest #0A2920 + Crisp White)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(HeritageGlass)
                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(22.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            // TimelineSlider visible specifically when in EXPLORE state
            AnimatedVisibility(visible = state.telemetry.state == SystemState.EXPLORE) {
                Column {
                    TimelineSlider(
                        selectedEra = state.selectedEra,
                        language = state.language,
                        onEraSelected = viewModel::selectEra,
                        autoNarrationEnabled = state.voiceGuideState.isAutoNarrationEnabled,
                        isSpeaking = state.voiceGuideState.isSpeaking,
                        onToggleAutoNarration = viewModel::toggleAutoTimelineNarration,
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }

            // 3 Primary Action Buttons
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                DockActionButton(
                    icon = Icons.Rounded.CenterFocusStrong,
                    label = if (state.language == AppLanguage.VI) "Quét di tích" else "Scan Heritage",
                    active = state.telemetry.state == SystemState.SCAN,
                    onClick = { viewModel.triggerScanFlow() },
                    modifier = Modifier.weight(1f),
                )
                DockActionButton(
                    icon = Icons.Rounded.Radar,
                    label = if (state.language == AppLanguage.VI) "Radar Ăn-Chơi" else "Food & Fun",
                    active = state.isRadarSheetOpen,
                    onClick = { viewModel.toggleRadarSheet(true) },
                    modifier = Modifier.weight(1f),
                )
                DockActionButton(
                    icon = Icons.Rounded.Mic,
                    label = if (state.language == AppLanguage.VI) "Micro Hỏi đáp" else "Voice Q&A",
                    active = state.telemetry.state == SystemState.INTERACT,
                    onClick = { viewModel.toggleVoiceInteract() },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 8. Radar Ăn-Chơi Bottom Sheet (wired directly to OfflineGeoRagEngine)
        if (state.isRadarSheetOpen) {
            RadarFoodFunBottomSheet(
                result = state.geoRagResult,
                queryText = state.radarQueryText,
                selectedCategory = state.radarCategoryFilter,
                language = state.language,
                onQueryChange = viewModel::updateRadarSearch,
                onCategorySelected = viewModel::selectRadarCategory,
                onDismiss = { viewModel.toggleRadarSheet(false) },
            )
        }
    }
}

@Composable
private fun LanguagePill(text: String, selected: Boolean) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) Color.White else Color.Transparent)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = text,
            color = if (selected) HeritageForest else Color.White.copy(alpha = 0.78f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun DockActionButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Color.White else Color.White.copy(alpha = 0.12f))
            .border(
                width = 1.dp,
                color = if (active) Color.White else Color.White.copy(alpha = 0.22f),
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) HeritageForest else Color.White,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            color = if (active) HeritageForest else Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
