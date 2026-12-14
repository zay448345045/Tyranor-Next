package com.tyranor.next.ui.common.page

import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.tyranor.next.ui.common.AppScreenPage
import com.tyranor.next.ui.common.motion.LocalPagePushHandoff
import com.tyranor.next.ui.common.motion.LocalPageReleaseNeedsFrame
import com.tyranor.next.ui.common.motion.MotionSprings
import com.tyranor.next.ui.common.motion.NoPageSlideLayer
import com.tyranor.next.ui.common.motion.PageEnter
import com.tyranor.next.ui.common.motion.PageSlide
import com.tyranor.next.ui.common.motion.PageSlideClock
import com.tyranor.next.ui.common.motion.PageSlideKind
import com.tyranor.next.ui.common.motion.PageSlideRole
import com.tyranor.next.ui.common.motion.PageTransitions
import com.tyranor.next.ui.common.motion.ThemeRevealHost
import com.tyranor.next.ui.common.motion.drawPhaseLayers
import com.tyranor.next.ui.common.motion.pageSlideLayer
import com.tyranor.next.ui.common.motion.rememberPageDepth
import com.tyranor.next.ui.common.notice.NoticeCenter
import com.tyranor.next.ui.common.privacy.blockAppInteractionKeys
import com.tyranor.next.ui.common.transitionAnimationScale

/**
 * 同窗口二级页宿主的状态：把 [PageStackLogic] 的纯逻辑结果发布成 Compose 状态，并负责与 Activity 路径
 * **同一套事件序列**的副作用（推入 / 收回记账、提示条离页信号、生命周期推进、保存状态与 ViewModel 的创建与销毁）。
 *
 * 只在主线程使用。
 */
