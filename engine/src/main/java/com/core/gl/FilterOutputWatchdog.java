package com.core.gl;

/**
 * 滤镜输出健康判据：把「何时该回退」从宿主的 {@code Handler} / {@code Choreographer} 编排里
 * 抽成纯状态机，供 {@code FramebufferGameActivity} 与 {@code ONScripter} 共用，并可在 JVM 上
 * 用固定时间戳验证，而不必靠真机复现。
 *
 * <p>两种判活口径：</p>
 * <ul>
 *   <li>{@link Liveness#RECENT_PRESENTATION}：逐帧驱动的宿主（RealLive / AVG32 / UK2）。
 *       每次提交都会尝试呈现，输出面仍在且「最近一次成功 {@code eglSwapBuffers}」在窗口内
 *       即健康；接上了却一帧不出（帧被池门拒绝、同尺寸 OOM 闩锁、引擎停摆）同样超时回退；
 *       输出面丢失后立即视为非健康态起表，由宿主在窗口内自愈重挂，超时则回退。</li>
 *   <li>{@link Liveness#PERSISTENT_OUTPUT}：事件驱动的宿主（ONScripter）。静止画面（等待点击、
 *       长文本）与「还在等首帧」都不是失败信号：只要输出面仍在即健康——首帧何时出现由
 *       宿主的启动期限兜底（R1 修复 3：慢首帧不得在启动期限前被看门狗按超时窗静默降级），
 *       输出面丢失仍按窗口回退（硬失败保留合理时延，不退化为永等启动期限）。</li>
 * </ul>
 *
 * <p>计时口径：舞台未就绪、宿主暂停或刻意不产帧（如 OP 视频覆盖播放）期间清零基线不计时；
 * 健康态同样清零，使稳态下的瞬时断连从断连那一刻重新起表。</p>
 */
public final class FilterOutputWatchdog {
    public enum Liveness {
        /** 逐帧驱动：最近一次成功呈现仍在窗口内即健康。 */
        RECENT_PRESENTATION,
        /** 事件驱动：输出面在即健康（首帧时机与静止画面都交由宿主侧判据兜底）。 */
        PERSISTENT_OUTPUT,
    }

    public enum Decision { HEALTHY, WAIT, FALLBACK }

    private final long timeoutMs;
    private final Liveness liveness;
    private long unhealthySinceMs;

    public FilterOutputWatchdog(long timeoutMs, Liveness liveness) {
        if (timeoutMs <= 0L) throw new IllegalArgumentException("timeout must be positive");
        if (liveness == null) throw new IllegalArgumentException("liveness must not be null");
        this.timeoutMs = timeoutMs;
        this.liveness = liveness;
    }

    /**
     * 每次轮询调用一次；无副作用于调用方，只推进内部基线。
     *
     * @param nowMs              当前 {@code elapsedRealtime} 毫秒
     * @param paused             宿主已暂停（含分屏 paused-but-visible）：不计时
     * @param deferred           宿主刻意不产帧（OP 视频覆盖播放等）：不计时
     * @param stageConfigured    舞台已就绪；未就绪前没有可比对的输出面，不计时
     * @param outputAttached     当前是否持有输出 EGL 面
     * @param presentedOnce      是否已至少成功呈现过一帧（{@link Liveness#PERSISTENT_OUTPUT}
     *                           不再以「已呈现过」为健康前提，见类注释；保留入参以稳定宿主调用）
     * @param lastPresentedAtMs  最近一次成功呈现的时间戳（0 表示从未呈现）
     * @return {@link Decision#HEALTHY} 维持健康、{@link Decision#WAIT} 继续观察、
     *         {@link Decision#FALLBACK} 期限已到应回退
     */
    public Decision poll(long nowMs, boolean paused, boolean deferred, boolean stageConfigured,
                         boolean outputAttached, boolean presentedOnce, long lastPresentedAtMs) {
        if (paused || deferred || !stageConfigured) {
            unhealthySinceMs = 0L;
            return Decision.WAIT;
        }
        if (isAlive(nowMs, outputAttached, presentedOnce, lastPresentedAtMs)) {
            unhealthySinceMs = 0L;
            return Decision.HEALTHY;
        }
        if (unhealthySinceMs == 0L) unhealthySinceMs = nowMs;
        if (nowMs - unhealthySinceMs >= timeoutMs) {
            unhealthySinceMs = 0L;
            return Decision.FALLBACK;
        }
        return Decision.WAIT;
    }

    private boolean isAlive(long nowMs, boolean outputAttached, boolean presentedOnce,
                            long lastPresentedAtMs) {
        // 「没有输出面」在两种口径下都不是健康态。逐帧宿主的输出面被销毁后
        // （TextureView 销毁回调 / attach 持续静默失败）帧循环已停、1Hz 自愈空转，
        // 看门狗是唯一兜底；若仍按「最近呈现过」判健康，回退要等健康窗口 +
        // 非健康窗口两个 timeout 才会触发。
        if (!outputAttached) {
            return false;
        }
        if (liveness == Liveness.PERSISTENT_OUTPUT) {
            // R1 修复 3：事件驱动宿主的首帧时机不归看门狗计时——「接上了却一帧不出」
            // （慢首帧、脚本停摆）交由宿主启动期限兜底，不在期限前按超时窗静默降级；
            // 静止画面（等待点击、长文本）同样健康。输出面丢失已在上方判非健康。
            return true;
        }
        return lastPresentedAtMs > 0L && nowMs - lastPresentedAtMs < timeoutMs;
    }

    /** 距回退还剩多久（毫秒）；尚未进入非健康态时返回完整窗口，便于宿主安排下一次轮询。 */
    public long remainingMs(long nowMs) {
        if (unhealthySinceMs == 0L) return timeoutMs;
        return Math.max(0L, timeoutMs - (nowMs - unhealthySinceMs));
    }

    /** 暂停 / 回退 / 销毁时清零，使下一次断连从断连那一刻重新起表。 */
    public void reset() {
        unhealthySinceMs = 0L;
    }
}