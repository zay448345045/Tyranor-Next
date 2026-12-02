package com.tyranor.next.ui.game

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.tyranor.next.R
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.theme.TyranorNextTheme
import com.tyranor.next.ui.common.MotionDeviceAcceptance
import com.tyranor.next.ui.common.motion.pagePosition
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * 书架底部进度轨道设备回归：
 * 1. 验证同帧末次拖动 + 立即松手、连续多轮拖动以及贴边松手后，绝不卡在两本书中间（页偏移归零）；
 * 2. 验证松手吸附确实运行 Q 弹弹簧（采样帧轨迹出现微幅过冲再回到目标整数页）；
 * 3. 在真实 [GameShelf] 底部轨道上做实际触摸拖动与快速起落，验证每次都能精准落定到整本。
 */
class ShelfScrubberSettleDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun scrubControllerNeverStrandsBetweenPagesAndBouncesPastTarget() {
        MotionDeviceAcceptance.require(enhanced = null)
        lateinit var pagerState: PagerState
        lateinit var controller: ShelfScrubController
        val sampledPositions = mutableListOf<Float>()
        var recordSamples = false

        compose.setContent {
            pagerState = remember { PagerState(currentPage = 7, pageCount = { 9 }) }
            controller = rememberShelfScrubController(pagerState)
            LaunchedEffect(pagerState) {
                snapshotFlow { pagerState.pagePosition() }.collect { pos ->
                    if (recordSamples) sampledPositions.add(pos)
                }
            }
            HorizontalPager(
                state = pagerState,
                pageSize = PageSize.Fixed(120.dp),
                contentPadding = PaddingValues(horizontal = 120.dp),
                modifier = Modifier.size(width = 360.dp, height = 240.dp),
            ) {
                Box(Modifier.fillMaxSize())
            }
        }
        compose.waitForIdle()

        // 1. 复现录屏场景：从第 7 本远跳到 2.38 并同帧松手，必须吸附回第 2 本且不卡中间
        compose.runOnIdle {
            val session = checkNotNull(controller.begin(pagerState))
            controller.moveTo(session, 2.38f)
            controller.finish(session, page = 2, velocityPagesPerSec = 0f)
        }
        compose.waitUntil(timeoutMillis = 3_000) {
            !pagerState.isScrollInProgress && pagerState.currentPage == 2 && abs(pagerState.currentPageOffsetFraction) < 1e-3f
        }
        assertEquals(2, pagerState.currentPage)
        assertEquals(0f, pagerState.currentPageOffsetFraction, 1e-3f)
        assertFalse(pagerState.isScrollInProgress)

        // 2. 验证 Q 弹过冲：向右拖到 2.65 带正向速度松手到 3，轨迹应轻微超过 3.0 再弹回 3.0
        sampledPositions.clear()
        compose.runOnIdle {
            recordSamples = true
            val session = checkNotNull(controller.begin(pagerState))
            controller.moveTo(session, 2.65f)
            controller.finish(session, page = 3, velocityPagesPerSec = 4.0f)
            assertTrue(controller.active)
        }
        compose.waitUntil(timeoutMillis = 3_000) {
            !controller.active && !pagerState.isScrollInProgress &&
                pagerState.currentPage == 3 && abs(pagerState.currentPageOffsetFraction) < 1e-3f
        }
        compose.runOnIdle { recordSamples = false }
        val peak = sampledPositions.maxOrNull() ?: 0f
        assertTrue("Expected bouncy overshoot > 3.01, peak=$peak, samples=$sampledPositions", peak > 3.01f)
        assertEquals(3, pagerState.currentPage)
        assertEquals(0f, pagerState.currentPageOffsetFraction, 1e-3f)

