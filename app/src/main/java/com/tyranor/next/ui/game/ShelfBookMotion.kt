package com.tyranor.next.ui.game

import android.animation.ValueAnimator
import android.os.Build
import android.util.Log
import android.view.Window
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.AbsoluteCutCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tyranor.next.ui.common.AppDialogHost
import com.tyranor.next.ui.common.AppDialogSpec
import com.tyranor.next.ui.common.DialogExitController
import com.tyranor.next.ui.common.motion.MotionHaptics
import com.tyranor.next.ui.common.motion.MotionMode
import com.tyranor.next.ui.common.motion.MotionSprings
import com.tyranor.next.ui.common.motion.MotionTokens
import com.tyranor.next.ui.common.motion.awaitHostBack
import com.tyranor.next.ui.common.motion.awaitHostLeft
import com.tyranor.next.ui.common.motion.dialogScrimAlpha
import com.tyranor.next.ui.common.motion.passThroughTouches
import com.tyranor.next.ui.common.motion.passTouchesThrough
import com.tyranor.next.ui.common.motion.restoreTouches
import com.tyranor.next.ui.common.motion.ProvideSceneVisibility
import com.tyranor.next.ui.common.motion.releaseDialogDim
import com.tyranor.next.ui.common.motion.skipDrawWhenHidden
import com.tyranor.next.ui.common.motion.syncDialogWindow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 书架上那一盒此刻在屏幕上的样子（起飞 / 落回的锚点）：正面与书脊共用的那条棱的底端位置（同时处于 Y 轴与 X 轴旋转轴上，
 * 零透视畸变）、含正中抽出放大后的屏上物理高度、正面未缩放布局尺寸与书脊厚度。
 */
internal class ShelfBookOrigin(
    val left: Float,
    val bottom: Float,
    val height: Float,
    val face: IntSize,
    val spineDepth: Int,
)

/** 书盒飞离/落回书架时，单排书架背后悬浮影与玻璃搁板倒影的平滑连续在场度（0 = 已飞远，1 = 落稳）。 */
/** 藏书阁收起时书架上投影 / 倒影的回归：比翻开的书更早、更缓地回来（书落位前它们已经在了，不是落稳后才冒出来）。 */
internal fun shelfCatalogGroundAlpha(recede: Float): Float {
    val t = (recede / 0.78f).coerceIn(0f, 1f)
    return 1f - t * t * (3f - 2f * t)
}

internal fun shelfLentGroundAlpha(flightOrRecede: Float): Float {
    val t = (flightOrRecede / 0.48f).coerceIn(0f, 1f)
    return 1f - t * t * (3f - 2f * t)
}

/**
 * 书架交接动画（起飞 / 落回 / 重新翻开 / 打断收尾）的在场计数。
 *
 * 计数 > 0 时书架上的那一盒正在逐帧淡出 / 淡入：这期间书架的「停稳缓存」不能复用（内容每帧都在变，
 * 复用离屏纹理只会每帧把整排书重录一遍，比直接画更贵）；计数回到 0（交接停稳）后书架自己不再变化，
 * 缓存可以一直留到书合上或书架被拨动（见 `GameShelf` 的 `shelfAtRest`）。
 *
 * [begin] 返回当前代次，动画在 finally 里用同一代次调用 [end]。
 */
internal class ShelfHandoffMoves {
    class Generation

    private var generation = Generation()
    private var active = 0

    /** 交接是否已经停稳（书架上的盒子不再逐帧变化）。快照状态，只在图层 / 绘制块里读。 */
    val settled = mutableStateOf(true)

    fun begin(): Generation {
        active++
        settled.value = false
        return generation
    }

    /** 无参调用兼容藏书阁中按当前代次配对的交接。 */
    fun end(generation: Generation = this.generation) {
        if (generation !== this.generation || active == 0) return
        active--
        if (active == 0) settled.value = true
    }

    /**
     * 强制归零：交还书架（[ShelfBookMotion.release]）时那一盒已经放回原位、书架不再逐帧变化，
     * 同时使旧代次失效，迟到的 [end] 不会影响下一次交接。
     */
    fun reset() {
        generation = Generation()
        active = 0
        settled.value = true
    }
}

/**
 * 书架与翻开的书之间的交接（「游戏盒」风格专用）。
 *
 * 书架把每一盒正面与书脊的布局坐标登记进来（摆放时更新，不触发重组）；点开正中那一盒时记下序号、总数与封面主色，
 * 翻开的书据此从那一盒的位置起飞。书在外面期间书架把那一盒藏起来（[lentUri]），书合上、落回原位时再通过 [lentAlpha] 平滑放出来。
 */
@Stable
internal class ShelfBookStage(private val sequence: MutableIntState = mutableIntStateOf(0)) {
    private val fronts = HashMap<String, LayoutCoordinates>()
    private val spines = HashMap<String, LayoutCoordinates>()
    // 落回后的淡出期间再次点开同一本，URI 不变，但必须创建新的窗口和动画。
    val openSequence: Int get() = sequence.intValue

    private var pendingUri: String? = null

    /** 被抽出去的那一本：书架上把它藏起来（只在图层里读）。 */
    var lentUri by mutableStateOf<String?>(null)
        internal set

    /** 交接动画的在场计数（起飞 / 落回 / 重新翻开）：书架据此决定停稳缓存的冷热。 */
    internal val handoff = ShelfHandoffMoves()

    /** 书架上的那一盒此刻是否已经不再逐帧变化：书还飞着 / 还落回时返回 false。 */
    val lentSettled: Boolean get() = handoff.settled.value

    /**
     * 正在合上（还没落回）的那本书：合上途中它的窗口不接触摸，手指落在书架上——点回这一本就让它重新翻开
     * （[reopenClosing]），拨动书架 / 点别的书就让它就地收尾（[interruptClosing]），不用等动画放完。
     */
    internal var closingMotion: ShelfBookMotion? = null

    /** 点到了正在合上的这一本：重新翻开，返回是否接手了这一次点击。 */
    fun reopenClosing(uri: String): Boolean {
        val motion = closingMotion ?: return false
        if (motion.uri != uri) return false
        return motion.reopen()
    }

    /** 书架被拨动 / 点了别的书：正在合上的书不再飞回（落点已经不对了），就地淡出。 */
    fun interruptClosing() {
        closingMotion?.interruptClose()
    }

    /** 被抽出的那一盒在交接期间的不透明度（0 = 隐藏，落稳后平滑升至 1 再放行书架原盒）。 */
    var lentAlpha by mutableFloatStateOf(0f)
        internal set

    /** 被抽出那一盒背后的悬浮投影与玻璃倒影的在场度（0 = 已飞起淡出，1 = 落回就位）。 */
    var lentShadowAlpha by mutableFloatStateOf(1f)
        internal set
    var index = 0
        private set
    var count = 0
        private set
    var tint: Color = Color.Unspecified
        private set

    /** 书架正中那一盒正面 / 书脊的背光压暗浓度（起飞时照着画）。 */
    var faceShade = 0f
        private set
    var spineShade = 0f
        private set

    fun placeFront(uri: String, coordinates: LayoutCoordinates) {
        fronts[uri] = coordinates
    }

    fun placeSpine(uri: String, coordinates: LayoutCoordinates) {
        spines[uri] = coordinates
    }

    fun forget(uri: String) {
        fronts.remove(uri)
        spines.remove(uri)
    }

    /** 轻点正中那一盒：记下这一本，接下来打开的书从它的位置起飞。 */
    fun capture(uri: String, index: Int, count: Int, tint: Color, faceShade: Float, spineShade: Float) {
        sequence.intValue++
        pendingUri = uri
        this.index = index
        this.count = count
        this.tint = tint
        this.faceShade = faceShade
        this.spineShade = spineShade
    }

    /** 这一本是不是刚从书架上点开的（旋转重建后重新出现的书直接摊开，不再起飞）。 */
    fun takePending(uri: String): Boolean = (pendingUri == uri).also { pendingUri = null }

    /** 这一本此刻在书架上的样子；不在书架上（被删、没组合）时为 null。 */
    fun origin(uri: String): ShelfBookOrigin? {
        val front = fronts[uri]?.takeIf { it.isAttached } ?: return null
        if (front.size.width <= 0 || front.size.height <= 0) return null
        // 左底角正好落在 rotationY 与 rotationX 两条转轴的交点上，不受顶部外倾与透视偏移影响
        val bottom = front.localToScreen(Offset(0f, front.size.height.toFloat()))
        val height = front.size.height * shelfPoseScale(0f)
        if (height <= 0f) return null
        val spine = spines[uri]?.takeIf { it.isAttached }?.size?.width ?: 0
        return ShelfBookOrigin(bottom.x, bottom.y, height, front.size, spine)
    }
}

/**
 * 翻开的书的运动：
 *
 * - [flight]：0 = 还立在书架上（与正中那一盒重合：同样的大小、同样侧转露出书脊、同样的丝带与 ▶），
 *   1 = 捧在眼前（铺满大半屏）。起飞途中书一边放大一边转正，中途再微微侧过来一点；
 * - [cover]：0 = 封面合着，1 = 绕书脊翻到左边摊平。封面晚一拍开始翻，落平时略微冲过一点再回来；
 * - 合上：封面先盖回去，盖到一半书开始往回飞，落回原位时轻轻 Q 弹一下，再与书架上的那一盒交叉淡入淡出地交还；
 * - 往右拖书页：封面跟着手指合回来，松手按位置与速度决定合上还是弹开。
 *
 * 「普通」档没有飞出、翻开与跟手：书直接摊开，窗口保留平台自带的进出场。
 */
@Stable
internal class ShelfBookMotion(
    private val scope: CoroutineScope,
    val enhanced: Boolean,
    private val stage: ShelfBookStage,
    internal val uri: String,
    fromShelf: Boolean,
    private val animatorsEnabled: () -> Boolean = ValueAnimator::areAnimatorsEnabled,
) {
    private fun canAnimate() = enhanced && animatorsEnabled()
    private val flies = fromShelf && canAnimate()
    val flight = Animatable(if (flies) 0f else 1f)
    val cover = Animatable(if (flies) 0f else 1f)

    /** 整本书的不透明度：只在落回书架、与那一盒交接时淡掉。 */
    val presence = Animatable(1f)

    /** 起飞 / 落回的那一盒；null = 那一盒不在书架上，原地浮现 / 收起。 */
    var origin by mutableStateOf(if (flies) stage.origin(uri) else null)
        private set

    /** 书摊开时在屏幕上的位置（布局摆好时更新）；摆好之前书不画（起点还算不出来，先画就是摊开大小的一帧）。 */
    internal var bookBounds by mutableStateOf<Rect?>(null)

    private var window: Window? = null
    internal val hostWindow: Window? get() = window
    internal var dismissAction: (() -> Unit)? = null
    private var delivered = false
    private var openJob: Job? = null

    var closing by mutableStateOf(false)
        private set
    private var navigating = false
    private var leavingForGame = false

    /** 正在合上 / 跳转中：拒绝新的业务点击，迟到的启动结果也不再导航。 */
    val leaving: Boolean get() = closing || navigating

    /** 遮罩进度：跟书离开书架的程度走。 */
    fun scrim(): Float = if (enhanced) flight.value.coerceIn(0f, 1f) else 1f

    /** 本窗口自绘遮罩此刻的暗度（与上层弹窗协调后的值）。 */
    fun scrimAlpha(): Float = window.dialogScrimAlpha()


    /** 书此刻的纵向缩放（相对摊开时）：起点是书架上那一盒的高度。 */
    fun scale(): Float {
        val from = origin ?: return 1f
        val book = bookBounds ?: return 1f
        if (book.height <= 0f) return 1f
        val start = from.height / book.height
        return start + (1f - start) * flight.value
    }

    /**
     * 书此刻的横向缩放：起点是书架上那一盒的宽度。摊开的书页比封面高挑（见 `shelfBookFrame`），起飞那一刻横纵缩放不同、
     * 整本书正好是书架上那一盒的大小与比例，飞到眼前时舒展成书页的比例；封面图与封面上的装饰按此刻的横纵比补偿，不变形。
     */
    fun scaleX(): Float {
        val from = origin ?: return 1f
        val book = bookBounds ?: return 1f
        if (book.width <= 0f || from.face.height <= 0) return 1f
        val start = from.height * from.face.width / from.face.height / book.width
        return start + (1f - start) * flight.value
    }

    /**
     * 书此刻侧转的角度（度，正 = 右缘朝里、露出左侧书脊）：起点与书架正中那一盒相同，摊开时正对，途中微微侧一下。
     * 书架上那一点侧转在飞行的前 [BOOK_TURN_SPAN] 里平滑转正（落回时同样在后段平滑转回、书脊慢慢露出来），
     * 不跟着飞行进度线性走——否则落回的最后几帧书脊一下子冒出来。
     */
    fun yaw(): Float {
        val f = flight.value
        val turn = (f / BOOK_TURN_SPAN).coerceIn(0f, 1f)
        val rest = if (origin != null) HERO_YAW_DEGREES * (1f - turn * turn * (3f - 2f * turn)) else 0f
        return rest + BOOK_FLIGHT_YAW * sin(PI.toFloat() * f.coerceIn(0f, 1f))
    }

    /** 书此刻的外倾角（度）：落回书架时与正中盒保持同一 [HERO_TILT_DEGREES] 顶部微倾，飞起后平稳扶正。 */
    fun tilt(): Float = if (enhanced) shelfBookTiltDegrees(flight.value, origin != null) else 0f

    /** 起飞前封面上那枚 ▶ 胶囊还看得见多少（与书架上一致，离开书架很快收起）。 */
    fun badge(): Float = (1f - flight.value / BOOK_BADGE_FADE).coerceIn(0f, 1f)

    @Composable
    fun BindWindow(scrimAlpha: Float) {
        // 增强档书的遮罩整个由自己画（drawnOnly）：系统的窗口 dim 是一块系统层的「暗层」，窗口退场期间它还在，
        // 系统会按「被别的来源的半透明层盖住」把落在下面书架上的触摸整次丢掉——合上途中点不了书架、拨不动书架就是这个原因
        val current = syncDialogWindow(preserveWindowAnimations = !enhanced, scrimAlpha = scrimAlpha, drawnOnly = enhanced) { scrim() }
        window = current
        DisposableEffect(current) {
            onDispose {
                current.passThroughTouches()
                current.releaseDialogDim()
            }
        }
        LaunchedEffect(Unit) {
            val job = kotlin.coroutines.coroutineContext[Job]
            openJob = job
            try {
                open()
            } finally {
                if (openJob === job) openJob = null
            }
        }
    }

    private suspend fun open() {
        if (!flies) return
        // 书摆好、第一帧真正画上屏以后再把书架上那一盒藏起来：中间不空一帧，也不先闪一帧摊开大小的书
        snapshotFlow { bookBounds }.first { it != null }
        withFrameNanos { }
        withFrameNanos { }
        if (closing) return
        if (!canAnimate()) {
            flight.snapTo(1f)
            cover.snapTo(1f)
            origin = null
            return
        }
        // 先登记「书架上的盒子要开始逐帧变化」，再把它藏起来：停稳缓存不会在两者之间多开一帧
        val handoffGeneration = stage.handoff.begin()
        try {
            stage.lentAlpha = 0f
            stage.lentShadowAlpha = 1f
            stage.lentUri = uri
            coroutineScope {
                launch {
                    flight.animateTo(1f, BOOK_FLIGHT_OPEN) {
                        stage.lentShadowAlpha = shelfLentGroundAlpha(value)
                    }
                }
                launch {
                    delay(BOOK_COVER_LAG_MILLIS)
                    if (!closing) cover.animateTo(1f, BOOK_COVER_OPEN)
                }
            }
        } finally {
            // 起飞停稳（或被合上打断）：书架上的盒子不再逐帧变化，停稳缓存可以复用
            stage.handoff.end(handoffGeneration)
        }
    }

    /** 宿主的点击门：合上 / 跳转途中拒绝（给一次拒绝触觉）。 */
    fun interact(): Boolean {
        if (leaving) {
            MotionHaptics.perform(MotionHaptics.Kind.Reject)
            return false
        }
        return true
    }

    /** 合上途中的收尾方式：正常飞回 / 被书架上的操作打断就地淡出 / 被点回来重新翻开（后两种由对应的函数自己收尾，不走 [deliver]）。 */
    private enum class CloseMode { Fly, Interrupted, Reopened }

    private var closeMode = CloseMode.Fly
    private var closeGeneration = 0
    private var closeJob: Job? = null

    /** 合上并落回书架；[velocity] 是封面合上方向的初速度（每秒多少个「全开」）。 */
    fun close(velocity: Float = 0f) {
        if (closing) return
        closing = true
        closeMode = CloseMode.Fly
        val generation = ++closeGeneration
        // 先登记「书架正在动」再取消起飞：取消的最后一个 end 不会把计数清零（见 ShelfHandoffMoves）
        val handoffGeneration = stage.handoff.begin()
        openJob?.cancel()
        openJob = null
        if (!canAnimate()) {
            stage.handoff.end(handoffGeneration)
            deliver()
            return
        }
        // 合上途中书的窗口不再接触摸：手指直接落到下面的书架上，点回这一本能马上重新翻开、拨动书架能翻到别的书，
        // 不用等书飞回去（见 [reopen] / [interruptClose]）
        window.passTouchesThrough()
        stage.closingMotion = this
        // 旋转重建后直接摊开的书也要落回去：这时才去找那一盒，并在飞回途中把它藏起来
        origin = stage.origin(uri)
        if (origin != null) {
            stage.lentAlpha = 0f
            stage.lentShadowAlpha = shelfLentGroundAlpha(flight.value)
            stage.lentUri = uri
        }
        closeJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                coroutineScope {
                    val shut = launch { cover.animateTo(0f, BOOK_COVER_CLOSE, initialVelocity = velocity) }
                    snapshotFlow { cover.value }.first { it <= BOOK_RETURN_AT }
                    flight.animateTo(0f, BOOK_FLIGHT_CLOSE) {
                        stage.lentShadowAlpha = shelfLentGroundAlpha(value)
                    }
                    shut.join()
                }
                // 落稳且与书架盒身 100% 重合：保持上层遮挡，先柔和淡入书架原盒（阴影与倒影已在落回末段预先渐显就位），再静默撤走上层
                val hasLanding = origin != null && stage.lentUri == uri
                if (hasLanding) {
                    stage.lentShadowAlpha = 1f
                    Animatable(stage.lentAlpha).animateTo(1f, BOOK_LENT_REVEAL) { stage.lentAlpha = value }
                }
                release()
                presence.animateTo(0f, if (hasLanding) BOOK_HANDOFF_EXIT else BOOK_HANDOFF)
            } finally {
                stage.handoff.end(handoffGeneration)
                if (generation == closeGeneration && closeMode == CloseMode.Fly) {
                    withContext(NonCancellable) { deliver() }
                }
            }
        }
    }

    /**
     * 合上途中书架上点回了这一本：书从此刻的位置与姿态接着翻开（位置、封面角度、速度都连续），不用等落回去。
     * 已经交还 / 在去游戏的路上时不接手。
     */
    fun reopen(): Boolean {
        if (!enhanced || !closing || leavingForGame || delivered || closeMode == CloseMode.Interrupted) return false
        closeMode = CloseMode.Reopened
        // 先登记「书架正在动」再取消落回：被取消那一段的 end 不会提前把计数清零
        val handoffGeneration = stage.handoff.begin()
        closeJob?.cancel()
        closeJob = null
        closing = false
        window.restoreTouches()
        stage.closingMotion = null
        if (!canAnimate()) {
            stage.handoff.end(handoffGeneration)
            release()
            origin = null
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                presence.snapTo(1f)
                flight.snapTo(1f)
                cover.snapTo(1f)
            }
            return true
        }
        // 书重新抬起：书架上那一盒再藏起来（落回末段已经放出来的部分不要，书会盖在它上面飞起来）
        origin = stage.origin(uri) ?: origin
        if (origin != null) {
            stage.lentAlpha = 0f
            stage.lentShadowAlpha = shelfLentGroundAlpha(flight.value)
            stage.lentUri = uri
        }
        openJob?.cancel()
        openJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                coroutineScope {
                    launch { presence.snapTo(1f) }
                    launch {
                        flight.animateTo(1f, BOOK_FLIGHT_OPEN) { stage.lentShadowAlpha = shelfLentGroundAlpha(value) }
                    }
                    launch { cover.animateTo(1f, BOOK_COVER_OPEN) }
                }
            } finally {
                stage.handoff.end(handoffGeneration)
            }
        }
        MotionHaptics.perform(MotionHaptics.Kind.Tick)
        return true
    }

    /**
     * 合上途中书架被拨动 / 点了别的书：书不再飞回（书架已经动了，落点不对），就地淡出，书架上的那一盒放出来，随后交还。
     * 比等整段飞回动画快得多，书架一直是活的。
     */
    fun interruptClose() {
        if (!enhanced || !closing || leavingForGame || delivered || closeMode != CloseMode.Fly) return
        closeMode = CloseMode.Interrupted
        // 同样先登记再取消：落回那一段的 end 不能把这次的计数清零
        val handoffGeneration = stage.handoff.begin()
        openJob?.cancel()
        openJob = null
        closeJob?.cancel()
        closeJob = null
        if (!canAnimate()) {
            stage.handoff.end(handoffGeneration)
            deliver()
            return
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                coroutineScope {
                    launch {
                        stage.lentShadowAlpha = 1f
                        if (stage.lentUri == uri) {
                            Animatable(stage.lentAlpha).animateTo(1f, BOOK_INTERRUPT_REVEAL) { stage.lentAlpha = value }
                        }
                    }
                    presence.animateTo(0f, BOOK_INTERRUPT_EXIT)
                }
            } finally {
                stage.handoff.end(handoffGeneration)
                withContext(NonCancellable) { deliver() }
            }
        }
    }

    /** 应用锁生效等强制收起：不播动画，立即交还。 */
    fun dismissImmediately() {
        closing = true
        openJob?.cancel()
        openJob = null
        deliver()
    }

    /** 第几次进二级页面：旧的一次回来得晚时，不去动新的一次的点击门与扉页。 */
    private var navigationGeneration = 0

    /**
     * 进二级页面：书留在原处，回来时还摊开着；跳转途中拒绝重复点击（上层页面一开始退出，或本页重新回到前台，
     * 先到者为准，就放开）。[onBack] 在本页重新回到前台时调用（书露出来、看得见翻页；没跳走也会调用）。
     * 等待跳转与回来与操作抽屉共用 [awaitHostLeft] / [awaitHostBack]。
     */
    fun stayDuringNavigation(owner: LifecycleOwner, onBack: () -> Unit = {}) {
        if (!canAnimate() || closing || navigating) {
            onBack()
            return
        }
        navigating = true
        val generation = ++navigationGeneration
        scope.launch {
            try {
                if (awaitHostLeft(owner)) {
                    awaitHostBack(owner)
                    // 上层页面一开始退出就放开点击（返回途中可以再点），但翻回目录要等这本书真的露出来再翻：
                    // 宿主回到前台后再等两帧。宿主停在后台时组合的帧时钟是暂停的，回来后的头一帧还带着暂停前的时间，
                    // 这时起步的弹簧会把整段停顿当成已经播完、一帧翻到底（实测 24ms 翻完），返回时就看不到翻页
                    if (navigationGeneration == generation) navigating = false
                    withTimeoutOrNull(BOOK_RESUME_TIMEOUT_MILLIS) {
                        owner.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                    }
                    repeat(BOOK_RESUME_SETTLE_FRAMES) { withFrameNanos { } }
                }
            } finally {
                // 这期间又进了一次二级页面（用户先收掉扉页再点了别的章）：门与扉页归新的那一次管
                if (navigationGeneration == generation) {
                    navigating = false
                    onBack()
                }
            }
        }
    }

    /** 游戏启动成功：等游戏界面盖上来、转场放完再悄悄收起（不再飞回）；没跳走则照常合上。 */
    fun navigateAway(owner: LifecycleOwner) {
        if (!canAnimate()) {
            closing = true
            deliver()
            return
        }
        if (closing) return
        closing = true
        leavingForGame = true
        scope.launch {
            if (!awaitHostLeft(owner)) {
                if (delivered) return@launch
                closing = false
                leavingForGame = false
                close()
                return@launch
            }
            try {
                delay(MotionSprings.PushDurationMillis + BOOK_LEAVE_GRACE_MILLIS)
            } finally {
                withContext(NonCancellable) { deliver() }
            }
        }
    }

    /** 手指往右拖了 [delta] 像素：封面跟着合回来，拖过 [span] 像素合到底。 */
    fun dragBy(delta: Float, span: Float) {
        if (!canAnimate() || closing || !span.isValidSpan() || !delta.isFinite()) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            cover.snapTo((cover.value - delta / span).coerceIn(0f, 1f))
        }
    }

    /** 松手：按封面剩余开度与速度决定合书，否则弹回摊平。 */
    fun dragEnd(velocity: Float, span: Float, distance: Float) {
        if (closing) return
        if (!span.isValidSpan()) {
            dragCancel()
            return
        }
        val coverVelocity = -velocity / span
        val animated = canAnimate()
        val remaining = if (animated) cover.value else 1f - distance / span
        if (distance.isFinite() && distance > 0f && shelfBookDragCommits(remaining, coverVelocity)) {
            close(coverVelocity)
        } else if (animated) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val returnVelocity = shelfBookTurnVelocity(
                    cover.value, coverVelocity.takeIf { it.isFinite() } ?: 0f, BOOK_COVER_OPEN,
                )
                cover.animateTo(1f, BOOK_COVER_OPEN, initialVelocity = returnVelocity)
            }
        } else {
            dragCancel()
        }
    }

    fun dragCancel() {
        if (!enhanced || closing) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (canAnimate()) cover.animateTo(1f, BOOK_COVER_OPEN) else cover.snapTo(1f)
        }
    }

    internal fun deliverIfLeaving(event: Lifecycle.Event) {
        // 旋转 / 重建前先走 onSaveInstanceState：正在合上的书在暂停时提前交还，免得重建后又摊开；
        // 等游戏盖上来再收起的那一种在 onStop 时交还
        if ((event == Lifecycle.Event.ON_PAUSE && closing && !leavingForGame) ||
            (event == Lifecycle.Event.ON_STOP && closing)
        ) deliver()
    }

    internal fun release() {
        if (stage.closingMotion === this) stage.closingMotion = null
        if (stage.lentUri == uri) {
            stage.lentUri = null
            stage.lentAlpha = 1f
            stage.lentShadowAlpha = 1f
        }
        // 那一盒已经放回原位：书架不再逐帧变化，停稳缓存可以恢复
        stage.handoff.reset()
        openJob?.cancel()
        openJob = null
    }

    private fun deliver() {
        if (delivered) return
        delivered = true
        if (stage.closingMotion === this) stage.closingMotion = null
        release()
        window.passThroughTouches()
        window.releaseDialogDim()
        dismissAction?.invoke()
    }
}

