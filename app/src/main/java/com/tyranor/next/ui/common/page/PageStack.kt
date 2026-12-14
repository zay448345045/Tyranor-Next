package com.tyranor.next.ui.common.page

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.tyranor.next.ui.common.motion.PageEnter
import com.tyranor.next.ui.common.motion.PageSlideKind
import com.tyranor.next.ui.common.motion.startActivityWithPageTransition

/**
 * 迁移白名单：只有列在这里的页面在同一窗口内推入 / 返回，其余页面（以及删掉某一行之后的那一页）
 * 一律回退到今天的 Activity 路径（`startActivityWithPageTransition`），视觉与行为回到基线。
 * 当前含「关于」与「应用设置」；出问题时删掉一行即回滚。
 */
internal val SameWindowPages: Set<AppPage> = setOf(AppPage.About, AppPage.AppSettings)

/** 一层二级页的宿主生命周期目标：宿主把它应用到自己那份 [LifecycleRegistry]。 */
internal enum class PageLayerState { RESUMED, STARTED, CREATED }

/**
 * 一层可到的最高状态：min(父 Activity 状态, 栈给的上限)。
 * `INITIALIZED` 视同 `CREATED`（`LifecycleRegistry` 不接受作为目标的 `INITIALIZED`）。
 */
internal fun minLifecycleState(parent: Lifecycle.State, target: Lifecycle.State): Lifecycle.State {
    val cap = if (parent == Lifecycle.State.INITIALIZED) Lifecycle.State.CREATED else parent
    return if (cap.ordinal <= target.ordinal) cap else target
}

/**
 * 新层的入场翻折初值：恢复出来的层直接就位、不重播入场；正常推入从 0 起，
 * 系统关闭动画（缩放为 0）时同样直接就位（否则进度停在 0，页面永远停在最大倾角）。
 */
internal fun pageEnterInitial(restored: Boolean, transitionScale: Float): Float =
    if (restored || transitionScale == 0f) 1f else 0f

/**
 * 栈里的一层。[state] 与 [drawing] 由 [PageStackLogic] 决定，宿主照此推进生命周期、决定是否绘制：
 * 与 Activity 路径一样，「被盖住」的下层不是 RESUMED（`collectSettingAsState` 停止订阅）、
 * 侧推结束后连绘制也停止（等价于下层窗口不再参与合成）。
 */
internal data class PageStackEntry(
    val id: Long,
    val page: AppPage,
    val state: PageLayerState,
    /** 本层此刻参与绘制：是栈顶，或正在一次侧推里（上层 / 下层）。 */
    val drawing: Boolean,
)

/** 正在播放的一次侧推。 */
internal data class PageStackSlide(
    val kind: PageSlideKind,
    val movingId: Long,
    /** 让位 / 露出的下层；null = 基座（主界面）。 */
    val underId: Long?,
)

/**
 * 同窗口二级页栈的纯逻辑状态机：不引用 Compose、不引用 Android 框架，可被 JVM 单测直接驱动。
 *
 * 每个方法对应 Activity 路径的一次真实事件：
 * - [push]：基座 / 下层立刻降为 STARTED（等价于下层的 `onPause`），新层 RESUMED；
 * - [pushSettled]：侧推结束，下层降为 CREATED（等价于 `onStop`，窗口已不再合成）并停止绘制；
 * - [beginPop]：栈顶降为 STARTED（其 `onPause`），下层恢复 RESUMED（等价于下层在上层 `finish()` 后 `onResume`），
 *   两层继续绘制到动画结束；
 * - [popSettled]：真正移除退出的那一层（此后它离开组合、销毁）。
 *
 * 只在主线程访问。
 */
internal class PageStackLogic {
    private val entries = ArrayList<PageStackEntry>()
    private var slide: PageStackSlide? = null
    private var nextId = 0L

    fun snapshot(): List<PageStackEntry> = entries.toList()

    fun currentSlide(): PageStackSlide? = slide

    fun isEmpty(): Boolean = entries.isEmpty()

    fun topId(): Long? = entries.lastOrNull()?.id

    /** 推入一层；正在侧推时返回 null（连点只启动一个页面，与 Activity 路径「只开一个」一致）。 */
    fun push(page: AppPage): PageStackEntry? {
        if (slide != null) return null
        val underId = entries.lastOrNull()?.id
        // 下层立刻让出前台（等价于它的 onPause）：压暗 / 翻折由它的 PageDepth 观察者在同一帧登记
        val underIndex = entries.lastIndex
        if (underIndex >= 0) entries[underIndex] = entries[underIndex].copy(state = PageLayerState.STARTED)
        val entry = PageStackEntry(++nextId, page, PageLayerState.RESUMED, drawing = true)
        entries.add(entry)
        slide = PageStackSlide(PageSlideKind.Push, entry.id, underId)
        normalize()
        return entry
    }

    /** 推入动画结束：下层完全被盖住，停止绘制（等价于下层窗口离开显示列表）。 */
    fun pushSettled() {
        val current = slide ?: return
        if (current.kind != PageSlideKind.Push) return
        val index = entries.indexOfFirst { it.id == current.underId }
        if (index >= 0) entries[index] = entries[index].copy(state = PageLayerState.CREATED)
        slide = null
        normalize()
    }

