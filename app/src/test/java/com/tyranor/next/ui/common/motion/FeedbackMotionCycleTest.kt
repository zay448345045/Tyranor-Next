package com.tyranor.next.ui.common.motion

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `Modifier.breathing` / `Modifier.shimmerSweep` 的取值必须是「绝对时间的纯函数」。
 *
 * 生产实现把同一份 `InfiniteRepeatableSpec` 交给 `TargetBasedAnimation`（`InfiniteTransition` 内部也是这条路径），
 * 这里用**另一个入口** `InfiniteRepeatableSpec.vectorize().getValueFromNanos()` 独立算一遍期望值：
 * 周期、缓动、往复方向、起止值任何一处被改动都会在这里逐位失败。
 *
 * 逐帧一致性依赖两件事，都在下面钉住：
 * 1. 可见时每一帧的取值与旧实现（`rememberInfiniteTransition().animateFloat(...)`）同一帧逐位相同；
 * 2. 相位只由 `帧时间 - 计时起点` 决定，所以「隐藏期间不请求帧」后被跳过的帧不影响任何被观察帧的取值——
 *    恢复后的第一帧等于「一直在跑」在该帧的值（不是从 1 重新起步）。
 */
class FeedbackMotionCycleTest {

    // ---------------------------------------------------------------------------------------
    // 期望值：独立构造的 spec + 直接走 VectorizedInfiniteRepeatableSpec.getValueFromNanos
    // ---------------------------------------------------------------------------------------

    private fun reference(
        initialValue: Float,
        targetValue: Float,
        durationMillis: Int,
        easing: Easing,
        repeatMode: RepeatMode,
        playTimeNanos: Long,
    ): Float {
        val spec = infiniteRepeatable<Float>(
            animation = tween(durationMillis = durationMillis, easing = easing),
            repeatMode = repeatMode,
        ).vectorize(Float.VectorConverter)
        return spec.getValueFromNanos(
            playTimeNanos,
            AnimationVector1D(initialValue),
            AnimationVector1D(targetValue),
            AnimationVector1D(0f),
        ).value
    }

    private fun breathingReference(playTimeNanos: Long, minAlpha: Float = 0.55f): Float =
        reference(1f, minAlpha, 900, FastOutSlowInEasing, RepeatMode.Reverse, playTimeNanos)

    private fun shimmerReference(playTimeNanos: Long): Float =
        reference(0f, 1f, 1300, LinearEasing, RepeatMode.Restart, playTimeNanos)

    private val cycleNanos = 900_000_000L

    private fun assertBits(label: String, expected: Float, actual: Float) =
        assertEquals(label, expected.toRawBits(), actual.toRawBits())

    // ---------------------------------------------------------------------------------------
    // 呼吸
    // ---------------------------------------------------------------------------------------

    @Test
    fun breathingMatchesTheInfiniteRepeatableMathOnEveryFrame() {
        // 120Hz 帧序列覆盖 3 个 900ms 半周期，外加周期边界与边界两侧 1ns。
        val times = buildList {
            var nanos = 0L
            while (nanos <= 3 * cycleNanos) {
                add(nanos)
                nanos += 8_333_333L
            }
            for (edge in listOf(cycleNanos, 2 * cycleNanos, 3 * cycleNanos)) {
                add(edge - 1)
                add(edge)
                add(edge + 1)
            }
            add(1L)
        }
        for (minAlpha in listOf(0.55f, 0.6f)) {
            val cycle = breathingCycle(minAlpha)
            for (t in times) {
                assertBits(
                    "minAlpha=$minAlpha t=${t}ns",
                    breathingReference(t, minAlpha),
                    cycle.getValueFromNanos(t),
                )
            }
        }
    }

    @Test
    fun breathingStartsAtFullOpacityAndTurnsAtMinAlpha() {
        val cycle = breathingCycle(0.55f)
        assertBits("起点", 1f, cycle.getValueFromNanos(0L))
        // Reverse 的半周期末端就是目标值（与 InfiniteTransition 一样取 targetValue）
        assertBits("900ms", 0.55f, cycle.getValueFromNanos(cycleNanos))
        assertBits("1800ms", 1f, cycle.getValueFromNanos(2 * cycleNanos))
        // 中段确实在 1 与 minAlpha 之间
        val middle = cycle.getValueFromNanos(cycleNanos / 2)
        assertTrue("middle=$middle", middle > 0.55f && middle < 1f)
    }

