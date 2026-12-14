package com.tyranor.next.ui.common.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent

/** 页面容器 alpha 不超过它就视为隐藏（肉眼不可见）。 */
internal const val HiddenPageAlpha = 0.002f

/**
 * 常驻组合但当前不可见（alpha = 0）的页面不把内容画进显示列表。
 *
 * 为什么：HWUI 每一帧都要遍历整棵渲染节点树（`prepareTree`，同时阻塞 UI 线程做同步），而主界面 / 引擎页为了切页不卡常驻组合了
 * 好几个页面，每个页面有几十上百个图层节点。隐藏页虽然 alpha = 0 不可见，节点照样每帧被遍历——空闲时约 45% 的渲染线程 CPU 花在这上面。
 * 容器不画内容 = 子节点不在显示列表里 = 不被遍历；页面一显现（[visible] 变真）当帧就重新画回来（子节点自己的显示列表仍然有效，
 * 重新引用即可）。只影响绘制：布局 / 测量 / 状态 / 无障碍 / 触摸都不受影响，显示效果逐像素不变。
 *
 * 用法：挂在页面容器的 `graphicsLayer`（位移 / 透明度）之后；[visible] 必须是**只在显隐边界翻转**的派生状态（`derivedStateOf`），
 * 不能直接读逐帧变化的 alpha（否则切页动画每帧都要重录容器的显示列表）。
 * 不要用于靠 Compose 绘制回调才画出来的原生视图（WebView 首页）。
 */
internal fun Modifier.skipDrawWhenHidden(visible: () -> Boolean): Modifier =
    drawWithContent { if (visible()) drawContent() }

/** 不提供宿主时的默认读取器：任何页面都视为可见（二级页、弹窗、非常驻宿主的行为与以前完全相同）。 */
internal val AlwaysVisible: () -> Boolean = { true }

/**
 * 「当前子树这一刻是否真的画在屏幕上」的读取器，默认恒为可见。
 *
 * 常驻组合但被隐藏的页面（[skipDrawWhenHidden] 判为不画的那几页）由宿主用 [ProvideSceneVisibility] 提供同一个判据；
 * 页面里的无限动效（`Modifier.breathing` / `Modifier.shimmerSweep`）据此在隐藏期间挂起：不请求帧、不写状态。
 * 它们的相位由绝对时间推导，所以恢复后的第一帧与「一直在跑」的同一帧取值完全相同（见 `FeedbackMotion.kt`）。
 *
 * 传 lambda 而不是 Boolean：宿主组合体里不读它的值，显隐翻转不会让宿主与整页内容重组，
 * 只有真正读它的小作用域失效。绘制或 Modifier 节点会观察 lambda 内部读取的快照状态，
 * 因此宿主需要保持 lambda 实例稳定，在其中读取最新的显隐状态。
 */
internal val LocalSceneVisible = compositionLocalOf<() -> Boolean> { AlwaysVisible }

/**
 * 向下层提供「本页是否画在屏幕上」，并与外层已提供的可见性相乘：嵌套的常驻分页不必关心外层结构
 * （主界面隐藏时，引擎页里选中的那个分类页同样不可见）。
 */
@Composable
internal fun ProvideSceneVisibility(visible: () -> Boolean, content: @Composable () -> Unit) {
    val parent = LocalSceneVisible.current
    // lambda 身份稳定：LocalSceneVisible 换值会把读它的常驻页重组一次，不能每帧都换一个新实例。
    val combined = remember(visible, parent) { { parent() && visible() } }
    CompositionLocalProvider(LocalSceneVisible provides combined, content = content)
}
