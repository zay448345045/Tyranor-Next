package com.core.engine;

import android.app.Activity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.ViewGroup;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * {@link EngineSurfaceStartupController} 的行为契约：无探针时 {@code reveal()} 是唯一的就绪
 * 信号，且只在「由 loading 态转出」时回调宿主一次；销毁后所有入口都是安全空操作。
 *
 * <p>这里只用公开 API 断言，不反射私有字段——反射断言会镜像实现而不是行为。加载层经
 * {@link EngineSurfaceStartupController.OverlayFactory} 注入假实现，因此能覆盖
 * 「挂上 → reveal → 宿主恰好被通知一次」这条主路径，而不必构造真实视图层级（真
 * {@code EngineStartupOverlay} 会读 {@code R.array.engine_startup_quotes}，JVM 下不可用）。</p>
 */
public final class EngineSurfaceStartupControllerTest {

    /** 记录挂载 / 揭示 / 释放次数的假加载层。 */
    private static final class FakeOverlay implements EngineSurfaceStartupController.Overlay {
        int attachToCalls;
        int attachWindowCalls;
        int revealCalls;
        int failCalls;
        int disposeCalls;
        boolean loading = true;
        ViewGroup lastParent;

        @Override public void attachTo(ViewGroup parent) { attachToCalls++; lastParent = parent; }
        @Override public void attachToWindow() { attachWindowCalls++; }
        @Override public void reveal() { revealCalls++; loading = false; }
        @Override public void fail(CharSequence message) { failCalls++; loading = false; }
        @Override public void dispose() { disposeCalls++; loading = false; }
        @Override public boolean isLoading() { return loading; }
    }

    /** 记录工厂调用次数，便于断言「重挂不重建加载层」。 */
    private static final class CountingFactory
            implements EngineSurfaceStartupController.OverlayFactory {
        final FakeOverlay overlay = new FakeOverlay();
        int created;
        @Override public EngineSurfaceStartupController.Overlay create(Activity activity) {
            created++;
            return overlay;
        }
    }

    private static EngineSurfaceStartupController controller(
            Runnable onReady, CountingFactory factory) {
        return new EngineSurfaceStartupController(new Activity(), onReady, false, factory);
    }

    /**
     * 空 ViewGroup 占位。stub `android.jar` 里 `ViewGroup` 没有可直接实例化的构造，这里用最小
     * 子类满足类型即可——控制器只用它做 null 判定与透传，不读它的任何属性。
     */
    private static ViewGroup newParent() {
        return new ViewGroup(null) {
            @Override protected void onLayout(boolean changed, int l, int t, int r, int b) { }
        };
    }

    /** 空 SurfaceHolder：只满足 addCallback / removeCallback 与 getSurface 契约。 */
    private static SurfaceHolder holder() {
        return new SurfaceHolder() {
            @Override public void addCallback(Callback callback) { }
            @Override public void removeCallback(Callback callback) { }
            @Override public boolean isCreating() { return false; }
            @Override @Deprecated public void setType(int type) { }
            @Override public void setFixedSize(int width, int height) { }
            @Override public void setSizeFromLayout() { }
            @Override public void setFormat(int format) { }
            @Override public void setKeepScreenOn(boolean screenOn) { }
            @Override public android.graphics.Canvas lockCanvas() { return null; }
            @Override public android.graphics.Canvas lockCanvas(android.graphics.Rect dirty) { return null; }
            @Override public void unlockCanvasAndPost(android.graphics.Canvas canvas) { }
            @Override public android.graphics.Rect getSurfaceFrame() { return null; }
            @Override public Surface getSurface() { return null; }
        };
    }

    @Test
    public void nullActivityIsRejected() {
        try {
            new EngineSurfaceStartupController(null);
            throw new AssertionError("null activity must be rejected");
        } catch (IllegalArgumentException expected) {
            // Contract: startup controller requires a host Activity.
        }
    }

    /** 从未挂载加载层：{@code isLoading()} 为假，{@code reveal()} 不得触发宿主就绪回调。 */
    @Test
    public void revealWithoutOverlayDoesNotNotifyHost() {
        AtomicInteger readyCalls = new AtomicInteger();
        EngineSurfaceStartupController controller = new EngineSurfaceStartupController(
                new Activity(), readyCalls::incrementAndGet, false);

        assertFalse(controller.isLoading());
        controller.reveal();
        assertEquals(0, readyCalls.get());
        controller.dispose();
        assertEquals(0, readyCalls.get());
    }

    /** 挂载空父容器被安全忽略（不建加载层、不回调）。 */
    @Test
    public void attachOverlayOnlyWithNullParentIsSafeNoOp() {
        AtomicInteger readyCalls = new AtomicInteger();
        EngineSurfaceStartupController controller = new EngineSurfaceStartupController(
                new Activity(), readyCalls::incrementAndGet, false);
        controller.attachOverlayOnly(null);
        assertFalse(controller.isLoading());
        controller.reveal();
        assertEquals(0, readyCalls.get());
    }

