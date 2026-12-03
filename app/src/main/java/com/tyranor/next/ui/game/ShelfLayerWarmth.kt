package com.tyranor.next.ui.game

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

/**
 * 书脊 / 倒影离屏层的冷却驻留时长：手指抬起（或程序化滚动结束）后再热 900 毫秒。
 *
 * 为什么需要它：拖动期这些离屏层把 `AtlasTextOp` 从 322 次压到 6 次、平缓拖动帧的 `flush layers`
 * 压到 0.73 ms，但**起滑 / 停稳的那一刻**要把全部书位（约 30 本 → 60 多张图层）的
 * `CompositingStrategy` 一次性翻转，同一帧建（22.5 ms）/ 毁（11.2 ms）几十张 FBO，正好落在手势起止上。
 * 停稳后先温热一段：反复拖动（门禁就是一遍遍甩）只有第一次付建层成本，之后再起滑是零重建；
 * 静置超过冷却期则安静地退回原生矢量绘制，静态画面与 Wave 0 逐像素一致（离屏层按节点边界
 * 裁掉书脊外发光，常驻 `Offscreen` 会让菱饰错位 1 px）。
 *
 * 采集静态截图时须等书架停稳超过这段时间，画面才是「冷」的逐像素等价版本。
 */
internal const val SHELF_LAYER_COOLDOWN_MILLIS = 900L

/**
 * 起滑后每一帧额外放行多少「本」书位进入离屏缓存（离当前中心由近到远，两侧合计约 6 本）。
 *
 * 起滑第一帧只放行正中那一本，之后每帧再放行几本，3~4 帧内全部可视书位都收敛到温热缓存：
 * 关键是**绝不**停在「只有中心附近才有缓存」——侧翼书退回逐帧重排竖排宋体（Wave 2-C 的
 * `AtlasTextOp` 322 次）比多花几帧建层贵得多。冷却期内再次起滑时已经全部放行，一帧都不用等。
 */
internal const val SHELF_LAYER_ADMIT_STEP_BOOKS = 3f

/**
 * 起滑第一帧就放行的半径（单位：本）：只有正中那一本与它两侧半个身子以内。
 * 一帧三本 ≈ 1 ms，既不让第一帧停在一张 FBO 都没有（正中那本的书脊会先走一帧矢量路径），
 * 也远不是「一口气 65 张」。
 */
internal const val SHELF_LAYER_ADMIT_INITIAL_BOOKS = 1f

/**
 * 书架离屏缓存的冷热状态机（纯 Kotlin、无协程，便于 JVM 单测）。
 *
 * 状态只有两个：**热**（书脊与倒影走 `CompositingStrategy.Offscreen`，拖动期每帧只做 blit）
 * 与**冷**（原生矢量绘制，静态逐像素等价）。规则：
 *
 * - 起滑立即变热（手指按下后的第一次滚动就生效），持续拖动期间不会被打断；
 * - 停稳后仍保持热，并返回还需要等待的毫秒数，由调用方计时后再 [release]；
 * - 冷却期内再次起滑 → 返回 0 且状态不变，**一张 FBO 都不用重建**；
 * - 离散动作（换批、排序、主题、离开书架）与「关闭系统动画」→ 停稳时立刻释放；
 *   拖动中收到这些信号不打断正在拖的那一次（否则整排书脊会退回逐帧重排文字，正是 Wave 2-C 的回归）。
 */
internal class ShelfLayerCooldown(
    private val cooldownMillis: Long = SHELF_LAYER_COOLDOWN_MILLIS,
) {
    /** 书脊 / 倒影此刻是否应该建离屏层。 */
    var warm: Boolean = false
        private set

    private var scrolling = false

    /**
     * 滚动状态变化。[scrolling] 是 `PagerState.isScrollInProgress`；
     * [cooldown] 为假（系统动画倍率关闭）时停稳即刻释放。
     *
     * 返回停稳后还需要等待的毫秒数：0 表示不用计时（正在拖动、本来就不热、或关闭了冷却）。
     */
    fun onScrolling(scrolling: Boolean, cooldown: Boolean = true): Long {
        this.scrolling = scrolling
        if (scrolling) {
            warm = true
            return 0L
        }
        if (!cooldown) {
            warm = false
            return 0L
        }
        return if (warm) cooldownMillis else 0L
    }

    /**
     * 放掉离屏层：冷却到期，或收到离散动作 / 离开书架的信号。
     *
     * 拖动中收到时保持不动——这一轮拖动还在用它，硬放会把整排书脊退回逐帧重排文字的慢路径。
     */
    fun release(handoffActive: Boolean = false) {
        if (!scrolling && !handoffActive) warm = false
    }
}