@Composable
internal fun rememberShelfBookMotion(stage: ShelfBookStage, uri: String, onDismiss: () -> Unit): ShelfBookMotion {
    val enhanced = MotionMode.enhanced
    val scope = rememberCoroutineScope()
    val motion = remember(stage, uri, enhanced) {
        ShelfBookMotion(scope, enhanced, stage, uri, stage.takePending(uri))
    }
    motion.dismissAction = onDismiss
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, motion) {
        val observer = LifecycleEventObserver { _, event ->
            try {
                motion.deliverIfLeaving(event)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("ShelfBookMotion", "Book dismiss callback failed on $event", failure)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            // 无论怎么离开，书架上的那一盒都要放回去
            motion.release()
        }
    }
    return motion
}

/** 书里翻到的一页：书里的选项弹出的二级弹窗（经 [AppDialogHost] 交过来的 [AppDialogSpec]）。 */
@Stable
internal class ShelfBookLeaf(spec: AppDialogSpec?) {
    var spec by mutableStateOf(spec)
    var onBack: (() -> Unit)? = null

    /** 这一页被更上一层的页翻过去的程度：0 = 平躺在右边，1 = 翻到书脊左边。 */
    val turn = Animatable(0f)

    /** 已经接受了关闭（正在翻回）：不再重复处理，这一页也不再接触摸（见 `ShelfBookSheet` 的 blocked）。 */
    internal var leaving by mutableStateOf(false)

    /** 这一页最近一次画出来的样子：调用方直接撤掉弹窗时，翻回来的那一页底下还要画着它，直到被盖住。 */
    internal var snapshot: GraphicsLayer? = null
    internal var graphics: GraphicsContext? = null
    private var snapshotAttached = false

    /** 快照已释放：这一页离开组合前的最后几帧不再新建图层（新建的没人释放）。 */
    internal var released = false
        private set

    /** 撤掉后交给了「换页」：被翻回盖住的那条路不再释放它（由往前翻的那一页负责）。 */
    internal var handedOff = false

    /** 离栈前那一刻的覆膜开度：页被撤掉后、书页重组前若仍画一帧，保持离栈前状态，避免翻回关闭后闪现一帧。 */
    internal var removedCover = 0f

    internal fun release() {
        released = true
        if (!snapshotAttached) releaseSnapshot()
    }

    internal fun attachSnapshot() {
        snapshotAttached = true
    }

    internal fun detachSnapshot() {
        snapshotAttached = false
        if (released) releaseSnapshot()
    }

    private fun releaseSnapshot() {
        snapshot?.let { layer -> graphics?.releaseGraphicsLayer(layer) }
        snapshot = null
        graphics = null
    }
}

/** 换页时往前翻过去的那一页（已被调用方撤掉，只剩最后的样子）与它翻开后露出的那一页。 */
internal class ShelfBookDeparture(val leaf: ShelfBookLeaf, val above: ShelfBookLeaf)

/**
 * 书里的「翻页」：目录是第 0 页，选项弹出的二级弹窗依次叠成后面的页。打开一页时下面那一页绕书脊翻过去（翻到左边），
 * 关闭（返回、点书外空白、按钮的「先退场再执行」）时把它翻回来盖住，翻完再交付关闭；往右拖时翻回的那一页跟着手指走。
 * 调用方直接撤掉弹窗时，用这一页最后画出的样子垫在底下，直到被翻回来的那一页盖住。
 *
 * 作为 [AppDialogHost] 由 `ShelfOpenBook` 提供：书打开期间由选项弹出的 [com.tyranor.next.ui.common.AppAlertDialog]
 * 全部翻到书页上，不另开窗口。「普通」档不播翻页，直接换页。
 */
