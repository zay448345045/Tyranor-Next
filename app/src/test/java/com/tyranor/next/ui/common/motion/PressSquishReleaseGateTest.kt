package com.tyranor.next.ui.common.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 整卡松手回弹的帧请求门控 [SceneVisibleFrameClock] 的回归。
 *
 * 场景：单控件入口卡点开后，同窗口页面在侧推停稳时把下层盖住（`skipDrawWhenHidden` 不再绘制），
 * 回弹却仍每个 vsync 向帧时钟要帧——画面零变化地空转约半秒。这里钉住三件事：
 * 1. 被盖住期间**不向原帧时钟要帧**（动画不再逐帧醒来）；
 * 2. 重新可见后第一帧拿到的仍是原时钟的绝对帧时间：同一帧时间上的弹簧取值与「一直在跑」逐位相同、
 *    结束帧也不变（门控只跳过帧，不重建弹簧 / 不重新计时 / 不改结束阈值）；
 * 3. 等待可取消；系统动画倍率 0 与等待途中的倍率变化都照原实现放行（倍率在请求一帧之前取样）。
 *
 * 生产环境里快照 apply 通知由 Recomposer / `GlobalSnapshotManager` 每帧发出；JVM 测试里没有它们，
 * 所以每次改「可见性 / 动画倍率」后手动调 [Snapshot.sendApplyNotifications]。
 */
class PressSquishReleaseGateTest {

    private val bounce = MotionSprings.response(0.46f, 0.36f, 0.0005f)

    /** 整段回弹的「正常 vsync」绝对帧时间序列（120Hz）。 */
    private val frames = framesThrough(FramesMillis)

    // ---------------------------------------------------------------------------------------
    // 被盖住时一帧都不要
    // ---------------------------------------------------------------------------------------

    @Test
    fun coveredReleaseAsksTheOriginalClockForNothing() = runBlocking {
        val clock = SteppedClock()
        val visible = mutableStateOf(true)
        val anim = Animatable(StartScale)
        val job = launch { withContext(SceneVisibleFrameClock(clock) { visible.value }) { anim.animateTo(1f, bounce) } }

        // 回弹中段（页面还看得见）
        for (index in 0..CoveredAfterFrame) clock.deliver(frames[index])
        // 盖住：已经要到的那一帧照常走完，之后门控生效
        val requestsBeforeCover = clock.requests
        val valueBeforeCover = anim.value
        visible.value = false
        Snapshot.sendApplyNotifications()
        clock.deliver(frames[CoveredAfterFrame + 1])
        val valueOnCover = anim.value
        settle()
        Snapshot.sendApplyNotifications()
        settle()

        assertEquals("被盖住期间不能再向原帧时钟要帧", requestsBeforeCover, clock.requests)
        assertEquals("被盖住期间不应有待填的帧", 0, clock.pending)
        assertEquals("被盖住期间弹簧停在盖住前那一帧", valueOnCover, anim.value, 0f)
        assertTrue("盖住的那一帧确实推进过回弹", valueOnCover != valueBeforeCover)
        job.cancel()
    }

    // ---------------------------------------------------------------------------------------
    // 同一绝对帧时间上取值逐位相同
    // ---------------------------------------------------------------------------------------

