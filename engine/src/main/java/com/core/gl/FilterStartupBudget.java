package com.core.gl;

/**
 * 滤镜模式启动最终期限（引擎在期限内始终不产帧 / 始终未请求 native surface 时回退直出）。
 *
 * <p>把原先散落在宿主 Activity 里的 {@code Handler} 计时口径收成纯状态机，使「暂停 / 恢复按
 * <em>剩余</em>期限顺延」「OP 视频播放期间顺延、播片结束后重置<em>完整</em>窗口」两条规则
 * 各只有一处实现，并能用固定时间戳在 JVM 上验证。</p>
 *
 * <p>为什么两种顺延不同：</p>
 * <ul>
 *   <li>用户反复前后台切换不应把最终期限无限推后，所以暂停只冻结已经剩多少、恢复时接着用；
 *       否则「切一次后台就再等 60s」意味着永不回退。</li>
 *   <li>OP 视频播放期间引擎本来就不产帧（画面由视频覆盖层呈现），这段时间不该被计入启动失败；
 *       播片结束后要按一个完整窗口重新判定，否则长片头会把正常启动窗口耗光。</li>
 * </ul>
 *
 * <p>纯 Java，不依赖 {@code Handler}；宿主只负责在到点时调用 {@link #expired(long)}。</p>
 */
public final class FilterStartupBudget {
    private final long windowMs;
    private boolean armed;
    private boolean frozen;
    private long remainingMs;
    private long deadlineMs;

    public FilterStartupBudget(long windowMs) {
        if (windowMs <= 0L) throw new IllegalArgumentException("window must be positive");
        this.windowMs = windowMs;
    }

    public long windowMs() {
        return windowMs;
    }

    /** 首次武装（加载层挂上）或需要整体重来（新的启动判定）时使用完整窗口。 */
    public void arm(long nowMs) {
        armed = true;
        frozen = false;
        remainingMs = windowMs;
        deadlineMs = nowMs + windowMs;
    }

    /**
     * 宿主回到前台：冻结过就接着用剩余期限，未冻结则保持原期限不变。
     *
     * <p>不重新投递完整窗口，是因为反复前后台切换不得不断顺延最终期限。</p>
     */
    public void resume(long nowMs) {
        if (!armed) return;
        if (frozen) {
            frozen = false;
            deadlineMs = nowMs + remainingMs;
        }
    }

    /** 宿主暂停：冻结「已经剩多少」，恢复时按剩余期限继续。 */
    public void pause(long nowMs) {
        if (!armed) return;
        remainingMs = remainingMs(nowMs);
        frozen = true;
    }

    /** OP 视频开始播放：冻结剩余期限，播片期间不计时。 */
    public void beginDeferral(long nowMs) {
        pause(nowMs);
    }

    /**
     * OP 视频播放结束：按<strong>完整</strong>窗口重新判定（文档明确的顺延口径），
     * 避免长片头把正常启动窗口耗光后立刻回退。
     */
    public void endDeferral(long nowMs) {
        if (!armed) return;
        frozen = false;
        remainingMs = windowMs;
        deadlineMs = nowMs + windowMs;
    }

    /** 盖章完成（首帧呈现 / 回退直出）：此后不再到期。 */
    public void cancel() {
        armed = false;
        frozen = false;
        remainingMs = 0L;
        deadlineMs = 0L;
    }

    public boolean isArmed() {
        return armed;
    }

    /** 是否仍在计时（未冻结、未完成）。冻结期间即使已过原期限也不算到期。 */
    public boolean isRunning() {
        return armed && !frozen;
    }

    /** 剩余毫秒；冻结时返回冻结值，未武装时返回 0。 */
    public long remainingMs(long nowMs) {
        if (!armed) return 0L;
        if (frozen) return remainingMs;
        return Math.max(0L, deadlineMs - nowMs);
    }

    /** 只应在宿主确认仍在加载态时调用；返回 {@code true} 表示应当回退。 */
    public boolean expired(long nowMs) {
        return armed && !frozen && nowMs >= deadlineMs;
    }
}