        // 3. 连续多轮极限快拖松手（含两端边界 0 与 8）：每一轮都必须严格归位到整本
        val cases = listOf(
            0.36f to 0,
            7.64f to 8,
            4.46f to 4,
            1.54f to 2,
            6.49f to 6,
            0.02f to 0,
            8.0f to 8,
        )
        for ((pos, expected) in cases) {
            val dirVel = if (expected - pos >= 0f) 3.5f else -3.5f
            compose.runOnIdle {
                val session = checkNotNull(controller.begin(pagerState))
                controller.moveTo(session, pos)
                controller.finish(session, page = expected, velocityPagesPerSec = dirVel)
                assertTrue(controller.active)
            }
            compose.waitUntil(timeoutMillis = 3_000) {
                !pagerState.isScrollInProgress &&
                    pagerState.currentPage == expected &&
                    abs(pagerState.currentPageOffsetFraction) < 1e-3f
            }
            assertEquals("pos=$pos", expected, pagerState.currentPage)
            assertEquals("pos=$pos", 0f, pagerState.currentPageOffsetFraction, 1e-3f)
        }
    }

    @Test
    fun gameShelfBottomScrubberTouchDragsAlwaysSettleCentered() {
        MotionDeviceAcceptance.require()
        val games = shelfGames()
        var settledUri by mutableStateOf<String?>(null)
        var settledCount by mutableIntStateOf(0)
        setUpShelf(games, height = { 520.dp }) { uri ->
            settledUri = uri
            settledCount++
        }
        compose.waitUntil(timeoutMillis = 3_000) { settledUri == games[5].uri }

        val scrubber = compose.onNodeWithContentDescription(scrubberDescription()).assertWidthIsEqualTo(360.dp)
        val gestures = listOf(
            Triple(5f, 2.38f, 2),
            Triple(2f, 5.65f, 6),
            Triple(6f, 4.47f, 4),
            Triple(7.1f, 8.7f, 8), // 离钮拖到右端之外。
            Triple(2.03f, 2.38f, 2), // 旋钮仍在右端，离钮短拖同帧松手。
            Triple(0.55f, -0.65f, 0), // 离钮拖到左端之外。
        )
        for ((fromPage, toPage, expected) in gestures) {
            val before = settledCount
            val beforeUri = settledUri
            scrubber.performTouchInput {
                val startX = trackX(fromPage, width)
                val endX = trackX(toPage, width)
                down(Offset(startX, centerY))
                for (step in 1..6) {
                    moveTo(Offset(startX + (endX - startX) * (step / 6f), centerY))
                    advanceEventTime(8L)
                }
                up()
            }
            // 回调只在偏移归零且停稳后发出。每次手势都应实际换到预期的另一本书。
            compose.waitUntil(timeoutMillis = 4_000) { settledCount > before }
            assertEquals("gesture $fromPage → $toPage", games[expected].uri, settledUri)
            assertNotEquals(beforeUri, settledUri)
        }

        val before = settledCount
        scrubber.performTouchInput {
            down(pointerId = 0, position = Offset(trackX(0f, width), centerY))
            moveTo(pointerId = 0, position = Offset(trackX(1.64f, width), centerY))
            down(pointerId = 1, position = Offset(trackX(5f, width), centerY))
            up(pointerId = 0)
            moveTo(pointerId = 1, position = Offset(trackX(7.3f, width), centerY))
            up(pointerId = 1)
        }
        compose.waitUntil(timeoutMillis = 4_000) { settledCount > before }
        assertEquals("lifting the original finger settles before the other finger moves", games[2].uri, settledUri)
    }

    @Test
    fun hidingTheTrackDuringDragStillSettlesTheShelfToTheNearestBook() {
        MotionDeviceAcceptance.require()
        val games = shelfGames()
        var height by mutableStateOf(520.dp)
        var currentUri by mutableStateOf<String?>(null)
        var settledUri by mutableStateOf<String?>(null)
        setUpShelf(games, height = { height }, onCurrent = { currentUri = it.uri }) { settledUri = it }
        compose.waitUntil(timeoutMillis = 3_000) { settledUri == games[5].uri }

        val scrubber = compose.onNodeWithContentDescription(scrubberDescription()).assertWidthIsEqualTo(360.dp)
        scrubber.performTouchInput {
            down(Offset(trackX(5f, width), centerY))
            moveTo(Offset(trackX(3.36f, width), centerY))
        }
        compose.waitUntil(timeoutMillis = 3_000) { currentUri == games[3].uri }
        compose.runOnIdle { height = 160.dp }
        compose.waitForIdle()
        scrubber.assertDoesNotExist()
        compose.onRoot().performTouchInput { up() }

        compose.waitUntil(timeoutMillis = 4_000) { settledUri == games[3].uri }
        assertEquals(games[3].uri, settledUri)
    }

    private fun setUpShelf(
        games: List<ScanGame>,
        height: () -> Dp,
        onCurrent: ((ScanGame) -> Unit)? = null,
        onSettled: (String) -> Unit,
    ) {
        compose.setContent {
            TyranorNextTheme {
                Box(Modifier.size(360.dp, height())) {
                    GameShelf(
                        games = games,
                        isInteractive = { true },
                        onGameClick = {},
                        onGameLongClick = {},
                        initialUri = { games[5].uri },
                        onCurrentGameChanged = onCurrent,
                        onSettledGameChanged = onSettled,
                    )
                }
            }
        }
    }

    private fun shelfGames(): List<ScanGame> = List(9) { index ->
        ScanGame(
            title = "Shelf Sample ${index + 1}",
            uri = "content://shelf-scrub-test/game-$index",
            engine = EngineType.KIRIKIRI,
            launchTarget = "",
        )
    }

    private fun scrubberDescription(): String = InstrumentationRegistry.getInstrumentation().targetContext
        .getString(R.string.game_shelf_scrubber_description)

    // 360dp 视口下，9 本书使用两侧 34dp 留白，8 段等宽。
    private fun trackX(page: Float, width: Int): Float = width * (34f + page * 292f / 8f) / 360f
}
