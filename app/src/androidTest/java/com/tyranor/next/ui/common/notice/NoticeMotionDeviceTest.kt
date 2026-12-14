package com.tyranor.next.ui.common.notice

import com.tyranor.next.ui.common.DialogActionRole
import com.tyranor.next.ui.common.DialogActionButton
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.tyranor.next.ui.common.AppAlertDialog
import com.tyranor.next.ui.common.MotionDeviceAcceptance
import com.tyranor.next.ui.common.motion.MotionMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class NoticeMotionDeviceTest {
    @get:Rule val compose = createComposeRule()

    private var previousMode: Boolean? = null
    private var scrimDismissals = 0

    @Before fun enableEnhancedMotion() {
        MotionDeviceAcceptance.require(enhanced = null)
        compose.runOnUiThread {
            previousMode = MotionMode.enhanced
        }
    }

    @After fun restoreMode() {
    }

    @Test fun releasingPointerHeldOnADoesNotDismissBButFreshTapDoes() {
        mount()
        show("Notice A", Toast.LENGTH_SHORT)
        text("Notice A").performTouchInput { down(center) }
        try {
            // A missed DOWN would also leave B untouched. Prove A actually received the press:
            // its 2s SHORT dwell uses main-looper uptime, independent of the Compose test clock.
            val pastShortDwell = CountDownLatch(1)
            Handler(Looper.getMainLooper()).postDelayed({ pastShortDwell.countDown() }, 2_100L)
            assertTrue("Main looper did not reach A's dwell deadline", pastShortDwell.await(10, TimeUnit.SECONDS))
            text("Notice A").assertIsDisplayed()

            show("Notice B")
            text("Notice B").assertIsDisplayed()
            text("Notice A").assertDoesNotExist()
        } finally {
            // The injector retains the pointer across calls on the same window. A's text node
            // no longer exists, so send only UP through the stable page root.
            compose.onNodeWithTag(PAGE).performTouchInput { up() }
        }
        text("Notice B").assertIsDisplayed().performTouchInput { click() }
        text("Notice B").assertDoesNotExist()
    }

    @Test fun outsideTapsReachControlsAndSameNoticeMovesFromPageToDialogAndBack() {
        mount()
        val notice = "Window handoff"
        val pageNotice = hasText(notice) and hasAnyAncestor(hasTestTag(PAGE))
        val dialogNotice = hasText(notice) and hasAnyAncestor(isDialog())
        show(notice)
        compose.onNode(pageNotice, useUnmergedTree = true).assertIsDisplayed()

        // Both controls are behind a full-window NoticeHost but outside its capsule.
        text(OPEN).performTouchInput { click() }
        compose.onNode(dialogNotice, useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText(notice, useUnmergedTree = true).assertCountEquals(1)
        text(CLOSE).performTouchInput { click() }

        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNode(pageNotice, useUnmergedTree = true).assertIsDisplayed().performTouchInput { click() }
        text(notice).assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, scrimDismissals) }
    }

    @Test fun tappingCapsuleAboveDialogScrimConsumesOnlyThatTap() {
        mount()
        text(OPEN).performTouchInput { click() }
        val dialog = compose.onNode(isDialog())
        dialog.assertExists()
        show("Dialog notice")
        text("Dialog notice").performTouchInput { click() }
        text("Dialog notice").assertDoesNotExist()
        text(CLOSE).assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, scrimDismissals) }

        // The same scrim must still respond away from the capsule and the bottom dialog card.
        dialog.performTouchInput { click(Offset(2f, 2f)) }
        dialog.assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, scrimDismissals) }
    }

    @Test fun longNoticeFitsNarrowHostWithLargeFont() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MaterialTheme {
                    Box(Modifier.width(300.dp).fillMaxHeight().testTag(PAGE)) {
                        NoticeHost(Modifier.matchParentSize())
                    }
                }
            }
        }
        val message = "A long error message with a path: " + "subfolder/".repeat(40) + "sample.png"
        show(message)

        val host = compose.onNodeWithTag(PAGE).fetchSemanticsNode().boundsInRoot
        val capsule = compose.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion),
            useUnmergedTree = true,
        ).fetchSemanticsNode().boundsInRoot
        assertTrue(capsule.left > host.left)
        assertTrue(capsule.right < host.right)

        val layouts = mutableListOf<TextLayoutResult>()
        text(message).assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertEquals(1.5f, layout.layoutInput.density.fontScale)
        assertEquals(2, layout.lineCount)
        assertTrue(layout.isLineEllipsized(1))
    }

    private fun mount() {
        var dialogOpen by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().testTag(PAGE)) {
                    Text(OPEN, Modifier.align(Alignment.Center).clickable { dialogOpen = true })
                    NoticeHost(Modifier.matchParentSize())
                    if (dialogOpen) {
                        AppAlertDialog(
                            onDismissRequest = { scrimDismissals++; dialogOpen = false },
                            title = { Text("Notice test dialog") },
                            text = {},
                            actions = listOf(DialogActionButton(CLOSE, DialogActionRole.Cancel, closeBeforeClick = false) { dialogOpen = false }),
                        )
                    }
                }
            }
        }
    }

    private fun show(message: String, duration: Int = Toast.LENGTH_LONG) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.runOnIdle { AppNotice.makeText(context, message, duration, AppNotice.Kind.Info).show() }
    }

    private fun text(value: String) = compose.onNodeWithText(value, useUnmergedTree = true)

    private companion object {
        const val PAGE = "noticeTestPage"
        const val OPEN = "Open dialog"
        const val CLOSE = "Return to page"
    }
}