    @Test
    fun resumeTakesTheOriginalAbsoluteFrameTimeAndReproducesTheUninterruptedSpring() = runBlocking {
        // 参照：每一帧都推进的回弹（旧实现 / 页面一直看得见）
        val reference = playUngated(frames)

        val clock = SteppedClock()
        val visible = mutableStateOf(true)
        val anim = Animatable(StartScale)
        val observed = LinkedHashMap<Long, Float>()
        val job = launch { withContext(SceneVisibleFrameClock(clock) { visible.value }) { anim.animateTo(1f, bounce) } }

        // 1) 可见：逐帧推进到回弹前段
        for (index in 0..CoveredAfterFrame) {
            clock.deliver(frames[index])
            observed[frames[index]] = anim.value
        }
        // 2) 盖住：隐藏几十帧，这段时间一帧都不请求
        visible.value = false
        Snapshot.sendApplyNotifications()
        clock.deliver(frames[CoveredAfterFrame + 1])
        observed[frames[CoveredAfterFrame + 1]] = anim.value
        val requestsWhileCovered = clock.requests
        settle()
        assertEquals("隐藏期间不能要帧", requestsWhileCovered, clock.requests)
        assertEquals(0, clock.pending)
        // 3) 重新可见：下一帧拿到的就是原时钟跳了几十帧之后的绝对时间
        visible.value = true
        Snapshot.sendApplyNotifications()
        for (index in ResumedAtFrame until frames.size) {
            clock.deliver(frames[index])
            observed[frames[index]] = anim.value
            // 回弹在这一帧结束：不再要下一帧
            if (clock.pending == 0) break
        }

        for ((time, value) in observed) {
            val expected = reference.values[time] ?: continue
            assertEquals("time=${time}ns 的取值必须与一直在跑逐位相同", expected.toRawBits(), value.toRawBits())
        }
        assertEquals("结束帧不能因门控改变", reference.endNanos, observed.keys.last())
        // 弹簧在阈值内就停（不会精确等于 1），这里只确认已经归位
        assertEquals(1f, anim.value, SettledTolerance)
        job.cancel()
    }

    @Test
    fun releaseStartingCoveredStillRecordsItsOriginalStartFrame() = runBlocking {
        val reference = playUngated(frames)
        val clock = SteppedClock()
        val visible = mutableStateOf(false)
        val anim = Animatable(StartScale)
        val job = launch { withContext(SceneVisibleFrameClock(clock) { visible.value }) { anim.animateTo(1f, bounce) } }

        clock.deliver(frames.first())
        assertEquals(1, clock.requests)
        assertEquals(0, clock.pending)

        visible.value = true
        Snapshot.sendApplyNotifications()
        val resumedFrame = frames[ResumedAtFrame]
        clock.deliver(resumedFrame)
        assertEquals(reference.values.getValue(resumedFrame).toRawBits(), anim.value.toRawBits())
        job.cancel()
    }

    // ---------------------------------------------------------------------------------------
    // 取消
    // ---------------------------------------------------------------------------------------

    @Test
    fun cancellingWhileCoveredStopsWaitingAndNeverAsksForAFrameAgain() = runBlocking {
        val clock = SteppedClock()
        val visible = mutableStateOf(true)
        val anim = Animatable(StartScale)
        val job = launch { withContext(SceneVisibleFrameClock(clock) { visible.value }) { anim.animateTo(1f, bounce) } }

        clock.deliver(frames[0])
        visible.value = false
        Snapshot.sendApplyNotifications()
        clock.deliver(frames[1])
        settle()
        val valueWhileCovered = anim.value
        val requests = clock.requests
        settle()
        assertEquals("隐藏期间不能要帧", requests, clock.requests)
        assertEquals(0, clock.pending)

        job.cancel()
        settle()
        assertEquals("取消后不能再向原帧时钟要帧", requests, clock.requests)
        assertEquals("取消保持当下进度，不跳变", valueWhileCovered, anim.value, 0f)

        // 页面回来也不能把已取消的回弹唤醒
        visible.value = true
        Snapshot.sendApplyNotifications()
        settle()
        assertEquals(requests, clock.requests)
    }

    // ---------------------------------------------------------------------------------------
    // 系统动画倍率：0 与中途变化
    // ---------------------------------------------------------------------------------------

    @Test
    fun durationScaleZeroIsNotGatedEvenWhileCovered() = runBlocking {
        val clock = SteppedClock()
        val visible = mutableStateOf(false)
        val scale = TestDurationScale(MotionScaleZero)
        val anim = Animatable(StartScale)
        val job = launch(scale) {
            withContext(SceneVisibleFrameClock(clock) { visible.value }) { anim.animateTo(1f, bounce) }
        }
        // 倍率为 0：一帧就完成，不能因为页面被盖住而一直等（回来时不会闪现按下的旧姿态）
        val slot = withTimeout(TimeoutMillis) { clock.awaitRequest() }
        slot.complete(frames[0])
        settle()
        withTimeout(TimeoutMillis) { job.join() }
        assertEquals(1, clock.requests)
        assertEquals(1f, anim.value, 0f)
    }