@Stable
internal class ShelfBookPages(
    private val scope: CoroutineScope,
    val enhanced: Boolean,
    private val animatorsEnabled: () -> Boolean = ValueAnimator::areAnimatorsEnabled,
) : AppDialogHost {
    /** 目录页被翻过去的程度。 */
    val toc = Animatable(0f)
    val leaves = mutableStateListOf<ShelfBookLeaf>()

    /** 宿主是否在前台（由 [rememberShelfBookPages] 接上）：不在前台时不播翻页，直接交付。 */
    internal var resumed: () -> Boolean = { true }

    private fun canAnimate() = enhanced && animatorsEnabled() && resumed()

    /** 被调用方直接撤掉、正在被翻回来的那一页盖住的页（只剩最后的样子）。 */
    var ghost by mutableStateOf<ShelfBookLeaf?>(null)
        private set

    /** 把 [ghost] 翻回盖住的那段协程；[ghostPending] = 还在等一帧，看是不是紧接着翻开了新的一页。 */
    private var ghostJob: Job? = null
    private var ghostPending = false

    /** 这一帧刚翻开的那一页（下一帧清掉）：紧接着撤掉它上面那一页也是「换页」。 */
    private var justPushed: ShelfBookLeaf? = null

    /**
     * 「换页」：调用方撤掉这一页的同时翻开了新的一页（如选好封面来源 → 搜索封面），撤掉的那一页不被翻回来盖住，
     * 而是用它最后的样子往前翻过去、露出底下的新页（[ShelfBookDeparture.above]），翻完撤走。
     */
    var departure by mutableStateOf<ShelfBookDeparture?>(null)
        private set

    /** 正在翻回、翻完才交付的关闭（[closeTop]）；宿主暂停时立即交付（见 [deliverPending]）。 */
    private var pendingClose: PendingClose? = null

    private class PageDrag(val leaf: ShelfBookLeaf, val below: Animatable<Float, AnimationVector1D>)

    private var drag: PageDrag? = null

    private class PendingClose(
        val leaf: ShelfBookLeaf,
        val below: Animatable<Float, AnimationVector1D>,
        val action: () -> Unit,
    ) {
        var delivered = false
    }

    /** 有没有翻到目录以外的页。 */
    val turned: Boolean get() = leaves.isNotEmpty()

    fun dismissOrClose(closeBook: () -> Unit) {
        if (turned) dismissTop() else closeBook()
    }

    /**
     * 点书外空白直接合上收起整本书：若存在禁止关闭的书页（如正在保存 / 删除）则拒绝；
     * 若存在未保存等返回拦截则先交由该页处理；其余情况直接合上整本书。
     */
    fun closeBook(closeBook: () -> Unit) {
        if (leaves.any { it.spec?.dismissEnabled == false }) {
            MotionHaptics.perform(MotionHaptics.Kind.Reject)
            return
        }
        val blocker = leaves.lastOrNull { it.onBack != null }
        if (blocker != null) {
            if (blocker === leaves.lastOrNull()) blocker.onBack?.invoke() else dismissTop()
            return
        }
        drag = null
        closeBook()
    }

    /** 第 [level] 页（0 = 目录）被翻过去的程度。 */
    fun turnOf(level: Int): Animatable<Float, AnimationVector1D> = if (level <= 0) toc else leaves[level - 1].turn

    /** 按 [com.tyranor.next.ui.common.AppAlertDialog] 的约定给翻开的这一页提供的退场控制器：先翻回再执行。 */
    val exit = DialogExitController { action -> closeTop(action = action) }

    @Composable
    override fun Present(dialog: AppDialogSpec) {
        val leaf = remember { ShelfBookLeaf(dialog) }
        SideEffect { leaf.spec = dialog }
        DisposableEffect(leaf) {
            push(leaf)
            onDispose { remove(leaf) }
        }
    }

    internal fun push(leaf: ShelfBookLeaf) {
        dragCancel()
        val turn = turnOf(leaves.size)
        val belowLeaf = leaves.lastOrNull()
        val replaced = ghost?.takeIf { ghostPending }
        if (replaced != null) {
            // 同一帧里先撤掉了上一页：不再把它翻回来盖住，改成它往前翻过去
            replaced.handedOff = true
            ghostJob?.cancel()
            ghostJob = null
            ghostPending = false
            ghost = null
            leaves.add(leaf)
            depart(replaced, above = leaf)
            if (turn.value != 1f) openPage(turn, warmUp = true, guardLeaf = leaf, guardBelowLeaf = belowLeaf)
            return
        }
        leaves.add(leaf)
        if (!canAnimate()) {
            openPage(turn)
            return
        }
        justPushed = leaf
        scope.launch {
            withFrameNanos { }
            if (justPushed === leaf) justPushed = null
        }
        openPage(turn, warmUp = true, guardLeaf = leaf, guardBelowLeaf = belowLeaf)
    }

    private fun openPage(
        turn: Animatable<Float, AnimationVector1D>,
        velocity: Float = 0f,
        warmUp: Boolean = false,
        guardLeaf: ShelfBookLeaf? = null,
        guardBelowLeaf: ShelfBookLeaf? = null,
    ) {
        val animated = canAnimate()
        // 关动画时立刻 UNDISPATCHED snapTo；拖手松开（无需预热）立即可用 UNDISPATCHED 衔接初速度；新推入页先让出 2 帧等待复杂内容组合测量完毕再起飞，避免首帧抽帧
        val start = if (!animated || !warmUp) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT
        scope.launch(start = start) {
            if (warmUp && canAnimate()) {
                repeat(BOOK_PAGE_TURN_WARMUP_FRAMES) { withFrameNanos { } }
            }
            if (guardLeaf != null && (guardLeaf !in leaves || guardLeaf.leaving)) return@launch
            if (guardBelowLeaf != null && guardBelowLeaf !in leaves) return@launch
            if (canAnimate()) turn.settleShelfBookTurn(1f, initialVelocity = velocity) else turn.snapTo(1f)
        }
    }

    /** 撤掉的 [leaf] 用最后的样子从当前位置往前翻过去，翻完撤走（换页，见 [departure]）。 */
    private fun depart(leaf: ShelfBookLeaf, above: ShelfBookLeaf) {
        if (!canAnimate()) {
            leaf.release()
            return
        }
        departure?.leaf?.release()
        val departing = ShelfBookDeparture(leaf, above)
        departure = departing
        scope.launch {
            try {
                repeat(BOOK_PAGE_TURN_WARMUP_FRAMES) { withFrameNanos { } }
                if (departure !== departing || above !in leaves || above.leaving) return@launch
                leaf.turn.settleShelfBookTurn(1f)
            } finally {
                if (departure === departing) departure = null
                leaf.release()
            }
        }
    }

    /**
     * 这一页此刻被上面的页翻开的程度：正有一页往前翻过去、露出它时跟着那一页走。按对象找位置（不用组合时记下的层号）：
     * 页被撤掉后、书页重组前的那一帧还会画，层号可能已经越界；此时沿用离栈前记下的开度（翻回关闭时为 0），避免闪现。
     */
    fun coverOf(leaf: ShelfBookLeaf): Float {
        departure?.takeIf { it.above === leaf }?.let { return it.leaf.turn.value }
        val index = leaves.indexOf(leaf)
        return if (index < 0) leaf.removedCover else turnOf(index).value
    }

    /**
     * 这一页背面（翻到书脊左边后）还能露出多少：1 = 我是左侧最顶层或上一页还没盖平，0 = 下一层纸页已翻过来盖平我。
     * 用于玻璃等半透明纸底在左侧叠页贴合末段淡出底层背面，避免重影变深。[leaf] 为 null 表示主书页（第 0 页）。
     */
    fun backRevealOf(leaf: ShelfBookLeaf?): Float {
        val next = if (leaf == null) {
            leaves.firstOrNull()
        } else {
            val index = leaves.indexOf(leaf)
            if (index < 0) return 0f
            leaves.getOrNull(index + 1)
        } ?: return 1f
        val departing = departure?.takeIf { it.above === next }?.leaf?.turn?.value ?: 0f
        return (1f - maxOf(next.turn.value, departing)).coerceIn(0f, 1f)
    }

    internal fun remove(leaf: ShelfBookLeaf) {
        val index = leaves.indexOf(leaf)
        if (index < 0) return
        val dragged = drag
        if (dragged != null && (dragged.leaf === leaf || dragged.below === leaf.turn)) drag = null
        val top = index == leaves.lastIndex
        // 换页的另一种先后：新的一页已经翻开、这一页正被翻过去时它才被撤掉，就让它照常翻完再撤
        val above = leaves.getOrNull(index + 1)
        val turningAway = canAnimate() && !leaf.leaving && index == leaves.lastIndex - 1 && above != null && above === justPushed
        leaf.removedCover = if (leaf.leaving) 0f else coverOf(leaf)
        leaves.removeAt(index)
        val below = turnOf(index)
        val newBelowLeaf = if (index > 0) leaves[index - 1] else null
        if (turningAway) {
            depart(leaf, above)
            // 父页在首次预热尚未翻到位时就被换页移除：原打开任务会因父页离栈而退出，
            // 需为当前存活的替代页重新建立下层打开任务，避免换页动画结束后底下的 toc/下层仍停在 0。
            if (!above.leaving && below.value < 1f) {
                openPage(below, warmUp = true, guardLeaf = above, guardBelowLeaf = newBelowLeaf)
            }
            return
        }
        if (!top) {
            val promoted = leaves.getOrNull(index)
            if (promoted != null && !promoted.leaving && below.value < 1f) {
                openPage(below, warmUp = false, guardLeaf = promoted, guardBelowLeaf = newBelowLeaf)
            }
            leaf.release()
            return
        }
        if (!canAnimate() || leaf.leaving || below.value <= 0.001f) {
            scope.launch { below.snapTo(0f) }
            leaf.release()
            return
        }
        // 调用方直接撤掉了这一页：用它最后的样子垫在底下，把下面那一页翻回来盖住。先等一帧：
        // 同一帧里紧接着翻开了新的一页就是「换页」（见 push），不翻回来。之前还有一页在等 / 在翻回，先让它收尾（释放它的快照）
        ghostJob?.cancel()
        ghost = leaf
        ghostPending = true
        ghostJob = scope.launch {
            try {
                withFrameNanos { }
                if (ghost === leaf) ghostPending = false
                below.settleShelfBookTurn(0f)
            } finally {
                if (ghost === leaf) {
                    ghost = null
                    ghostPending = false
                }
                if (!leaf.handedOff) leaf.release()
            }
        }
    }

    /**
     * 把最上面那一页翻回去，翻完再执行 [action]；翻回途中这一页不接触摸（不会在关闭途中再点出别的动作）。
     * 动作执行后这一页还在（调用方没有关掉它，或晚几帧才关）就稍等一下，仍在才再翻开。宿主不在前台、
     * 或翻回途中宿主暂停（见 [deliverPending]）时立即交付，不让已经接受的关闭停在半路。
     */
    fun closeTop(velocity: Float = 0f, action: () -> Unit) {
        val leaf = leaves.lastOrNull()
        if (leaf == null) {
            action()
            return
        }
        if (leaf.leaving) return
        drag = null
        leaf.leaving = true
        val below = turnOf(leaves.size - 1)
        val pending = PendingClose(leaf, below, action)
        pendingClose = pending
        if (!canAnimate()) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) { below.snapTo(0f) }
            finishClose(pending)
            return
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                below.settleShelfBookTurn(0f, initialVelocity = velocity)
            } finally {
                finishClose(pending)
            }
        }
    }

    private fun finishClose(pending: PendingClose) {
        if (pending.delivered) return
        pending.delivered = true
        if (pendingClose === pending) pendingClose = null
        pending.action()
        val leaf = pending.leaf
        if (leaf !in leaves) return
        // 若关闭回调立刻往它上面压了一张子页（例如未保存更改确认页），立即解冻当前页并翻开回来
        if (leaves.lastOrNull() !== leaf) {
            leaf.leaving = false
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                if (canAnimate()) pending.below.settleShelfBookTurn(1f) else pending.below.snapTo(1f)
            }
            return
        }
        scope.launch {
            // 调用方可能晚几帧才撤掉这一页：等一小会儿，确实还在才翻开回来
            withTimeoutOrNull(BOOK_CLOSE_GRACE_MILLIS) { snapshotFlow { leaf in leaves }.first { !it } }
            if (leaf in leaves) {
                leaf.leaving = false
                if (canAnimate()) pending.below.settleShelfBookTurn(1f) else pending.below.snapTo(1f)
            }
        }
    }

    /** 宿主暂停（切后台、旋转重建前）：正在翻回的关闭立即交付，免得已经接受的关闭因保存状态而在重建后复活。 */
    fun deliverPending() {
        val pending = pendingClose ?: return
        scope.launch { pending.below.snapTo(0f) }
        finishClose(pending)
    }

    /** 返回 / 点书外空白：最上面那一页能关就翻回去并交付关闭（翻完时取调用方最新的关闭回调）；不能关（如正在保存）就原地不动。 */
    fun dismissTop(velocity: Float = 0f) {
        val leaf = leaves.lastOrNull() ?: return
        if (leaf.leaving) return
        val spec = leaf.spec
        if (spec != null && !spec.dismissEnabled) {
            MotionHaptics.perform(MotionHaptics.Kind.Reject)
            return
        }
        leaf.onBack?.let { handle ->
            val below = turnOf(leaves.lastIndex)
            if (below.value < 1f) openPage(below)
            handle()
            return
        }
        closeTop(velocity = velocity) {
            val latest = leaf.spec
            if (latest != null) latest.onDismissRequest() else remove(leaf)
        }
    }

    fun dragStart() {
        val leaf = leaves.lastOrNull() ?: return
        if (leaf.leaving) return
        val below = turnOf(leaves.lastIndex)
        if (canAnimate()) scope.launch(start = CoroutineStart.UNDISPATCHED) { below.stop() }
        drag = PageDrag(leaf, below)
    }

    /** 往右拖：最上面那一页下面的那一页跟着手指翻回来，拖过 [span] 像素翻到底。 */
    fun dragBy(delta: Float, span: Float) {
        val current = drag ?: return
        if (!canAnimate() || !span.isValidSpan() || !delta.isFinite() || !ownsTop(current)) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            current.below.snapTo((current.below.value - delta / span).coerceIn(0f, 1f))
        }
    }

    /** 松手：按下层书页剩余开度与速度决定关闭这一页，否则弹回翻开。 */
    fun dragEnd(velocity: Float, span: Float, distance: Float) {
        val current = drag ?: return
        drag = null
        if (!ownsTop(current)) return
        if (!span.isValidSpan()) {
            openPage(current.below)
            return
        }
        val turnVelocity = -velocity / span
        val remaining = if (canAnimate()) current.below.value else 1f - distance / span
        if (current.leaf.spec?.dismissEnabled != false &&
            distance.isFinite() && distance > 0f &&
            shelfBookDragCommits(remaining, turnVelocity)
        ) {
            dismissTop(turnVelocity)
        } else {
            openPage(current.below, turnVelocity.takeIf { it.isFinite() } ?: 0f)
        }
    }

    fun dragCancel() {
        val current = drag ?: return
        drag = null
        if (ownsTop(current)) openPage(current.below)
    }

    private fun ownsTop(current: PageDrag): Boolean =
        leaves.lastOrNull() === current.leaf && !current.leaf.leaving && turnOf(leaves.lastIndex) === current.below

    fun releaseAll() {
        leaves.forEach { it.release() }
        ghost?.release()
        departure?.leaf?.release()
    }
}

@Composable
internal fun rememberShelfBookPages(): ShelfBookPages {
    val enhanced = MotionMode.enhanced
    val scope = rememberCoroutineScope()
    val pages = remember(enhanced) { ShelfBookPages(scope, enhanced) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(pages, owner) {
        pages.resumed = { owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) pages.deliverPending() }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            pages.releaseAll()
        }
    }
    return pages
}

/**
 * 整张硬页绕左缘转，书脊两角都在旋转轴上。保留可参与命中测试的图层：
 * 翻到左边的页必须让出右页的触摸区，拖动翻回时命中区域也要跟着移动。
 */
internal fun Modifier.shelfBookLeafTurn(
    turn: () -> Float,
    morph: ShelfBookLayoutMorph,
    /** 整本书是否正在动（起飞 / 落回 / 侧转 / 形变）：这一页自己没翻，也在透视里。 */
    wholeBookInMotion: () -> Boolean = { false },
): Modifier = graphicsLayer {
    val t = turn()
    transformOrigin = ShelfBookLeafOrigin
    rotationY = shelfBookRigidTurnDegrees(t, morph.hingeAngle)
    cameraDistance = shelfBookLeafCameraDistancePx(size.width, density) / BOOK_CAMERA_DISTANCE_PX_UNIT
    // 透视只在离屏合成之后施加：这一页先按原样画进纹理（正射时字形图集可用），再把整张按透视贴出去。
    // 本页内容全部落在自己的框内（正背两面都是 fillMaxSize，纸面已按形状裁剪），离屏不会裁掉任何东西；
    // 翻到书脊左边是父坐标系里的位移，不在这张缓冲的裁剪范围内。
    applyShelfBookOffscreen(shelfBookLeafTurnInMotion(t, morph.hingeAngle) || wholeBookInMotion())
}

/**
 * 运动中把这一层的内容先画进一张离屏纹理：透视矩阵会让 HWUI 放弃字形图集、每帧按轮廓重新光栅化整页宋体，
 * 缓存之后只是把画好的那一张纸按透视合成。静止稳态严格回 [CompositingStrategy.Auto]，静态像素与额外显存都为零。
 *
 * 只能开在「内容全部落在自己布局框内」的图层上（书页纸面 / 封面，都已按形状裁剪）。被 3D 变换的整页外层
 * 本身可以开：透视在离屏合成时才施加，翻到书脊左边是父坐标系里的位移，不会被裁。反过来，**承载翻开的页的
 * 书芯容器**不能开（翻开的页会画到它的框外，会被整片裁掉），带 `shadowElevation` 的后封板也不能开（外投影会被裁）。
 */
internal fun GraphicsLayerScope.applyShelfBookOffscreen(inMotion: Boolean) {
    compositingStrategy = if (inMotion) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}

/** 整页绕书脊转动，或单双页形变把它重新折起：这一层需要离屏缓存。 */
internal fun shelfBookLeafTurnInMotion(turn: Float, hinge: Float): Boolean =
    (turn > 0.001f && turn < 0.999f) || abs(hinge) > 0.01f

/** 封面绕书脊翻开 / 合上、整本书起飞落回（侧转）或单双页形变折角时，封面需要离屏缓存。 */
internal fun shelfBookCoverInMotion(flight: Float, cover: Float, yawDeg: Float, hinge: Float): Boolean =
    (cover > 0.001f && cover < 0.999f) || shelfBookYawInMotion(flight, cover, yawDeg) || abs(hinge) > 0.01f

/**
 * 整本书本身正在动（起飞 / 落回侧转 / 单双页形变）：书里每一页即便自己没在翻，也跟着在透视里逐帧被合成。
 * 起飞与合书那 400ms 正是整页宋体被重光栅化的主因，所以这段时间书页与封面都要离屏缓存。
 */
internal fun shelfBookWholeBookInMotion(flight: Float, cover: Float, yawDeg: Float, hinge: Float): Boolean =
    (flight > 0.001f && flight < 0.999f) || shelfBookYawInMotion(flight, cover, yawDeg) || abs(hinge) > 0.01f

/** 合书落位时的侧转角与书架上的静止游戏盒一致。 */
private fun shelfBookYawInMotion(flight: Float, cover: Float, yawDeg: Float): Boolean =
    (flight != 0f || cover != 0f) && abs(yawDeg) > 0.01f

internal val ShelfBookLeafOrigin = TransformOrigin(0f, 0.5f)

/** 整页转角（负 = 朝观者掀起）。平放的两端继续跟随单双页形变的手托折角。 */
internal fun shelfBookRigidTurnDegrees(turn: Float, hinge: Float): Float {
    val t = turn.coerceIn(0f, 1f)
    return (BOOK_COVER_TURN + hinge) * t - hinge * BOOK_MORPH_RIGHT_CRADLE_RATIO * (1f - t)
}

/** RenderNode 的实际焦距（像素），也供背面裁切反解使用。 */
internal fun shelfBookLeafCameraDistancePx(widthPx: Float, density: Float): Float =
    maxOf(widthPx * BOOK_LEAF_CAMERA_WIDTHS, SHELF_FACE_CAMERA * BOOK_CAMERA_DISTANCE_PX_UNIT * density)

