package com.tyranor.next.ui.common.motion

import android.view.Choreographer
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 同窗口二级页的侧推：把原先由系统窗口动画播放的「新页从右侧推入、上一级向左让开 30% 并压暗」复刻到同一窗口内。
 *
 * 位移沿用 `res/interpolator/page_push.xml` 的曲线和时长，在页面翻折开始后与窗口路径的相同时序起步。
 * 位移走绘制阶段图层（[pageSlideLayer]，避免整页容器 `graphicsLayer`
 * 让 Compose 每帧重算子树包围盒）。窗口动画的数值见 `res/anim/page_push_enter.xml` / `page_push_exit.xml` /
 * `page_pop_enter.xml` / `page_pop_exit.xml`。
 */

/** 侧推的方向。 */
internal enum class PageSlideKind {
    /** 新页从右侧推入，上层盖住下层。 */
    Push,

    /** 上层向右退出，下层从左侧回到原位。 */
    Pop,
}

/**
 * 某一层在侧推里的角色：[Moving] 是正在移动的那一层（推入时是新页，返回时是正在退出的页），
 * [Under] 是被让开 / 让回的下层（另一个二级页或基座主界面）。
 */
internal enum class PageSlideRole { Moving, Under }

/** 下层让开的行程占整页宽度的比例：`page_push_exit.xml` 与 `page_pop_enter.xml` 都是 30%。 */
internal const val PageSlideUnderFraction = 0.30f

/**
 * 某一层的横向位移（占整页宽度的比例，负值向左）。
 *
 * [eased] 是已经过曲线的进度（0..1）。推入与返回都从 0 走到 1——**返回不是推入的时间倒放**：
 * 窗口动画里两侧的位移都是同一个插值器重新正向走一遍（`page_pop_*.xml`），这里保持同一写法，
 * 任何一侧的曲线、方向、行程改动都必须同时改 `res/anim/` 下的 XML。
 */
internal fun pageSlideOffsetFraction(kind: PageSlideKind, role: PageSlideRole, eased: Float): Float {
    val t = eased.coerceIn(0f, 1f)
    return when (kind) {
        PageSlideKind.Push -> when (role) {
            PageSlideRole.Moving -> 1f - t
            PageSlideRole.Under -> -PageSlideUnderFraction * t
        }
        PageSlideKind.Pop -> when (role) {
            PageSlideRole.Moving -> t
            PageSlideRole.Under -> -PageSlideUnderFraction * (1f - t)
        }
    }
}

/**
 * 已走过的时长 → 已缓动的进度：曲线与窗口插值器同一根贝塞尔（[MotionSprings.PushEasing] 与 `page_push.xml` 数值一致），
 * 端点严格取 0 / 1（`CubicBezierEasing` 在端点处的浮点结果不保证逐位相等，而端点决定「首帧完全在屏幕外」）。
 * 时长 ≤ 0（系统关闭过渡动画）时一帧到位，与窗口动画「瞬间结束」等价。
 */
internal fun pageSlideEased(elapsedNanos: Long, durationMillis: Int): Float {
    if (durationMillis <= 0) return 1f
    val fraction = elapsedNanos / (durationMillis * 1_000_000f)
    return when {
        fraction <= 0f -> 0f
        fraction >= 1f -> 1f
        else -> MotionSprings.PushEasing.transform(fraction)
    }
}

/**
 * 一次侧推的共享进度。推入与返回各建一个（返回不重放推入的时钟），上下两层读同一个实例，所以永远同步。
 * 进度只在绘制阶段（[pageSlideLayer] 的 [LayerSource]）读取，不触发重组。
 */
@Stable
internal class PageSlide internal constructor(val kind: PageSlideKind) {
    /** 已缓动的进度（0..1）。 */
    var eased by mutableFloatStateOf(0f)
        internal set

    /**
     * 推入交接窗口：这一层还**完全在视口外**（位移一次都没写过）。
     *
     * 只在 [PageSlideKind.Push] 的交接阶段为真：从时钟启动起，到写入首个位移基准帧（`startNanos`）的那一帧止——
     * 位移下一帧才起步，所以判据关闭后还留着现成的一帧余量，动画时长与曲线都不动。
     * 返回（[PageSlideKind.Pop] 的移动层一开始就在原位）、关闭系统动画（时长 ≤ 0）、取消 / 收尾、
     * 以及首次布局迟迟不来（时钟不再等页面）时恒为假。
     *
     * 整个交接只会从打开变为关闭。`StagedCompose` 只让仍在等待的首屏项订阅关闭，
     * 不让整页跟随位移重组。
     */
    var pushHandoffOpen by mutableStateOf(kind == PageSlideKind.Push)
        private set