    @Test
    fun animationScaleTurningOffWhileCoveredCompletesTheBounceRightAway() = runBlocking {
        val clock = SteppedClock()
        val visible = mutableStateOf(true)
        val scale = TestDurationScale(MotionScaleOn)
        val anim = Animatable(StartScale)
        val job = launch(scale) {
            withContext(SceneVisibleFrameClock(clock) { visible.value }) { anim.animateTo(1f, bounce) }
        }

        clock.deliver(frames[0])
        visible.value = false
        Snapshot.sendApplyNotifications()
        clock.deliver(frames[1])
        settle()
        val requestsWhileCovered = clock.requests
        settle()
        assertEquals("倍率还是 1：隐藏期间要帧才算错", requestsWhileCovered, clock.requests)

        // 等待途中系统关掉动画：已经要到的那一帧仍按旧倍率走完（动画在请求一帧之前取样倍率），
        // 但下一帧请求不再被门控等待：一帧就跳过到终点，不让回弹带着按下姿态停在隐藏页里。
        scale.factor.value = MotionScaleZero
        Snapshot.sendApplyNotifications()
        var delivered = 0
        while (job.isActive && delivered < MaxFramesAfterScaleOff) {
            val slot = withTimeout(TimeoutMillis) { clock.awaitRequest() }
            slot.complete(frames[2 + delivered])
            settle()
            delivered++
        }
        withTimeout(TimeoutMillis) { job.join() }
        assertTrue("倍率一关就不能再等页面可见", !visible.value)
        assertTrue("最多再放行两帧就应当结束（实际 $delivered）", delivered in 1..MaxFramesAfterScaleOff)
        assertEquals(requestsWhileCovered + delivered, clock.requests)
        assertEquals(1f, anim.value, 0f)
    }

    @Test
    fun animationScaleChangeWhileCoveredIsAppliedLikeTheUninterruptedRelease() = runBlocking {
        val clock = SteppedClock()
        val visible = mutableStateOf(true)
        val scale = TestDurationScale(MotionScaleOn)
        val anim = Animatable(StartScale)
        val job = launch(scale) {
            withContext(SceneVisibleFrameClock(clock) { visible.value }) { anim.animateTo(1f, bounce) }
        }
        // 回弹中后段才盖住
        for (index in 0..CoveredLateFrame) clock.deliver(frames[index])
        visible.value = false
        Snapshot.sendApplyNotifications()
        clock.deliver(frames[CoveredLateFrame + 1])
        settle()
        val requestsWhenCovered = clock.requests
        settle()
        assertEquals("隐藏期间不能要帧", requestsWhenCovered, clock.requests)
        assertTrue("此刻还在回弹途中", anim.value > StartScale && anim.value < 1f)

        // 隐藏期间把倍率改成 0.25（播放时间按 4 倍重算）：像原实现一样，下一帧用新倍率，回弹在隐藏中到达终点。
        // 第一帧仍按旧倍率（动画在请求一帧之前取样倍率），所以必须放行两帧。
        scale.factor.value = ScaleQuarter
        Snapshot.sendApplyNotifications()
        var delivered = 0
        while (job.isActive && delivered < MaxFramesAfterScaleChange) {
            val slot = withTimeout(TimeoutMillis) { clock.awaitRequest() }
            slot.complete(frames[CoveredLateFrame + 2 + delivered])
            settle()
            delivered++
        }
        withTimeout(TimeoutMillis) { job.join() }
        assertTrue("页面一直是隐藏的，靠倍率变化完成", !visible.value)
        assertEquals("旧倍率那一帧 + 新倍率那一帧", 2, delivered)
        assertEquals(1f, anim.value, 0f)
    }

    // ---------------------------------------------------------------------------------------
    // 参照回放 / 手推帧时钟
    // ---------------------------------------------------------------------------------------

