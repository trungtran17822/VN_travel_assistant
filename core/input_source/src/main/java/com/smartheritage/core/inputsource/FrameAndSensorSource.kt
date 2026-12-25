package com.smartheritage.core.inputsource

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Unified input boundary decoupling all downstream AI & AR pipelines from physical hardware.
 * Both [LiveHardwareSource] and [QdcReplaySource] feed identical [InputFrame], [SensorPose],
 * and [GpsFix] streams so Vision -> Depth -> Filament 3D -> Geo-RAG -> TTS always execute in full.
 */
interface FrameAndSensorSource {
    val frames: SharedFlow<InputFrame>
    val latestFrame: StateFlow<InputFrame?>
    val sensorPose: StateFlow<SensorPose>
    val gpsFix: StateFlow<GpsFix>
    val isReplayMode: Boolean
    val activeFeedName: String

    fun start(feedName: String = "dien_kinh_thien")
    fun stop()

    /**
     * Used on Qualcomm Device Cloud browser touchscreens (and in HOT SnapshotARMode)
     * to smoothly rotate the 3D scene via touch drag instead of physical handset rotation.
     */
    fun applyTouchOrbitDelta(deltaYawDeg: Float, deltaPitchDeg: Float)
}