/** 窄版只露靠书脊的一截背面。透视反解把可见外缘收在左页的宽度内。 */
internal fun Modifier.shelfBookLeafBackClip(
    turn: () -> Float,
    morph: ShelfBookLayoutMorph,
    fullShape: AbsoluteCutCornerShape,
    baseWidth: Dp,
    baseCorner: Dp,
): Modifier = drawWithCache {
    val path = Path()
    // 转角未过半时可见外缘一直是整页宽度，裁切路径不动；尺寸 / 参数没变就不再重建几何。
    var lastWidth = Float.NaN
    var lastCut = Float.NaN
    val basePx = baseWidth.toPx().coerceIn(1f, size.width.coerceAtLeast(1f))
    val startCut = baseCorner.toPx()
    val fullCut = fullShape.cut(size, this)
    val cameraPx = shelfBookLeafCameraDistancePx(size.width, density)
    onDrawWithContent {
        val angle = shelfBookRigidTurnDegrees(turn(), morph.hingeAngle)
        val width = shelfBookEffectiveClippedWidthPx(basePx, size.width, angle, cameraPx)
        val ratio = ((width - basePx) / (size.width - basePx).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val cut = (startCut + (fullCut - startCut) * ratio).coerceAtMost(minOf(width * 0.25f, size.height / 3f))
        if (width != lastWidth || cut != lastCut) {
            lastWidth = width
            lastCut = cut
            path.rewind()
            path.moveTo(0f, 0f)
            path.lineTo((width - cut).coerceAtLeast(0f), 0f)
            path.lineTo(width, cut)
            path.lineTo(width, (size.height - cut).coerceAtLeast(cut))
            path.lineTo((width - cut).coerceAtLeast(0f), size.height)
            path.lineTo(0f, size.height)
            path.close()
        }
        clipPath(path) { this@onDrawWithContent.drawContent() }
    }
}

/**
 * 书页的真实物理层级：未翻过中缝（右侧）时页码越小越靠上（-level）；翻过中缝（左侧）后页码越大越靠上（+level）。
 * 这样第 2 层以上的子页翻到左边时会自然盖在旧左页上方，而不会钻到扉页底下。
 */
internal fun shelfBookSheetZIndex(level: Float, flipped: Boolean): Float = if (flipped) level else -level

/** 正背两面在实际转角过 90° 时交接，单双页形变期间也使用同一根转轴；背面在被上层左页盖平时同步淡出。 */
internal fun Modifier.shelfBookLeafSide(
    turn: () -> Float,
    morph: ShelfBookLayoutMorph,
    back: Boolean,
    backReveal: () -> Float = { 1f },
): Modifier =
    graphicsLayer {
        val angle = shelfBookRigidTurnDegrees(turn(), morph.hingeAngle)
        alpha = when {
            (angle < -90f) != back -> 0f
            back -> (backReveal() / BOOK_UNDER_FADE).coerceIn(0f, 1f)
            else -> 1f
        }
    }

private fun shelfBookLeafLift(turn: Float): Float =
    if (turn > 0f && turn < 1f) sin(PI.toFloat() * turn) else 0f

/**
 * 背面是否值得进入组合：这一页真的转过了大半（[turn] 超过 [BOOK_BACK_COMPOSE_TURN]）且上面那一页还没把它盖平
 * （[backReveal] > 0）。背面要到 -90°（turn ≈ 0.5）才可见，0.32 约合 -58°，留出十几帧余量，快速拖动跨过中缝也不会闪白；
 * 没翻动的页（开书那一刻全部 turn = 0）与刚起步的页都完全不组合背面，省掉一整张纸、5 支渐变与纸纹，
 * 双页衬页也不会被每张 sheet 重复组合。被盖平的背面 alpha 本来就是 0，同样不必画。
 */
internal fun shelfBookBackNeedsComposition(turn: Float, backReveal: Float): Boolean =
    turn > BOOK_BACK_COMPOSE_TURN && backReveal > BOOK_BACK_COMPOSE_REVEAL_FLOOR

/** 对应约 -58°：早于背面在 -90° 露出的临界点，又足够晚，让没翻动的页不必组合背面。 */
internal const val BOOK_BACK_COMPOSE_TURN = 0.32f
internal const val BOOK_BACK_COMPOSE_REVEAL_FLOOR = 0.001f

/** 转起时外缘略暗。窄版背面过中缝后尽快恢复纸色，宽版保留双页的明暗交接。 */
internal fun shelfBookLeafShadeAlpha(turn: Float, fadingBack: Boolean): Float {
    val lift = shelfBookLeafLift(turn)
    val fade = if (fadingBack) {
        1f - tabSmoothstep(((turn - 0.5f) / BOOK_LEAF_BACK_SHADE_SPAN).coerceIn(0f, 1f))
    } else {
        1f
    }
    return BOOK_LEAF_SHADE * lift * fade
}

internal fun Modifier.shelfBookLeafShade(
    turn: () -> Float,
    shade: Color,
    morph: ShelfBookLayoutMorph,
    back: Boolean = false,
): Modifier = drawWithCache {
    val brushes = android.util.SparseArray<Brush>()
    onDrawWithContent {
        drawContent()
        val alpha = shelfBookLeafShadeAlpha(turn(), fadingBack = back && morph.currentMode != ShelfBookLayoutMode.Spread)
        if (alpha > 0f) {
            val near = shade.copy(alpha = alpha * BOOK_LEAF_SHADE_NEAR)
            val far = shade.copy(alpha = alpha)
            // Android 渐变使用 ARGB8 色标。用两个色标的透明度做键，保留原来的舍入。
            val key = ((near.toArgb() ushr 24) shl 8) or (far.toArgb() ushr 24)
            val brush = brushes[key] ?: Brush.horizontalGradient(listOf(near, far)).also { brushes.put(key, it) }
            drawRect(brush)
        }
    }
}

/** 下页的软影随外缘收向书脊，翻过中缝后留下一道渐淡的缝边影。 */
internal class ShelfBookCastShadow(val edge: Float, val penumbra: Float, val strength: Float)

internal fun shelfBookCastShadow(cover: Float): ShelfBookCastShadow =
    withShelfBookCastShadow(cover, ::ShelfBookCastShadow)

private inline fun <T> withShelfBookCastShadow(
    cover: Float,
    draw: (edge: Float, penumbra: Float, strength: Float) -> T,
): T {
    val t = cover.coerceIn(0f, 1f)
    val lift = shelfBookLeafLift(t)
    return draw(
        cos(PI.toFloat() * t).coerceAtLeast(0f),
        BOOK_CAST_PENUMBRA_MIN + BOOK_CAST_PENUMBRA_SPREAD * lift,
        BOOK_CAST_SHADE * lift,
    )
}

/** 被盖住的下页轻微压暗，翻开时只沿上页的外缘留一道软影。 */
internal fun Modifier.shelfBookUnderShade(cover: () -> Float, shade: Color): Modifier = drawWithCache {
    val brushes = android.util.SparseArray<Brush>()
    val clear = shade.copy(alpha = 0f)
    onDrawWithContent {
        drawContent()
        val t = cover().coerceIn(0f, 1f)
        val closed = 1f - t
        val ambient = BOOK_LEAF_UNDER_AMBIENT * closed * closed
        if (ambient > 0f) drawRect(shade.copy(alpha = ambient))
        if (t <= 0f || t >= 1f || size.width <= 0f) return@onDrawWithContent
        withShelfBookCastShadow(t) { edge, penumbra, strength ->
            if (strength > 0f) {
                val ink = shade.copy(alpha = strength)
                val key = ink.toArgb() ushr 24
                val brush = brushes[key] ?: Brush.horizontalGradient(
                    listOf(ink, clear), startX = 0f, endX = 1f,
                ).also { brushes.put(key, it) }
                val start = edge * size.width
                val span = (edge + penumbra) * size.width - start
                val bounds = Size(size.width / span, size.height)
                withTransform({
                    translate(left = start)
                    scale(scaleX = span, scaleY = 1f, pivot = Offset.Zero)
                }) {
                    drawRect(brush, topLeft = Offset(-start / span, 0f), size = bounds)
                }
            }
        }
    }
}

/** 用这一页正常绘制的显示列表做快照，离开布局后由 ghost / departure 继续持有。 */
@Composable
internal fun Modifier.shelfBookLeafSnapshot(leaf: ShelfBookLeaf): Modifier {
    val graphics = LocalGraphicsContext.current
    DisposableEffect(leaf) {
        leaf.attachSnapshot()
        onDispose { leaf.detachSnapshot() }
    }
    return layout { measurable, constraints ->
        val page = measurable.measure(constraints)
        layout(page.width, page.height) {
            if (leaf.released) {
                page.place(0, 0)
            } else {
                // 外部提供的图层随绘制失效由 Compose 重录，离开布局时仍归 leaf 所有。
                val layer = leaf.snapshot ?: graphics.createGraphicsLayer().also {
                    leaf.snapshot = it
                    leaf.graphics = graphics
                }
                page.placeWithLayer(0, 0, layer)
            }
        }
    }
}

/** 画出被撤掉那一页最后的样子。 */
internal fun Modifier.shelfBookGhost(leaf: ShelfBookLeaf): Modifier = drawBehind {
    leaf.snapshot?.let { drawLayer(it) }
}

/** 翻到背面 / 被盖住的页不接触摸：在最早的一轮就吃掉，子级拿不到（翻过去的页在书脊左边镜像着，不能误点）。 */
internal fun Modifier.shelfBookBlockTouches(blocked: () -> Boolean): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (blocked()) event.changes.forEach { it.consume() }
        }
    }
}

/** 登记这一盒正面的布局坐标（挂在正面自己的图层之后，拿到的是屏幕上真实的样子）。 */
internal fun Modifier.shelfBookFront(stage: ShelfBookStage?, uri: String): Modifier =
    if (stage == null) this else onPlaced { stage.placeFront(uri, it) }

/** 登记这一盒书脊的布局坐标（只用它的厚度）。 */
internal fun Modifier.shelfBookSpine(stage: ShelfBookStage?, uri: String): Modifier =
    if (stage == null) this else onPlaced { stage.placeSpine(uri, it) }

/** 书此刻的俯仰外倾角度（度）：在书架上时与正中那一盒同样外倾 [HERO_TILT_DEGREES]，起飞后平滑扶正、落回时平滑恢复。 */
internal fun shelfBookTiltDegrees(flight: Float, hasOrigin: Boolean): Float {
    if (!hasOrigin) return 0f
    val turn = (flight / BOOK_TURN_SPAN).coerceIn(0f, 1f)
    return HERO_TILT_DEGREES * (1f - turn * turn * (3f - 2f * turn))
}

/** 以底边中点 (0.5f, 1f) 为轴缩放与外倾时，使书脊底角严格沿直线落回 [originLeft] 所需的横向平移。 */
internal fun shelfBookFlightTranslationX(
    originLeft: Float,
    bookLeft: Float,
    bookWidth: Float,
    flight: Float,
    scaleX: Float,
): Float = (originLeft - bookLeft) * (1f - flight) - bookWidth * 0.5f * (1f - scaleX)

/** 以底边中点 (0.5f, 1f) 为轴缩放与外倾时，使书脊底角严格沿直线落回 [originBottom] 所需的纵向平移。 */
internal fun shelfBookFlightTranslationY(
    originBottom: Float,
    bookBottom: Float,
    flight: Float,
): Float = (originBottom - bookBottom) * (1f - flight)

/**
 * 书的整体位置：从书架上那一盒的位置飞到摊开的位置（读 [ShelfBookMotion.flight]，只在图层里）。
 * 以底边中点 (0.5f, 1f) 为轴执行缩放与顶部外倾（与书架 `shelfBoxPose` 一致），再按底角直线对齐书脊棱底端。
 */
internal fun Modifier.shelfBookFlight(motion: ShelfBookMotion): Modifier = this
    .onPlaced { coordinates ->
        val topLeft = coordinates.localToScreen(Offset.Zero)
        val bounds = Rect(topLeft, Size(coordinates.size.width.toFloat(), coordinates.size.height.toFloat()))
        if (bounds != motion.bookBounds) motion.bookBounds = bounds
    }
    .graphicsLayer {
        alpha = motion.presence.value
        if (!motion.enhanced) return@graphicsLayer
        val f = motion.flight.value
        if (f == 1f) return@graphicsLayer
        val book = motion.bookBounds
        if (book == null) {
            alpha = 0f
            return@graphicsLayer
        }
        val from = motion.origin
        if (from == null || book.height <= 0f) {
            // 那一盒不在书架上：原地浮现 / 收起
            alpha = motion.presence.value * f.coerceIn(0f, 1f)
            val s = BOOK_APPEAR_SCALE + (1f - BOOK_APPEAR_SCALE) * f
            scaleX = s
            scaleY = s
            return@graphicsLayer
        }
        val sx = motion.scaleX()
        val sy = motion.scale()
        transformOrigin = TransformOrigin(0.5f, 1f)
        cameraDistance = POSE_CAMERA_DISTANCE * density
        rotationX = motion.tilt()
        scaleX = sx
        scaleY = sy
        translationX = shelfBookFlightTranslationX(from.left, book.left, book.width, f, sx)
        translationY = shelfBookFlightTranslationY(from.bottom, book.bottom, f)
    }

/**
 * 书的一个面（后封板、书页）随整本书侧转：绕书脊那条棱（左缘）。透视距离按当前缩放折算，书在书架上那么小的时候
 * 透视也和书架上的那一盒一样，捧到眼前时不至于夸张；旋转形变途中同步向观者微抬形成 V 形手托折角。
 */
internal fun Modifier.shelfBookFace(motion: ShelfBookMotion, morph: ShelfBookLayoutMorph? = null): Modifier =
    if (!motion.enhanced && morph == null) this else graphicsLayer {
        val cradle = (morph?.hingeAngle ?: 0f) * BOOK_MORPH_RIGHT_CRADLE_RATIO
        transformOrigin = TransformOrigin(0f, 0.5f)
        rotationY = (if (motion.enhanced) motion.yaw() else 0f) - cradle
        cameraDistance = SHELF_FACE_CAMERA * density / (if (motion.enhanced) motion.scale() else 1f)
    }

/** 右侧书芯切口层在旋转形变途中的 3D 手托微抬倾角（静止与飞行期均为 0）。 */
internal fun Modifier.shelfBookMorphCradle(morph: ShelfBookLayoutMorph): Modifier = graphicsLayer {
    val angle = morph.hingeAngle
    if (angle != 0f) {
        transformOrigin = TransformOrigin(0f, 0.5f)
        rotationY = -angle * BOOK_MORPH_RIGHT_CRADLE_RATIO
        cameraDistance = SHELF_FACE_CAMERA * density
    }
}

/** 封面绕书脊（左缘）翻开（读 [ShelfBookMotion.cover]），叠在整本书的侧转与形变 3D 书脊折角上。 */
internal fun Modifier.shelfBookCover(motion: ShelfBookMotion, morph: ShelfBookLayoutMorph? = null): Modifier = graphicsLayer {
    transformOrigin = TransformOrigin(0f, 0.5f)
    rotationY = motion.coverRotationY(morph)
    cameraDistance = SHELF_FACE_CAMERA * density / motion.scale()
}

/**
 * 封面正面这一面（已 `clip(shape)`，内容全部落在封板框内）在翻开 / 合上 / 起飞落回 / 单双页折角时贴一张离屏纹理：
 * 一整面封面（图、丝带、题签、棱边反光、倒角高光、▶）在透视里本来每帧都要重新合成。
 * 只给正面开、不给外层整块封面开：封面内侧在窄版 / 形变下会画出偏移 1.5 / 2.5dp 的贴身投影，
 * 那一段在节点框外，整块封面开离屏会把那圈影子的外缘切出一道硬边。
 */
internal fun Modifier.shelfBookCoverFrontCache(
    motion: ShelfBookMotion,
    morph: ShelfBookLayoutMorph? = null,
): Modifier = graphicsLayer {
    applyShelfBookOffscreen(
        shelfBookCoverInMotion(
            flight = motion.flight.value,
            cover = motion.cover.value,
            yawDeg = if (motion.enhanced) motion.yaw() else 0f,
            hinge = morph?.hingeAngle ?: 0f,
        ),
    )
}

/** 封面相对屏幕的实时 Y 轴转角（度）：叠加飞行侧转、开合进度与旋转形变书脊折角。 */
internal fun shelfBookCoverRotationY(
    yawDeg: Float,
    coverProgress: Float,
    hingeAngle: Float = 0f,
): Float = yawDeg + BOOK_COVER_TURN * coverProgress + hingeAngle

internal fun ShelfBookMotion.coverRotationY(morph: ShelfBookLayoutMorph? = null): Float =
    shelfBookCoverRotationY(if (enhanced) yaw() else 0f, cover.value, morph?.hingeAngle ?: 0f)

/** 按真实合成转角（以 `-90°` 为正面/内面分界）判定封面内侧是否朝向观者。 */
internal fun ShelfBookMotion.isCoverInsideVisible(morph: ShelfBookLayoutMorph? = null): Boolean =
    coverRotationY(morph) < -90f

/** 双页左页交互层相对屏幕的实时 Y 轴转角（度）：以书脊右缘为轴，与封面内侧左页保持 100% 空间重合。 */
internal fun shelfBookSpreadLeftRotationY(
    yawDeg: Float,
    coverProgress: Float,
    hingeAngle: Float = 0f,
): Float = shelfBookCoverRotationY(yawDeg, coverProgress, hingeAngle) - BOOK_COVER_TURN

/** 双页左页交互层随封面开合的柔和显隐曲线：跨过 `-90°` 切正面或低于起显点时严格为 `0f`。 */
internal fun shelfBookSpreadLeftRevealAlpha(
    coverProgress: Float,
    coverRotationYDeg: Float,
): Float {
    if (coverRotationYDeg >= -90f) return 0f
    val raw = ((coverProgress - BOOK_SPREAD_LEFT_START) / (1f - BOOK_SPREAD_LEFT_START)).coerceIn(0f, 1f)
    return tabSmoothstep(raw)
}

/**
 * 居中窄边单页或旋转形变途中左封板 / 翻页背面的实时透视补偿宽度（像素）：
 * 在 `-180°` 平摊时等于收束宽度 [baseWidthPx]；随着封面/书页朝 `-90°` 竖直抬起，
 * 按 3D 透视投影反解使屏幕左缘投影始终停在 `gutterX - baseWidthPx` 不向左反跳，
 * 至 `-90°` 处刚好展开为完整 [pageWidthPx]，与正面无缝交接。
 */
internal fun shelfBookEffectiveClippedWidthPx(
    baseWidthPx: Float,
    pageWidthPx: Float,
    rotationYDeg: Float,
    cameraDistancePx: Float,
): Float {
    val safePage = pageWidthPx.coerceAtLeast(1f)
    val safeBase = baseWidthPx.coerceIn(0f, safePage)
    if (safeBase >= safePage || rotationYDeg > -90f) return safePage
    val rad = Math.toRadians((-rotationYDeg).toDouble())
    val cosAbs = (-cos(rad)).coerceAtLeast(0.0)
    val sinPos = sin(rad).coerceAtLeast(0.0)
    val denom = cosAbs * cameraDistancePx + safeBase * sinPos
    if (denom <= 1e-4) return safePage
    return ((safeBase * cameraDistancePx) / denom).toFloat().coerceIn(safeBase, safePage)
}

/** 中缝装订结构（堵头布、缝线与深沟影）显隐曲线：封面立直（`-90°`）前对称、平滑淡隐，避免近竖直时骤消。 */
internal fun shelfBookBindingAlpha(rotationYDeg: Float): Float = when {
    rotationYDeg <= -132f -> 1f
    rotationYDeg >= -94f -> 0f
    else -> tabSmoothstep((-94f - rotationYDeg) / 38f)
}

/**
 * 中缝装订结构修饰符：直接作用在以书脊为中心的 [BOOK_BINDING_OVERLAY_WIDTH] 容器上，
 * 避免外层整页 `graphicsLayer(alpha < 1)` 触发离屏缓冲并将伸出书脊左侧的堵头布切掉一半。
 */
internal fun Modifier.shelfBookBindingOverlay(
    motion: ShelfBookMotion,
    morph: ShelfBookLayoutMorph? = null,
): Modifier = graphicsLayer {
    transformOrigin = TransformOrigin(0.5f, 0.5f)
    if (motion.enhanced) {
        rotationY = motion.yaw()
        cameraDistance = SHELF_FACE_CAMERA * density / motion.scale()
    }
    alpha = shelfBookBindingAlpha(motion.coverRotationY(morph))
}

/**
 * 书脊：贴在书的左缘外侧，和书架上一样按侧转角度横向压缩（仿射，不做透视）。书转正后就看不见了。
 * 宽度是书架上那一盒书脊的厚度按书的缩放折算，见 [ShelfBookOrigin.spineDepth]。
 */
internal fun Modifier.shelfBookSpineFace(motion: ShelfBookMotion): Modifier = graphicsLayer {
    transformOrigin = TransformOrigin(1f, 0.5f)
    val turn = Math.toRadians(motion.yaw().toDouble()).toFloat()
    scaleX = sin(turn).coerceAtLeast(0f)
    alpha = if (scaleX < 0.01f) 0f else 1f
}

/**
 * 起飞时封面上与书架一致的背光压暗：浓度随书转正按比例退掉（书架上的压暗与侧转角成正比）。
 * 覆盖层自身底色为压暗色，进度只写进透明度。
 */
internal fun Modifier.shelfBookFrontShade(motion: ShelfBookMotion, shade: Float): Modifier = graphicsLayer {
    // 正中那盒正对（HERO_YAW = 0）时起飞没有背光压暗；不能按 0 去除，否则 0/0 = NaN，压暗层会画成不透明纯黑
    alpha = if (!motion.enhanced || motion.origin == null || abs(HERO_YAW_DEGREES) < 1e-3f) {
        0f
    } else {
        (shade * motion.yaw() / HERO_YAW_DEGREES).coerceIn(0f, 1f)
    }
}

/** 封面的两面：合成转角过 `-90°` 之前看到封面内侧，之后看到正面封面。 */
internal fun Modifier.shelfBookCoverSide(
    motion: ShelfBookMotion,
    inside: Boolean,
    morph: ShelfBookLayoutMorph? = null,
): Modifier = graphicsLayer {
    alpha = if (motion.isCoverInsideVisible(morph) == inside) 1f else 0f
}

/** 翻动中的封面背光变暗（立起来时最暗），摊平 / 合上时恢复。 */
internal fun Modifier.shelfBookTurnShade(motion: ShelfBookMotion, shade: Color): Modifier = drawWithContent {
    drawContent()
    val a = BOOK_TURN_SHADE * sin(PI.toFloat() * motion.cover.value.coerceIn(0f, 1f))
    if (a > 0.003f) drawRect(shade.copy(alpha = a))
}

