package com.tyranor.next.ui.common

import android.app.UiAutomation
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.view.Display
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.view.WindowCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tyranor.next.MainActivity
import com.tyranor.next.core.settings.AppSettingsStore
import com.tyranor.next.core.settings.AppearanceStyle
import com.tyranor.next.theme.AppThemeColors
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainSystemBarsDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun darkThemeKeepsLightStatusBarIconsAfterConfigurationChange() {
        MotionDeviceAcceptance.require(enhanced = null)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val originalStyle = AppSettingsStore.getAppearanceStyle(context)
        val originalMode = AppSettingsStore.getThemeMode(context)
        val display = requireNotNull(context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
        val settings = context.contentResolver
        val originalRotation = Settings.System.getInt(settings, Settings.System.USER_ROTATION, display.rotation)
        val autoRotate = Settings.System.getInt(settings, Settings.System.ACCELEROMETER_ROTATION, 0) != 0
        // Rotation does not need an accessibility service. Keep one connection for the test.
        val automation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_USE_ACCESSIBILITY)
        } else {
            instrumentation.uiAutomation
        }

        fun setTheme(style: AppearanceStyle, mode: String) = instrumentation.runOnMainSync {
            AppSettingsStore.setAppearanceStyle(context, style)
            AppSettingsStore.setThemeMode(context, mode)
            AppThemeColors.refresh(context)
        }

        try {
            setTheme(AppearanceStyle.DEFAULT, AppSettingsStore.THEME_MODE_LIGHT)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                awaitStatusBarAppearance(scenario, darkIcons = true, stage = "Initial light theme")
                setTheme(AppearanceStyle.DEFAULT, AppSettingsStore.THEME_MODE_DARK)
                awaitStatusBarAppearance(scenario, darkIcons = false, stage = "Before configuration change")

                try {
                    rotateInPlace(scenario, automation, (display.rotation + 1) % 4)
                    awaitStatusBarAppearance(scenario, darkIcons = false, stage = "After rotation")
                } finally {
                    try {
                        assertTrue("Restore the original user rotation", automation.setRotation(originalRotation))
                    } finally {
                        if (autoRotate) {
                            assertTrue("Restore automatic rotation", automation.setRotation(UiAutomation.ROTATION_UNFREEZE))
                        }
                    }
                }
            }
        } finally {
            setTheme(originalStyle, originalMode)
        }
    }

    private fun rotateInPlace(scenario: ActivityScenario<MainActivity>, automation: UiAutomation, rotation: Int) {
        lateinit var originalActivity: MainActivity
        var toLandscape = false
        scenario.onActivity { activity ->
            originalActivity = activity
            toLandscape = activity.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        }
        assertTrue("Rotate the display", automation.setRotation(rotation))
        val expected = if (toLandscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        compose.waitUntil(conditionDescription = "Original Activity relayouts after rotation", timeoutMillis = 10_000) {
            var relaidOut = false
            scenario.onActivity { activity ->
                assertSame("Orientation should change in the existing Activity", originalActivity, activity)
                val decor = activity.window.decorView
                val correctDimensions = if (toLandscape) decor.width > decor.height else decor.height > decor.width
                relaidOut = activity.resources.configuration.orientation == expected && correctDimensions
            }
            relaidOut
        }
    }

    private fun awaitStatusBarAppearance(
        scenario: ActivityScenario<MainActivity>,
        darkIcons: Boolean,
        stage: String,
    ) {
        compose.waitUntil(conditionDescription = "$stage uses the expected status bar icons", timeoutMillis = 5_000) {
            var matches = false
            scenario.onActivity { activity ->
                val window = activity.window
                matches = WindowCompat.getInsetsController(window, window.decorView)
                    .isAppearanceLightStatusBars == darkIcons
            }
            matches
        }
    }
}
