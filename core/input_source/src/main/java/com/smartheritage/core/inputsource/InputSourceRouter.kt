package com.smartheritage.core.inputsource

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Holds runtime QDC launch configuration (injected by MainActivity from ADB Intent Extras)
 * and routes cleanly between [LiveHardwareSource] and [QdcReplaySource].
 */
@Singleton
class InputSourceRouter @Inject constructor(
    val liveSource: LiveHardwareSource,
    val qdcReplaySource: QdcReplaySource,
) {
    private val _launchConfig = MutableStateFlow(QdcLaunchConfig())
    val launchConfig: StateFlow<QdcLaunchConfig> = _launchConfig.asStateFlow()

    val activeSource: FrameAndSensorSource
        get() = if (_launchConfig.value.qdcMode) qdcReplaySource else liveSource

    fun applyLaunchConfig(config: QdcLaunchConfig) {
        stopAll()
        _launchConfig.value = config
        activeSource.start(config.feedName)
    }

    fun switchReplayFeed(feedName: String) {
        val current = _launchConfig.value
        val updated = current.copy(qdcMode = true, feedName = feedName)
        applyLaunchConfig(updated)
    }

    fun stopAll() {
        liveSource.stop()
        qdcReplaySource.stop()
    }
}
