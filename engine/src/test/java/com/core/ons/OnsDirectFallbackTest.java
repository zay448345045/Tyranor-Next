package com.core.ons;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link OnsDirectFallback} 的回退编排回归：顺序、直出 Surface 有效性与「回退前已暂停」分支。
 *
 * <p>标志位本身（{@code mIsSurfaceReady}）只能由宿主在设备上观察，这里锁定无需 Android 就能
 * 断言的那一半语义：无论回退前是否处于运行态，{@code onNativeSurfaceChanged()} 都必须执行，
 * 只有运行态恢复 {@code resumeNativeAfterFallback()} 受「先前是否运行」约束。</p>
 */
public final class OnsDirectFallbackTest {

    /** 运行中回退：暂停 → 销毁 → 创建 → 还原几何 → changed → resume → 释放代理。 */
    @Test
    public void resumedSessionRunsFullSequenceIncludingResume() {
        List<String> calls = new ArrayList<>();
        OnsDirectFallback.execute(new RecordingActions(calls, /* wasResumed = */ true, /* directValid = */ true));

        assertEquals(Arrays.asList("pause", "destroy", "create", "geometry", "changed", "resume", "release"),
                calls);
    }

    /**
     * 回退前 SDL 已暂停：不恢复运行态，但 Surface 就绪标志仍必须由 {@code changed} 独立恢复——
     * 宿主正是在 {@code onNativeSurfaceChanged()} 里按直出 Surface 是否有效置位，
     * 否则 {@code handleNativeState()} 永远不会把原生线程拉回来。
     */
    @Test
    public void pausedSessionStillNotifiesChangedButSkipsResume() {
        List<String> calls = new ArrayList<>();
        OnsDirectFallback.execute(new RecordingActions(calls, /* wasResumed = */ false, /* directValid = */ true));

        assertEquals(Arrays.asList("pause", "destroy", "create", "geometry", "changed", "release"), calls);
        assertFalse("回退前已暂停时不得恢复运行态", calls.contains("resume"));
        assertTrue("Surface 就绪标志只能由 changed 恢复", calls.contains("changed"));
    }

    /** 直出 Surface 无效：不重取窗口、不通知 changed / resume，只还原几何后释放代理。 */
    @Test
    public void invalidDirectSurfaceSkipsSurfaceCallbacks() {
        List<String> calls = new ArrayList<>();
        OnsDirectFallback.execute(new RecordingActions(calls, /* wasResumed = */ true, /* directValid = */ false));

        assertEquals(Arrays.asList("pause", "destroy", "geometry", "release"), calls);
    }

    private static final class RecordingActions implements OnsDirectFallback.Actions {
        private final List<String> calls;
        private final boolean wasResumed;
        private final boolean directValid;

        RecordingActions(List<String> calls, boolean wasResumed, boolean directValid) {
            this.calls = calls;
            this.wasResumed = wasResumed;
            this.directValid = directValid;
        }

        @Override public boolean pauseNativeForTeardown() {
            calls.add("pause");
            return wasResumed;
        }

        @Override public void onNativeSurfaceDestroyed() { calls.add("destroy"); }

        @Override public boolean hasValidDirectSurface() { return directValid; }

        @Override public void onNativeSurfaceCreated() { calls.add("create"); }

        @Override public void restoreDirectGeometry() { calls.add("geometry"); }

        @Override public void onNativeSurfaceChanged() { calls.add("changed"); }

        @Override public void resumeNativeAfterFallback() { calls.add("resume"); }

        @Override public void releaseProxy() { calls.add("release"); }
    }
}