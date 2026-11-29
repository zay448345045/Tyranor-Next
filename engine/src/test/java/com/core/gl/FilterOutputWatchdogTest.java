package com.core.gl;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * {@link FilterOutputWatchdog} 的判活口径与计时边界：逐帧驱动（最近一次呈现）与事件驱动
 * （输出面还在）两种宿主共用同一状态机，回退时机必须从「进入非健康态」起算而不是从武装时刻。
 */
public final class FilterOutputWatchdogTest {

    @Test
    public void recentPresentationLivenessFallsBackOnlyAfterWindowSinceLastFrame() {
        FilterOutputWatchdog watchdog = new FilterOutputWatchdog(
                10_000L, FilterOutputWatchdog.Liveness.RECENT_PRESENTATION);

        // 刚呈现过：健康。
        assertEquals(FilterOutputWatchdog.Decision.HEALTHY,
                watchdog.poll(1_000L, false, false, true, true, true, 1_000L));
        // 窗口内仍健康。
        assertEquals(FilterOutputWatchdog.Decision.HEALTHY,
                watchdog.poll(10_999L, false, false, true, true, true, 1_000L));
        // 刚好到窗口：进入非健康态（从此刻起表），本轮返回 WAIT。
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(11_000L, false, false, true, false, true, 1_000L));
        // 非健康累计满窗口才回退。
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(20_999L, false, false, true, false, true, 1_000L));
        assertEquals(FilterOutputWatchdog.Decision.FALLBACK,
                watchdog.poll(21_000L, false, false, true, false, true, 1_000L));
    }

    /** 从未呈现：第一轮就进入非健康态，满窗口后回退（接上了却一帧不出的形态）。 */
    @Test
    public void neverPresentedFallsBackAfterWindow() {
        FilterOutputWatchdog watchdog = new FilterOutputWatchdog(
                10_000L, FilterOutputWatchdog.Liveness.RECENT_PRESENTATION);

        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(5_000L, false, false, true, true, false, 0L));
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(14_999L, false, false, true, true, false, 0L));
        assertEquals(FilterOutputWatchdog.Decision.FALLBACK,
                watchdog.poll(15_000L, false, false, true, true, false, 0L));
    }

    /** 暂停 / 刻意停帧 / stage 未就绪都只清零基线，绝不判失败。 */
    @Test
    public void pausedDeferredAndUnconfiguredStagesNeverFallBack() {
        FilterOutputWatchdog watchdog = new FilterOutputWatchdog(
                10_000L, FilterOutputWatchdog.Liveness.RECENT_PRESENTATION);
        for (long now = 0; now < 120_000L; now += 5_000L) {
            assertEquals(FilterOutputWatchdog.Decision.WAIT,
                    watchdog.poll(now, true, false, true, false, false, 0L));
            assertEquals(FilterOutputWatchdog.Decision.WAIT,
                    watchdog.poll(now, false, true, true, false, false, 0L));
            assertEquals(FilterOutputWatchdog.Decision.WAIT,
                    watchdog.poll(now, false, false, false, false, false, 0L));
        }
    }

    /**
     * 事件驱动宿主：首帧呈现后静止画面（长时间无新帧）也算健康，只要输出面还在；
     * 输出面断开则从断开那一刻起表，满窗口回退。
     */
    @Test
    public void persistentOutputLivenessTreatsIdleSceneAsHealthy() {
        FilterOutputWatchdog watchdog = new FilterOutputWatchdog(
                10_000L, FilterOutputWatchdog.Liveness.PERSISTENT_OUTPUT);

        assertEquals(FilterOutputWatchdog.Decision.HEALTHY,
                watchdog.poll(60_000L, false, false, true, true, true, 1_000L));
        assertEquals(FilterOutputWatchdog.Decision.HEALTHY,
                watchdog.poll(600_000L, false, false, true, true, true, 1_000L));

        // 输出面断开：进入非健康态。
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(601_000L, false, false, true, false, true, 1_000L));
        assertEquals(FilterOutputWatchdog.Decision.FALLBACK,
                watchdog.poll(611_000L, false, false, true, false, true, 1_000L));
    }

    /**
     * R1 修复 3：事件驱动宿主的首帧时机交由宿主启动期限兜底——首帧前只要输出面仍在，
     * 看门狗不因「一帧未出」单独判死，慢首帧（10-60s 内出首帧）不得在启动期限前被
     * 静默降级（旧口径按超时窗判死，已废弃）；首帧后静止画面同样健康。
     */
    @Test
    public void persistentOutputDefersFirstFrameTimingToHostStartupDeadline() {
        FilterOutputWatchdog watchdog = new FilterOutputWatchdog(
                10_000L, FilterOutputWatchdog.Liveness.PERSISTENT_OUTPUT);
        // 首帧前 + 输出面在：健康；超过一个（乃至多个）窗口也不判死，启动期限才是兜底。
        assertEquals(FilterOutputWatchdog.Decision.HEALTHY,
                watchdog.poll(1_000L, false, false, true, true, false, 0L));
        assertEquals(FilterOutputWatchdog.Decision.HEALTHY,
                watchdog.poll(59_000L, false, false, true, true, false, 0L));
        // 首帧后静止（长文本 / 等待点击）：输出面在即健康，PERSISTENT_OUTPUT 语义不变。
        assertEquals(FilterOutputWatchdog.Decision.HEALTHY,
                watchdog.poll(600_000L, false, false, true, true, true, 1_000L));
    }

    /** 首帧前输出面丢失：硬失败仍按窗口回退，不退化为永等宿主启动期限。 */
    @Test
    public void persistentOutputLostBeforeFirstFrameStillFallsBackAfterWindow() {
        FilterOutputWatchdog watchdog = new FilterOutputWatchdog(
                10_000L, FilterOutputWatchdog.Liveness.PERSISTENT_OUTPUT);
        assertEquals(FilterOutputWatchdog.Decision.HEALTHY,
                watchdog.poll(1_000L, false, false, true, true, false, 0L));
        // 输出面丢失：进入非健康态，满窗口回退（不因「尚未呈现」而延长或缩短）。
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(2_000L, false, false, true, false, false, 0L));
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(11_999L, false, false, true, false, false, 0L));
        assertEquals(FilterOutputWatchdog.Decision.FALLBACK,
                watchdog.poll(12_000L, false, false, true, false, false, 0L));
    }

    /** 瞬时断连后恢复呈现：基线清零，下一轮断连重新从「进入非健康态」那一刻起算。 */
    @Test
    public void recoveryResetsBaseline() {
        FilterOutputWatchdog watchdog = new FilterOutputWatchdog(
                10_000L, FilterOutputWatchdog.Liveness.RECENT_PRESENTATION);
        // 刚呈现过：健康。
        assertEquals(FilterOutputWatchdog.Decision.HEALTHY,
                watchdog.poll(5_000L, false, false, true, true, true, 100L));
        // 超过窗口没有新帧：进入非健康态，基线在此刻（而不是最后呈现时刻）起表。
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(12_000L, false, false, true, false, true, 100L));
        // 中途恢复呈现：健康且清零基线。
        assertEquals(FilterOutputWatchdog.Decision.HEALTHY,
                watchdog.poll(13_000L, false, false, true, true, true, 12_900L));
        // 再次断流：从这一刻重新起表；若未清零，这里会沿用 12_000 的旧基线立刻回退。
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(24_000L, false, false, true, false, true, 12_900L));
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(33_999L, false, false, true, false, true, 12_900L));
        assertEquals(FilterOutputWatchdog.Decision.FALLBACK,
                watchdog.poll(34_000L, false, false, true, false, true, 12_900L));
    }

    /**
     * R18-10：逐帧宿主呈现过之后输出面丢失（TextureView 销毁 / attach 持续静默失败），
     * 即使「最近一次呈现」仍在窗口内也必须立即进入非健康态——否则回退要等两个 timeout；
     * 窗口内自愈重挂成功则恢复健康并清零基线，再次丢失只需一个窗口就回退。
     */
    @Test
    public void recentPresentationTreatsMissingOutputAsUnhealthyEvenWithinWindow() {
        FilterOutputWatchdog watchdog = new FilterOutputWatchdog(
                10_000L, FilterOutputWatchdog.Liveness.RECENT_PRESENTATION);
        // 刚呈现过：健康。
        assertEquals(FilterOutputWatchdog.Decision.HEALTHY,
                watchdog.poll(1_000L, false, false, true, true, true, 1_000L));
        // 1s 后输出面丢失：最近呈现仍在窗口内，但必须立即起表（旧口径会误判 HEALTHY）。
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(2_000L, false, false, true, false, true, 1_000L));
        // 自愈重挂成功：恢复健康并清零基线。
        assertEquals(FilterOutputWatchdog.Decision.HEALTHY,
                watchdog.poll(5_000L, false, false, true, true, true, 1_000L));
        // 再次丢失且自愈始终失败：一个窗口后回退（若未清零会沿用 2_000 的旧基线提前触发）。
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(6_000L, false, false, true, false, true, 1_000L));
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(15_999L, false, false, true, false, true, 1_000L));
        assertEquals(FilterOutputWatchdog.Decision.FALLBACK,
                watchdog.poll(16_000L, false, false, true, false, true, 1_000L));
    }

    @Test
    public void remainingMsAndResetAreConsistent() {
        FilterOutputWatchdog watchdog = new FilterOutputWatchdog(
                8_000L, FilterOutputWatchdog.Liveness.RECENT_PRESENTATION);
        // 尚未进入非健康态：给出完整窗口。
        assertEquals(8_000L, watchdog.remainingMs(0L));
        assertEquals(FilterOutputWatchdog.Decision.WAIT,
                watchdog.poll(1_000L, false, false, true, false, false, 0L));
        // 已进入非健康态：剩余量随时间递减。
        assertEquals(5_000L, watchdog.remainingMs(4_000L));
        watchdog.reset();
        assertEquals(8_000L, watchdog.remainingMs(4_000L));
        assertTrue(watchdog.remainingMs(4_000L) > 0L);
    }

    @Test(expected = IllegalArgumentException.class)
    public void nonPositiveTimeoutIsRejected() {
        new FilterOutputWatchdog(0L, FilterOutputWatchdog.Liveness.RECENT_PRESENTATION);
    }

    @Test(expected = IllegalArgumentException.class)
    public void nullLivenessIsRejected() {
        new FilterOutputWatchdog(1_000L, null);
    }
}