@Stable
internal class PageStackHostState internal constructor(
    /** 每层 `rememberSaveable` 内容的存放处（pop 后删除、重建后恢复）。 */
    val saveableStateHolder: SaveableStateHolder,
    /** 导航动作发生时读取系统「过渡动画缩放」：同一进程里从 1 切到 0，下一次跳转必须立刻按关闭动画处理。 */
    private val transitionScale: () -> Float,
    initialParentState: Lifecycle.State,
    /** 进程 / 系统重建时恢复的栈：构造期就位，第一帧不再先露一下基座。 */
    saved: SavedPageStack = SavedPageStack.Empty,
) {
    private val logic = PageStackLogic()
    private val hosts = LinkedHashMap<Long, PageLayerHost>()
    private val layerTokens = HashMap<Long, PageLayerToken>()
    private var clock: PageSlideClock? = null

    /** 父 Activity 的状态：所有 host 的目标都取 min(它, 栈目标)（见 [minLifecycleState]）。 */
    private var parentState = initialParentState.coerceAtLeast(Lifecycle.State.CREATED)
    private var released = false
    private var baseReleaseMayWait by mutableStateOf(false)

    /** 栈快照变化（推入 / 返回开始 / 收尾）：由宿主同步写进 `rememberSaveable`，不经过协程。 */
    var onSnapshotChanged: ((SavedPageStack) -> Unit)? = null

    /** 栈快照：只在层数 / 层状态变化时换新实例（恢复出来的层在构造期就位，第一帧不先露基座）。 */
    var entries by mutableStateOf(restore(saved))
        private set

    /** 当前侧推：层 id 与共享进度；null = 停稳。 */
    var transition by mutableStateOf<PageTransition?>(null)
        private set

    /** 恢复时也在首次组合前应用父 Activity 与栈给出的上限。 */
    val baseHost = PageLayerHost(initial = minLifecycleState(parentState, baseState()))

    /** 正在播放侧推：整个栈（含基座）消费并丢弃指针事件。 */
    val sliding: Boolean get() = transition != null

    /** 正在返回：这一层已从保存栈移除，动画期间由宿主消费重复返回。 */
    val popping: Boolean get() = transition?.info?.kind == PageSlideKind.Pop

    /** 基座此刻是否绘制：栈空，或侧推里基座就是让位 / 露出的那一层。 */
    val baseDrawing: Boolean
        get() = transition?.let { it.info.underId == null } ?: entries.isEmpty()

    /** 返回侧推在显示基座前留有交接帧，整卡回弹在这段时间内接回原时钟。 */
    val baseReleaseNeedsFrame: Boolean get() = baseDrawing || !baseReleaseMayWait

    /**
     * 基座之上是否已有二级页（无障碍、首页 WebView 的 isActive 用）。
     * 返回动画里基座就是正在露出的那一层：它此刻已经重新前台（与下层 Activity 在 close 开始时的 onResume 同一时刻）。
     */
    val baseCovered: Boolean
        get() {
            if (entries.isEmpty()) return false
            val current = transition ?: return true
            return !(current.info.kind == PageSlideKind.Pop && current.info.underId == null)
        }

    /** 页面切换开始时清掉离开页面的焦点并收起输入法。 */
    var clearPageFocus: (() -> Unit)? = null

    fun hostFor(id: Long): PageLayerHost? = hosts[id]

    /**
     * 这一层此刻是否还在推入交接的视口外阶段（见 `PageSlide.pushHandoffOpen`）：只有正在推入的那一层、
     * 且位移一次都没写过时为真；返回、停稳、取消后恒为假。
     * 给 `LocalPagePushHandoff` 中仍在等待的首屏项使用。
     */
    fun pushHandoffOpen(id: Long): Boolean {
        val current = transition ?: return false
        return current.info.kind == PageSlideKind.Push &&
            current.info.movingId == id &&
            current.motion.pushHandoffOpen
    }

    /** 该层此刻是否是返回键的目标（停稳后是栈顶；侧推中是正在移动的那一层）。 */
    fun isBackTarget(id: Long): Boolean {
        val current = transition
        return if (current == null) entries.lastOrNull()?.id == id else current.info.movingId == id
    }

    /**
     * 推入一页。返回 false 表示本页不在白名单（调用方回退到 Activity 路径）；
     * 正在侧推时返回 true 但什么也不做（连点只启动一个）。
     */
    fun push(page: AppPage): Boolean {
        if (page !in SameWindowPages) return false
        val entry = logic.push(page) ?: return true
        val scale = transitionScale()
        if (entries.isEmpty()) {
            baseReleaseMayWait = parentState == Lifecycle.State.RESUMED &&
                (MotionSprings.PushDurationMillis * scale).toInt() > 0
        }
        // 与 PageTransitions.startPush 同一笔记账：先标记「正在推入」（lastPushAt + 新开一层收回登记）并绑到新层，
        // 再让下层 pause——下层的 PageDepth 观察者据此登记压暗 / 翻折，事件顺序与 Activity 路径完全一致。
        // 绑定的是这一层自己的稳定身份对象：Long id 装箱后 `===` 永不成立，收回登记会一直留着。
        PageTransitions.beginWindowPush(tokenFor(entry.id))
        clearPageFocus?.invoke()
        // 进入二级页：提示条按「离开当前界面」处理（显示满 350ms 的轻收淡出，不足的跟到新界面）
        NoticeCenter.onSameWindowPageChanged()
        publish(scale)
        startSlide(logic.currentSlide(), scale)
        return true
    }

    /** 读取实时栈，覆盖推入已提交但新页尚未注册返回回调，以及退场尚未结束的间隙。 */
    fun handleBack(backGuard: HostBackGuard): Boolean {
        if (popping) return true
        if (entries.isEmpty()) return false
        return backGuard.interceptBack() || onBackPressed()
    }

    /** 栈顶页面的返回请求。 */
    fun onBackPressed(): Boolean {
        // 推入途中按返回：先让新页立即就位，再照常返回（等价于「页面已打开，返回关闭它」）
        if (logic.currentSlide()?.kind == PageSlideKind.Push) {
            clock?.cancel()
            clock = null
            transition = null
            logic.settlePushNow()
        }
        val stackSlide = logic.beginPop() ?: return false
        clearPageFocus?.invoke()
        val enter = hosts[stackSlide.movingId]?.enter
        val mounted = enter?.scope != null
        val scale = if (mounted) transitionScale() else 0f
        if ((MotionSprings.PushDurationMillis * scale).toInt() <= 0) baseReleaseMayWait = false
        // 与 AppScreenActivity.finish() 同序：先倒放本层的入场翻折（必须在页面组合的作用域里跑），
        // 再让下层此刻开始收回压暗 / 翻折（与窗口返回动画同一个起点，不等它的 onResume）。
        enter?.playTo(0f, (MotionSprings.PushDurationMillis * scale).toInt())
        PageTransitions.notifyPopStarted(tokenFor(stackSlide.movingId))
        // 未挂载的页面不会发送首帧通知。先收回下层景深，再清掉这次推入的延后回调。
        if (!mounted) PageTransitions.notifyPushStarted()
        // 返回也离开了当前页面，采用同样的提示条交接规则。
        NoticeCenter.onSameWindowPageChanged()
        // 返回从此刻起已提交。退场中的组合继续绘制，重建时只恢复仍在栈里的页面及其状态。
        discardSavedState(stackSlide.movingId)
        publish(scale)
        startSlide(stackSlide, scale)
        return true
    }

    /**
     * 恢复（系统重建 / 进程恢复）：构造期调用一次，恢复出来的页面直接就位、不播放任何推入动画
     * （与「系统重建下层 Activity 时 PageDepth 为 0、入场进度已就位」一致），返回恢复出来的栈。
     * 各层按初始父生命周期与栈状态就位，后续由父 Activity 的观察者推进。
     */
    private fun restore(saved: SavedPageStack): List<PageStackEntry> {
        if (saved.ids.isEmpty()) return emptyList()
        val pages = saved.ids.zip(saved.keys).mapNotNull { (id, key) ->
            appPageFromKey(key)?.takeIf { it in SameWindowPages }?.let { id to it }
        }
        logic.restore(pages)
        val restored = logic.snapshot()
        // 被跳过的层不能留下草稿，否则其 id 可能被下一次推入复用。
        val restoredIds = restored.mapTo(HashSet(restored.size)) { it.id }
        for (id in saved.ids) {
            if (id !in restoredIds) saveableStateHolder.removeState(id)
        }
        for (entry in restored) {
            val lifecycle = minLifecycleState(parentState, entry.state.lifecycleState)
            hosts[entry.id] = PageLayerHost(initial = lifecycle, enter = PageEnter(initial = 1f))
        }
        return restored
    }

    /** 可保存的快照：返回已经开始的那一层已视为出栈。 */
    fun saveSnapshot(): SavedPageStack {
        val saved = logic.savedStack()
        return SavedPageStack(saved.map { it.id }, saved.map { it.page.stableKey() })
    }

    /**
     * 父 Activity 的生命周期变化：所有 host 的目标 = min(父状态, 栈目标)。
     * 只在观察者的回调里调用——外部 Activity 推入 / 回前台时，基座与页面层才会收到与
     * 「被另一个窗口盖住」等价的 `ON_PAUSE` / `ON_RESUME`，`lastPushAt` 也在同一时刻被真正被盖住的那层消费。
     */
    fun onParentLifecycle(state: Lifecycle.State) {
        if (released) return
        if (state == Lifecycle.State.DESTROYED) {
            release()
            return
        }
        if (parentState == state) return
        parentState = state
        // 回到前台时系统过渡设置可能已改变，覆盖中的回弹恢复到原时钟。
        if (state < Lifecycle.State.RESUMED) baseReleaseMayWait = false
        applyHosts()
    }

    /** 销毁（Activity 结束 / 组合移除）：释放每层生命周期与 ViewModel、侧推时钟，以及同窗口 pop 账本。 */
    fun release() {
        if (released) return
        released = true
        cancelSlide()
        for (id in hosts.keys.toList()) destroyHost(id)
        baseHost.destroy()
    }

    /** 宿主离开组合：停止侧推时钟（不再请求帧；离开后没人需要这次收尾）。 */
    fun cancelSlide() {
        clock?.cancel()
        clock = null
    }

    private fun startSlide(stackSlide: PageStackSlide?, scale: Float) {
        if (stackSlide == null) return
        val motion = PageSlide(stackSlide.kind)
        val started = PageSlideClock(
            slide = motion,
            durationMillis = (MotionSprings.PushDurationMillis * scale).toInt(),
        ) { settle(stackSlide) }
        clock = started
        transition = PageTransition(stackSlide, motion)
        // 时长 ≤ 0（关闭过渡动画）时 start() 同步收尾，transition 立刻回到 null
        started.start()
    }

    private fun settle(stackSlide: PageStackSlide) {
        if (logic.currentSlide() != stackSlide) return
        clock?.cancel()
        clock = null
        transition = null
        if (stackSlide.kind == PageSlideKind.Push) logic.pushSettled() else logic.popSettled()
        publish()
    }

    /**
     * 发布栈状态并推进宿主。只从事件（推入 / 返回 / 收尾 / 父生命周期）调用，
     * 重组不做副作用——`scale` 只在这一次导航动作里采样，同一进 / 退两侧共用同一个值。
     */
    private fun publish(scale: Float? = null) {
        entries = logic.snapshot()
        applyHosts(scale)
        onSnapshotChanged?.invoke(saveSnapshot())
    }

    /**
     * 把快照推进到每层的 [androidx.lifecycle.LifecycleRegistry]：这一层就是它的 `LocalLifecycleOwner`，
     * 所以 `collectSettingAsState()`、`PageDepth` 的观察者、主界面的 `ON_RESUME` 刷新都会自动跟随。
     * 目标状态一律取 min(父 Activity 状态, 栈目标)：Activity 自己 paused / stopped 时，所有层跟着退。
     */
    private fun applyHosts(scale: Float? = null) {
        val snapshot = entries
        val ids = snapshot.mapTo(HashSet(snapshot.size)) { it.id }
        val removed = hosts.keys.filter { it !in ids }
        for (id in removed) {
            destroyHost(id)
            // 首次组合前就返回时，这层可能到退场阶段才注册保存状态。
            discardSavedState(id)
        }
        for (entry in snapshot) {
            val host = hosts.getOrPut(entry.id) {
                newHost(pageEnterInitial(restored = false, transitionScale = scale ?: transitionScale()))
            }
            host.moveTo(minLifecycleState(parentState, entry.state.lifecycleState))
        }
        baseHost.moveTo(minLifecycleState(parentState, baseState()))
    }

    /** 建一层宿主：只建对象，不在这里推生命周期。 */
    private fun newHost(enterInitial: Float): PageLayerHost =
        PageLayerHost(initial = Lifecycle.State.CREATED, enter = PageEnter(initial = enterInitial))

    private fun discardSavedState(id: Long) {
        // holder 可能同时保留活动注册和上一次保存的快照。先移除注册，再清除快照。
        saveableStateHolder.removeState(id)
        saveableStateHolder.removeState(id)
    }

    private fun destroyHost(id: Long) {
        hosts.remove(id)?.destroy()
        layerTokens.remove(id)?.let(PageTransitions::forgetWindowPage)
    }

    /** 这一层在 `PageTransitions` 收回账本里的身份：每层独立、进程内稳定（不依赖 Long 装箱）。 */
    private fun tokenFor(id: Long): Any = layerTokens.getOrPut(id) { PageLayerToken() }

    private fun baseState(): Lifecycle.State {
        // 以逻辑栈为准（而不是 compose 侧的 [slide]）：推入时先发布「下层 pause」再启动时钟，
        // 否则下层会从 RESUMED 直接跳到 CREATED，消费不到这次推入（与 Activity 的 onPause → onStop 不一致）。
        val current = logic.currentSlide()
            ?: return if (entries.isEmpty()) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
        return when {
            current.underId != null -> Lifecycle.State.CREATED
            current.kind == PageSlideKind.Push -> Lifecycle.State.STARTED
            else -> Lifecycle.State.RESUMED
        }
    }
}

