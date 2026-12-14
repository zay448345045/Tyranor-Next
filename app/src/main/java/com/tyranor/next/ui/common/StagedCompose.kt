package com.tyranor.next.ui.common

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import com.tyranor.next.ui.common.motion.LocalPageEnter
import com.tyranor.next.ui.common.motion.LocalPagePushHandoff
import com.tyranor.next.ui.common.motion.PageEnter

/**
 * 二级页面侧推进场时分帧组合：首帧放行调用方配置的可见组 [foregroundThrough]，
 * 随后的每一帧补一组，避免重页面卡住首帧。恢复或重建、宿主关闭动画、无宿主时直接组合全部内容。
 *
 * 只有同窗口推入、且新页还完全在视口外的交接窗口里，调用方可以让首屏**末尾**的 [deferredForeground] 组
 * 挪到下一帧一起组合（见 [rememberStagedCompose]）。如果交接先结束，这几组立即可见。
 */
@Stable
class StagedCompose internal constructor(
    last: Int,
    fresh: Boolean,
    /** 首屏组数（1..[foregroundThrough]）：调用方按真机首屏可见的卡片数传，宁可多一组也不能让首屏空着。 */
    private val foregroundThrough: Int,
    /**
     * 交接窗口里挪到后续帧的首屏组数（0 = 首帧一次组合完）。首次布局超时、返回、无动画、恢复与非宿主路径下
     * [forPage] 传 0，首屏与以前完全一样。
     */
    deferredForeground: Int,
    /** 交接窗口判据：窗口外（含取消 / 收尾）为 false；null = 没有这个窗口。 */
    private val handoffOpen: (() -> Boolean)?,
) {
    /** 首帧就组合到的最后一组：交接窗口里比 [foregroundThrough] 少 [deferredForeground] 组。 */
    private val firstFrameThrough: Int =
        foregroundThrough - if (handoffOpen != null) deferredForeground.coerceIn(0, foregroundThrough) else 0
    private val foregroundEnd = foregroundThrough.coerceAtMost(last)

    // 每项只订阅自己所属的组；放行下一组不再使前几组已经可见的行一起失效。
    private val groups = if (fresh) {
        Array(last + 1) { mutableStateOf(it in 1..firstFrameThrough) }
    } else {
        null
    }

    // 越界 order 直接放行：以后新增设置卡片但忘了同步 last 时，内容只会一次组合完，不会越界崩溃
    internal fun isVisible(order: Int): Boolean {
        val visible = groups?.getOrNull(order)?.value ?: return true
        // 只有仍在等待的首屏项订阅交接关闭，避免移动前还得等 Compose 的下一次帧回调。
        return visible || (order > firstFrameThrough && order <= foregroundEnd && handoffOpen?.invoke() == false)
    }

    internal suspend fun revealGroups() {
        val groups = groups ?: return
        // 待补的首屏组在第一个交接帧合并布局，屏外组仍从同一帧起每帧补一组。
        var foreground = firstFrameThrough + 1
        var belowFold = foregroundThrough + 1
        while (foreground <= foregroundEnd || belowFold < groups.size) {
            withFrameNanos {
                while (foreground <= foregroundEnd) groups[foreground++].value = true
                if (belowFold < groups.size) groups[belowFold++].value = true
            }
        }
    }

    internal companion object {
        /**
         * 只在创建时读取入场进度并决定是否推迟首屏，不让整个页面订阅动画进度或交接状态。
         * [deferredForeground] 只在交接窗口还开着时才真的推迟；窗口已关（返回 / 首次布局超时 / 无动画 / 取消）
         * 或根本没有窗口（独立 Activity / 无宿主）时传 0，首屏一次组合完。
         */
        fun forPage(
            last: Int,
            enter: PageEnter?,
            foregroundThrough: Int,
            deferredForeground: Int = 0,
            handoffOpen: (() -> Boolean)? = null,
        ): StagedCompose = Snapshot.withoutReadObservation {
            StagedCompose(
                last = last,
                // 进度已满 = 系统重建 / 恢复的页面，没有侧推进场，不分帧
                fresh = enter != null && enter.progress.value < 1f,
                foregroundThrough = foregroundThrough,
                deferredForeground = if (deferredForeground > 0 && handoffOpen?.invoke() == true) {
                    deferredForeground
                } else {
                    0
                },
                handoffOpen = handoffOpen,
            )
        }
    }
}

/**
 * 创建本页的分帧进度，共 [last] + 1 组（0..[last]）：首帧放行第 1..[foregroundThrough] 组，之后每帧放行下一组。
 *
 * [foregroundThrough] 是「首屏一定可见的组数」，由调用方按真机首屏内容传；传小了会让首屏下半截空等，
 * 传大了会把部分屏外内容提前到首帧组合。
 *
 * [deferredForeground] 是**只**在同窗口推入交接窗口里生效的豁免：交接窗口内新页还完全在视口外
 * （见 `LocalPagePushHandoff`），首屏末尾几组挪到下一帧一起组合，屏外组按原时序放行。
 * 交接一关（位移即将开始）时仍未放行的首屏组立即可见。独立 Activity 的窗口入场、恢复、
 * 关闭系统动画、返回与无宿主时它不生效——首屏仍一次组合完，行为与不传完全一样。
 *
 * 超出分组范围的 `order` 直接放行。
 */
@Composable
fun rememberStagedCompose(
    last: Int,
    foregroundThrough: Int = 2,
    deferredForeground: Int = 0,
): StagedCompose {
    // 宿主提供的入场翻折进度：Activity 宿主与同窗口二级页栈提供的是同一个对象（见 LocalPageEnter）
    val enter = LocalPageEnter.current
    // 同窗口推入交接窗口的判据：只有这种宿主提供（见 LocalPagePushHandoff），其余情况为 null
    val handoffOpen = LocalPagePushHandoff.current
    val staged = remember(last, enter, foregroundThrough, deferredForeground, handoffOpen) {
        StagedCompose.forPage(last, enter, foregroundThrough, deferredForeground, handoffOpen)
    }
    LaunchedEffect(staged) {
        staged.revealGroups()
    }
    return staged
}

/** 分帧组合的列表项：[order] 组放行之前这一项是空的（0 高度），放行后组合出完整内容。 */
fun LazyListScope.stagedItem(order: Int, staged: StagedCompose, content: @Composable LazyItemScope.() -> Unit) {
    item {
        if (staged.isVisible(order)) content()
    }
}
