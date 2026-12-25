package com.smartheritage.kit

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.smartheritage.core.inputsource.InputSourceRouter
import com.smartheritage.core.inputsource.QdcLaunchConfig
import com.smartheritage.feature.cameraar.SmartHeritageScreen
import com.smartheritage.kit.ui.theme.SmartHeritageTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Single-Activity entry point for SmartHeritageKit.
 *
 * Supports automatic Qualcomm Device Cloud (QDC) testing via ADB Intent Extras:
 *   adb shell am start -n com.smartheritage.kit.debug/com.smartheritage.kit.MainActivity \
 *       --ez qdc_mode true --ez show_hud true --es feed_name "dien_kinh_thien"
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var inputSourceRouter: InputSourceRouter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        applyIntentExtras(intent)

        setContent {
            SmartHeritageTheme {
                SmartHeritageScreen()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntentExtras(intent)
    }

    private fun applyIntentExtras(launchIntent: Intent?) {
        val qdcMode = launchIntent?.getBooleanExtra(EXTRA_QDC_MODE, false) ?: false
        val showHud = launchIntent?.getBooleanExtra(EXTRA_SHOW_HUD, false) ?: false
        val feedName = launchIntent?.getStringExtra(EXTRA_FEED_NAME)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_FEED_NAME

        inputSourceRouter.applyLaunchConfig(
            QdcLaunchConfig(
                qdcMode = qdcMode,
                showHud = showHud,
                feedName = feedName,
            ),
        )
    }

    companion object {
        const val EXTRA_QDC_MODE = "qdc_mode"
        const val EXTRA_SHOW_HUD = "show_hud"
        const val EXTRA_FEED_NAME = "feed_name"
        const val DEFAULT_FEED_NAME = "dien_kinh_thien"
    }
}