/** 一层在同窗口 pop 账本里的身份对象；每层一个，不依赖 Long 装箱的身份。 */
private class PageLayerToken

internal val PageLayerState.lifecycleState: Lifecycle.State
    get() = when (this) {
        PageLayerState.RESUMED -> Lifecycle.State.RESUMED
        PageLayerState.STARTED -> Lifecycle.State.STARTED
        PageLayerState.CREATED -> Lifecycle.State.CREATED
    }

/** 栈的可保存形态：层 id 与页面稳定键，顺序即栈序。 */
internal data class SavedPageStack(val ids: List<Long>, val keys: List<String>) {
    /**
     * 序列化成单个字符串：`rememberSaveable` 里只有基本类型 / String 是无需担心的可保存值，
     * 用一行文本 encode 也就不会因某个集合实现不被 `SavedStateRegistry` 接受而在首次推入时抛错。
     */
    fun encode(): String = ids.zip(keys).joinToString(EntrySeparator) { (id, key) -> "$id$FieldSeparator$key" }

    companion object {
        val Empty = SavedPageStack(emptyList(), emptyList())

        private const val EntrySeparator = "|"
        private const val FieldSeparator = ":"

        /** [encode] 的反向解析；跳过不合法项（旧的 / 手改过的状态不应让启动崩掉）。 */
        fun decode(value: String?): SavedPageStack {
            if (value.isNullOrEmpty()) return Empty
            val ids = ArrayList<Long>()
            val keys = ArrayList<String>()
            for (entry in value.split(EntrySeparator)) {
                val id = entry.substringBefore(FieldSeparator).toLongOrNull() ?: continue
                val key = entry.substringAfter(FieldSeparator, missingDelimiterValue = "")
                if (key.isEmpty()) continue
                ids += id
                keys += key
            }
            return SavedPageStack(ids, keys)
        }
    }
}