    /**
     * 主路径（R18-14）：{@code attachOverlayOnly → reveal} 通知宿主恰好一次，
     * 重复 {@code reveal} 与后续暂停 / 焦点变化都不再通知、也不把界面判成失败。
     */
    @Test
    public void attachOverlayOnlyThenRevealNotifiesTheHostExactlyOnce() {
        AtomicInteger readyCalls = new AtomicInteger();
        CountingFactory factory = new CountingFactory();
        EngineSurfaceStartupController controller = controller(readyCalls::incrementAndGet, factory);

        controller.attachOverlayOnly(newParent());
        assertEquals("加载层必须只建一次", 1, factory.created);
        assertEquals(1, factory.overlay.attachToCalls);
        assertEquals(0, factory.overlay.attachWindowCalls);
        assertTrue(controller.isLoading());

        controller.reveal();
        assertEquals(1, readyCalls.get());
        assertEquals(1, factory.overlay.revealCalls);
        assertFalse(controller.isLoading());

        // 已就绪：重复 reveal、暂停、焦点变化都不得重复通知或转成失败。
        controller.reveal();
        controller.onPause();
        controller.onResume();
        controller.onWindowFocusChanged(false);
        controller.onWindowFocusChanged(true);
        assertEquals(1, readyCalls.get());
        assertEquals(1, factory.overlay.revealCalls);
        assertEquals(0, factory.overlay.failCalls);

        controller.dispose();
        assertEquals(1, factory.overlay.disposeCalls);
    }

    /**
     * 先 {@code attachTo}（经典探针宿主）再 {@code attachOverlayOnly}（滤镜宿主）：加载层复用、
     * 不重建，且这次挂载会重新 attach 到新父容器，reveal 仍是唯一的就绪信号。
     */
    @Test
    public void reattachingFromProbeHostToOverlayOnlyKeepsOneOverlay() {
        AtomicInteger readyCalls = new AtomicInteger();
        CountingFactory factory = new CountingFactory();
        EngineSurfaceStartupController controller = controller(readyCalls::incrementAndGet, factory);
        ViewGroup first = newParent();
        ViewGroup second = newParent();

        controller.attachTo(first, holder());
        assertEquals(1, factory.created);
        assertEquals(1, factory.overlay.attachToCalls);
        assertSame(first, factory.overlay.lastParent);

        controller.attachOverlayOnly(second);
        assertEquals("重挂不得重建加载层", 1, factory.created);
        assertEquals(2, factory.overlay.attachToCalls);
        assertSame(second, factory.overlay.lastParent);

        controller.reveal();
        assertEquals(1, readyCalls.get());
        controller.dispose();
        assertEquals(1, factory.overlay.disposeCalls);
    }

    /** 窗口式挂载（NativeActivity 已占用的 Surface）走 {@code attachToWindow}。 */
    @Test
    public void attachToWindowUsesTheWindowForm() {
        AtomicInteger readyCalls = new AtomicInteger();
        CountingFactory factory = new CountingFactory();
        EngineSurfaceStartupController controller = controller(readyCalls::incrementAndGet, factory);

        controller.attachToWindow();
        assertEquals(1, factory.created);
        assertEquals(1, factory.overlay.attachWindowCalls);
        assertEquals(0, factory.overlay.attachToCalls);

        controller.reveal();
        assertEquals(1, readyCalls.get());
        controller.dispose();
    }

    /** 宿主就绪回调抛异常时不得逃出 {@code reveal()}（否则会把宿主 bug 变成 UI 线程崩溃）。 */
    @Test
    public void throwingHostCallbackDoesNotEscapeReveal() {
        CountingFactory factory = new CountingFactory();
        EngineSurfaceStartupController controller = controller(() -> {
            throw new IllegalStateException("host bug");
        }, factory);
        controller.attachOverlayOnly(newParent());
        controller.reveal(); // 不得抛出
        assertFalse(controller.isLoading());
        controller.dispose();
    }

    /** 销毁幂等，且销毁后的每个公开入口都被 {@code disposed} 挡住。 */
    @Test
    public void disposeIsIdempotentAndGuardsEveryEntryPoint() {
        AtomicInteger readyCalls = new AtomicInteger();
        EngineSurfaceStartupController controller = new EngineSurfaceStartupController(
                new Activity(), readyCalls::incrementAndGet, false);
        controller.dispose();
        controller.dispose();
        controller.reveal();
        controller.onResume();
        controller.onPause();
        controller.onWindowFocusChanged(true);
        controller.onWindowFocusChanged(false);
        assertFalse(controller.isLoading());
        assertEquals(0, readyCalls.get());
    }

    /** 销毁后即使已挂载加载层也不再揭示、不再通知。 */
    @Test
    public void disposeAfterAttachStopsFurtherNotification() {
        AtomicInteger readyCalls = new AtomicInteger();
        CountingFactory factory = new CountingFactory();
        EngineSurfaceStartupController controller = controller(readyCalls::incrementAndGet, factory);
        controller.attachOverlayOnly(newParent());
        controller.dispose();
        controller.reveal();
        assertEquals(0, readyCalls.get());
        assertEquals(0, factory.overlay.revealCalls);
        assertEquals(1, factory.overlay.disposeCalls);
        assertNotNull(factory.overlay);
    }

    /** 未销毁时 {@code onPause()} 与 {@code onResume()} 可反复调用，不应抛异常或改坏状态。 */
    @Test
    public void pauseResumeAreRepeatableWhileAlive() {
        AtomicInteger readyCalls = new AtomicInteger();
        EngineSurfaceStartupController controller = new EngineSurfaceStartupController(
                new Activity(), readyCalls::incrementAndGet, false);
        controller.onResume();
        controller.onPause();
        controller.onPause();
        controller.onResume();
        controller.onWindowFocusChanged(true);
        controller.onWindowFocusChanged(false);
        assertFalse(controller.isLoading());
        assertEquals(0, readyCalls.get());
        controller.dispose();
    }
}