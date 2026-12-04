package com.core.ons;

/**
 * ONScripter 从代理滤镜路径回退直出路径时的 SDL 窗口交接编排。
 *
 * <p>销毁代理面之前须先请求 SDL 原生渲染线程暂停并释放旧 EGL 上下文；随后再触发
 * {@code onNativeSurfaceDestroyed}（会清空 {@code ANativeWindow}），再经
 * {@code onNativeSurfaceCreated} 重取直出 Surface、恢复几何并通知 {@code changed}，
 * 并在原先处于运行态时恢复原生渲染线程。</p>
 */
public final class OnsDirectFallback {
    public interface Actions {
        boolean pauseNativeForTeardown();
        void onNativeSurfaceDestroyed();
        boolean hasValidDirectSurface();
        void onNativeSurfaceCreated();
        void restoreDirectGeometry();
        void onNativeSurfaceChanged();
        void resumeNativeAfterFallback();
        void releaseProxy();
    }

    private OnsDirectFallback() {}

    public static void execute(Actions actions) {
        if (actions == null) {
            return;
        }
        boolean pausedForTeardown = actions.pauseNativeForTeardown();
        actions.onNativeSurfaceDestroyed();
        if (actions.hasValidDirectSurface()) {
            actions.onNativeSurfaceCreated();
            actions.restoreDirectGeometry();
            actions.onNativeSurfaceChanged();
            if (pausedForTeardown) {
                actions.resumeNativeAfterFallback();
            }
        } else {
            actions.restoreDirectGeometry();
        }
        actions.releaseProxy();
    }
}
