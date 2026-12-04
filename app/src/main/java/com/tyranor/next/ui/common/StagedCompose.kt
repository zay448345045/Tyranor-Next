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
import androidx.compose.ui.platform.LocalContext
import com.tyranor.next.ui.common.motion.PageEnter
import com.tyranor.next.ui.common.motion.PageTransitions

/**
 * 二级页面侧推进场时分帧组合：首帧放行调用方配置的可见组 [foregroundThrough]，
 * 随后的每一帧补一组，避免重页面卡住首帧。恢复或重建、宿主关闭动画、无宿主时直接组合全部内容。
 */
@Stable
class StagedCompose internal constructor(
    last: Int,
    fresh: Boolean,
    /** 首帧就组合的组数（1..[foregroundThrough]）：调用方按真机首屏可见的卡片数传，宁可多一组也不能让首屏空着。 */
    private val foregroundThrough: Int,
) {
    // 每项只订阅自己所属的组；放行下一组不再使前几组已经可见的行一起失效。
    private val groups = if (fresh) {
        Array(last + 1) { mutableStateOf(it in 1..foregroundThrough) }
    } else {
        null
    }

    // 越界 order 直接放行：以后新增设置卡片但忘了同步 last 时，内容只会一次组合完，不会越界崩溃
    internal fun isVisible(order: Int): Boolean = groups?.getOrNull(order)?.value ?: true

    internal suspend fun revealGroups() {
        val groups = groups ?: return
        // 第 0 组没有列表项读它；首屏组已在首帧组合，其余从下一帧起逐帧补一组。
        for (order in 1 until groups.size) {
            if (order <= foregroundThrough) continue
            withFrameNanos { groups[order].value = true }
        }
    }

    internal companion object {
        /** 入场身份只在创建时判定，不能把页面组合订阅到逐帧变化的动画进度。 */
        fun forPage(
            last: Int,
            enter: PageEnter?,
            foregroundThrough: Int,
        ): StagedCompose = Snapshot.withoutReadObservation {
            StagedCompose(last, enter != null && enter.progress.value < 1f, foregroundThrough)
        }
    }
}

/**
 * 创建本页的分帧进度，共 [last] + 1 组（0..[last]）：首帧放行第 1..[foregroundThrough] 组，之后每帧放行下一组。
 *
 * [foregroundThrough] 是「首屏一定可见的组数」，由调用方按真机首屏内容传；传小了会让首屏下半截空等，
 * 传大了会把部分屏外内容提前到首帧组合。
 * 超出分组范围的 `order` 直接放行。
 */
@Composable
fun rememberStagedCompose(last: Int, foregroundThrough: Int = 2): StagedCompose {
    val context = LocalContext.current
    val enter = remember(context) {
        (PageTransitions.findActivity(context) as? AppScreenActivity)?.pageEnter
    }
    val staged = remember(context, last, enter, foregroundThrough) {
        // 进度已满 = 系统重建 / 恢复的页面，没有侧推进场，不分帧
        StagedCompose.forPage(last, enter, foregroundThrough)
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