private val SavedPageStackSaver: Saver<SavedPageStack, Any> = Saver(
    save = { saved -> saved.encode() },
    restore = { saved -> SavedPageStack.decode(saved as? String) },
)

/** 基座（主界面）是否被同窗口二级页盖住：首页 WebView 与引导锚点据此判断自己是否还在前台。 */
internal val LocalBaseCovered = compositionLocalOf { false }

/** 基座可以打开窗口级弹窗，侧推时即使已经露出也要等到停稳。 */
internal val LocalBaseInteractive = compositionLocalOf { true }

/**
 * 创建同窗口二级页宿主：栈本身可保存（进程重建 / 系统重建后按原顺序恢复、不重播入场），
 * 每层的内容状态由 `RememberSaveableStateHolder` 持有。
 */
@Composable
internal fun rememberPageStackHost(): PageStackHostState {
    val applicationContext = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    val saveableStateHolder = rememberSaveableStateHolder()
    var saved by rememberSaveable(stateSaver = SavedPageStackSaver) { mutableStateOf(SavedPageStack.Empty) }
    // 恢复在构造期完成（第一帧就位、不先露基座），不往组合里写栈状态
    val state = remember(saveableStateHolder, lifecycleOwner, applicationContext) {
        // 语言或窗口配置改变时，本地化 Context 会被替换。宿主与待收回的景深登记继续跟随同一个 Activity。
        PageStackHostState(
            saveableStateHolder,
            transitionScale = { transitionAnimationScale(applicationContext) },
            initialParentState = lifecycleOwner.lifecycle.currentState,
            saved = saved,
        )
    }
    // 快照同步写回（推入 / 返回开始 / 收尾）：返回一开始这一层就离开可保存快照，不经过协程延迟
    DisposableEffect(state) {
        saved = state.saveSnapshot()
        state.onSnapshotChanged = { snapshot -> saved = snapshot }
        onDispose { state.onSnapshotChanged = null }
    }
    // 父 Activity 的生命周期：所有 host 取 min(父状态, 栈目标)，外部 Activity 推入 / 回前台时及时推进。
    // 只在观察者回调里推，重组不做副作用。
    DisposableEffect(state, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            state.onParentLifecycle(lifecycleOwner.lifecycle.currentState)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            // 宿主离开组合：释放每层生命周期 / ViewModel、侧推时钟与同窗口 pop 账本
            state.release()
        }
    }
    return state
}

