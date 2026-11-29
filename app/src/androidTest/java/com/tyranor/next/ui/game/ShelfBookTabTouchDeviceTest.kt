package com.tyranor.next.ui.game

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ShelfBookTabTouchDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun reversalKeepsOutgoingInkAboveIncomingTabButSendsTouchToIncomingTab() {
        lateinit var motion: ShelfBookTabMotion
        val clicks = mutableListOf<ShelfBookTab>()
        compose.setContent {
            val scope = rememberCoroutineScope {
                // Hold the overlap in place while Compose still processes layout, drawing and input.
                object : MonotonicFrameClock {
                    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = awaitCancellation()
                }
            }
            motion = remember(scope) { ShelfBookTabMotion(scope, enhanced = true, initial = ShelfBookTab.About) }
            Box(Modifier.size(160.dp).testTag("book-tabs")) {
                ShelfBookTabSwitchStack(compact = false, motion = motion) { layer ->
                    val color = if (layer.tab == ShelfBookTab.About) Color.Red else Color.Blue
                    Box(Modifier.fillMaxSize().background(color).clickable { clicks += layer.tab })
                }
            }
        }
        compose.runOnIdle {
            motion.switchTo(ShelfBookTab.Guide, animate = true)
            motion.layers.last().apply {
                opacity = 1f
                offset = 0.dp
            }
            motion.switchTo(ShelfBookTab.About, animate = true)
        }
        val frame = compose.onNodeWithTag("book-tabs")
        val pixels = frame.captureToImage().toPixelMap()
        val middle = pixels[pixels.width / 2, pixels.height / 2]
        assertTrue("Outgoing blue ink should still draw over the incoming red layer", middle.blue > middle.red)
        frame.performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(ShelfBookTab.About), clicks) }
    }
}
