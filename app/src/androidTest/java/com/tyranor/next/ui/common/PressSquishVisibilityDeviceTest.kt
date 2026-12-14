package com.tyranor.next.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.tyranor.next.ui.common.motion.LocalPageReleaseNeedsFrame
import com.tyranor.next.ui.common.motion.PageTransitions
import com.tyranor.next.ui.common.motion.ProvideSceneVisibility
import com.tyranor.next.ui.common.motion.pressSquishGroup
import com.tyranor.next.ui.common.motion.skipDrawWhenHidden
import com.tyranor.next.ui.common.page.AppPage
import com.tyranor.next.ui.common.page.PageStackHostState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

class PressSquishVisibilityDeviceTest {
    private val durationScale = object : MotionDurationScale {
        override var scaleFactor by mutableFloatStateOf(1f)
    }

    @get:Rule val compose = createComposeRule(effectContext = durationScale)

    @Test
    fun coveredCardMatchesUninterruptedReleaseOnReturn() {
        MotionDeviceAcceptance.require()
        var visible by mutableStateOf(true)
        var generation by mutableIntStateOf(0)
        val sceneVisible = { visible }
        compose.setContent {
            Box(Modifier.fillMaxSize().skipDrawWhenHidden(sceneVisible), contentAlignment = Alignment.Center) {
                ProvideSceneVisibility(sceneVisible) {
                    CompositionLocalProvider(LocalPageReleaseNeedsFrame provides sceneVisible) {
                        key(generation) {
                            Box(Modifier.pressSquishGroup().clickable {}.size(240.dp, 56.dp)) {
                                Box(Modifier.matchParentSize().testTag("entryCard"))
                            }
                        }
                    }
                }
            }
        }
        val card = compose.onNodeWithTag("entryCard", useUnmergedTree = true)
        val originalWidth = card.fetchSemanticsNode().boundsInRoot.width
        compose.mainClock.autoAdvance = false

        fun widthsOnReturn(hideDuringRelease: Boolean, coveredDurationScale: Float = 1f): List<Float> {
            compose.runOnIdle {
                visible = true
                generation++
            }
            compose.mainClock.advanceTimeByFrame()
            card.performTouchInput {
                down(center)
                advanceEventTime(64)
                up()
            }
            compose.mainClock.advanceTimeBy(432)
            if (hideDuringRelease) compose.runOnIdle { visible = false }
            compose.mainClock.advanceTimeBy(32)
            compose.runOnIdle { durationScale.scaleFactor = coveredDurationScale }
            compose.mainClock.advanceTimeBy(80)
            compose.runOnIdle { durationScale.scaleFactor = 1f }
            compose.mainClock.advanceTimeBy(32)
            if (hideDuringRelease) compose.runOnIdle { visible = true }
            return List(4) {
                compose.mainClock.advanceTimeByFrame()
                card.fetchSemanticsNode().boundsInRoot.width
            }
        }

        val uninterrupted = widthsOnReturn(hideDuringRelease = false)
        val covered = widthsOnReturn(hideDuringRelease = true)
        assertTrue("Reference must still be rebounding", uninterrupted.any { abs(it - originalWidth) > 0.05f })
        uninterrupted.zip(covered).forEachIndexed { index, (expected, actual) ->
            assertEquals("Revealed frame $index", expected, actual, 0.05f)
        }
        for (scale in listOf(0f, 0.25f)) {
            // At either scale the original release reaches its target while covered, even if the scale is restored.
            widthsOnReturn(hideDuringRelease = true, coveredDurationScale = scale).forEachIndexed { index, width ->
                assertEquals("Revealed frame $index after scale $scale", originalWidth, width, 0.05f)
            }
        }
    }

    @Test
    fun sameWindowHostOnlyLetsBaseReleaseWaitAfterAnAnimatedPush() {
        MotionDeviceAcceptance.require()
        var transitionScale = 0f
        lateinit var host: PageStackHostState
        compose.setContent {
            val holder = rememberSaveableStateHolder()
            val stack = remember(holder) {
                PageStackHostState(holder, { transitionScale }, Lifecycle.State.RESUMED)
            }
            SideEffect { host = stack }
            DisposableEffect(stack) {
                onDispose { stack.release() }
            }
        }

        compose.runOnIdle {
            assertTrue(host.push(AppPage.About))
            PageTransitions.notifyPushStarted()
            assertFalse(host.baseDrawing)
            assertTrue(host.baseReleaseNeedsFrame)
            assertTrue(host.onBackPressed())

            transitionScale = 0.1f
            assertTrue(host.push(AppPage.About))
            PageTransitions.notifyPushStarted()
            assertTrue(host.baseReleaseNeedsFrame)
        }
        compose.waitUntil(timeoutMillis = 3_000) { !host.baseDrawing }
        compose.runOnIdle {
            assertFalse(host.baseReleaseNeedsFrame)
            assertTrue(host.onBackPressed())
            assertTrue(host.baseReleaseNeedsFrame)
        }
        compose.waitUntil(timeoutMillis = 3_000) { !host.sliding }
        compose.runOnIdle {
            assertTrue(host.push(AppPage.About))
            PageTransitions.notifyPushStarted()
        }
        compose.waitUntil(timeoutMillis = 3_000) { !host.baseDrawing }
        compose.runOnIdle {
            assertFalse(host.baseReleaseNeedsFrame)
            host.onParentLifecycle(Lifecycle.State.STARTED)
            assertTrue(host.baseReleaseNeedsFrame)
        }
    }
}