    /**
     * 发起返回。动画期间这一层从保存栈移除，重复返回由宿主消费。该层留在绘制栈中，
     * 直到 [popSettled]。正在侧推时返回 null（宿主先就位再调用）。
     */
    fun beginPop(): PageStackSlide? {
        if (slide != null) return null
        val movingIndex = entries.lastIndex
        if (movingIndex < 0) return null
        val moving = entries[movingIndex]
        entries[movingIndex] = moving.copy(state = PageLayerState.STARTED)
        val underIndex = movingIndex - 1
        if (underIndex >= 0) entries[underIndex] = entries[underIndex].copy(state = PageLayerState.RESUMED)
        val next = PageStackSlide(PageSlideKind.Pop, moving.id, entries.getOrNull(underIndex)?.id)
        slide = next
        normalize()
        return next
    }

    /** 返回动画结束：移除退出的那一层，返回它的 id（宿主据此销毁生命周期与状态）。 */
    fun popSettled(): Long? {
        val current = slide ?: return null
        if (current.kind != PageSlideKind.Pop) return null
        entries.removeAll { it.id == current.movingId }
        slide = null
        normalize()
        return current.movingId
    }

    /** 推入途中被返回打断：立即就位（不播剩余动画），随后照常发起返回。 */
    fun settlePushNow() {
        if (slide?.kind == PageSlideKind.Push) pushSettled()
    }

    /**
     * 恢复（系统重建 / 进程恢复）：按原顺序恢复整栈，栈顶 RESUMED 且绘制，其余 CREATED 不绘制，不播放任何动画
     * （与「系统重建下层 Activity 时 PageDepth 为 0、入场进度已就位」一致）。
     */
    fun restore(saved: List<Pair<Long, AppPage>>) {
        if (entries.isNotEmpty() || slide != null) return
        val restoredIds = HashSet<Long>()
        for ((id, page) in saved) {
            if (id <= 0L || id == Long.MAX_VALUE || !restoredIds.add(id)) continue
            entries.add(PageStackEntry(id, page, PageLayerState.CREATED, drawing = false))
            if (id > nextId) nextId = id
        }
        entries.lastOrNull()?.let { entries[entries.lastIndex] = it.copy(state = PageLayerState.RESUMED) }
        normalize()
    }

    /**
     * 可保存快照：返回已经开始的那一层已视为出栈——此刻进程被回收时不应再把它恢复出来
     * （它已经在屏幕上向右退出，恢复回来等于「关于」自己又冒出来一次）。
     */
    fun savedStack(): List<PageStackEntry> {
        val popping = slide?.takeIf { it.kind == PageSlideKind.Pop }?.movingId ?: return entries.toList()
        return entries.filter { it.id != popping }
    }

    /** 只有参与侧推的两层与停稳后的栈顶绘制；其余层即使还在树里也跳过绘制。 */
    private fun normalize() {
        val current = slide
        for (index in entries.indices) {
            val entry = entries[index]
            val drawing = entry.id == current?.movingId ||
                entry.id == current?.underId ||
                (current == null && index == entries.lastIndex)
            if (entry.drawing != drawing) entries[index] = entry.copy(drawing = drawing)
        }
    }
}

/**
 * 一层（含基座）的宿主状态：自己的生命周期、ViewModel 存储与入场翻折进度。
 *
 * 生命周期按「Activity 被盖住」的真实序列推进：RESUMED → STARTED（发出 `ON_PAUSE`）→ CREATED（发出 `ON_STOP`），
 * 回到最上层时反向走一遍。`collectSettingAsState()`、`PageDepth` 的观察者、主界面的 `ON_RESUME` 刷新都靠它。
 */
internal class PageLayerHost(
    initial: Lifecycle.State = Lifecycle.State.CREATED,
    /** 本层的入场翻折进度：推入的新页从 0 起（首帧即在最大倾角），恢复 / 关闭系统动画时直接就位。 */
    val enter: PageEnter = PageEnter(initial = 1f),
) : LifecycleOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
    override val viewModelStore = ViewModelStore()

    init {
        registry.currentState = initial
    }

    /** 按目标状态前进或后退；销毁之后不再变化。 */
    fun moveTo(target: Lifecycle.State) {
        val current = registry.currentState
        if (current == Lifecycle.State.DESTROYED || current == target) return
        registry.currentState = target
    }

    fun destroy() {
        moveTo(Lifecycle.State.DESTROYED)
        viewModelStore.clear()
    }
}

/**
 * 二级页跳转入口：白名单内的页面在当前窗口内推入，其余（含没有同窗口宿主时的调用方）回退到今天的行为，
 * 用该页面的 `createIntent` 走 [startActivityWithPageTransition]。
 *
 * 页面只声明「去哪一页」，不关心是同窗口还是新窗口。
 */
@Stable
class PageNavigator internal constructor(
    private val context: Context,
    /** 同窗口推入；返回 true 表示已接管。没有宿主时为 null。 */
    private val pushInWindow: ((AppPage) -> Boolean)?,
) {
    fun push(page: AppPage) {
        if (pushInWindow?.invoke(page) == true) return
        startActivityWithPageTransition(context, page.createIntent(context))
    }
}

/** 当前窗口的二级页跳转入口；Activity 外壳里没有提供者（`null`），页面回退到 Activity 路径。 */
val LocalPageNavigator = staticCompositionLocalOf<PageNavigator?> { null }

/**
 * 页面入口用的「去这一页」动作：当前窗口有同窗口宿主时推入（白名单内的页面），
 * 其余情况（Activity 外壳、预览、未迁移页面里调用）回退到 [startActivityWithPageTransition]。
 */
@Composable
fun rememberPagePush(): (AppPage) -> Unit {
    val context = LocalContext.current
    val navigator = LocalPageNavigator.current
    return remember(context, navigator) {
        { page ->
            if (navigator != null) {
                navigator.push(page)
            } else {
                startActivityWithPageTransition(context, page.createIntent(context))
            }
        }
    }
}
