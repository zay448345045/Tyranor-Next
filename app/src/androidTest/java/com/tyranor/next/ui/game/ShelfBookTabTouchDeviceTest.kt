package com.tyranor.next.ui.game

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun secondFingerOnOppositePageCancelsTheCoverSwipe() {
        lateinit var motion: ShelfBookMotion
        compose.setContent {
            val scope = rememberCoroutineScope()
            motion = remember(scope) { ShelfBookMotion(scope, true, ShelfBookStage(), "book", false) { true } }
            val pages = remember(scope) { ShelfBookPages(scope, enhanced = true) { true } }
            val frame = remember { shelfBookFrame(600.dp, 420.dp, 0.dp, 0.dp, tablet = true) }
            val morph = remember(scope, frame) { ShelfBookLayoutMorph(scope, enhanced = true, frame) }
            val pointers = remember { ShelfBookSwipePointers() }
            val pageWidth = rememberUpdatedState(with(LocalDensity.current) { 120.dp.toPx() })
            Box(Modifier.size(240.dp, 160.dp).testTag("spread").trackShelfBookSwipePointers(pointers)) {
                Box(
                    Modifier.align(Alignment.CenterEnd).fillMaxWidth(0.5f).fillMaxHeight()
                        .shelfBookSwipe(motion, pages, morph, ShelfBookSwipeRegion.SpreadRight, pageWidth, pointers),
                )
            }
        }
        val spread = compose.onNodeWithTag("spread")
        spread.performTouchInput {
            down(0, Offset(width * 0.55f, centerY))
            down(1, Offset(width * 0.25f, centerY))
            up(1)
            moveTo(0, Offset(width * 0.9f, centerY))
            up(0)
        }
        compose.runOnIdle { assertFalse(motion.closing) }

        spread.performTouchInput {
            down(0, Offset(width * 0.55f, centerY))
            moveTo(0, Offset(width * 0.9f, centerY))
        }
        compose.runOnIdle { assertTrue(motion.cover.value < 0.62f) }
        spread.performTouchInput { down(1, Offset(width * 0.25f, centerY)) }
        compose.waitUntil(timeoutMillis = 3_000) { motion.cover.value == 1f }
        spread.performTouchInput {
            up(0)
            up(1)
        }
        compose.runOnIdle { assertFalse(motion.closing) }

        spread.performTouchInput {
            down(0, Offset(width * 0.55f, centerY))
            moveTo(0, Offset(width * 0.9f, centerY))
            up(0)
        }
        compose.runOnIdle { assertTrue(motion.closing) }
    }

    @Test
    fun singlePageCloseTapsIgnoreMultiTouchUntilTheNextGesture() {
        lateinit var motion: ShelfBookMotion
        val closeTaps = mutableListOf<String>()
        compose.setContent {
            val scope = rememberCoroutineScope()
            motion = remember(scope) { ShelfBookMotion(scope, true, ShelfBookStage(), "book", false) { true } }
            val pages = remember(scope) { ShelfBookPages(scope, enhanced = true) { true } }
            val frame = remember { shelfBookFrame(240.dp, 420.dp, 0.dp, 0.dp) }
            val morph = remember(scope, frame) { ShelfBookLayoutMorph(scope, enhanced = true, frame) }
            val pointers = remember { ShelfBookSwipePointers() }
            val tabs = remember(scope) { ShelfBookTabMotion(scope, enhanced = true, initial = ShelfBookTab.Contents) }
            val pageWidth = rememberUpdatedState(with(LocalDensity.current) { 120.dp.toPx() })
            Box(
                Modifier.size(240.dp, 160.dp).testTag("single-page")
                    .trackShelfBookSwipePointers(pointers)
                    .pointerInput(pointers) {
                        detectShelfBookSinglePointerTap(pointers) { closeTaps += "outside" }
                    },
            ) {
                Box(
                    Modifier.offset(x = 96.dp).width(24.dp).fillMaxHeight()
                        .pointerInput(pointers, motion, morph) {
                            detectShelfBookSinglePointerTap(pointers) {
                                if (motion.isCoverInsideVisible(morph)) closeTaps += "left board"
                            }
                        },
                )
                Box(
                    Modifier.align(Alignment.CenterEnd).fillMaxWidth(0.5f).fillMaxHeight()
                        .shelfBookSwipe(motion, pages, morph, ShelfBookSwipeRegion.Single, pageWidth, pointers, tabs)
                        .pointerInput(Unit) { detectTapGestures {} },
                )
            }
        }
        val book = compose.onNodeWithTag("single-page")

        // Start the root tap recognizer before the second finger arrives.
        book.performTouchInput {
            down(0, Offset(width * 0.1f, centerY))
            down(1, Offset(width * 0.2f, centerY))
            up(1)
            up(0)
        }
        compose.runOnIdle { assertTrue(closeTaps.isEmpty()) }

        for ((targetX, target) in listOf(0.45f to "left board", 0.2f to "outside")) {
            book.performTouchInput {
                down(0, Offset(width * 0.55f, centerY))
                moveTo(0, Offset(width * 0.73f, centerY))
            }
            compose.runOnIdle {
                assertTrue(motion.cover.value in 0.6f..<1f)
                assertTrue(motion.isCoverInsideVisible())
            }
            book.performTouchInput {
                down(1, Offset(width * targetX, centerY))
                up(1)
                up(0)
            }
            compose.waitUntil(timeoutMillis = 3_000) { motion.cover.value == 1f }
            compose.runOnIdle {
                assertFalse(motion.closing)
                assertTrue(closeTaps.isEmpty())
            }

            book.performTouchInput { click(Offset(width * targetX, centerY)) }
            compose.runOnIdle {
                assertEquals(listOf(target), closeTaps)
                closeTaps.clear()
            }
        }
    }
}