    /** 推入要等新页完成首次布局，返回时页面已经在位。 */
    internal var readyToSlide = kind == PageSlideKind.Pop
        private set

    internal fun markFirstLayout() {
        readyToSlide = true
    }

    /** 关闭推入交接窗口：此后再没有「整页在视口外」的保证，分帧组合必须立刻补齐首屏。 */
    internal fun closePushHandoff() {
        pushHandoffOpen = false
    }
}

/** 侧推位移的图层来源；两侧各取一个，读同一个 [PageSlide]。调用处要 `remember` 住，保持节点身份稳定。 */
internal fun pageSlideLayer(slide: PageSlide, role: PageSlideRole): LayerSource =
    LayerSource { params, _ ->
        val fraction = pageSlideOffsetFraction(slide.kind, role, slide.eased)
        // 恒等时不写属性：绘制阶段图层据此直通，停稳的页面不为整棵子树建图层
        if (fraction != 0f) params.translationX = params.width * fraction
    }

/** 没有侧推时的图层来源：恒等，`drawPhaseLayers` 直接直通。调用点固定传一个来源，避免层数变化重建节点。 */
internal val NoPageSlideLayer: LayerSource = LayerSource { _, _ -> }

/**
 * 侧推的帧时钟。
 *
 * 用 `Choreographer` 的帧时间驱动。在旧独立窗口路径上，景深先变，随后窗口合成交接开始侧推。
 * MuMu 实测同窗口直接开始会让位移领先景深约两个显示帧。推入在新页首次布局后、返回在发起后的下一帧进入交接，
 * 留出两帧让景深开始变化，再把当帧设为位移起点。上下两层随后共用原有曲线。
 *
 * 时长按系统「过渡动画缩放」缩放（与窗口动画同源，不受 Compose 的动画时长倍率影响），倍率为 0 时同步一帧到位。
 * 只允许在主线程创建与启动。
 */
internal class PageSlideClock(
    private val slide: PageSlide,
    private val durationMillis: Int,
    private val onSettled: () -> Unit,
) {
    private val choreographer = Choreographer.getInstance()
    private var pendingFrames = 0
    private var handoffFrames = WindowHandoffFrames
    private var startNanos = 0L
    private var cancelled = false
    private val frame = Choreographer.FrameCallback { frameTimeNanos -> onFrame(frameTimeNanos) }

    fun start() {
        if (durationMillis <= 0) {
            // 关闭系统动画：不留任何位移，与窗口动画「瞬间结束」等价
            slide.closePushHandoff()
            slide.eased = 1f
            onSettled()
            return
        }
        choreographer.postFrameCallback(frame)
    }

    /** 被新的一次跳转接管 / 宿主离开组合：停止推进，不再通知收尾。 */
    fun cancel() {
        cancelled = true
        slide.closePushHandoff()
        choreographer.removeFrameCallback(frame)
    }

    private fun onFrame(frameTimeNanos: Long) {
        if (cancelled) return
        when {
            !slide.readyToSlide && pendingFrames < MaxPendingStartFrames -> pendingFrames++
            handoffFrames > 0 -> {
                // 首次布局一直没来：时钟不再等页面，交接窗口随之关闭（分帧组合当帧补齐首屏）
                if (!slide.readyToSlide) slide.closePushHandoff()
                handoffFrames--
            }
            startNanos == 0L -> {
                // 本帧仍完全在视口外、位移下一帧才起步：窗口到此为止，分帧组合补首屏时还有一帧余量
                startNanos = frameTimeNanos
                slide.closePushHandoff()
            }
            else -> slide.eased = pageSlideEased(frameTimeNanos - startNanos, durationMillis)
        }
        if (slide.eased >= 1f) onSettled() else choreographer.postFrameCallback(frame)
    }
}

/** 新页迟迟没有布局时，最多等待四个帧回调，再按当前帧进入交接。 */
private const val MaxPendingStartFrames = 4

/** 复刻独立窗口路径中景深先于位移的交接。 */
private const val WindowHandoffFrames = 2
