package com.tyranor.next.ui.common.page

import android.os.Handler
import android.os.Looper
import com.tyranor.next.ui.common.HotStartGuardTimeoutMillis

/**
 * 「从多任务 / 桌面切回后立刻返回」的热启动守卫（同窗口版）。
 *
 * 根因与 `AppScreenActivity` 里那段一样：从最近任务点回应用时，系统用桌面的远程转场播放拉起动画（约 0.63s）。
 * 二级页改成同一窗口之后，已经没有「CLOSE 转场被合并进 TO_FRONT」这回事，但等价的问题还在——
 * 窗口在这段时间里可能还没真正可见，此时发起返回，420ms 的侧推就会在用户看不到的地方播完（「一帧消失」）。
 * 所以：从外部恢复前台（不是栈内操作造成的）且栈非空时，先把返回记下来，等 `onEnterAnimationComplete`
 * （拉起动画真正结束）再放行；信号没来就按 [HotStartGuardTimeoutMillis] 兜底。
 *
 * 与 Activity 路径的区别只有动作：那边的守卫拦住系统返回、之后重新分发；这里改为「暂缓 pop 的提交」——
 * 记下这次返回请求，放行时执行一次完整的主界面返回（与用户此刻再按一次返回等价）。
 *
 * 只在主线程访问。
 */
internal class HostBackGuard {
    private val handler = Handler(Looper.getMainLooper())
    private var resumeCount = 0
    private var childLaunched = false
    private var armed = false
    private var deferred = false

    /** 栈是否非空（由同窗口宿主绑定；未绑定时恒为 false）。 */
    var hasPages: (() -> Boolean)? = null

    /** 执行一次「返回」（由同窗口宿主绑定 = 发起栈顶返回）。 */
    var performBack: (() -> Unit)? = null

    private val timeout = Runnable { release() }

    /** 本窗口自己拉起过别的页面（Activity 路径）：之后的 onResume 是下层页面的正常返回，不是桌面拉起。 */
    fun onChildLaunchRequested() {
        childLaunched = true
    }

    /** 拉起失败（ActivityNotFoundException 等）：别让旗标残留，免得下一次真正的热启动漏掉返回拦截。 */
    fun onChildLaunchFailed() {
        childLaunched = false
    }

    fun onResume() {
        // 首次 onResume 是本窗口自己的进场；之后没有拉起过子页就恢复前台的，只会是从多任务 / 桌面 / 别的应用切回
        val resumedFromOutside = resumeCount > 0 && !childLaunched
        resumeCount++
        childLaunched = false
        cancel()
        if (resumedFromOutside && hasPages?.invoke() == true) {
            armed = true
            handler.postDelayed(timeout, HotStartGuardTimeoutMillis)
        }
    }

    fun onEnterAnimationComplete() {
        release()
    }

    /** 又离开了前台：之前记下的返回已经没有意义。 */
    fun onPause() {
        cancel()
    }

    /** 拦下这次返回（返回 true = 已记下，放行时补发）。 */
    fun interceptBack(): Boolean {
        if (!armed) return false
        deferred = true
        return true
    }

    private fun release() {
        handler.removeCallbacks(timeout)
        armed = false
        if (deferred) {
            deferred = false
            if (hasPages?.invoke() == true) performBack?.invoke()
        }
    }

    private fun cancel() {
        handler.removeCallbacks(timeout)
        armed = false
        deferred = false
    }
}
