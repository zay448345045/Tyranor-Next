package com.tyranor.next.ui.game

import android.os.Bundle
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.tyranor.next.ui.common.MotionDeviceAcceptance
import com.tyranor.next.ui.common.motion.DissolveState
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * 书架倒影分档 / 合并候选的真机逐像素验收。
 *
 * 参考臂保留独立基线。候选臂使用生产倒影，除了像素对照还检查实际绘制路径与图层借还。
 *
 * 覆盖：真实比例（手机竖 / 横、平板竖 / 横比例、短窗）、真实 overflow、位置歪角与甩动侧倾、按压跟手 /
 * 释放过冲、借出时书体与地面分别淡出、真实消散碎屑、视口左右边缘、2.2 倍字体与负偏移。矩阵健康检查会
 * 确保这些维度没有被后续改动悄悄删掉；负控会证明对照确实看得见「倒影消失」与「1px 位移」。
 *
 * 设备：1264×2800 @480dpi（MuMu 1）验收窗可容纳最大约 1141px 的捕获宽度；更窄的窗口会在健康检查
 * 明确失败，而不是静默裁掉要比较的倒影。
 *
 * 运行（隔离包 + 显式 opt-in，且 MuMu 1 不在主线程性能测量中）：
 * `-e class com.tyranor.next.ui.game.ShelfReflectionSplitParityDeviceTest -e motion_device_acceptance true
 *  -e motion_target_package com.tyranor.next.ethornelltest`
 */
class ShelfReflectionSplitParityDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Before
    fun requireIsolatedTarget() = MotionDeviceAcceptance.require(enhanced = null)

    @Test
    fun candidateAndReferenceAgreeAcrossPoseMatrix() {
        val scenarios = ShelfReflectionFixture.scenarios
        requireFixtureHealth(scenarios)

        var scenario by mutableStateOf(scenarios.first())
        var showCandidate by mutableStateOf(false)
        val dissolve = DissolveState()
        val trace = ShelfReflectionTrace()
        compose.setContent {
            ParityScene(
                scenario = scenario,
                showCandidate = showCandidate,
                dissolve = dissolve,
                referenceNudgePx = 0f,
                cullReference = false,
                redrawTick = 0,
                candidateMode = matrixMode(scenario),
                trace = trace,
            )
        }
        compose.waitForIdle()

        val mismatches = ArrayList<String>()
        var compared = 0
        val paths = mutableSetOf<ShelfReflectionPath>()
        for (next in scenarios) {
            compose.runOnIdle {
                scenario = next
                runBlocking { dissolve.progress.snapTo(next.pose.dissolveT) }
                showCandidate = false
            }
            compose.waitForIdle()
            val reference = capture()
            compose.runOnIdle {
                trace.clear()
                showCandidate = true
            }
            compose.waitForIdle()
            val candidate = capture()

            val id = next.key
            compose.runOnIdle {
                assertEquals("$id reflection path", next.expectedPath(matrixMode(next)), trace.lastStrip)
                trace.lastStrip?.let(paths::add)
            }
            assertEquals("$id width", reference.width, candidate.width)
            assertEquals("$id height", reference.height, candidate.height)
            val requiredCaptureWidth = next.profile.captureWidth(next.offset).roundToInt()
            assertTrue(
                "$id: capture width ${candidate.width} < requested $requiredCaptureWidth; " +
                    "the window is too narrow for this fixture",
                candidate.width >= requiredCaptureWidth - 2,
            )
            assertEquals("$id reference witness", Color.Magenta.toArgb(), reference.pixels[0])
            assertEquals("$id candidate witness", Color.White.toArgb(), candidate.pixels[0])

            val diff = diff(reference, candidate)
            val dim = next.pose.bodyAlpha < 0.01f && next.pose.groundAlpha < 0.3f
            if (next.pose.batchA == 0f) {
                // 入场起点的书体完全透明。只有独立于书体绘制的地面阴影可能可见。
                if (diff.referencePainted == 0) {
                    assertEquals("$id: transparent reference", 0, diff.painted)
                }
            } else {
                assertTrue(
                    "$id: probe drew nothing (reference=${diff.referencePainted}, candidate=${diff.painted})",
                    minOf(diff.referencePainted, diff.painted) > if (dim) 20 else 200,
                )
            }
            val line = "$id pixels=${candidate.width}x${candidate.height} " +
                "painted=${diff.painted} changed=${diff.changed} max=${diff.max} coverage=${next.coverage}"
            Log.i(LOG_TAG, line)
            if (diff.max > 1) {
                mismatches += "$id: ${diff.changed} pixels differ, max channel delta=${diff.max}, " +
                    "first=(${diff.firstX},${diff.firstY}), coverage=${next.coverage}"
            }
            compared++
            if (compared % 10 == 0 || diff.max > 1) stream(line)
        }

        assertEquals("scenarios compared", 129, compared)
        assertEquals(setOf(ShelfReflectionPath.Cold, ShelfReflectionPath.Offscreen, ShelfReflectionPath.Direct), paths)
        assertTrue(mismatches.take(20).joinToString("\n"), mismatches.isEmpty())
    }

    @Test
    fun warmLayersReturnToThePoolAndAreRecordedAgainForADifferentBook() {
        val original = ShelfReflectionFixture.scenarios.first {
            it.profile == ShelfReflectionFixture.profiles.first() && it.pose.name == "rest" && it.offset == 0.5f
        }
        val replacement = ShelfReflectionFixture.scenarios.first {
            it.profile == original.profile && it.pose.name == "press-follow" && it.offset == 0.5f
        }
        var scenario by mutableStateOf(original)
        var showCandidate by mutableStateOf(true)
        var placed by mutableStateOf(true)
        val dissolve = DissolveState()
        val trace = ShelfReflectionTrace()
        compose.setContent {
            ParityScene(
                scenario = scenario,
                showCandidate = showCandidate,
                dissolve = dissolve,
                referenceNudgePx = 0f,
                cullReference = false,
                redrawTick = 0,
                candidateMode = ShelfReflectionCandidateMode.Warm,
                trace = trace,
                candidatePlaced = { placed },
            )
        }
        capture()
        compose.runOnIdle {
            assertEquals(ShelfReflectionPath.Offscreen, trace.lastStrip)
            assertTrue(ShelfReflectionPath.PoolBorrow !in trace.events)
            trace.clear()
            placed = false
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(1, trace.events.count { it == ShelfReflectionPath.PoolRecycle })
            scenario = replacement
            showCandidate = false
        }
        val reference = capture()
        compose.runOnIdle {
            assertEquals(1, trace.events.count { it == ShelfReflectionPath.PoolRecycle })
            trace.clear()
            placed = true
            showCandidate = true
        }
        val candidate = capture()
        compose.runOnIdle {
            assertEquals(ShelfReflectionPath.Offscreen, trace.lastStrip)
            assertEquals(1, trace.events.count { it == ShelfReflectionPath.PoolBorrow })
        }
        val diff = diff(reference, candidate)
        assertTrue("reused layer max channel delta=${diff.max}", diff.max <= 1)
    }

    /**
     * 负控不依赖候选实现：
     * - 把参考臂的倒影 alpha 推到视口外（书体不动）→ 对照必须看见「倒影整块消失」；
     * - 参考臂整体平移 1px → 对照必须看见位移；
     * - 同一参考帧强制重画 → 必须 0 差，排除捕获 / 渲染抖动被误判成候选差异。
     */
    @Test
    fun comparisonCanSeeMissingReflectionAndSinglePixelShift() {
        val scenario = ShelfReflectionFixture.scenarios.first {
            it.profile.name == "phone-portrait-360x800dp@3x" &&
                it.offset == 0f &&
                it.pose.name == "rest" &&
                it.edge == ShelfReflectionEdge.Center
        }
        var showCandidate by mutableStateOf(false)
        var cullReference by mutableStateOf(false)
        var referenceNudgePx by mutableFloatStateOf(0f)
        var redrawTick by mutableIntStateOf(0)
        val dissolve = DissolveState()
        compose.setContent {
            ParityScene(
                scenario = scenario,
                showCandidate = showCandidate,
                dissolve = dissolve,
                referenceNudgePx = referenceNudgePx,
                cullReference = cullReference,
                redrawTick = redrawTick,
            )
        }
        compose.waitForIdle()

        compose.runOnIdle {
            showCandidate = false
            cullReference = false
            referenceNudgePx = 0f
        }
        compose.waitForIdle()
        val reference = capture()
        compose.runOnIdle { showCandidate = true }
        compose.waitForIdle()
        val candidate = capture()
        val normal = diff(reference, candidate)
        assertTrue("normal spot parity max=${normal.max}", normal.max <= 1)

        compose.runOnIdle {
            showCandidate = false
            cullReference = true
        }
        compose.waitForIdle()
        val culled = capture()
        compose.runOnIdle {
            showCandidate = true
            cullReference = false
        }
        compose.waitForIdle()
        val normalAgain = capture()
        val missing = diff(culled, normalAgain)
        assertTrue(
            "culled reference did not remove a visible reflection: " +
                "changed=${missing.changed} max=${missing.max}",
            missing.changed > 100 && missing.max > 1,
        )

        compose.runOnIdle {
            showCandidate = false
            referenceNudgePx = 1f
        }
        compose.waitForIdle()
        val nudged = capture()
        compose.runOnIdle {
            showCandidate = true
            referenceNudgePx = 0f
        }
        compose.waitForIdle()
        val nudgedCandidate = capture()
        val shifted = diff(nudged, nudgedCandidate)
        assertTrue("a 1px pose shift changed nothing (changed=${shifted.changed})", shifted.changed > 0)

        compose.runOnIdle {
            showCandidate = false
            redrawTick++
        }
        compose.waitForIdle()
        val stableA = capture()
        compose.runOnIdle { redrawTick++ }
        compose.waitForIdle()
        val stableB = capture()
        val stable = diff(stableA, stableB)
        assertTrue(
            "reference drifted across redraws: changed=${stable.changed} max=${stable.max}",
            stable.changed == 0,
        )

        val line = "CONTROLS normalMax=${normal.max} culledChanged=${missing.changed} " +
            "shiftedChanged=${shifted.changed} stableChanged=${stable.changed}"
        Log.i(LOG_TAG, line)
        stream(line)
    }

    private fun matrixMode(scenario: ShelfReflectionScenario): ShelfReflectionCandidateMode = when {
        scenario.offset == 0f && scenario.pose.name == "rest" -> ShelfReflectionCandidateMode.Cold
        scenario.offset == 0.5f && scenario.pose.name == "rest" -> ShelfReflectionCandidateMode.Warm
        else -> ShelfReflectionCandidateMode.Scrolling
    }

    @Composable
    private fun ParityScene(
        scenario: ShelfReflectionScenario,
        showCandidate: Boolean,
        dissolve: DissolveState,
        referenceNudgePx: Float,
        cullReference: Boolean,
        redrawTick: Int,
        candidateMode: ShelfReflectionCandidateMode = ShelfReflectionCandidateMode.Cold,
        trace: ShelfReflectionTrace = remember { ShelfReflectionTrace() },
        candidatePlaced: (() -> Boolean)? = null,
    ) {
        val graphicsContext = LocalGraphicsContext.current
        val pool = remember(graphicsContext) { ShelfRecyclePool<GraphicsLayer>(2) }
        DisposableEffect(pool) {
            onDispose { pool.close().forEach(graphicsContext::releaseGraphicsLayer) }
        }
        val density = scenario.profile.density
        CompositionLocalProvider(LocalDensity provides Density(density, scenario.pose.fontScale)) {
            val local = LocalDensity.current
            val profile = scenario.profile
            val cellW = profile.cellWidth(scenario.offset)
            val captureW = profile.captureWidth(scenario.offset)
            val captureH = profile.cellHeight + 8f
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(with(local) { captureW.toDp() }, with(local) { captureH.toDp() })
                        .background(Color.Black)
                        .testTag(ShelfReflectionFixture.CAPTURE_TAG),
                    contentAlignment = Alignment.Center,
                ) {
                    // 每次只组合当前对照臂，让消散的离屏图层在可见时首次录制。
                    val arm = if (showCandidate) ShelfReflectionArm.Candidate else ShelfReflectionArm.Reference
                    key(arm) {
                        val placement = if (arm == ShelfReflectionArm.Candidate && candidatePlaced != null) {
                            Modifier.layout { measurable, constraints ->
                                val child = measurable.measure(constraints)
                                layout(child.width, child.height) {
                                    if (candidatePlaced()) child.place(0, 0)
                                }
                            }
                        } else {
                            Modifier
                        }
                        Box(
                            Modifier
                                .padding(2.dp)
                                .size(
                                    with(local) { cellW.toDp() },
                                    with(local) { profile.cellHeight.toDp() },
                                )
                                .graphicsLayer {
                                    if (arm == ShelfReflectionArm.Reference) translationX = referenceNudgePx
                                }
                                .drawWithContent {
                                    // 只读取状态、不改变画面：确定性负控靠它强制重画同一参考帧。
                                    if (arm == ShelfReflectionArm.Reference && redrawTick < 0) {
                                        return@drawWithContent
                                    }
                                    drawContent()
                                }
                                .then(placement),
                        ) {
                            ShelfReflectionProbe(
                                scenario = scenario,
                                arm = arm,
                                dissolve = dissolve,
                                candidateMode = candidateMode,
                                pool = pool,
                                trace = trace,
                                slotPlaced = candidatePlaced,
                                rowShift = {
                                    if (arm == ShelfReflectionArm.Reference && cullReference) {
                                        scenario.rowShift() + profile.viewport * 2f
                                    } else {
                                        scenario.rowShift()
                                    }
                                },
                            )
                        }
                    }
                    // 见证像素：确认这一帧确实在画所选分支（防止切换后读到上一帧的缓冲）。
                    Box(
                        Modifier.matchParentSize().drawWithContent {
                            drawRect(
                                color = if (showCandidate) Color.White else Color.Magenta,
                                size = Size(2f, 2f),
                            )
                        },
                    )
                }
            }
        }
    }

    private fun capture(): Captured {
        val image = compose.onNodeWithTag(ShelfReflectionFixture.CAPTURE_TAG).captureToImage()
        val width = image.width
        val height = image.height
        val pixels = IntArray(width * height)
        image.readPixels(pixels, 0, 0, width, height)
        return Captured(width, height, pixels)
    }

    private fun diff(reference: Captured, candidate: Captured): Diff {
        assertEquals("capture width", reference.width, candidate.width)
        assertEquals("capture height", reference.height, candidate.height)
        val width = candidate.width
        val height = candidate.height
        val black = Color.Black.toArgb()
        var changed = 0
        var max = 0
        var firstX = -1
        var firstY = -1
        var referencePainted = 0
        var painted = 0
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                // 左上 2×2 是见证像素，两个分支本来就不同。
                if (x < 2 && y < 2) continue
                val index = row + x
                val r = reference.pixels[index]
                val c = candidate.pixels[index]
                if (r != black) referencePainted++
                if (c != black) painted++
                val delta = rgbDiff(r, c)
                if (delta != 0) {
                    changed++
                    if (firstX < 0) {
                        firstX = x
                        firstY = y
                    }
                    if (delta > max) max = delta
                }
            }
        }
        return Diff(changed, max, firstX, firstY, painted, referencePainted)
    }

    private fun rgbDiff(a: Int, b: Int): Int = maxOf(
        abs(((a shr 16) and 255) - ((b shr 16) and 255)),
        abs(((a shr 8) and 255) - ((b shr 8) and 255)),
        abs((a and 255) - (b and 255)),
    )

    private fun requireFixtureHealth(scenarios: List<ShelfReflectionScenario>) {
        assertEquals(
            "duplicate scenario keys",
            scenarios.size,
            scenarios.map { it.key }.toSet().size,
        )
        assertTrue("scenario matrix unexpectedly small: ${scenarios.size}", scenarios.size >= 100)

        val counts = scenarios.flatMap { it.coverage }.groupingBy { it }.eachCount()
        for (tag in ShelfReflectionFixture.requiredCoverage) {
            assertTrue("coverage '$tag' missing from the matrix; counts=$counts", (counts[tag] ?: 0) > 0)
        }

        val widest = scenarios.maxOf { it.profile.captureWidth(it.offset) }
        assertTrue(
            "capture width ${widest.roundToInt()}px exceeds the 1264px MuMu 1 window minus slack; " +
                "the fixture would silently clip the reflection",
            widest <= 1240f,
        )
        val overflow = scenarios.maxOf { it.profile.overflow(it.offset) }
        assertTrue("overflow coverage must be positive: max=$overflow", overflow > 1f)

        // 捕获区域必须完整包住旧动态倒影 bounds，否则「候选少画了」会被窗口裁掉而看不出来。
        for (scenario in scenarios) {
            val margin = scenario.profile.coverWidth * 0.55f
            val legacyHalf = maxOf(
                scenario.profile.coverWidth * 0.35f,
                scenario.profile.cellWidth(scenario.offset) * 0.5f,
            )
            assertTrue(
                "${scenario.key}: capture margin $margin < legacy reflection half $legacyHalf",
                margin >= legacyHalf + 1f,
            )
        }

        val distinctProfiles = scenarios.map { it.profile }.distinct()
        for (profile in distinctProfiles) {
            assertEquals(
                "${profile.name}: cover aspect",
                profile.coverHeight.toDouble(),
                (profile.coverWidth / SHELF_COVER_ASPECT_RATIO).toDouble(),
                0.01,
            )
        }

        val line = "FIXTURE scenarios=${scenarios.size} profiles=${distinctProfiles.size} " +
            "widestCapture=${widest.roundToInt()} maxOverflow=$overflow coverage=$counts"
        Log.i(LOG_TAG, line)
        stream(line)
    }

    private fun stream(message: String) {
        InstrumentationRegistry.getInstrumentation().sendStatus(
            2,
            Bundle().apply { putString("stream", "\nShelfReflectionSplit $message\n") },
        )
    }

    private class Captured(val width: Int, val height: Int, val pixels: IntArray)

    private data class Diff(
        val changed: Int,
        val max: Int,
        val firstX: Int,
        val firstY: Int,
        val painted: Int,
        val referencePainted: Int,
    )

    private companion object {
        const val LOG_TAG = "ShelfReflectionSplit"
    }
}