/** 被封面压着的书页是暗的，封面掀开多少就亮多少。 */
internal fun Modifier.shelfBookPageShade(motion: ShelfBookMotion, shade: Color): Modifier = drawWithContent {
    drawContent()
    val closed = 1f - motion.cover.value.coerceIn(0f, 1f)
    val a = BOOK_PAGE_SHADE * closed * closed
    if (a > 0.003f) drawRect(shade.copy(alpha = a))
}

/** 书页上的内容随封面掀开逐行「印」出来（第 [order] 行稍晚一点，超过 [BOOK_INK_MAX_ORDER] 的与最后一行同时）；
 * 合上时倒着收回。封面摊平时全部印完。
 */
internal fun Modifier.shelfBookInk(motion: ShelfBookMotion, order: Int): Modifier =
    if (!motion.enhanced) this else graphicsLayer {
        val step = order.coerceIn(0, BOOK_INK_MAX_ORDER) * BOOK_INK_STEP
        val t = ((motion.cover.value - BOOK_INK_START - step) / BOOK_INK_SPAN).coerceIn(0f, 1f)
        alpha = t
        translationX = (1f - t) * BOOK_INK_SHIFT.toPx()
    }

/**
 * 参数是临界阻尼弹簧的周期，实际停稳按可见阈值判定。400ms 周期约 245ms 走完九成、约 440ms 停稳，
 * 落在 Material Shared Axis（300ms）与 pagecurl（450ms）之间。曾用 270ms，九成行程只要约 170ms，录屏里三四帧就翻完，像「啪」地甩过去；360ms 时用户仍觉得略快。
 */
internal val BOOK_PAGE_TURN = MotionSprings.smooth(400, visibilityThreshold = 0.002f)
internal val BOOK_PAGE_TURN_BACK = MotionSprings.smooth(365, visibilityThreshold = 0.002f)
private const val BOOK_PAGE_TURN_WARMUP_FRAMES = 2

private suspend fun Animatable<Float, AnimationVector1D>.settleShelfBookTurn(
    target: Float,
    initialVelocity: Float = velocity,
) {
    val spring = if (target == 1f) BOOK_PAGE_TURN else BOOK_PAGE_TURN_BACK
    animateTo(target, spring, initialVelocity = shelfBookTurnVelocity(value, initialVelocity, spring))
}

/** 临界阻尼从静止起步不会过冲。限制甩动速度，让两端都能从当前位置顺势停下。 */
internal fun shelfBookTurnVelocity(turn: Float, velocity: Float, spring: SpringSpec<Float>): Float {
    val t = turn.coerceIn(0f, 1f)
    val omega = sqrt(spring.stiffness)
    return velocity.coerceIn(-omega * t, omega * (1f - t))
}

/** StPageFlip / turn.js 硬页以 2000px 为透视参考。这里按页宽取更远焦距，立起时外缘最多放大 1/19（约 5.3%）。 */
private const val BOOK_LEAF_CAMERA_WIDTHS = 20f

/** pagecurl 默认投影为 20%。这里将活动页和下页各压到 10% 以内，保留轻微遮光。 */
private const val BOOK_LEAF_SHADE = 0.10f
private const val BOOK_LEAF_SHADE_NEAR = 0.30f
private const val BOOK_LEAF_UNDER_AMBIENT = 0.06f
private const val BOOK_CAST_SHADE = 0.10f
private const val BOOK_CAST_PENUMBRA_MIN = 0.03f
private const val BOOK_CAST_PENUMBRA_SPREAD = 0.12f

/** 借鉴 Apple Books Fast Fade，窄版背面的额外明暗在过中缝后的约 30° 内退去。 */
private const val BOOK_LEAF_BACK_SHADE_SPAN = 0.17f

/** 上面那一页翻到只剩这么一点（× 整页翻开）时，下面被盖住的那一页淡出。 */
internal const val BOOK_UNDER_FADE = 0.08f

/** 翻开 / 合上：书离开书架、封面掀开与盖回的弹簧；封面晚书一拍起翻，盖到一半时书开始往回飞；落稳后交接淡出。 */
private val BOOK_FLIGHT_OPEN = MotionSprings.response<Float>(0.5f, 0.86f, 0.0005f)
private val BOOK_COVER_OPEN = MotionSprings.response<Float>(0.56f, 0.8f, 0.0008f)
private val BOOK_COVER_CLOSE = MotionSprings.response<Float>(0.34f, 1f, 0.001f)
private val BOOK_FLIGHT_CLOSE = MotionSprings.response<Float>(0.42f, 1f, 0.002f)
private val BOOK_HANDOFF = MotionSprings.response<Float>(0.14f, 1f, 0.01f)
private val BOOK_LENT_REVEAL = tween<Float>(durationMillis = 45, easing = FastOutSlowInEasing)
private val BOOK_HANDOFF_EXIT = tween<Float>(durationMillis = 40, easing = LinearEasing)

/** 合上途中被打断：书就地淡出、书架上的盒子同步放出来（比飞回去快得多，书架一直是活的）。 */
private val BOOK_INTERRUPT_EXIT = tween<Float>(durationMillis = 150, easing = LinearEasing)
private val BOOK_INTERRUPT_REVEAL = tween<Float>(durationMillis = 110, easing = FastOutSlowInEasing)
private const val BOOK_COVER_LAG_MILLIS = 70L
private const val BOOK_RETURN_AT = 0.45f

/** 从二级页面回来（上层页面开始退出）后最多等多久宿主回到前台再翻回目录（毫秒）。 */
private const val BOOK_RESUME_TIMEOUT_MILLIS = 700L

/** 从二级页面回来后，先让帧时钟走几帧再翻回目录（见 [ShelfBookMotion.stayDuringNavigation]）。 */
private const val BOOK_RESUME_SETTLE_FRAMES = 2

/** 关闭交付后调用方晚几帧才撤掉这一页时，等它多久再决定是否翻开回来。 */
private const val BOOK_CLOSE_GRACE_MILLIS = 80L
private const val BOOK_LEAVE_GRACE_MILLIS = 80L

/** 书架正中那一盒侧转的角度（度，与书架一致）、飞行途中书额外侧过来的最大角度（度）、封面翻开的总角度（负 = 朝观者掀起）。 */
internal val HERO_YAW_DEGREES = Math.toDegrees(HERO_YAW.toDouble()).toFloat()
private const val BOOK_FLIGHT_YAW = 8f
private const val BOOK_TURN_SPAN = 0.65f
internal const val BOOK_COVER_TURN = -180f

/** Android RenderNode 相机焦距换算基准（72 × cameraDistance × density = 像素焦距）。 */
internal const val BOOK_CAMERA_DISTANCE_PX_UNIT = 72f

/** 起飞后封面上的 ▶ 胶囊在飞到这个进度时完全收起。 */
private const val BOOK_BADGE_FADE = 0.25f

/** 没有起点时原地浮现的起始缩放。 */
private const val BOOK_APPEAR_SCALE = 0.9f

/** 封面立起时最暗的程度；被压着的书页最暗的程度。 */
private const val BOOK_TURN_SHADE = 0.45f
private const val BOOK_PAGE_SHADE = 0.6f

/** 书页内容逐行印出：封面掀开到多少开始、每行晚多少、最多错开几行、每行用多少、从右边挪进来的距离。 */
private const val BOOK_INK_START = 0.42f
private const val BOOK_INK_STEP = 0.04f
private const val BOOK_INK_MAX_ORDER = 7
private const val BOOK_INK_SPAN = 0.28f
private val BOOK_INK_SHIFT = 10.dp
private const val BOOK_SPREAD_LEFT_START = 0.60f

/** 往右拖合书：封面合过这一点（剩余开度）就合上；或往右甩得够快（每秒多少个「全开」）。 */
private const val BOOK_DRAG_CLOSE_AT = 0.62f
private const val BOOK_DRAG_CLOSE_SPEED = 1.4f
/** 往右拖多远（× 书页宽）封面合到底。 */
private const val BOOK_DRAG_SPAN = 1.1f
/** 判定为横向书页滑动所需的水平/纵向位移最小比值（防斜滑误触纵向滚动）。 */
private const val BOOK_SWIPE_HORIZONTAL_RATIO = 1.25f
/** 切栏拖动不靠快甩时所需的最小横向距离（× touchSlop）。 */
private const val BOOK_TAB_SWIPE_SLOPS = 3f

private fun Float.isValidSpan(): Boolean = isFinite() && this > 0f

internal fun shelfBookDragCommits(remaining: Float, velocity: Float): Boolean {
    if (!remaining.isFinite() || !velocity.isFinite()) return false
    // 明显往回快甩取消时不提交；未前移（remaining >= 1f）时不因末速度抖动误提交。
    if (velocity > BOOK_DRAG_CLOSE_SPEED) return false
    return remaining < BOOK_DRAG_CLOSE_AT || (remaining < 1f && velocity < -BOOK_DRAG_CLOSE_SPEED)
}

/**
 * 翻开的书里的分栏：目录（游戏抽屉操作 + 启动）、导读（NextMoe 作品资料）、攻略（NextMoe 选项路线）、
 * 手记（玩家自己的心得，存本机）与管理（原长按游戏菜单）。顺序即标签栏从左到右的顺序；
 * 单页时右页列出全部五栏，双页时右页固定是目录、左页列出其余四栏。
 */
internal enum class ShelfBookTab { Contents, About, Guide, Notes, Manage }

internal val SHELF_BOOK_SPREAD_LEFT_TABS = ShelfBookTab.entries - ShelfBookTab.Contents

internal enum class ShelfBookSwipeRegion { Leaf, Single, SpreadLeft, SpreadRight }

internal sealed interface ShelfBookSwipeAction {
    data object TurnBack : ShelfBookSwipeAction
    data object Close : ShelfBookSwipeAction
    data class SwitchTab(val tab: ShelfBookTab) : ShelfBookSwipeAction
}

internal fun shelfBookSwipeAction(
    region: ShelfBookSwipeRegion,
    selected: ShelfBookTab?,
    rightward: Boolean,
    leafOpen: Boolean,
): ShelfBookSwipeAction? {
    if (leafOpen) {
        return if (region == ShelfBookSwipeRegion.Leaf && rightward) ShelfBookSwipeAction.TurnBack else null
    }
    val tabs = when (region) {
        ShelfBookSwipeRegion.Leaf -> return null
        ShelfBookSwipeRegion.SpreadRight -> return if (rightward) ShelfBookSwipeAction.Close else null
        ShelfBookSwipeRegion.Single -> ShelfBookTab.entries
        ShelfBookSwipeRegion.SpreadLeft -> SHELF_BOOK_SPREAD_LEFT_TABS
    }
    val index = tabs.indexOf(selected ?: return null)
    if (index < 0) return null
    if (index == 0 && rightward) return ShelfBookSwipeAction.Close
    val adjacent = tabs.getOrNull(index + if (rightward) -1 else 1) ?: return null
    return ShelfBookSwipeAction.SwitchTab(adjacent)
}

internal fun shelfBookIsHorizontal(x: Float, y: Float, slop: Float): Boolean =
    x.isFinite() && y.isFinite() && slop.isValidSpan() &&
        abs(x) >= slop && abs(x) >= abs(y) * BOOK_SWIPE_HORIZONTAL_RATIO

internal fun shelfBookTabSwipeCommits(distance: Float, velocity: Float, span: Float, slop: Float): Boolean {
    if (!span.isValidSpan() || !slop.isValidSpan() || !distance.isFinite() || !velocity.isFinite()) return false
    val speedThreshold = span * BOOK_DRAG_CLOSE_SPEED
    if (velocity < -speedThreshold) return false
    return distance >= slop * BOOK_TAB_SWIPE_SLOPS || (distance > slop && velocity > speedThreshold)
}

internal fun shelfBookSwipeOwnsPage(
    region: ShelfBookSwipeRegion,
    leaving: Boolean,
    resumed: Boolean,
    leafOpen: Boolean,
    leafLeaving: Boolean,
    sameLeaf: Boolean,
    spread: Boolean,
    hasGhost: Boolean,
    isMorphing: Boolean,
    sameTab: Boolean,
    coverVisible: Boolean = true,
    leftInteractive: Boolean = true,
): Boolean {
    if (leaving || !resumed || !sameLeaf) return false
    if (region == ShelfBookSwipeRegion.Leaf) return leafOpen && !leafLeaving
    if (leafOpen || hasGhost || isMorphing || !sameTab) return false
    if (spread != (region != ShelfBookSwipeRegion.Single)) return false
    if (!coverVisible) return false
    return region != ShelfBookSwipeRegion.SpreadLeft || leftInteractive
}

/** 各交互区只收到命中本区的指针，根节点在 Initial 阶段记录整本书是否出现过多指。 */
internal class ShelfBookSwipePointers {
    var cancelled = false
        private set

    fun update(changes: List<PointerInputChange>) {
        if (changes.none { it.previousPressed }) cancelled = false
        if (changes.count { it.pressed || it.previousPressed } > 1) cancelled = true
    }
}

internal fun Modifier.trackShelfBookSwipePointers(pointers: ShelfBookSwipePointers): Modifier = pointerInput(pointers) {
    awaitPointerEventScope {
        while (true) pointers.update(awaitPointerEvent(PointerEventPass.Initial).changes)
    }
}

internal suspend fun PointerInputScope.detectShelfBookSinglePointerTap(
    pointers: ShelfBookSwipePointers,
    onTap: () -> Unit,
) {
    detectTapGestures { if (!pointers.cancelled) onTap() }
}

/** Main 阶段先让子控件消费移动，同时持续采集 slop 前速度样本；纵向和斜向拖动一旦越过 slop 就让给正文滚动。 */
private suspend fun AwaitPointerEventScope.awaitShelfBookHorizontalSlop(
    down: PointerInputChange,
    tracker: VelocityTracker? = null,
    pointers: ShelfBookSwipePointers? = null,
): PointerInputChange? {
    if (pointers?.cancelled == true || shelfBookHasOtherPressedPointer(currentEvent.changes, down.id)) return null
    val slop = viewConfiguration.touchSlop
    while (true) {
        val change = awaitShelfBookUnconsumedPointer(down.id, pointers) ?: return null
        if (!change.pressed) return null
        tracker?.addPointerInputChange(change)
        val offset = change.position - down.position
        if (max(abs(offset.x), abs(offset.y)) >= slop) {
            return change.takeIf { shelfBookIsHorizontal(offset.x, offset.y, slop) }
        }
    }
}

internal fun shelfBookHasOtherPressedPointer(changes: List<PointerInputChange>, id: PointerId): Boolean =
    changes.any { it.id != id && it.pressed }

private suspend fun AwaitPointerEventScope.awaitShelfBookUnconsumedPointer(
    id: PointerId,
    pointers: ShelfBookSwipePointers? = null,
): PointerInputChange? {
    val changes = awaitPointerEvent().changes
    if (pointers?.cancelled == true || shelfBookHasOtherPressedPointer(changes, id)) return null
    return changes.firstOrNull { it.id == id && !it.isConsumed }
}

private suspend fun AwaitPointerEventScope.consumeShelfBookHorizontalDrag(
    start: PointerInputChange,
    pointers: ShelfBookSwipePointers? = null,
) {
    var change = start
    while (change.pressed) {
        change.consume()
        change = awaitShelfBookUnconsumedPointer(start.id, pointers) ?: return
    }
    change.consume()
}

/** 给正在编辑且软键盘打开的书笺保留横向拖动；输入框先处理，剩余的横拖也留在编辑区。 */
internal fun Modifier.shelfBookRetainHorizontalDrag(enabled: State<Boolean>): Modifier = pointerInput(enabled) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!enabled.value) return@awaitEachGesture
        val start = awaitShelfBookHorizontalSlop(down) ?: return@awaitEachGesture
        if (!enabled.value) return@awaitEachGesture
        consumeShelfBookHorizontalDrag(start)
    }
}

/** 手势从落指到松手只归一页和一个动作，切栏与翻回分别接入已有的运动控制器。 */
internal fun Modifier.shelfBookSwipe(
    motion: ShelfBookMotion,
    pages: ShelfBookPages,
    morph: ShelfBookLayoutMorph,
    region: ShelfBookSwipeRegion,
    pageWidth: State<Float>,
    pointers: ShelfBookSwipePointers,
    tabs: ShelfBookTabMotion? = null,
): Modifier = pointerInput(motion, pages, morph, region, pageWidth, pointers, tabs) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val leaf = pages.leaves.lastOrNull()
        val selected = tabs?.selected
        fun ownsPage(checkCover: Boolean): Boolean = shelfBookSwipeOwnsPage(
            region = region,
            leaving = motion.leaving,
            resumed = pages.resumed(),
            leafOpen = leaf != null,
            leafLeaving = leaf?.leaving == true,
            sameLeaf = pages.leaves.lastOrNull() === leaf,
            spread = morph.currentMode == ShelfBookLayoutMode.Spread,
            hasGhost = pages.ghost != null,
            isMorphing = morph.isMorphing,
            sameTab = tabs?.selected == selected,
            coverVisible = !checkCover || motion.isCoverInsideVisible(morph),
            leftInteractive = morph.isInteractiveLeftMode(ShelfBookLayoutMode.Spread) &&
                (!checkCover || (pages.toc.value <= 0.5f &&
                    shelfBookSpreadLeftRevealAlpha(motion.cover.value, motion.coverRotationY(morph)) > 0.001f)),
        )
        if (!ownsPage(checkCover = true)) return@awaitEachGesture
        val tracker = VelocityTracker().apply { addPointerInputChange(down) }
        var change = awaitShelfBookHorizontalSlop(down, tracker, pointers) ?: return@awaitEachGesture
        if (!ownsPage(checkCover = true)) return@awaitEachGesture
        val slop = viewConfiguration.touchSlop
        val firstDelta = change.position.x - down.position.x
        val rightward = firstDelta > 0f
        val action = shelfBookSwipeAction(region, selected, rightward, leafOpen = leaf != null)
        val span = pageWidth.value * BOOK_DRAG_SPAN
        if (action == null || !span.isValidSpan()) {
            // 边界滑动或尺寸异常仍取消点按，避免松手时触发手指下的条目。
            consumeShelfBookHorizontalDrag(change, pointers)
            return@awaitEachGesture
        }
        val direction = if (rightward) 1f else -1f
        var delta = firstDelta - slop * direction
        var released = false
        if (action == ShelfBookSwipeAction.TurnBack) pages.dragStart()
        try {
            while (change.pressed) {
                change.consume()
                when (action) {
                    ShelfBookSwipeAction.Close -> motion.dragBy(delta, span)
                    ShelfBookSwipeAction.TurnBack -> pages.dragBy(delta, span)
                    is ShelfBookSwipeAction.SwitchTab -> Unit
                }
                change = awaitShelfBookUnconsumedPointer(down.id, pointers) ?: return@awaitEachGesture
                if (!ownsPage(checkCover = false)) return@awaitEachGesture
                tracker.addPointerInputChange(change)
                delta = change.position.x - change.previousPosition.x
            }
            change.consume()
            val velocity = tracker.calculateVelocity().x
            val offset = change.position - down.position
            val dragDistance = offset.x - slop
            released = true
            when (action) {
                ShelfBookSwipeAction.Close -> motion.dragEnd(velocity, span, dragDistance)
                ShelfBookSwipeAction.TurnBack -> pages.dragEnd(velocity, span, dragDistance)
                is ShelfBookSwipeAction.SwitchTab -> {
                    if (shelfBookTabSwipeCommits(offset.x * direction, velocity * direction, span, slop)) {
                        tabs?.switchTo(action.tab)
                    }
                }
            }
        } finally {
            if (!released) {
                when (action) {
                    ShelfBookSwipeAction.Close -> motion.dragCancel()
                    ShelfBookSwipeAction.TurnBack -> pages.dragCancel()
                    is ShelfBookSwipeAction.SwitchTab -> Unit
                }
            }
        }
    }
}