    /** 不门控的回放：按给定绝对帧时间逐帧推进，返回（帧时间 → 取值，结束帧时间）。 */
    private suspend fun CoroutineScope.playUngated(frames: List<Long>): Playback {
        val clock = SteppedClock()
        val anim = Animatable(StartScale)
        val values = LinkedHashMap<Long, Float>()
        val job = launch { withContext(clock) { anim.animateTo(1f, bounce) } }
        for (time in frames) {
            val slot = withTimeout(TimeoutMillis) { clock.awaitRequest() }
            slot.complete(time)
            settle()
            values[time] = anim.value
            // 回弹在这一帧结束：不再要下一帧
            if (clock.pending == 0) break
        }
        job.cancel()
        return Playback(values, values.keys.last())
    }

    private class Playback(val values: Map<Long, Float>, val endNanos: Long)

    /**
     * 手推帧时钟：动画每要一帧就排队一个格子，测试按绝对帧时间填格子。
     * [pending] 区分「动画在等帧」与「动画根本没要帧」（被门控时的回归判据）。
     */
    private class SteppedClock : MonotonicFrameClock {
        private val queue = ArrayDeque<CompletableDeferred<Long>>()
        private val arrivals = Channel<Unit>(Channel.UNLIMITED)

        var requests = 0
            private set

        val pending: Int get() = queue.size

        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            requests++
            val slot = CompletableDeferred<Long>()
            queue.addLast(slot)
            arrivals.trySend(Unit)
            return onFrame(slot.await())
        }

        /** 等下一次帧请求；动画不要帧时一直挂着（由 `withTimeout` 兜底）。 */
        suspend fun awaitRequest(): CompletableDeferred<Long> {
            while (queue.isEmpty()) arrivals.receive()
            return queue.removeFirst()
        }
    }

    /** 把下一帧的绝对时间交给动画，并把事件循环跑干净。 */
    private suspend fun SteppedClock.deliver(timeNanos: Long) {
        val slot = withTimeout(TimeoutMillis) { awaitRequest() }
        slot.complete(timeNanos)
        settle()
    }

    /** 让快照通知、`snapshotFlow` 与动画续体这些一次性的调度都跑完（每一步都是一次 dispatch）。 */
    private suspend fun settle() {
        repeat(8) { yield() }
    }

    /** 测试用「动画时长缩放」：与 Recomposer 的实现一样是快照状态，可以中途变化。 */
    private class TestDurationScale(initial: Float) : MotionDurationScale {
        val factor = mutableStateOf(initial)
        override val scaleFactor: Float get() = factor.value
    }

    private companion object {
        /** 松手时按下深度对应的缩放（`pressSquishGroup` 整卡点击回弹的起点）。 */
        const val StartScale = 0.94f

        /** 120Hz 帧间隔。 */
        const val FrameNanos = 8_000_000L

        /** 回放总时长：覆盖整段回弹（远大于约 1s 的停稳时间）。 */
        const val FramesMillis = 3_000L

        /** 盖住之前已经推进的帧序号（含）。 */
        const val CoveredAfterFrame = 3

        /** 重新可见后的第一帧在整段帧序列里的序号：隐藏了几十帧。 */
        const val ResumedAtFrame = 40

        /** 后段才盖住的帧序号（含）：约 440ms，隐藏期间改倍率时用它。 */
        const val CoveredLateFrame = 55

        /** 隐藏期间改成的非零倍率（播放时间按 4 倍重算）。 */
        const val ScaleQuarter = 0.25f

        /** 等待中改倍率后最多再放行的帧数：旧倍率那一帧 + 取样到新倍率的那一帧。 */
        const val MaxFramesAfterScaleChange = 3

        const val MotionScaleOn = 1f
        const val MotionScaleZero = 0f

        /** 等待中关掉动画后最多再放行的帧数：当前这一帧按旧倍率走完 + 下一帧跳过到终点。 */
        const val MaxFramesAfterScaleOff = 2
        const val TimeoutMillis = 5_000L

        /** 回弹的可见性阈值（0.0005）量级：弹簧在阈值内停住，结束值不必精确等于目标。 */
        const val SettledTolerance = 0.001f

        fun framesThrough(millis: Long): List<Long> = buildList {
            var time = 0L
            while (time <= millis * 1_000_000L) {
                add(time)
                time += FrameNanos
            }
        }
    }
}