    @Test
    fun breathingIsSymmetricInsideHalfCycleAndRepeatsEveryTwoHalves() {
        val cycle = breathingCycle(0.55f)
        var t = 0L
        while (t <= cycleNanos) {
            // t 与 1800ms - t 落在相反方向的那半个周期上，取值必须逐位相同
            assertBits("对称 t=${t}ns", cycle.getValueFromNanos(t), cycle.getValueFromNanos(2 * cycleNanos - t))
            assertBits("周期 t=${t}ns", cycle.getValueFromNanos(t), cycle.getValueFromNanos(t + 2 * cycleNanos))
            t += 6_944_444L
        }
    }

    @Test
    fun skippedFramesKeepEveryObservedFrameOnTheUninterruptedPhase() {
        val cycle = breathingCycle(0.55f)
        val epochNanos = 4_000_000_000L
        val frameNanos = 8_333_333L
        // 旧实现每个 vsync 都醒；新实现在 [hiddenFrom, hiddenTo) 内一帧都不请求（隐藏的常驻页）。
        val hiddenFrom = epochNanos + 5 * frameNanos
        val hiddenTo = hiddenFrom + 3_000_000_000L
        var frame = epochNanos
        var observed = 0
        while (frame < hiddenTo + 10 * frameNanos) {
            val playTime = frame - epochNanos
            if (frame < hiddenFrom || frame >= hiddenTo) {
                assertBits("frame=${playTime}ns", breathingReference(playTime), cycle.getValueFromNanos(playTime))
                observed++
            }
            frame += frameNanos
        }
        assertTrue("应当观察过恢复后的帧", observed > 0)
    }

    @Test
    fun resumePhaseComesFromTheStartFrameNotFromTheResumeMoment() {
        val cycle = breathingCycle(0.55f)
        val epochNanos = 4_000_000_000L
        // 3 秒隐藏后恢复的第一帧
        val resumeNanos = epochNanos + 3_000_000_000L + 8_333_333L
        val phaseFromStart = cycle.getValueFromNanos(resumeNanos - epochNanos)
        // 错误做法（恢复时刻重新计时）一定拿到初始值
        assertBits("重新计时", 1f, cycle.getValueFromNanos(0L))
        assertNotEquals(
            "3.008s 不在 1.8s 周期整倍数上，相位不能等于初始值",
            1f.toRawBits(),
            phaseFromStart.toRawBits(),
        )
        assertBits("与旧实现同一帧", breathingReference(resumeNanos - epochNanos), phaseFromStart)
    }

    // ---------------------------------------------------------------------------------------
    // 流光
    // ---------------------------------------------------------------------------------------

    @Test
    fun shimmerMatchesTheLinearRestartMathAndWrapsAtTheCycle() {
        val cycle = shimmerCycle()
        val durationNanos = 1_300_000_000L
        val times = buildList {
            var nanos = 0L
            while (nanos <= 3 * durationNanos) {
                add(nanos)
                nanos += 6_944_444L
            }
            for (edge in listOf(durationNanos, 2 * durationNanos)) {
                add(edge - 1)
                add(edge)
                add(edge + 1)
            }
        }
        for (t in times) {
            assertBits("t=${t}ns", shimmerReference(t), cycle.getValueFromNanos(t))
        }
        assertBits("起点", 0f, cycle.getValueFromNanos(0L))
        // Restart 在周期末端（取模为 0）重新开始，与 InfiniteTransition 一致
        assertBits("周期末端", 0f, cycle.getValueFromNanos(durationNanos))
        assertTrue("半周期时已走一半", cycle.getValueFromNanos(650_000_000L) in 0.49f..0.51f)
        // 一个周期内单调递增（匀速）
        assertTrue(cycle.getValueFromNanos(325_000_000L) < cycle.getValueFromNanos(650_000_000L))
        assertTrue(cycle.getValueFromNanos(durationNanos + 1) < cycle.getValueFromNanos(650_000_000L))
    }
}