/**
 * 同窗口二级页宿主：基座（主界面）在下，页面层按栈序叠在上面。
 *
 * - 侧推期间整个栈消费并丢弃指针事件（绘制阶段位移不移动命中区域，此时的点击会落到错误的位置）；
 * - 停稳后只有栈顶接收指针，页面层的空白屏障挡住穿透；
 * - 被盖住的层退出无障碍树，并由 `skipDrawWhenHidden` + `ProvideSceneVisibility` 停止绘制与动效；
 * - 手动换肤的旧画面 / 缩放 / 光环按层绘制：基座与每层各挂一个带层身份的 `ThemeRevealHost`，
 *   它们随该层一起推入 / 返回；窗口根部的宿主只绘制系统换肤并记录触摸（见 `ThemeReveal.kt`）。
 */
@Composable
internal fun PageStackHost(
    state: PageStackHostState,
    backGuard: HostBackGuard,
    locked: Boolean,
    onLeaveBase: () -> Unit,
    modifier: Modifier = Modifier,
    base: @Composable () -> Unit,
) {
    BackHandler {
        if (!state.handleBack(backGuard)) onLeaveBase()
    }
    val focusManager = LocalFocusManager.current
    DisposableEffect(state, focusManager) {
        state.clearPageFocus = { focusManager.clearFocus(force = true) }
        onDispose { state.clearPageFocus = null }
    }
    // 热启动守卫要能在 Compose 之外（Activity 的 onEnterAnimationComplete）补发返回
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    DisposableEffect(state, backGuard, dispatcher) {
        backGuard.hasPages = { state.entries.isNotEmpty() && !state.popping }
        backGuard.performBack = {
            // 补发的是一次完整的返回：回到同一个 dispatcher，弹窗 / 应用锁 / 页面自己的返回处理照旧优先；
            // 它是同一次分发的重放，无权绕过它们直接弹栈。
            if (dispatcher != null) {
                dispatcher.onBackPressed()
            } else {
                state.onBackPressed()
            }
        }
        onDispose {
            backGuard.hasPages = null
            backGuard.performBack = null
        }
    }
    val transition = state.transition
    val baseReleaseNeedsFrame = remember(state) { { state.baseReleaseNeedsFrame } }
    val baseDrawing = remember(state) { { state.baseDrawing } }
    val baseSlideLayer = remember(transition, state.baseDrawing) {
        val motion = transition?.motion
        if (motion != null && transition.info.underId == null) {
            pageSlideLayer(motion, PageSlideRole.Under)
        } else {
            NoPageSlideLayer
        }
    }
    CompositionLocalProvider(LocalBaseCovered provides state.baseCovered) {
        Box(
            modifier
                .fillMaxSize()
                .blockAppInteractionKeys(state.sliding)
                // 侧推期间整个栈不接收触摸：位移只改绘制，命中区域还在原位
                .then(if (state.sliding) Modifier.blockPageTouches(BlockingKey) else Modifier),
        ) {
            // 基座整层位移（含背景、压暗与底栏，等价于今天整窗平移）
            Box(Modifier.fillMaxSize().drawPhaseLayers(BaseSlideLayerKey, baseSlideLayer)) {
                // 基座也有一份自己的揭开归属：在基座里换肤（如外观主题）后立即推入二级页时，
                // 旧画面 / 缩放随基座一起让位，不会盖在新页上。触摸圆心仍由窗口根部的宿主记录。
                ThemeRevealHost(layer = state.baseHost, recordTouch = false, drawOverlayWhen = baseDrawing) {
                    CompositionLocalProvider(
                        LocalPageReleaseNeedsFrame provides baseReleaseNeedsFrame,
                        LocalBaseInteractive provides (!state.sliding && state.entries.isEmpty()),
                    ) {
                        base()
                    }
                }
            }
            state.entries.forEach { entry ->
                key(entry.id) {
                    PageLayer(state, entry, backGuard, locked)
                }
            }
        }
    }
}