/**
 * [ShelfLayerCooldown] 的快照状态外壳：`warm` 与分帧放行进度都是快照状态，只在图层块 / 绘制块里读，
 * 冷热切换与放行不触发重组。
 *
 * 除冷热之外还负责 **分帧放行**（[admits] / [admitNextFrame]）：冷起滑时不是第一帧就把几十张 FBO
 * 全建出来，而是按离当前中心由近到远、每帧放行 [SHELF_LAYER_ADMIT_STEP_BOOKS] 本，几帧收敛。
 */
@Stable
internal class ShelfLayerWarmth(cooldownMillis: Long = SHELF_LAYER_COOLDOWN_MILLIS) {
    private val cooldown = ShelfLayerCooldown(cooldownMillis)

    var warm by mutableStateOf(false)
        private set

    /** 已经放行的半径（单位：本，离当前中心）：起点只放行正中那一本。 */
    private var admittedSpan by mutableFloatStateOf(0f)

    /**
     * 放行终点（单位：本）：书架按当前视口算出的、最远会被画出来的书位离中心的距离。
     * 视口扩张时，重新唤醒已经停下的分帧放行。
     */
    var admissionTarget by mutableIntStateOf(0)
        private set

    /** 书架按当前视口算出「最远会被画出来的书位离中心几本」。 */
    fun setAdmissionTarget(books: Float) {
        admissionTarget = ceil(books.coerceAtLeast(0f)).toInt()
    }

    /**
     * 这一本（离中心 [offset] 本）此刻能不能进离屏缓存。
     *
     * 温热期内按离中心的距离分批放行：第一帧只有正中那一本，之后逐帧向外扩，几帧内全部可视书位
     * 都是温热的（侧翼书绝不停在冷态 —— 那会退回逐帧重排书脊文字）。放行完成的标记是
     * [admittedSpan] 到达 [admissionTarget]，之后任何书位（包括甩动中新进入视口的）都直接温热。
     */
    fun admits(offset: Float): Boolean {
        if (!warm) return false
        return admittedSpan >= admissionTarget || abs(offset) <= admittedSpan
    }

    /** 分帧放行还没走完（还要继续按帧放行）。 */
    val needsAdmission: Boolean get() = warm && admittedSpan < admissionTarget

    /** 放行下一帧的一批；返回是否还需要继续放行。 */
    fun admitNextFrame(): Boolean {
        if (!warm) return false
        val next = (admittedSpan + SHELF_LAYER_ADMIT_STEP_BOOKS).coerceAtMost(admissionTarget.toFloat())
        if (next <= admittedSpan) return false
        admittedSpan = next
        return admittedSpan < admissionTarget
    }

    /** 没有待放行的书位（冷态，或全部可视书位都已放行）。 */
    val admissionComplete: Boolean get() = !warm || admittedSpan >= admissionTarget

    fun onScrolling(scrolling: Boolean, residency: Boolean = true): Long {
        val wasWarm = warm
        val wait = cooldown.onScrolling(scrolling, residency)
        warm = cooldown.warm
        if (!warm) {
            admittedSpan = 0f
        } else if (!wasWarm) {
            // 冷起滑的第一帧：只放行正中那一本（连它两侧半个身子），其余逐帧跟上。
            // 冷却期内再次起滑时 (wasWarm = true) 放行早已走完，这里不动它 —— 一张 FBO 都不重建。
            admittedSpan = admissionTarget.toFloat().coerceAtMost(SHELF_LAYER_ADMIT_INITIAL_BOOKS)
        }
        return wait
    }

    fun release(handoffActive: Boolean = false) {
        cooldown.release(handoffActive)
        warm = cooldown.warm
        if (!warm) admittedSpan = 0f
    }
}

/** 书位持有的条带。停止放置时归还，仍在视口内但变冷时只降级。 */
internal class ShelfAttachedLayer<T : Any> {
    var value: T? = null
        private set

    fun acquire(create: () -> T): T = value ?: create().also { value = it }

    fun reconcile(placed: Boolean, warm: Boolean, downgrade: (T) -> Unit, recycle: (T) -> Unit) {
        if (!placed) {
            release(recycle)
        } else if (!warm) {
            value?.let(downgrade)
        }
    }

    fun release(recycle: (T) -> Unit) {
        val target = value ?: return
        value = null
        recycle(target)
    }
}