/** 切换栈中某一层所处角色：正浮现的新页或正在散墨退场的旧页。 */
internal enum class ShelfBookTabRole { Entering, Exiting }

private fun tabSmoothstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun tabPhase(millis: Float, start: Float, end: Float): Float =
    tabSmoothstep((millis - start) / (end - start))

/** 起笔柔和，显影中段较快，交接时尽早留下可辨认的墨迹。 */
private fun tabInkReveal(millis: Float, start: Float, span: Float): Float {
    val remaining = 1f - ((millis - start) / span).coerceIn(0f, 1f)
    return tabSmoothstep(1f - remaining * remaining)
}

private fun tabRowDelay(order: Int, step: Float): Float =
    order.coerceIn(0, BOOK_TAB_MAX_ORDER) * step

private fun tabRevealStart(order: Int, subDelay: Float = 0f): Float =
    BOOK_TAB_REVEAL_START + tabRowDelay(order, BOOK_TAB_REVEAL_STEP) +
        (subDelay * BOOK_TAB_SWAP_MILLIS).coerceIn(0f, BOOK_TAB_MAX_SUB_DELAY)

/** 分栏切换时旧页基准「墨散渐隐」的阶段进度（0 = 刚起步，1 = 完全散去）。 */
internal fun shelfBookTabExitPhase(progress: Float): Float =
    shelfBookTabRowExitPhase(progress, order = 0)

/** 第 [order] 行旧页「散墨模糊漂移退场」的阶段进度（0 = 原位清晰，1 = 彻底散去）。 */
internal fun shelfBookTabRowExitPhase(progress: Float, order: Int): Float {
    val start = tabRowDelay(order, BOOK_TAB_EXIT_STEP)
    return tabPhase(progress * BOOK_TAB_SWAP_MILLIS, start, start + BOOK_TAB_EXIT_SPAN)
}

/** 外层连续淡出，也覆盖没有逐行动效的标题、占位和错误状态。 */
internal fun shelfBookTabExitingContainerAlpha(
    progress: Float,
    enhanced: Boolean,
    isTransitioning: Boolean,
): Float {
    if (!isTransitioning) return 0f
    val millis = progress * if (enhanced) BOOK_TAB_SWAP_MILLIS else BOOK_TAB_ORDINARY_MILLIS
    return if (enhanced) {
        1f - tabPhase(millis, BOOK_TAB_EXIT_FADE_START, BOOK_TAB_EXIT_END)
    } else {
        1f - tabPhase(millis, 20f, BOOK_TAB_ORDINARY_EXIT_END)
    }
}

internal fun shelfBookTabEnteringContainerAlpha(progress: Float, enhanced: Boolean): Float =
    if (enhanced) {
        tabPhase(progress * BOOK_TAB_SWAP_MILLIS, BOOK_TAB_REVEAL_START, BOOK_TAB_ENTER_OPAQUE)
    } else {
        tabPhase(progress * BOOK_TAB_ORDINARY_MILLIS, BOOK_TAB_REVEAL_START, BOOK_TAB_ORDINARY_ENTER_END)
    }

/** 墨迹先开始散开，再逐行淡去，给下一页的第一笔留出可见的交叠。 */
internal fun shelfBookTabExitingRowAlpha(
    progress: Float,
    order: Int,
    isTransitioning: Boolean,
): Float {
    if (!isTransitioning) return 0f
    val start = BOOK_TAB_ROW_FADE_START + tabRowDelay(order, BOOK_TAB_EXIT_STEP)
    return 1f - tabPhase(progress * BOOK_TAB_SWAP_MILLIS, start, BOOK_TAB_EXIT_END)
}

/** 第 [order] 行的显影进度，行序和行内延迟各有上限。 */
internal fun shelfBookTabRevealPhase(progress: Float, order: Int, subDelay: Float = 0f): Float =
    tabInkReveal(progress * BOOK_TAB_SWAP_MILLIS, tabRevealStart(order, subDelay), BOOK_TAB_REVEAL_SPAN)

/**
 * 分栏切换时新页第 [order] 行内第 [charIndex] 个字/段的「逐字模糊显影」进度（0..1）。
 * 末字最迟完成点严格受限于 `1f`，避免总文字较长时在动画落定时仍留模糊残影。
 */
internal fun shelfBookTabCharPhase(
    progress: Float,
    order: Int,
    charIndex: Int,
    charCount: Int,
    subDelay: Float = 0f,
): Float {
    val spread = if (charCount <= 1) 0f else ((charCount - 1) * BOOK_TAB_CHAR_STEP).coerceAtMost(BOOK_TAB_CHAR_MAX_SPREAD)
    val charDelay = if (charCount <= 1) 0f else spread * charIndex.coerceIn(0, charCount - 1) / (charCount - 1).toFloat()
    return tabInkReveal(progress * BOOK_TAB_SWAP_MILLIS, tabRevealStart(order, subDelay) + charDelay, BOOK_TAB_CHAR_SPAN)
}

/** 第 [order] 行目录/操作条的引导点「钢笔逐点绘出」进度（0..1）。 */
internal fun shelfBookTabLeaderPhase(progress: Float, order: Int): Float =
    tabInkReveal(progress * BOOK_TAB_SWAP_MILLIS, tabRevealStart(order) + BOOK_TAB_LEADER_DELAY, BOOK_TAB_LEADER_SPAN)

internal fun shelfBookTabDirection(from: ShelfBookTab, to: ShelfBookTab): Float =
    if (to.ordinal > from.ordinal) 1f else -1f

/** 同一切换方向下，旧页的终点与新页的起点在停位两侧。 */
internal fun shelfBookTabDrift(direction: Float, role: ShelfBookTabRole): Dp =
    BOOK_TAB_DRIFT * if (role == ShelfBookTabRole.Entering) direction else -direction

/** 将文案按 Unicode 码点拆分为逐字片段；超过 [maxSegments] 时按均匀步长合并，不拆断代理对且无损拼接。 */
internal fun splitInkSegments(text: String, maxSegments: Int = BOOK_TAB_MAX_INK_SEGMENTS): List<String> {
    if (text.isEmpty() || maxSegments <= 1) return if (text.isEmpty()) emptyList() else listOf(text)
    val points = ArrayList<String>(text.length)
    var offset = 0
    while (offset < text.length) {
        val count = Character.charCount(text.codePointAt(offset))
        points.add(text.substring(offset, offset + count))
        offset += count
    }
    if (points.size <= maxSegments) return points
    val chunkSize = ceil(points.size.toFloat() / maxSegments).toInt().coerceAtLeast(2)
    val grouped = ArrayList<String>(maxSegments)
    var i = 0
    while (i < points.size) {
        val end = (i + chunkSize).coerceAtMost(points.size)
        grouped.add(points.subList(i, end).joinToString(""))
        i = end
    }
    return grouped
}

/** 同一栏在切换栈中保留自己的墨迹阶段，连点时可以从已绘制的状态接续。 */
@Stable
internal class ShelfBookTabLayer(
    val tab: ShelfBookTab,
    val enhanced: Boolean,
) {
    internal val laidOut = CompletableDeferred<Unit>()
    var role by mutableStateOf(ShelfBookTabRole.Entering)
        internal set
    var isTransitioning by mutableStateOf(false)
        internal set
    var progress by mutableFloatStateOf(1f)
        internal set
    var opacity by mutableFloatStateOf(1f)
        internal set
    var offset by mutableStateOf(0.dp)
        internal set

    /** 外层栏已淡尽时清掉子图层的模糊，保留布局和墨迹进度供反选。 */
    fun shouldBlur(contentAlpha: Float): Boolean = opacity > 0f && contentAlpha > 0f
}

private class ShelfBookTabLayerTransition(
    private val layer: ShelfBookTabLayer,
    private val incoming: Boolean,
    direction: Float,
) {
    private val startOpacity = layer.opacity
    private val startOffset = layer.offset
    private val scatter = !incoming && !layer.isTransitioning && layer.enhanced
    private val startInk = if (scatter) 0f else layer.progress
    private val endOffset = if (incoming) 0.dp else shelfBookTabDrift(direction, ShelfBookTabRole.Exiting)

    init {
        if (scatter) {
            layer.role = ShelfBookTabRole.Exiting
            layer.progress = startInk
            layer.isTransitioning = true
        }
    }

    fun update(progress: Float) {
        val duration = if (layer.enhanced) BOOK_TAB_SWAP_MILLIS else BOOK_TAB_ORDINARY_MILLIS
        val millis = progress * duration
        val exitEnd = if (layer.enhanced) BOOK_TAB_EXIT_END else BOOK_TAB_ORDINARY_EXIT_END
        val drift = if (incoming) {
            tabPhase(millis, BOOK_TAB_REVEAL_START, if (layer.enhanced) BOOK_TAB_DRIFT_END else duration.toFloat())
        } else {
            tabPhase(millis, 0f, exitEnd)
        }
        layer.offset = startOffset + (endOffset - startOffset) * drift
        if (incoming) {
            val reveal = shelfBookTabEnteringContainerAlpha(progress, layer.enhanced)
            layer.opacity = startOpacity + (1f - startOpacity) * reveal
            layer.progress = if (layer.role == ShelfBookTabRole.Exiting) {
                // 反选还在退场的栏时，沿同一段散墨曲线收回。
                startInk * (1f - tabPhase(millis, 0f, BOOK_TAB_EXIT_END))
            } else {
                startInk + (1f - startInk) * progress
            }
        } else {
            layer.opacity = startOpacity * shelfBookTabExitingContainerAlpha(progress, layer.enhanced, true)
            if (scatter) layer.progress = progress
        }
    }
}

/** 新页第一次完成布局后，用同一时钟播放内容交叠与分栏游标。 */
@Stable
internal class ShelfBookTabMotion(
    private val scope: CoroutineScope,
    val enhanced: Boolean,
    initial: ShelfBookTab = ShelfBookTab.Contents,
) {
    var selected by mutableStateOf(initial)
        private set
    val shown: ShelfBookTab get() = selected
    var layers by mutableStateOf(listOf(ShelfBookTabLayer(initial, enhanced)))
        private set
    var isTransitioning by mutableStateOf(false)
        private set

    val progress = Animatable(1f)
    val indicator = Animatable(initial.ordinal.toFloat())

    private var generation = 0
    private var job: Job? = null

    fun switchTo(tab: ShelfBookTab, animate: Boolean = ValueAnimator.areAnimatorsEnabled()) {
        if (tab == selected) return
        MotionHaptics.perform(MotionHaptics.Kind.Tick)
        if (!animate) {
            snapTo(tab)
            return
        }
        val gen = ++generation
        val indicatorVelocity = indicator.velocity
        job?.cancel()
        val direction = shelfBookTabDirection(selected, tab)
        val target = layers.firstOrNull { it.tab == tab } ?: ShelfBookTabLayer(tab, enhanced).also {
            it.progress = 0f
            it.opacity = 0f
            it.offset = shelfBookTabDrift(direction, ShelfBookTabRole.Entering)
            it.isTransitioning = true
            layers = layers + it
        }
        val transitions = layers.map { ShelfBookTabLayerTransition(it, it === target, direction) }
        selected = tab
        isTransitioning = true
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                progress.snapTo(0f)
                // 由布局发出就绪信号。Animatable 从之后的首个动画帧记时。
                target.laidOut.await()
                launch {
                    indicator.animateTo(tab.ordinal.toFloat(), BOOK_TAB_INDICATOR_SPRING, initialVelocity = indicatorVelocity)
                }
                progress.animateTo(
                    1f,
                    tween(
                        durationMillis = if (enhanced) BOOK_TAB_SWAP_MILLIS else BOOK_TAB_ORDINARY_MILLIS,
                        easing = LinearEasing,
                    ),
                ) {
                    transitions.forEach { it.update(value) }
                }
            } finally {
                if (generation == gen) {
                    settle(target)
                }
            }
        }
    }

    /**
     * 不播切栏动画、直接停在 [tab]：单双页形态切换时同步左右页「正在读的那一栏」用，此时整页内容
     * 已经在随形态交叉淡入淡出，不需要也不应该再叠一层散墨。进行中的切栏一并收尾。
     */
    fun snapTo(tab: ShelfBookTab) {
        if (tab == selected && !isTransitioning) return
        generation++
        job?.cancel()
        selected = tab
        settle(layers.firstOrNull { it.tab == tab } ?: ShelfBookTabLayer(tab, enhanced))
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            progress.snapTo(1f)
            indicator.snapTo(tab.ordinal.toFloat())
        }
    }

    private fun settle(target: ShelfBookTabLayer) {
        target.role = ShelfBookTabRole.Entering
        target.progress = 1f
        target.opacity = 1f
        target.offset = 0.dp
        target.isTransitioning = false
        layers = listOf(target)
        isTransitioning = false
    }
}

@Composable
internal fun rememberShelfBookTabMotion(initial: ShelfBookTab = ShelfBookTab.Contents): ShelfBookTabMotion {
    val enhanced = MotionMode.enhanced
    val scope = rememberCoroutineScope()
    return remember(enhanced, initial) { ShelfBookTabMotion(scope, enhanced, initial) }
}

/** 单页右页和双页左页的分栏共用此切换栈。保留 key 和叠放顺序，反选时继续绘制已有内容。 */
@Composable
internal fun ShelfBookTabSwitchStack(
    compact: Boolean,
    motion: ShelfBookTabMotion,
    content: @Composable (ShelfBookTabLayer) -> Unit,
) {
    val size = if (compact) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
    val windowWidth = LocalWindowInfo.current.containerSize.width
    Box(size) {
        motion.layers.forEach { layer ->
            key(layer.tab) {
                // 新页透明时也提前画好；已完全淡出的旧页让出显示列表。
                val visible = remember(layer, motion) {
                    derivedStateOf { layer.opacity > 0f || layer.tab == motion.selected }
                }
                // 「这一栏真的画在屏幕上」的唯一判据：skipDrawWhenHidden 与栏内无限动效（breathing / shimmerSweep）的挂起
                // 共用同一个实例（并与外层页面的可见性相乘），两者不会漂移；隐藏时整栏本来就不出像素，动效挂起零视觉差异。
                val sceneVisible = remember(visible) { { visible.value } }
                val interaction = if (layer.tab == motion.selected) {
                    Modifier
                } else {
                    Modifier.shelfBookTabDrawOnly(windowWidth).clearAndSetSemantics { }
                }
                Box(
                    size.graphicsLayer {
                        alpha = layer.opacity
                        translationX = layer.offset.toPx()
                    }
                        .skipDrawWhenHidden(sceneVisible)
                        .onPlaced { if (!layer.laidOut.isCompleted) layer.laidOut.complete(Unit) }
                        .then(interaction),
                ) {
                    ProvideSceneVisibility(sceneVisible) { content(layer) }
                }
            }
        }
    }
}

/** 把退场内容的命中区域移出窗口，在原坐标绘制，保留散墨层的叠放顺序。 */
private fun Modifier.shelfBookTabDrawOnly(windowWidth: Int): Modifier =
    drawWithContent {
        val offset = windowWidth + size.width
        translate(left = -offset) { this@drawWithContent.drawContent() }
    }.layout { measurable, constraints ->
        val page = measurable.measure(constraints)
        layout(page.width, page.height) {
            page.place(x = windowWidth + page.width, y = 0)
        }
    }

/** 让笔锋越过末点一段，末端墨色也随波前连续补足。 */
internal fun DrawScope.drawShelfBookTabLeader(
    color: Color,
    start: Float,
    end: Float,
    y: Float,
    layer: ShelfBookTabLayer?,
    role: ShelfBookTabRole,
    order: Int,
) {
    val progress = if (layer != null && role == ShelfBookTabRole.Entering && layer.enhanced && layer.isTransitioning) {
        shelfBookTabLeaderPhase(layer.progress, order)
    } else {
        1f
    }
    if (progress <= 0f) return
    val gap = BOOK_TAB_LEADER_GAP.toPx()
    val radius = 0.9.dp.toPx()
    val softEdge = (gap * 2.5f).coerceAtLeast(1f)
    val cutoff = start + ((end - start).coerceAtLeast(0f) + softEdge) * progress
    var x = start + radius
    while (x <= end - radius && x < cutoff) {
        val dotAlpha = ((cutoff - x) / softEdge).coerceIn(0f, 1f)
        drawCircle(color.copy(alpha = color.alpha * dotAlpha), radius, Offset(x, y))
        x += gap
    }
}

/** 分栏选项卡文字渐显层：零重组读取游标进度实现墨色沉浮。 */
internal fun Modifier.shelfBookTabLabelFade(
    motion: ShelfBookTabMotion,
    tabIndex: Int,
    activeLayer: Boolean,
): Modifier = graphicsLayer {
    val focus = (1f - abs(motion.indicator.value - tabIndex)).coerceIn(0f, 1f)
    alpha = if (activeLayer) focus else 1f - focus
}

/** 常规行、分隔线和页脚按钮共用的散墨。 */
private fun GraphicsLayerScope.applyExitingRowEffect(motion: ShelfBookTabLayer, order: Int) {
    if (!motion.isTransitioning) {
        alpha = 0f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) renderEffect = null
        return
    }
    val p = motion.progress
    val a = shelfBookTabExitingRowAlpha(p, order, isTransitioning = true)
    if (a <= 0.001f) {
        alpha = 0f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) renderEffect = null
        return
    }
    val t = shelfBookTabRowExitPhase(p, order)
    alpha = a
    val scale = 1f - BOOK_TAB_EXIT_SCALE_DROP * t
    scaleX = scale
    scaleY = scale
    translationY = -BOOK_TAB_EXIT_SHIFT_Y.toPx() * t
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        renderEffect = if (motion.shouldBlur(alpha)) cachedDecalBlur(BOOK_TAB_EXIT_BLUR.toPx() * t) else null
    }
}