private val BlockingKey = Any()
private val BaseSlideLayerKey = Any()

/** 正在播放的一次侧推：层 id（[PageStackSlide]）与共享进度（[PageSlide]）。 */
internal class PageTransition(val info: PageStackSlide, val motion: PageSlide)

/**
 * 一层二级页：内容状态（`rememberSaveable`）与 ViewModel 按层隔离，生命周期由栈驱动。
 * 位移层在最外面（连同页面背景一起移动）；页面自己的景深 / 入场翻折在 [AppScreenPage] 里，
 * 手动换肤的旧画面 / 缩放 / 光环挂在本层的 [ThemeRevealHost] 上（在位移层之内），随本层一起移动。
 */
@Composable
private fun PageLayer(
    state: PageStackHostState,
    entry: PageStackEntry,
    backGuard: HostBackGuard,
    locked: Boolean,
) {
    val host = state.hostFor(entry.id) ?: return
    val transition = state.transition
    val motion = transition?.motion
    val role = when {
        transition == null -> null
        transition.info.movingId == entry.id -> PageSlideRole.Moving
        transition.info.underId == entry.id -> PageSlideRole.Under
        else -> null
    }
    val slideLayer = remember(transition, role) {
        if (motion != null && role != null) pageSlideLayer(motion, role) else NoPageSlideLayer
    }
    val isTop = state.entries.lastOrNull()?.id == entry.id
    val drawing by rememberUpdatedState(entry.drawing)
    val sceneVisible = remember { { drawing } }
    // 交接结束时只更新仍在等待的首屏项。
    val pushHandoffOpen = remember(state, entry.id) { { state.pushHandoffOpen(entry.id) } }
    PageBackCallback(entry.id, state, backGuard, enabled = state.isBackTarget(entry.id))
    Box(
        Modifier
            .fillMaxSize()
            .blockCoveredPageFocus(locked || !isTop || state.sliding)
            .onGloballyPositioned { if (role == PageSlideRole.Moving) motion?.markFirstLayout() }
            .drawPhaseLayers(LayerKey(entry.id), slideLayer),
    ) {
        // 空白区域屏障：放在内容之前（绘制在下、命中测试在后）。页面内容没消费的事件在这里被吃掉，
        // 不再落到基座（作为独立 Activity 时基座窗口根本收不到这些事件）。
        Box(Modifier.matchParentSize().blockLeftoverTouches(entry.id))
        CompositionLocalProvider(
            LocalLifecycleOwner provides host,
            LocalViewModelStoreOwner provides host,
            LocalPagePushHandoff provides pushHandoffOpen,
        ) {
            val depth = rememberPageDepth()
            state.saveableStateHolder.SaveableStateProvider(entry.id) {
                // 揭开归属 = 这一层的宿主对象（稳定身份）：切语言 / 深浅色 / 配色 / 背景后的旧画面、
                // 缩放与光环画在本层里，随本层推入 / 返回；返回后基座只收回自己的景深。
                ThemeRevealHost(layer = host, recordTouch = false, drawOverlayWhen = sceneVisible) {
                    AppScreenPage(
                        modifier = Modifier.fillMaxSize(),
                        depth = depth,
                        enter = host.enter,
                        sceneVisible = sceneVisible,
                        locked = locked,
                        hiddenFromAccessibility = !isTop || state.sliding,
                    ) {
                        AppPageContent(entry.page)
                    }
                }
            }
        }
    }
}