/**
 * 有界、主线程专用的小对象复用池（书架用它周转倒影离屏层的 `GraphicsLayer`）。
 *
 * 高速快甩时，同一帧里离开视口的书在 `onDetach` 释放自己的离屏图层、另一侧新滑进来的书又要
 * 新建一张：连续甩动每秒几十次创建 / 释放原生缓冲，平摊出 4.9 ms 的抖动。这里把「温热期离场」的
 * 图层留一小把（[capacity]），新进场的书优先借出，冷下来（冷却到期 / 离开书架）由书架统一
 * `close()` 交给 `GraphicsContext.releaseGraphicsLayer` 彻底释放 —— 池子本身不持有释放回调，
 * 也不碰快照状态，所有容量与关闭语义都能在 JVM 单测里钉住。
 */
internal class ShelfRecyclePool<T>(private val capacity: Int) {
    private val entries = ArrayDeque<T>()

    /** 是否还接收回收（由书架冷热状态驱动）；关闭后 [recycle] 一律拒绝。 */
    var accepting: Boolean = true
        private set

    val size: Int get() = entries.size

    /** 借一张可复用的对象；池空返回 null，由调用方现场创建。 */
    fun borrow(): T? = if (entries.isEmpty()) null else entries.removeLast()

    /**
     * 收下一张待复用的对象。池满 / 已关闭时返回 false：调用方必须**立刻**释放它，不能丢在这里。
     */
    fun recycle(value: T): Boolean {
        if (!accepting || capacity <= 0) return false
        if (entries.size >= capacity) return false
        entries.addLast(value)
        return true
    }

    fun open() {
        accepting = true
    }

    /** 关闭并交出全部待释放对象（冷却到期 / 离开书架）；之后不再接收回收。 */
    fun close(): List<T> {
        accepting = false
        return drain()
    }

    /** 交出全部待释放对象但保持开启（换视口尺寸等需要整批作废的场合）。 */
    fun drain(): List<T> {
        if (entries.isEmpty()) return emptyList()
        val released = ArrayList<T>(entries.size)
        while (entries.isNotEmpty()) released.add(entries.removeLast())
        return released
    }
}

/**
 * 跟踪书架滚动的冷热状态：起滑即热、停稳再热 [SHELF_LAYER_COOLDOWN_MILLIS] 毫秒后放掉；
 * 起滑后按帧把视口内的书位逐批放行进离屏缓存（见 [ShelfLayerWarmth.admits]）。
 *
 * 用 `collectLatest` + `delay` 表达冷却：`isScrollInProgress` 一变，上一轮等待就被取消，
 * 起滑时不需要任何额外判断就自然「取消计时」。
 */
internal suspend fun ShelfLayerWarmth.trackCooldown(
    changes: Flow<Pair<Boolean, Boolean>>,
    handoffActive: () -> Boolean,
) {
    changes.collectLatest { (scrolling, animationsEnabled) ->
        val wait = onScrolling(scrolling, animationsEnabled)
        if (wait > 0L) {
            delay(wait)
            snapshotFlow { handoffActive() }.first { !it }
            release(handoffActive())
        }
    }
}

@Composable
internal fun rememberShelfLayerWarmth(pagerState: PagerState, handoffActive: () -> Boolean): ShelfLayerWarmth {
    val warmth = remember { ShelfLayerWarmth() }
    val latestHandoffActive by rememberUpdatedState(handoffActive)
    val resolver = LocalContext.current.contentResolver
    var animationsEnabled by remember(resolver) { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    DisposableEffect(resolver) {
        val setting = Settings.Global.ANIMATOR_DURATION_SCALE
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                animationsEnabled = Settings.Global.getFloat(resolver, setting, 1f) != 0f
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(setting), false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(pagerState, warmth) {
        warmth.trackCooldown(snapshotFlow { pagerState.isScrollInProgress to animationsEnabled }) {
            latestHandoffActive()
        }
    }
    // 分帧放行：起滑那一帧只让正中那一本进离屏缓存，之后每帧再放行几本（离中心由近到远），
    // 几帧内全部可视书位收敛。冷却期内再次起滑时放行早已走完，这个循环一帧都不会跑。
    // 用 withFrameNanos 挂在组合的帧时钟上：只有真的还有书位要放行时才逐帧醒来。
    LaunchedEffect(warmth) {
        snapshotFlow { warmth.warm && warmth.needsAdmission }.collectLatest { pending ->
            if (!pending) return@collectLatest
            while (warmth.needsAdmission) {
                withFrameNanos { }
                warmth.admitNextFrame()
            }
        }
    }
    return warmth
}