private fun GraphicsLayerScope.applyEnteringRowEffect(motion: ShelfBookTabLayer, t: Float) {
    if (t >= 1f) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) renderEffect = null
        return
    }
    alpha = t
    val inv = 1f - t
    scaleX = 1f - BOOK_TAB_BLOCK_SCALE_DROP * inv
    scaleY = 1f - BOOK_TAB_BLOCK_SCALE_DROP * inv
    translationY = BOOK_TAB_BLOCK_SHIFT_Y.toPx() * inv
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        renderEffect = if (motion.shouldBlur(alpha)) cachedDecalBlur(BOOK_TAB_BLOCK_BLUR.toPx() * inv) else null
    }
}

/** 分栏单个块、行或图标随所属页散墨或显影。 */
internal fun Modifier.shelfBookTabItem(
    motion: ShelfBookTabLayer,
    role: ShelfBookTabRole,
    order: Int,
    subDelay: Float = 0f,
): Modifier = if (!motion.enhanced) this else graphicsLayer {
    if (role == ShelfBookTabRole.Exiting) {
        applyExitingRowEffect(motion, order)
        return@graphicsLayer
    }
    if (motion.isTransitioning) {
        applyEnteringRowEffect(motion, shelfBookTabRevealPhase(motion.progress, order, subDelay))
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        // 切换结束后这一层恢复成普通文字：撤掉动画期间留下的离屏模糊。
        renderEffect = null
    }
}

/** 书页细分隔线钢笔拉画动效：退场散墨，进场自左端舒展拉出。 */
internal fun Modifier.shelfBookTabRuleReveal(
    motion: ShelfBookTabLayer,
    role: ShelfBookTabRole,
    order: Int,
): Modifier = if (!motion.enhanced) {
    this
} else if (role == ShelfBookTabRole.Exiting) {
    shelfBookTabItem(motion, role, order)
} else {
    graphicsLayer {
        if (!motion.isTransitioning) return@graphicsLayer
        val t = shelfBookTabRevealPhase(motion.progress, order, BOOK_TAB_RULE_SUB_DELAY)
        transformOrigin = TransformOrigin(0f, 0.5f)
        scaleX = t
        alpha = t
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) renderEffect = null
    }
}

/** 页脚主按钮（启动游戏 / 删除游戏）随末行散去，进场自下方微升。 */
internal fun Modifier.shelfBookTabFooterReveal(
    motion: ShelfBookTabLayer,
    role: ShelfBookTabRole,
    order: Int,
): Modifier = if (!motion.enhanced) this else graphicsLayer {
    if (role == ShelfBookTabRole.Exiting) {
        applyExitingRowEffect(motion, order)
        return@graphicsLayer
    }
    if (!motion.isTransitioning) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) renderEffect = null
        return@graphicsLayer
    }
    val t = shelfBookTabRevealPhase(motion.progress, order)
    if (t >= 1f) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) renderEffect = null
        return@graphicsLayer
    }
    alpha = t
    val inv = 1f - t
    val scale = 1f - BOOK_TAB_FOOTER_SCALE_DROP * inv
    scaleX = scale
    scaleY = scale
    translationY = BOOK_TAB_FOOTER_SHIFT_Y.toPx() * inv
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        renderEffect = if (motion.shouldBlur(alpha)) cachedDecalBlur(BOOK_TAB_FOOTER_BLUR.toPx() * inv) else null
    }
}

/**
 * 书页逐字晕墨显影文字：
 * - 静止期与退场期直接渲染单个普通 `Text`（零额外图层与排版开销）；
 * - 增强档新页进场期间，放得下的单行按字符/短段显影，并保留 [FirstBaseline] 与紧致宽度；
 *   放不下的单行与多行沿用原生 `Text` 排版，对整段做显影。
 */
@Composable
internal fun ShelfBookInkText(
    text: String,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    tabMotion: ShelfBookTabLayer,
    tabRole: ShelfBookTabRole,
    order: Int,
    modifier: Modifier = Modifier,
    subDelay: Float = 0f,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    textAlign: TextAlign? = null,
) {
    val plainText: @Composable (Modifier) -> Unit = { textModifier ->
        Text(
            text = text,
            modifier = textModifier,
            style = style,
            color = color,
            maxLines = maxLines,
            overflow = overflow,
            textAlign = textAlign,
        )
    }
    if (maxLines != 1 || !tabMotion.enhanced || !tabMotion.isTransitioning || tabRole == ShelfBookTabRole.Exiting || text.isEmpty()) {
        plainText(
            if (maxLines != 1 && tabRole == ShelfBookTabRole.Entering) {
                modifier.shelfBookTabItem(tabMotion, tabRole, order, subDelay)
            } else {
                modifier
            },
        )
        return
    }
    val segments = remember(text) { splitInkSegments(text) }
    val content: @Composable () -> Unit = {
        plainText(Modifier)
        segments.forEachIndexed { idx, segment ->
            Text(
                text = segment,
                style = style,
                color = color,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.clearAndSetSemantics { }.graphicsLayer {
                    val p = tabMotion.progress
                    val t = shelfBookTabCharPhase(p, order, idx, segments.size, subDelay)
                    alpha = t * shelfBookTabSegmentInkAlpha(p)
                    if (t >= 1f) {
                        // 模糊为 0 时必须撤掉上一帧的 Decal 模糊，否则落定文字会残留一层离屏效果。
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) renderEffect = null
                        return@graphicsLayer
                    }
                    val inv = 1f - t
                    translationY = BOOK_TAB_CHAR_SHIFT_Y.toPx() * inv
                    val scale = 1f - BOOK_TAB_CHAR_SCALE_DROP * inv
                    scaleX = scale
                    scaleY = scale
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        renderEffect = if (tabMotion.shouldBlur(alpha)) cachedDecalBlur(BOOK_TAB_CHAR_BLUR.toPx() * inv) else null
                    }
                },
            )
        }
    }
    val layoutModifier = if (overflow == TextOverflow.Visible) modifier else modifier.clipToBounds()
    Layout(content = content, modifier = layoutModifier) { measurables, constraints ->
        val wholeLine = measurables.first()
        val wholeLineFits = !constraints.hasBoundedWidth ||
            wholeLine.maxIntrinsicWidth(constraints.maxHeight) <= constraints.maxWidth
        val line = wholeLine.measure(constraints)
        val loose = Constraints(maxWidth = Constraints.Infinity, maxHeight = constraints.maxHeight)
        val placeables = if (wholeLineFits) measurables.drop(1).map { it.measure(loose) } else emptyList()
        val totalWidth = placeables.sumOf { it.width }
        val baseline = line[FirstBaseline]
        val alignmentLines: Map<AlignmentLine, Int> =
            if (baseline == AlignmentLine.Unspecified) emptyMap() else mapOf(FirstBaseline to baseline)
        if (!wholeLineFits || totalWidth > constraints.maxWidth) {
            return@Layout layout(line.width, line.height, alignmentLines) {
                line.placeRelativeWithLayer(0, 0) {
                    applyEnteringRowEffect(tabMotion, shelfBookTabRevealPhase(tabMotion.progress, order, subDelay))
                }
            }
        }
        // 原文始终决定版面与基线；片段只作为显影用的绘制层。
        val startX = when {
            totalWidth >= line.width -> 0
            textAlign == TextAlign.Center -> (line.width - totalWidth) / 2
            textAlign == TextAlign.End || textAlign == TextAlign.Right -> line.width - totalWidth
            else -> 0
        }
        layout(line.width, line.height, alignmentLines) {
            line.placeRelativeWithLayer(0, 0) { alpha = shelfBookTabPlainInkAlpha(tabMotion.progress) }
            var textX = startX
            for (placeable in placeables) {
                val segmentBaseline = placeable[FirstBaseline]
                val y = if (baseline == AlignmentLine.Unspecified || segmentBaseline == AlignmentLine.Unspecified) {
                    (line.height - placeable.height) / 2
                } else {
                    baseline - segmentBaseline
                }
                placeable.placeRelative(textX, y)
                textX += placeable.width
            }
        }
    }
}

internal fun shelfBookTabPlainInkAlpha(progress: Float): Float =
    tabPhase(progress * BOOK_TAB_SWAP_MILLIS, BOOK_TAB_PLAIN_INK_START, BOOK_TAB_PLAIN_INK_END)

internal fun shelfBookTabSegmentInkAlpha(progress: Float): Float =
    1f - tabPhase(progress * BOOK_TAB_SWAP_MILLIS, BOOK_TAB_SEGMENT_FADE_START, BOOK_TAB_SEGMENT_FADE_END)

/** 分栏切换节奏、逐行/逐字波前曲线与笔触游标弹簧。 */
internal const val BOOK_TAB_SWAP_MILLIS = 304
internal const val BOOK_TAB_ORDINARY_MILLIS = 220
private const val BOOK_TAB_ORDINARY_EXIT_END = 156f
private const val BOOK_TAB_ORDINARY_ENTER_END = 200f
internal val BOOK_TAB_INDICATOR_SPRING = MotionSprings.response<Float>(0.165f, 0.84f, 0.003f)
private const val BOOK_TAB_MAX_INK_SEGMENTS = 12
private const val BOOK_TAB_MAX_ORDER = 6
private const val BOOK_TAB_EXIT_STEP = 3f
private const val BOOK_TAB_EXIT_SPAN = 148f
private const val BOOK_TAB_ROW_FADE_START = 86f
private const val BOOK_TAB_EXIT_FADE_START = 120f
private const val BOOK_TAB_EXIT_END = 174f
private val BOOK_TAB_EXIT_BLUR = 6.dp
private val BOOK_TAB_EXIT_SHIFT_Y = 2.dp
private const val BOOK_TAB_EXIT_SCALE_DROP = 0.018f
private val BOOK_TAB_DRIFT = 4.dp
private const val BOOK_TAB_DRIFT_END = 258f
private const val BOOK_TAB_REVEAL_START = 64f
private const val BOOK_TAB_ENTER_OPAQUE = 120f
private const val BOOK_TAB_REVEAL_STEP = 4f
private const val BOOK_TAB_MAX_SUB_DELAY = 20f
private const val BOOK_TAB_REVEAL_SPAN = 152f
private val BOOK_TAB_BLOCK_BLUR = 8.dp
private val BOOK_TAB_BLOCK_SHIFT_Y = 3.dp
private const val BOOK_TAB_BLOCK_SCALE_DROP = 0.04f
private const val BOOK_TAB_CHAR_STEP = 2.5f
private const val BOOK_TAB_CHAR_MAX_SPREAD = 16f
private const val BOOK_TAB_CHAR_SPAN = 132f
private val BOOK_TAB_CHAR_BLUR = 7.dp
private val BOOK_TAB_CHAR_SHIFT_Y = 2.dp
private const val BOOK_TAB_CHAR_SCALE_DROP = 0.06f
private const val BOOK_TAB_PLAIN_INK_START = 224f
private const val BOOK_TAB_PLAIN_INK_END = 272f
private const val BOOK_TAB_SEGMENT_FADE_START = 244f
private const val BOOK_TAB_SEGMENT_FADE_END = 292f
private const val BOOK_TAB_LEADER_DELAY = 10f
private const val BOOK_TAB_LEADER_SPAN = 146f
private val BOOK_TAB_LEADER_GAP = 5.dp
private const val BOOK_TAB_RULE_SUB_DELAY = 12f / BOOK_TAB_SWAP_MILLIS
private val BOOK_TAB_FOOTER_BLUR = 8.dp
private val BOOK_TAB_FOOTER_SHIFT_Y = 5.dp
private const val BOOK_TAB_FOOTER_SCALE_DROP = 0.04f

private val decalBlurCache = java.util.concurrent.ConcurrentHashMap<Int, BlurEffect>(64)

/** 按 0.5px 量化复用 Decal 模糊效果对象，消除逐字 / 逐行晕墨显隐期间每帧大量 BlurEffect 分配。 */
@androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
private fun cachedDecalBlur(radiusPx: Float): BlurEffect? {
    if (radiusPx < 0.5f) return null
    val halfSteps = (radiusPx * 2f).roundToInt().coerceAtLeast(1)
    if (halfSteps > 240) return BlurEffect(radiusPx, radiusPx, TileMode.Decal)
    return decalBlurCache.getOrPut(halfSteps) {
        val quantized = halfSteps * 0.5f
        BlurEffect(quantized, quantized, TileMode.Decal)
    }
}

/** 旋转 / 窗口比例变化时的旧布局淡出截止点、新布局显现起点与左/右封板 3D 重折呼吸上限。 */
private const val BOOK_MORPH_EXIT_END = 0.36f
private const val BOOK_MORPH_ENTER_START = 0.32f
private const val BOOK_MORPH_MILLIS = 560
private const val BOOK_MORPH_ORDINARY_MILLIS = 180
private const val BOOK_MORPH_SAME_BREATH_MILLIS = 440
private const val BOOK_MORPH_HINGE_DEG = 16f
private const val BOOK_MORPH_HINGE_LARGE_DEG = 22f
private const val BOOK_MORPH_HINGE_SAME_DEG = 10f
private const val BOOK_MORPH_RIGHT_CRADLE_RATIO = 0.35f
private const val BOOK_MORPH_HINGE_POW = 0.78
private val BOOK_MORPH_SHIFT_EXPAND = 16.dp
private val BOOK_MORPH_SHIFT_COLLAPSE = 14.dp
private val BOOK_MORPH_BLUR = 7.dp
private val BOOK_MORPH_TAB_SLIDE = 18.dp
private val BOOK_MORPH_GEOMETRY_SPRING = MotionSprings.response<Float>(0.44f, 0.86f, 0.5f)
private val BOOK_MORPH_WEIGHT_SPRING = MotionSprings.response<Float>(0.36f, 0.92f, 0.002f)

/**
 * 当横竖屏旋转等视口变化导致旧书体轮廓超出新视口边界时，保持旧形态左右页比例将起势帧等比缩放到新视口内居中，
 * 避免旋转首帧书底被裁切或书页从屏外飞入；若旧书体已完整位于新视口内则原样返回以平滑过渡。
 */
internal fun shelfBookMorphReprojectedStart(
    old: ShelfBookFrame,
    viewportWidth: Dp,
    viewportHeight: Dp,
): ShelfBookFrame {
    if (viewportWidth <= 0.dp || viewportHeight <= 0.dp) return old
    val oldLeft = old.gutterX - old.leftPageWidth
    val oldRight = old.gutterX + old.pageWidth
    val oldTop = old.top
    val oldBottom = old.top + old.pageHeight
    if (oldLeft >= -2.dp && oldRight <= viewportWidth + 2.dp && oldTop >= -2.dp && oldBottom <= viewportHeight + 2.dp) {
        return old
    }
    val oldTotalW = (old.leftPageWidth + old.pageWidth).coerceAtLeast(1.dp)
    val fit = minOf(
        1f,
        (viewportWidth - 20.dp).coerceAtLeast(80.dp) / oldTotalW,
        (viewportHeight - 32.dp).coerceAtLeast(80.dp) / old.pageHeight.coerceAtLeast(1.dp),
    )
    val scaledLeft = old.leftPageWidth * fit
    val scaledRight = old.pageWidth * fit
    val scaledH = old.pageHeight * fit
    val scaledGutter = (viewportWidth - (scaledLeft + scaledRight)) / 2 + scaledLeft
    val scaledTop = (viewportHeight - scaledH) / 2
    return ShelfBookFrame(
        gutterX = scaledGutter,
        top = scaledTop,
        pageWidth = scaledRight,
        pageHeight = scaledH,
        spread = old.spread,
        layoutMode = old.layoutMode,
        leftPageWidth = scaledLeft,
    )
}

/** 形态切换时旧布局内容在前半段（0..[BOOK_MORPH_EXIT_END]）平滑淡出。 */
internal fun shelfBookMorphExitAlpha(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    if (p >= BOOK_MORPH_EXIT_END) return 0f
    return 1f - tabSmoothstep(p / BOOK_MORPH_EXIT_END)
}

/** 形态切换时新布局内容在后半段（[BOOK_MORPH_ENTER_START]..1）以缓出曲线平滑显影。 */
internal fun shelfBookMorphEnterAlpha(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    if (p <= BOOK_MORPH_ENTER_START) return 0f
    val u = ((p - BOOK_MORPH_ENTER_START) / (1f - BOOK_MORPH_ENTER_START)).coerceIn(0f, 1f)
    val inv = 1f - u
    return 1f - inv * inv * inv
}

/** 双向单双页切换与同形态横竖屏旋转时的左/右封板 3D 重折呼吸（非激活期恒为 0）。 */
internal fun shelfBookMorphHingeBreath(
    progress: Float,
    active: Boolean,
    peakDeg: Float = BOOK_MORPH_HINGE_DEG,
): Float {
    if (!active) return 0f
    val p = progress.coerceIn(0f, 1f)
    val eased = p.toDouble().pow(BOOK_MORPH_HINGE_POW).toFloat()
    return sin(PI.toFloat() * eased) * peakDeg
}

private fun leftPaperTarget(mode: ShelfBookLayoutMode): Float =
    if (mode == ShelfBookLayoutMode.Spread) 1f else 0f

private fun tabBarTarget(mode: ShelfBookLayoutMode): Float =
    if (mode != ShelfBookLayoutMode.Spread) 1f else 0f

/**
 * 书本在横竖屏旋转或窗口尺寸变化时的连续形态控制器：
 * - 视口大幅旋转时先将起势几何等比重投影到新视口内，再用低过冲弹簧连续追踪书脊位置、书高、左右页宽与显隐权重；
 * - 跨越双页 ↔ 单页阈值时驱动跨阶段交叉显隐，同形态旋转亦叠加强弱分级的 3D V 形手托呼吸倾角；
 * - 严格同步左封板裁剪门限与几何弹簧生命周期，消除落定瞬间封板突变；普通档仅做轻柔淡入淡出。
 */