private data class LayerKey(val id: Long)

/** 被覆盖的正文退出键盘与手柄的焦点遍历，已有焦点在推入时由宿主清除。 */
internal fun Modifier.blockCoveredPageFocus(covered: Boolean): Modifier =
    if (covered) focusProperties {
        canFocus = false
        onEnter = { cancelFocusChange() }
    } else this

/** 每层一个返回回调：在内容组合之前添加（页面自己的 `BackHandler` 注册更晚，优先级更高）。 */
@Composable
private fun PageBackCallback(
    entryId: Long,
    state: PageStackHostState,
    backGuard: HostBackGuard,
    enabled: Boolean,
) {
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val callback = remember(entryId, dispatcher, state, backGuard) {
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (state.handleBack(backGuard)) return
                // 已出栈但尚未移除回调，交回分发器处理栈空时的返回。
                isEnabled = false
                dispatcher?.onBackPressed()
            }
        }
    }
    DisposableEffect(dispatcher, callback) {
        dispatcher?.addCallback(callback)
        onDispose { callback.remove() }
    }
    SideEffect { callback.isEnabled = enabled }
}

/**
 * 侧推期间整栈的触摸屏障 / 页面层的空白屏障：消费掉所有指针事件。
 * 放在父容器上用 Initial 传递（父先于子，子内容拿不到事件）；放在页面层的空白屏障上用 Main 传递
 * （内容先处理，剩下的事件才被吃掉）。
 */
private fun Modifier.blockPageTouches(key: Any): Modifier = pointerInput(key) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
}

/** 页面层的空白屏障：用 Main 传递（页面内容先处理，剩下的事件才被吃掉，不再落到基座）。 */
private fun Modifier.blockLeftoverTouches(key: Any): Modifier = pointerInput(key) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Main).changes.forEach { it.consume() }
        }
    }
}
