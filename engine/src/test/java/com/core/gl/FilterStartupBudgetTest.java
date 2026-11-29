package com.core.gl;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link FilterStartupBudget} 的两条顺延规则：暂停只保留剩余期限（反复前后台切换不得无限
 * 顺延最终期限），OP 视频播放结束后按完整窗口重新判定。
 */
public final class FilterStartupBudgetTest {

    private static final long WINDOW = 60_000L;

    @Test
    public void armedBudgetExpiresAfterFullWindow() {
        FilterStartupBudget budget = new FilterStartupBudget(WINDOW);
        budget.arm(0L);
        assertTrue(budget.isArmed());
        assertTrue(budget.isRunning());
        assertFalse(budget.expired(59_999L));
        assertTrue(budget.expired(60_000L));
    }

    /** 暂停只冻结「已经剩多少」：恢复后按剩余期限继续，不重投完整 60s。 */
    @Test
    public void pauseKeepsRemainingWindowInsteadOfRestarting() {
        FilterStartupBudget budget = new FilterStartupBudget(WINDOW);
        budget.arm(0L);

        // 用了 20s 后进后台：剩 40s。
        budget.pause(20_000L);
        assertFalse(budget.isRunning());
        assertEquals(40_000L, budget.remainingMs(20_000L));

        // 后台待 10 分钟：冻结期间不得到期。
        assertFalse(budget.expired(620_000L));
        assertEquals(40_000L, budget.remainingMs(620_000L));

        // 回前台：只剩 40s，而不是重新 60s。
        budget.resume(620_000L);
        assertTrue(budget.isRunning());
        assertEquals(40_000L, budget.remainingMs(620_000L));
        assertFalse(budget.expired(659_999L));
        assertTrue(budget.expired(660_000L));
    }

    /** 反复前后台切换：每次只冻结/恢复剩余值，最终期限不会被推后。 */
    @Test
    public void repeatedPauseResumeDoesNotExtendFinalDeadline() {
        FilterStartupBudget budget = new FilterStartupBudget(WINDOW);
        budget.arm(0L);

        long now = 0L;
        for (int i = 0; i < 20; i++) {
            now += 2_000L;
            budget.pause(now);
            now += 30_000L; // 后台久留
            budget.resume(now);
        }
        // 实际前台耗时 40s，剩余 20s；切了多少次后台都一样。
        assertEquals(20_000L, budget.remainingMs(now));
        assertFalse(budget.expired(now + 19_999L));
        assertTrue(budget.expired(now + 20_000L));
    }

    /** OP 视频播放期间冻结，播放结束后按完整窗口重新判定。 */
    @Test
    public void endDeferralRestoresFullWindow() {
        FilterStartupBudget budget = new FilterStartupBudget(WINDOW);
        budget.arm(0L);
        // 播片开始：已用 55s，剩 5s。
        budget.beginDeferral(55_000L);
        assertEquals(5_000L, budget.remainingMs(55_000L));
        assertFalse(budget.expired(600_000L));

        // 播片结束：重置完整 60s，而不是沿用 5s。
        budget.endDeferral(600_000L);
        assertEquals(WINDOW, budget.remainingMs(600_000L));
        assertFalse(budget.expired(659_999L));
        assertTrue(budget.expired(660_000L));
    }

    @Test
    public void cancelStopsExpiring() {
        FilterStartupBudget budget = new FilterStartupBudget(WINDOW);
        budget.arm(0L);
        budget.cancel();
        assertFalse(budget.isArmed());
        assertFalse(budget.isRunning());
        assertFalse(budget.expired(10_000_000L));
        assertEquals(0L, budget.remainingMs(10_000_000L));
    }

    /** 未武装时任何调用都是安全空操作（首次 openGame 之前 / 已回退之后）。 */
    @Test
    public void unarmedBudgetIsInert() {
        FilterStartupBudget budget = new FilterStartupBudget(WINDOW);
        budget.resume(1_000L);
        budget.pause(1_000L);
        budget.endDeferral(1_000L);
        assertFalse(budget.isArmed());
        assertFalse(budget.isRunning());
        assertFalse(budget.expired(1_000_000L));
    }

    /** 暂停后未恢复、但被直接读取剩余值：返回冻结值。 */
    @Test
    public void remainingIsStableWhileFrozen() {
        FilterStartupBudget budget = new FilterStartupBudget(WINDOW);
        budget.arm(0L);
        budget.pause(10_000L);
        assertEquals(50_000L, budget.remainingMs(10_000L));
        assertEquals(50_000L, budget.remainingMs(999_000L));
    }

    @Test(expected = IllegalArgumentException.class)
    public void nonPositiveWindowIsRejected() {
        new FilterStartupBudget(0L);
    }
}