@Stable
internal class ShelfBookLayoutMorph(
    private val scope: CoroutineScope,
    val enhanced: Boolean,
    initial: ShelfBookFrame,
) {
    val gutterX = Animatable(initial.gutterX.value)
    val top = Animatable(initial.top.value)
    val pageWidth = Animatable(initial.pageWidth.value)
    val pageHeight = Animatable(initial.pageHeight.value)
    val leftPageWidth = Animatable(initial.leftPageWidth.value)
    val leftPaperWeight = Animatable(leftPaperTarget(initial.layoutMode))
    val tabBarWeight = Animatable(tabBarTarget(initial.layoutMode))
    val morphProgress = Animatable(1f)

    var currentMode by mutableStateOf(initial.layoutMode)
        private set
    var previousMode by mutableStateOf<ShelfBookLayoutMode?>(null)
        private set
    var animateMorphEffects by mutableStateOf(false)
        private set
    var hingePeakDeg by mutableFloatStateOf(BOOK_MORPH_HINGE_DEG)
        private set

    private var initialized = false
    private var lastViewportWidth: Dp = 0.dp
    private var lastViewportHeight: Dp = 0.dp
    private var morphGeneration = 0
    private var geometryJob: Job? = null
    private var morphJob: Job? = null

    val animatedFrame: ShelfBookFrame
        get() = ShelfBookFrame(
            gutterX = gutterX.value.dp,
            top = top.value.dp,
            pageWidth = pageWidth.value.dp,
            pageHeight = pageHeight.value.dp,
            spread = currentMode == ShelfBookLayoutMode.Spread,
            layoutMode = currentMode,
            leftPageWidth = leftPageWidth.value.dp,
        )

    private var rotationPaperFrame by mutableStateOf<ShelfBookFrame?>(null)

    private fun viewportFlipped(width: Dp, height: Dp): Boolean = lastViewportWidth > 0.dp &&
        ((lastViewportWidth > lastViewportHeight) != (width > height))

    fun rotationPageLayout(target: ShelfBookFrame, width: Dp, height: Dp, tablet: Boolean): ShelfBookFrame? {
        if (!tablet || !enhanced) return null
        return if (viewportFlipped(width, height)) target else rotationPaperFrame
    }

    /** 同步裁剪当前视觉帧至最新视口安全边界，消除旋转首帧尚未执行 [LaunchedEffect] 前的越界裁底。 */
    fun visualFrame(viewportWidth: Dp, viewportHeight: Dp): ShelfBookFrame =
        shelfBookMorphReprojectedStart(animatedFrame, viewportWidth, viewportHeight)

    val isMorphing: Boolean get() = previousMode != null

    val isGeometryMoving: Boolean
        get() = gutterX.isRunning || top.isRunning || pageWidth.isRunning || pageHeight.isRunning || leftPageWidth.isRunning

    val isLeftBoardClipped: Boolean
        get() = isMorphing ||
            isGeometryMoving ||
            currentMode == ShelfBookLayoutMode.SingleCentered ||
            (currentMode == ShelfBookLayoutMode.Spread && abs(leftPageWidth.value - pageWidth.value) > 0.5f)

    val hingeAngle: Float
        get() = shelfBookMorphHingeBreath(
            progress = morphProgress.value,
            active = animateMorphEffects && (isMorphing || morphProgress.value < 0.999f),
            peakDeg = hingePeakDeg,
        )

    val leftPaperAlpha: Float get() = leftPaperWeight.value.coerceIn(0f, 1f)

    val horizontalTabWeight: Float get() = tabBarWeight.value.coerceIn(0f, 1f)

    fun showsLeftMode(mode: ShelfBookLayoutMode): Boolean = currentMode == mode || previousMode == mode

    fun isInteractiveLeftMode(mode: ShelfBookLayoutMode): Boolean =
        currentMode == mode && (!isMorphing || morphProgress.value >= 0.45f)

    /** 单 ↔ 双页跨界时右页正文是否要换：双页的右页固定是目录，单页停在别的栏时两边内容不同。 */
    fun rightNeedsSpreadBodySwap(selectedTab: ShelfBookTab): Boolean {
        val prev = previousMode ?: return false
        return selectedTab != ShelfBookTab.Contents &&
            ((prev == ShelfBookLayoutMode.Spread) != (currentMode == ShelfBookLayoutMode.Spread))
    }

    fun update(target: ShelfBookFrame, viewportWidth: Dp, viewportHeight: Dp, flightReady: Boolean, tablet: Boolean) {
        val immediate = !initialized || !flightReady || !ValueAnimator.areAnimatorsEnabled()
        if (immediate) {
            initialized = true
            lastViewportWidth = viewportWidth
            lastViewportHeight = viewportHeight
            morphGeneration++
            geometryJob?.cancel()
            morphJob?.cancel()
            rotationPaperFrame = null
            previousMode = null
            currentMode = target.layoutMode
            animateMorphEffects = false
            hingePeakDeg = BOOK_MORPH_HINGE_DEG
            geometryJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                gutterX.snapTo(target.gutterX.value)
                top.snapTo(target.top.value)
                pageWidth.snapTo(target.pageWidth.value)
                pageHeight.snapTo(target.pageHeight.value)
                leftPageWidth.snapTo(target.leftPageWidth.value)
                leftPaperWeight.snapTo(leftPaperTarget(target.layoutMode))
                tabBarWeight.snapTo(tabBarTarget(target.layoutMode))
                morphProgress.snapTo(1f)
            }
            return
        }

        val viewportFlipped = viewportFlipped(viewportWidth, viewportHeight)
        lastViewportWidth = viewportWidth
        lastViewportHeight = viewportHeight
        val modeChanged = target.layoutMode != currentMode
        if (!enhanced) {
            geometryJob?.cancel()
            geometryJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                gutterX.snapTo(target.gutterX.value)
                top.snapTo(target.top.value)
                pageWidth.snapTo(target.pageWidth.value)
                pageHeight.snapTo(target.pageHeight.value)
                leftPageWidth.snapTo(target.leftPageWidth.value)
                leftPaperWeight.snapTo(leftPaperTarget(target.layoutMode))
                tabBarWeight.snapTo(tabBarTarget(target.layoutMode))
            }
            if (modeChanged) {
                startModeTransition(
                    nextMode = target.layoutMode,
                    animateFX = false,
                    durationMs = BOOK_MORPH_ORDINARY_MILLIS,
                    peakDeg = BOOK_MORPH_HINGE_SAME_DEG,
                )
            }
            return
        }

        val currentSnap = animatedFrame
        val start = shelfBookMorphReprojectedStart(currentSnap, viewportWidth, viewportHeight)
        geometryJob?.cancel()
        val paperFrame = target.takeIf { tablet && (viewportFlipped || rotationPaperFrame != null) }
        rotationPaperFrame = paperFrame
        if (modeChanged) {
            val spreadBoundary = (currentMode == ShelfBookLayoutMode.Spread) != (target.layoutMode == ShelfBookLayoutMode.Spread)
            val peak = if (spreadBoundary) BOOK_MORPH_HINGE_LARGE_DEG else BOOK_MORPH_HINGE_SAME_DEG
            startModeTransition(target.layoutMode, animateFX = true, durationMs = BOOK_MORPH_MILLIS, peakDeg = peak)
        } else if (viewportFlipped) {
            startSameModeBreath(peakDeg = BOOK_MORPH_HINGE_SAME_DEG, durationMs = BOOK_MORPH_SAME_BREATH_MILLIS)
        }
        geometryJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (start !== currentSnap) {
                gutterX.snapTo(start.gutterX.value)
                top.snapTo(start.top.value)
                pageWidth.snapTo(start.pageWidth.value)
                pageHeight.snapTo(start.pageHeight.value)
                leftPageWidth.snapTo(start.leftPageWidth.value)
            }
            val targetPaper = leftPaperTarget(target.layoutMode)
            val targetTab = tabBarTarget(target.layoutMode)
            coroutineScope {
                launch { gutterX.animateTo(target.gutterX.value, BOOK_MORPH_GEOMETRY_SPRING) }
                launch { top.animateTo(target.top.value, BOOK_MORPH_GEOMETRY_SPRING) }
                launch { pageWidth.animateTo(target.pageWidth.value, BOOK_MORPH_GEOMETRY_SPRING) }
                launch { pageHeight.animateTo(target.pageHeight.value, BOOK_MORPH_GEOMETRY_SPRING) }
                launch { leftPageWidth.animateTo(target.leftPageWidth.value, BOOK_MORPH_GEOMETRY_SPRING) }
                launch { leftPaperWeight.animateTo(targetPaper, BOOK_MORPH_WEIGHT_SPRING) }
                launch { tabBarWeight.animateTo(targetTab, BOOK_MORPH_WEIGHT_SPRING) }
            }
            if (paperFrame != null) {
                morphJob?.join()
                rotationPaperFrame = null
            }
        }
    }

    private fun startModeTransition(
        nextMode: ShelfBookLayoutMode,
        animateFX: Boolean,
        durationMs: Int,
        peakDeg: Float,
    ) {
        val gen = ++morphGeneration
        val prev = currentMode
        morphJob?.cancel()
        previousMode = prev
        currentMode = nextMode
        animateMorphEffects = animateFX
        hingePeakDeg = peakDeg
        morphJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                morphProgress.snapTo(0f)
                morphProgress.animateTo(1f, tween(durationMs, easing = FastOutSlowInEasing))
            } finally {
                if (morphGeneration == gen) {
                    previousMode = null
                    animateMorphEffects = false
                }
            }
        }
    }

    private fun startSameModeBreath(peakDeg: Float, durationMs: Int) {
        val gen = ++morphGeneration
        morphJob?.cancel()
        previousMode = null
        animateMorphEffects = true
        hingePeakDeg = peakDeg
        morphJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                morphProgress.snapTo(0f)
                morphProgress.animateTo(1f, tween(durationMs, easing = FastOutSlowInEasing))
            } finally {
                if (morphGeneration == gen) {
                    animateMorphEffects = false
                }
            }
        }
    }
}

@Composable
internal fun rememberShelfBookLayoutMorph(
    target: ShelfBookFrame,
    viewportWidth: Dp,
    viewportHeight: Dp,
    tablet: Boolean,
    flightReady: () -> Boolean,
): ShelfBookLayoutMorph {
    val enhanced = MotionMode.enhanced
    val scope = rememberCoroutineScope()
    val morph = remember(enhanced, scope) { ShelfBookLayoutMorph(scope, enhanced, target) }
    LaunchedEffect(
        target.gutterX,
        target.top,
        target.pageWidth,
        target.pageHeight,
        target.leftPageWidth,
        target.layoutMode,
        viewportWidth,
        viewportHeight,
        tablet,
    ) {
        morph.update(target, viewportWidth, viewportHeight, flightReady(), tablet)
    }
    return morph
}

internal fun shelfBookPaperScale(finalSize: IntSize, slotSize: IntSize): Float =
    minOf(slotSize.width.toFloat() / finalSize.width, slotSize.height.toFloat() / finalSize.height)

/** 正文按旋转终态测量，在逐帧变化的纸面里靠书脊等比缩放。 */
internal fun Modifier.shelfBookFitPaper(finalSize: IntSize?, gutterAtRight: Boolean = false): Modifier =
    if (finalSize == null) this else layout { measurable, constraints ->
        val placeable = measurable.measure(Constraints.fixed(finalSize.width, finalSize.height))
        val slot = IntSize(constraints.constrainWidth(placeable.width), constraints.constrainHeight(placeable.height))
        val scale = shelfBookPaperScale(finalSize, slot)
        val left = if (gutterAtRight) (slot.width - placeable.width * scale).roundToInt() else 0
        val top = ((slot.height - placeable.height * scale) / 2f).roundToInt()
        layout(slot.width, slot.height) {
            placeable.placeWithLayer(left, top) {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = scale
                scaleY = scale
            }
        }
    }

/**
 * 左页交互层（`Spread` 管理页）显隐、散焦交叉与同步 3D 翻合：
 * 围绕书脊右缘 `TransformOrigin(1f, 0.5f)` 跟随左封板与内侧左页做 100% 同步的 Y 轴翻合、透视焦距与飞行变换，
 * 不越过中缝线，跨过 `-90°` 切正面或右页翻过半后立即隐去，确保内容始终紧贴在缓缓合起的左页纸面上柔和渐隐。
 */
internal fun Modifier.shelfBookMorphLeftSlot(
    morph: ShelfBookLayoutMorph,
    roleMode: ShelfBookLayoutMode,
    motion: ShelfBookMotion,
    pages: ShelfBookPages,
): Modifier = graphicsLayer {
    val p = motion.presence.value
    val coverRotY = motion.coverRotationY(morph)
    if (p <= 0.001f || pages.toc.value > 0.5f || coverRotY >= -90f) {
        alpha = 0f
        return@graphicsLayer
    }
    val openAlpha = if (!motion.enhanced) {
        p
    } else {
        shelfBookSpreadLeftRevealAlpha(motion.cover.value, coverRotY) * p
    }
    if (openAlpha <= 0.001f) {
        alpha = 0f
        return@graphicsLayer
    }
    val leftRotY = coverRotY - BOOK_COVER_TURN
    val flightScale = if (motion.enhanced) motion.scale().coerceAtLeast(0.01f) else 1f
    if (leftRotY != 0f) {
        transformOrigin = TransformOrigin(1f, 0.5f)
        rotationY = leftRotY
        cameraDistance = SHELF_FACE_CAMERA * density / flightScale
    }
    var finalOpenAlpha = openAlpha
    if (motion.enhanced && motion.flight.value < 0.999f) {
        val book = motion.bookBounds
        if (book == null) {
            alpha = 0f
            return@graphicsLayer
        }
        val from = motion.origin
        val f = motion.flight.value
        if (from != null && book.height > 0f) {
            val sx = motion.scaleX()
            val sy = motion.scale()
            transformOrigin = TransformOrigin(1f, 0.5f)
            scaleX = sx
            scaleY = sy
            translationX = (from.left - book.left) * (1f - f)
            translationY = (from.bottom - book.bottom) * (1f - f) + book.height * 0.5f * (1f - sy)
        } else {
            finalOpenAlpha *= f.coerceIn(0f, 1f)
        }
    }
    val prev = morph.previousMode
    if (prev == null) {
        alpha = if (roleMode == morph.currentMode) finalOpenAlpha else 0f
        return@graphicsLayer
    }
    val progress = morph.morphProgress.value
    val fx = morph.animateMorphEffects && morph.enhanced
    when (roleMode) {
        prev -> {
            val a = shelfBookMorphExitAlpha(progress)
            alpha = finalOpenAlpha * a
            if (fx) {
                val t = (1f - a).coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(1f, 0.5f)
                translationX = -BOOK_MORPH_SHIFT_COLLAPSE.toPx() * 0.6f * t
                val s = 1f - 0.035f * t
                scaleX = s
                scaleY = s
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    renderEffect = cachedDecalBlur(BOOK_MORPH_BLUR.toPx() * t)
                }
            }
        }
        morph.currentMode -> {
            val a = shelfBookMorphEnterAlpha(progress)
            alpha = finalOpenAlpha * a
            if (fx) {
                val inv = (1f - a).coerceIn(0f, 1f)
                val expanding = morph.currentMode.ordinal > prev.ordinal
                transformOrigin = TransformOrigin(1f, 0.5f)
                val shift = if (expanding) -BOOK_MORPH_SHIFT_EXPAND.toPx() * 0.4f else -BOOK_MORPH_SHIFT_COLLAPSE.toPx() * 0.55f
                translationX = shift * inv
                val s = 1f - 0.03f * inv
                scaleX = s
                scaleY = s
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    renderEffect = cachedDecalBlur(BOOK_MORPH_BLUR.toPx() * inv)
                }
            }
        }
        else -> alpha = 0f
    }
}

/** 旋转形变 3D 折页呼吸期间在书脊内缘叠加柔和折痕受光影（静止时零绘制）。 */
internal fun Modifier.shelfBookMorphSpineShadow(
    morph: ShelfBookLayoutMorph,
    shade: Color,
    gutterAtStart: Boolean,
): Modifier = drawWithCache {
    val span = minOf(size.width * 0.32f, 26.dp.toPx())
    val start = if (gutterAtStart) 0f else size.width - span
    val end = if (gutterAtStart) span else size.width
    val brushes = android.util.SparseArray<Brush>()
    onDrawWithContent {
        drawContent()
        val angle = morph.hingeAngle
        if (angle <= 0.1f || span <= 0f) return@onDrawWithContent
        val strength = (angle / BOOK_MORPH_HINGE_LARGE_DEG).coerceIn(0f, 1f)
        val ink = shade.copy(alpha = 0.16f * strength)
        val key = ink.toArgb() ushr 24
        val brush = brushes[key] ?: Brush.horizontalGradient(
            colors = if (gutterAtStart) listOf(ink, Color.Transparent) else listOf(Color.Transparent, ink),
            startX = start,
            endX = end,
        ).also { brushes.put(key, it) }
        drawRect(brush)
    }
}

/** 右页顶部水平分栏随布局权重平滑退散或浮现。 */
internal fun Modifier.shelfBookMorphTabSlot(weight: () -> Float): Modifier = graphicsLayer {
    val w = weight().coerceIn(0f, 1f)
    alpha = w
    if (w < 0.999f) {
        translationX = -(1f - w) * BOOK_MORPH_TAB_SLIDE.toPx()
    }
}

/** 处于「管理」分栏且跨越单双页边界旋转时，右页正文做柔和交叉显隐。 */
internal fun Modifier.shelfBookMorphRightBody(
    morph: ShelfBookLayoutMorph,
    incoming: Boolean,
): Modifier = graphicsLayer {
    if (!morph.isMorphing) {
        alpha = if (incoming) 1f else 0f
        return@graphicsLayer
    }
    val p = morph.morphProgress.value
    val a = if (incoming) shelfBookMorphEnterAlpha(p) else shelfBookMorphExitAlpha(p)
    alpha = a
    if (morph.animateMorphEffects && morph.enhanced) {
        val inv = (1f - a).coerceIn(0f, 1f)
        val s = 1f - 0.025f * inv
        scaleX = s
        scaleY = s
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            renderEffect = cachedDecalBlur((BOOK_MORPH_BLUR * 0.8f).toPx() * inv)
        }
    }
}

/** 随形态权重按自然测量高度平滑展开/收拢并同步渐隐（兼容系统大字号，零硬编码高度）。 */
internal fun Modifier.shelfBookMorphRevealHeight(weight: () -> Float): Modifier =
    clipToBounds().layout { measurable, constraints ->
        val w = weight().coerceIn(0f, 1f)
        val placeable = measurable.measure(constraints)
        val h = (placeable.height * w).roundToInt()
        layout(placeable.width, h) {
            placeable.placeRelativeWithLayer(0, 0) {
                alpha = w
            }
        }
    }
