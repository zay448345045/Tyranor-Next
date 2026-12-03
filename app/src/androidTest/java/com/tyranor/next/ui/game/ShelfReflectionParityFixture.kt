package com.tyranor.next.ui.game

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tyranor.next.theme.ShelfContactShadow
import com.tyranor.next.theme.ShelfReflectionAlpha
import com.tyranor.next.ui.common.motion.DissolveState
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.awaitCancellation

/**
 * 书架倒影分档 / 合并候选的真机逐像素对照夹具（共享部分）。
 *
 * 参考臂保留基线逐本镜像和遮罩实现，候选臂用生产 [shelfReflection] 比较冷态、滚动直绘和温热离屏。
 *
 * 姿态链按生产顺序写成固定夹具：
 * `shelfReflection → padding → shelfBoxPose → gameRemovalDust → shelfBatchArrival → pressSquish →
 * shelfVisibleWidth`。其中 `shelfBoxPose` / `pressSquish` / `shelfBatchArrival` 只复刻极值，
 * 因为它们在基线 API 上无法从外部指定进度；`gameRemovalDust` 使用真实的 [DissolveState] 与真实
 * `dissolve` 修饰符，碎屑也参与对照。
 *
 * 画像覆盖手机竖 / 手机横 / 平板竖比例 / 平板横比例 / 短窗 overflow / 少书 58°；场景覆盖正中、
 * 半翻、换档边界两侧、远处、位置歪角、甩动侧倾、按压跟手与释放过冲、换批落下与过冲、真实消散、
 * 借出（书体与地面分别淡出）、视口左右边缘、2.2 倍字体与负偏移。每个场景带覆盖标签，矩阵一旦缩水
 * 会由 [ShelfReflectionFixture.requiredCoverage] 直接失败。
 */
internal object ShelfReflectionFixture {
    const val CAPTURE_TAG = "shelf-reflection-parity"

    /** 场景矩阵必须始终覆盖的维度；新增 / 删减场景时不要顺手放宽这里。 */
    val requiredCoverage: Set<String> = setOf(
        "overflow",
        "position-lean",
        "velocity-lean",
        "press",
        "dissolve",
        "lent",
        "edge",
        "font",
        "tier-switch",
    )

    /** 真实 `shelfBookTrait` 的三个稳定身份：0° / +1.3° / -1.3°，sizeScale 也都来自生产混洗。 */
    private const val TRAIT_UPRIGHT = "fixture://shelf/book-4"
    private const val TRAIT_LEAN_PLUS = "fixture://shelf/book-9"
    private const val TRAIT_LEAN_MINUS = "fixture://shelf/book-0"

    /**
     * 真实 `ShelfStage` 公式取整后的像素画像；`density` 与 `compactScale` 一并保留，
     * 这样 [ShelfReflectionProfile.geometry] / 倒影条带 / 字体缩放都在真实 dp→px 关系下测量。
     *
     * - 手机竖 360×800dp @3x：封面 180dp = 540px。
     * - 手机横 640×300dp @2.75x：封面 143.93dp = 395.81px（高度预算限制）。
     * - 平板竖比例：800×1280dp @2x 的 0.548 倍等比缩放（封面 544px、间距 877px、密度 1.0968），
     *   36dp 书脊上限同比缩到 39.5px，几何比例与真实平板一致，只是便于 1264px 验收窗捕获。
     * - 平板横比例：1280×800dp @2x 的 0.582 倍等比缩放（封面 520px、间距 1491px、密度 1.1646），
     *   书脊上限同比缩到 41.9px。
     * - 短横窗 360×220dp @3x：`compactScale≈0.9967`，封面 95.69dp = 287.07px，真实 `overflow≈10.96px`。
     * - 少书 58° @3x：`maxTurn` 较浅，封面与整排宽度都更接近正面。
     */
    val profiles: List<ShelfReflectionProfile> = listOf(
        ShelfReflectionProfile(
            name = "phone-portrait-360x800dp@3x",
            coverWidth = 540f,
            viewport = 1080f,
            density = 3f,
        ),
        ShelfReflectionProfile(
            name = "phone-landscape-640x300dp@2.75x",
            coverWidth = 395.81f,
            viewport = 1760f,
            density = 2.75f,
        ),
        ShelfReflectionProfile(
            name = "tablet-tall-ratio",
            coverWidth = 544f,
            viewport = 544f / 0.62f,
            density = 2f * (544f / 992f),
        ),
        ShelfReflectionProfile(
            name = "tablet-landscape-ratio",
            coverWidth = 520f,
            viewport = 1490.7f,
            density = 2f * (520f / 893f),
        ),
        ShelfReflectionProfile(
            name = "short-landscape-360x220dp@3x",
            coverWidth = 287.07f,
            viewport = 1080f,
            density = 3f,
            compactScale = 220f / 220.72f,
        ),
        ShelfReflectionProfile(
            name = "few-books-58deg@3x",
            coverWidth = 540f,
            viewport = 1080f,
            density = 3f,
            maxTurnDegrees = 58f,
        ),
    )

    private val rest = ShelfReflectionPose(name = "rest", traitUri = TRAIT_UPRIGHT)
    private val restLeanPlus = ShelfReflectionPose(name = "rest-lean-plus", traitUri = TRAIT_LEAN_PLUS)
    private val restLeanMinus = ShelfReflectionPose(name = "rest-lean-minus", traitUri = TRAIT_LEAN_MINUS)
    private val pressFollow = ShelfReflectionPose(
        name = "press-follow",
        traitUri = TRAIT_UPRIGHT,
        pressScale = 0.92f,
        pressDxDp = 6f,
        pressDyDp = 6f,
    )
    private val pressRelease = ShelfReflectionPose(
        name = "press-release",
        traitUri = TRAIT_UPRIGHT,
        pressScale = 1.0648f,
        pressDxDp = 10.125f,
        pressDyDp = 10.125f,
    )
    private val flingPlus = ShelfReflectionPose(name = "fling-plus", traitUri = TRAIT_UPRIGHT, flingLean = 1f)
    private val flingMinus = ShelfReflectionPose(name = "fling-minus", traitUri = TRAIT_UPRIGHT, flingLean = -1f)
    private val combinedLeanPlus = ShelfReflectionPose(
        name = "combined-lean-plus",
        traitUri = TRAIT_LEAN_PLUS,
        flingLean = 1f,
        pressScale = 1.0648f,
        pressDxDp = 10.125f,
        pressDyDp = 10.125f,
    )
    private val combinedLeanMinus = ShelfReflectionPose(
        name = "combined-lean-minus",
        traitUri = TRAIT_LEAN_MINUS,
        flingLean = -1f,
        pressScale = 1.0648f,
        pressDxDp = -10.125f,
        pressDyDp = -10.125f,
    )
    private val batchDrop = ShelfReflectionPose(name = "batch-drop", traitUri = TRAIT_UPRIGHT, batchA = 0f)
    private val batchOvershoot = ShelfReflectionPose(name = "batch-overshoot", traitUri = TRAIT_UPRIGHT, batchA = 1.032f)
    private val lentAway = ShelfReflectionPose(
        name = "lent-away",
        traitUri = TRAIT_UPRIGHT,
        bodyAlpha = 0f,
        groundAlpha = 0.35f,
    )
    private val lentGone = ShelfReflectionPose(
        name = "lent-gone",
        traitUri = TRAIT_UPRIGHT,
        bodyAlpha = 0f,
        groundAlpha = 0.15f,
    )
    private val lentBack = ShelfReflectionPose(
        name = "lent-back",
        traitUri = TRAIT_UPRIGHT,
        bodyAlpha = 0.5f,
        groundAlpha = 1f,
    )
    private val lentHalf = ShelfReflectionPose(
        name = "lent-half",
        traitUri = TRAIT_UPRIGHT,
        bodyAlpha = 0.5f,
        groundAlpha = 0.5f,
    )
    private val fontScaled = ShelfReflectionPose(name = "font-2.2", traitUri = TRAIT_UPRIGHT, fontScale = 2.2f)

    /** 所有场景按 [ShelfReflectionScenario.key] 去重；镜像场景只加入一次，失败信息里因此不会重复。 */
    val scenarios: List<ShelfReflectionScenario> = buildScenarios()

    private fun buildScenarios(): List<ShelfReflectionScenario> {
        val result = LinkedHashMap<String, ShelfReflectionScenario>()
        fun add(
            profile: ShelfReflectionProfile,
            offset: Float,
            pose: ShelfReflectionPose,
            edge: ShelfReflectionEdge = ShelfReflectionEdge.Center,
        ) {
            val scenario = ShelfReflectionScenario(profile, offset, pose, edge)
            check(result.put(scenario.key, scenario) == null) { "duplicate shelf reflection scenario: ${scenario.key}" }
        }

        // 所有画像的换档扫描：0.999 / 1.0 覆盖候选的 near→far 切换，2.0 覆盖远处夹断。
        for (profile in profiles) {
            for (offset in listOf(0f, 0.5f, 0.999f, 1f, 2f)) add(profile, offset, rest)
        }
        // 换档后一刻只取两台代表机，避免每个画像都重复一份。
        add(profiles[0], 1.001f, rest)
        add(profiles[4], 1.001f, rest)
        // 候选档位的内部采样点：0.25 / 0.75 本处盒子宽度仍在连续收窄，补两次真机像素。
        for (profile in listOf(profiles[0], profiles[4])) {
            add(profile, 0.25f, rest)
            add(profile, 0.75f, rest)
        }

        // 按压 / 甩动 / 组合侧倾：两条宽度档位边界（站位中心、书脊、远处）各测一遍。
        for (profile in listOf(profiles[0], profiles[4])) {
            for (offset in listOf(0f, 0.5f, 2f)) {
                add(profile, offset, pressFollow)
                add(profile, offset, pressRelease)
                add(profile, offset, flingPlus)
                add(profile, offset, flingMinus)
            }
        }
        for (offset in listOf(0.5f, 2f)) {
            add(profiles[0], offset, combinedLeanPlus)
            add(profiles[0], offset, combinedLeanMinus)
        }

        // 换批：落下端与弹簧过冲端。
        for (profile in listOf(profiles[0], profiles[4])) {
            for (offset in listOf(0f, 0.5f)) {
                add(profile, offset, batchDrop)
                add(profile, offset, batchOvershoot)
            }
        }

        // 静态歪角：离开正中后才随 sideness 出现；额外在 0.999 处压一次换档边界。
        for (profile in profiles) add(profile, 0.5f, restLeanPlus)
        for (profile in profiles) add(profile, 0.5f, restLeanMinus)
        for (profile in listOf(profiles[0], profiles[2])) {
            add(profile, 0.999f, restLeanPlus)
            add(profile, 0.999f, restLeanMinus)
        }

        // 真实消散：起手晃动 / REMOVE_AT 一半 / 接近结束。真实碎屑会画到书格之外，
        // 候选必须在这几档走旧动态宽度回退。
        for (profile in listOf(profiles[0], profiles[4])) {
            for (offset in listOf(0f, 2f)) {
                for (t in listOf(0.1f, 0.55f, 0.9f)) add(profile, offset, dissolvePose(t))
            }
        }
        add(profiles[0], 0.5f, dissolvePose(0.55f))

        // 借出：书体与地面倒影分别淡出，四种交接组合。
        for (profile in listOf(profiles[0], profiles[2])) {
            for (offset in listOf(0f, 1f)) {
                add(profile, offset, lentAway)
                add(profile, offset, lentGone)
                add(profile, offset, lentBack)
                add(profile, offset, lentHalf)
            }
        }

        // 边缘：用 rowShift 把倒影的横向淡化放到视口左 / 右边缘；书格坐标仍居中，
        // 像素对照只关心同一个渲染器在不同 alpha 下的裁剪结果。
        for (profile in listOf(profiles[0], profiles[2])) {
            for (offset in listOf(0.5f, 2f)) {
                add(profile, offset, rest, ShelfReflectionEdge.Left)
                add(profile, offset, rest, ShelfReflectionEdge.Right)
            }
        }

        // 字体缩放与负偏移：书脊 / 封面的 sp 文字在 2.2 倍下也参与倒影镜像。
        for (offset in listOf(0f, 0.999f)) add(profiles[0], offset, fontScaled)
        for (offset in listOf(-0.5f, -1.001f)) add(profiles[0], offset, pressRelease)

        return result.values.toList()
    }

    private fun dissolvePose(t: Float): ShelfReflectionPose =
        ShelfReflectionPose(name = "dissolve-$t", traitUri = TRAIT_UPRIGHT, dissolveT = t)
}

/** 一台验收设备上按 `ShelfStage` 公式得到的 px 画像；所有值都是 px。 */
internal data class ShelfReflectionProfile(
    val name: String,
    val coverWidth: Float,
    val viewport: Float,
    val density: Float,
    val maxTurnDegrees: Float = 86f,
    /** `shelfStageScale(heightBudget)`；仅 220dp 短窗小于 1。 */
    val compactScale: Float = 1f,
) {
    val coverHeight: Float = coverWidth / SHELF_COVER_ASPECT_RATIO
    val spineDepth: Float = (coverWidth * 0.15f).coerceIn(22f * density, 36f * density)
    val floorDepth: Float = coverHeight * 0.14f
    val topRoom: Float = 34f * compactScale * density + coverHeight * 0.1f
    val belowBoard: Float = 20f * compactScale * density
    val lift: Float = 18f * compactScale * density
    val geometry: ShelfGeometry = ShelfGeometry(
        coverWidth = coverWidth,
        coverHeight = coverHeight,
        spineDepth = spineDepth,
        gap = 3f * density,
        restGap = 12f * density,
        maxTurn = Math.toRadians(maxTurnDegrees.toDouble()).toFloat(),
    )
    val rail: ShelfRail = ShelfRail(viewport, coverHeight * RAIL_EYE)
    val floorY: Float get() = topRoom + coverHeight
    val cellHeight: Float get() = topRoom + coverHeight + floorDepth + belowBoard

    fun cellWidth(offset: Float): Int {
        val turn = if (abs(offset) >= 1f) geometry.maxTurn else abs(geometry.yaw(offset))
        return geometry.visibleWidth(turn).roundToInt().coerceAtLeast(1)
    }

    /**
     * 捕获区域 = 书格 + 每边 0.55C。旧动态倒影层最宽为「格宽 + 2 × max(0.35C, 0.5 × 格宽)」，
     * 正中时每边 0.5C，所以 0.55C 能把旧实现完整镜像与候选两档都框进来；1264px 验收窗下最大约 1141px。
     */
    fun captureWidth(offset: Float): Float = cellWidth(offset) + coverWidth * 1.1f

    fun overflow(offset: Float): Float = shelfReflectionOverflow(lift * shelfHeroness(offset), floorDepth)
}

/**
 * 姿态夹具的输入。`traitUri` 交给真实 [shelfBookTrait]，不手写 1.3° / sizeScale；
 * `flingLean` 是 `shelfBoxPose` 里 `(velocity / LEAN_FULL_SPEED).coerceIn(-1f, 1f)` 的结果，
 * 夹具只保留视觉极值。`press*` 与 `batchA` 分别是 `pressSquish` / `shelfBatchArrival` 的弹簧端点。
 */
internal data class ShelfReflectionPose(
    val name: String,
    val traitUri: String,
    val flingLean: Float = 0f,
    val pressScale: Float = 1f,
    val pressDxDp: Float = 0f,
    val pressDyDp: Float = 0f,
    val batchA: Float = 1f,
    val dissolveT: Float = 0f,
    val bodyAlpha: Float = 1f,
    val groundAlpha: Float = 1f,
    val fontScale: Float = 1f,
) {
    val trait: ShelfBookTrait = shelfBookTrait(traitUri)
    val dissolveActive: Boolean get() = dissolveT > 0f
}

internal enum class ShelfReflectionArm { Reference, Candidate }

internal enum class ShelfReflectionCandidateMode { Cold, Scrolling, Warm }

internal class ShelfReflectionTrace {
    val events = mutableListOf<ShelfReflectionPath>()
    var lastStrip: ShelfReflectionPath? = null
        private set

    fun record(path: ShelfReflectionPath) {
        events.add(path)
        if (path != ShelfReflectionPath.PoolBorrow && path != ShelfReflectionPath.PoolRecycle) lastStrip = path
    }

    fun clear() {
        events.clear()
        lastStrip = null
    }
}

internal enum class ShelfReflectionEdge { Center, Left, Right }

internal data class ShelfReflectionScenario(
    val profile: ShelfReflectionProfile,
    val offset: Float,
    val pose: ShelfReflectionPose,
    val edge: ShelfReflectionEdge = ShelfReflectionEdge.Center,
) {
    val key: String get() = "${profile.name}|$offset|${pose.name}|${edge.name}"

    /** 两臂从同一个整数书位取横向淡化，盒子姿态仍由 [offset] 精确指定。 */
    val alphaPage: Int get() = abs(offset).roundToInt().coerceIn(0, 2)

    fun expectedPath(mode: ShelfReflectionCandidateMode): ShelfReflectionPath? {
        val hero = shelfHeroness(offset)
        val offsetForAlpha = alphaPage.toFloat()
        val railX = profile.geometry.centerX(offsetForAlpha) + rowShift()
        val centerX = profile.viewport * 0.5f + profile.rail.screenX(railX)
        val halfWidth = profile.geometry.visibleWidth(abs(profile.geometry.yaw(offsetForAlpha))) * 0.5f *
            shelfPoseScale(offsetForAlpha) * profile.rail.scale(railX)
        val alpha = shelfViewportReflectionAlpha(
            centerX, centerX - halfWidth, centerX + halfWidth, profile.viewport,
            ShelfReflectionAlpha, hero, pose.groundAlpha,
        )
        if (alpha <= 0.01f) return null
        return when {
            mode == ShelfReflectionCandidateMode.Cold -> ShelfReflectionPath.Cold
            mode == ShelfReflectionCandidateMode.Scrolling && hero > SHELF_REFLECTION_HERO_TURN ->
                ShelfReflectionPath.Direct
            else -> ShelfReflectionPath.Offscreen
        }
    }

    val coverage: List<String> = buildList {
        if (profile.overflow(offset) > 0.5f) add("overflow")
        if (pose.trait.restLeanDegrees != 0f && abs(offset) > 0f) add("position-lean")
        if (pose.flingLean != 0f) add("velocity-lean")
        if (pose.pressScale != 1f || pose.pressDxDp != 0f || pose.pressDyDp != 0f) add("press")
        if (pose.dissolveT > 0f) add("dissolve")
        if (pose.bodyAlpha < 1f || pose.groundAlpha < 1f) add("lent")
        if (edge != ShelfReflectionEdge.Center) add("edge")
        if (pose.fontScale != 1f) add("font")
        if (abs(offset) in 0.999f..1.001f) add("tier-switch")
    }

    /** 倒影横向淡化用的整排平移；只有边缘场景非零。 */
    fun rowShift(): Float {
        if (edge == ShelfReflectionEdge.Center) return 0f
        val target = when (edge) {
            ShelfReflectionEdge.Left -> profile.viewport * 0.02f
            ShelfReflectionEdge.Right -> profile.viewport * 0.98f
            ShelfReflectionEdge.Center -> return 0f
        }
        return target - profile.viewport * 0.5f - profile.geometry.centerX(alphaPage.toFloat())
    }
}

/**
 * 一本书的探针：真实书脊 / 封面 / 可见宽度 / 倒影修饰符，外面按生产顺序套固定姿态。
 * 两臂共用同一份内容与尺寸，只由 `arm` 选择倒影实现。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShelfReflectionProbe(
    scenario: ShelfReflectionScenario,
    arm: ShelfReflectionArm,
    dissolve: DissolveState,
    candidateMode: ShelfReflectionCandidateMode,
    pool: ShelfRecyclePool<GraphicsLayer>,
    trace: ShelfReflectionTrace,
    slotPlaced: (() -> Boolean)?,
    rowShift: () -> Float = { scenario.rowShift() },
) {
    val profile = scenario.profile
    val pose = scenario.pose
    val localDensity = LocalDensity.current
    val pagerState = rememberPagerState(pageCount = { 3 })
    val recordPath = remember(trace) { trace::record }
    if (arm == ShelfReflectionArm.Candidate && candidateMode == ShelfReflectionCandidateMode.Scrolling) {
        // 给真实 Pager 一个已测量的视口，并保持一段不移动的滚动变更来捕获固定姿态。
        HorizontalPager(state = pagerState, modifier = Modifier.size(12.dp, 1.dp)) { Box(Modifier.fillMaxSize()) }
        LaunchedEffect(pagerState) {
            pagerState.scroll(MutatePriority.UserInput) { awaitCancellation() }
        }
        if (!pagerState.isScrollInProgress) return
    }
    val shapes = remember(profile.coverWidth, localDensity.density) {
        ShelfBoxShapes(shelfChamfer(with(localDensity) { profile.coverWidth.toDp() }))
    }
    val reflection = when (arm) {
        ShelfReflectionArm.Reference -> referenceReflectionModifier(scenario, rowShift)
        ShelfReflectionArm.Candidate ->
            candidateReflectionModifier(scenario, pagerState, rowShift, candidateMode, pool, recordPath, slotPlaced)
    }
    val hero = shelfHeroness(scenario.offset)
    val sideness = shelfSideness(scenario.offset)
    val poseScale = shelfPoseScale(scenario.offset) * (1f - (1f - pose.trait.sizeScale) * sideness)
    val batchScale = 0.86f + 0.14f * pose.batchA
    val lift = profile.lift
    val dust = if (pose.dissolveT > 0f) Modifier.gameRemovalDust(dissolve) else Modifier

    Box(
        Modifier
            .fillMaxSize()
            .then(reflection)
            .padding(
                top = with(localDensity) { profile.topRoom.toDp() },
                bottom = with(localDensity) { (profile.floorDepth + profile.belowBoard).toDp() },
            )
            .graphicsLayer {
                // shelfBoxPose
                transformOrigin = TransformOrigin(0.5f, 1f)
                cameraDistance = POSE_CAMERA_DISTANCE * localDensity.density
                scaleX = poseScale
                scaleY = poseScale
                translationY = -lift * hero
                rotationX = HERO_TILT_DEGREES * hero
                rotationZ = pose.flingLean * FLING_LEAN_DEGREES + pose.trait.restLeanDegrees * sideness
            }
            .then(dust)
            .graphicsLayer {
                // shelfBatchArrival
                if (pose.batchA != 1f) {
                    alpha = pose.batchA.coerceIn(0f, 1f)
                    scaleX = batchScale
                    scaleY = batchScale
                    translationY = (1f - pose.batchA) * 20f * localDensity.density
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
            }
            .graphicsLayer {
                // pressSquish 的跟手 / 释放极值
                scaleX = pose.pressScale
                scaleY = pose.pressScale
                translationX = pose.pressDxDp * localDensity.density
                translationY = pose.pressDyDp * localDensity.density
                transformOrigin = TransformOrigin.Center
            }
            .shelfVisibleWidth(profile.geometry) { profile.cellWidth(scenario.offset) },
    ) {
        ShelfReflectionProbeBook(profile, scenario.offset, shapes)
    }
}

private fun referenceReflectionModifier(
    scenario: ShelfReflectionScenario,
    rowShift: () -> Float,
): Modifier = Modifier.baselineReflection(
    realOffset = scenario.alphaPage.toFloat(),
    geometry = scenario.profile.geometry,
    rowShift = rowShift,
    rail = scenario.profile.rail,
    viewport = scenario.profile.viewport,
    offsetProvider = { scenario.offset },
    floorY = scenario.profile.floorY,
    bookHeight = scenario.profile.coverHeight,
    liftPx = scenario.profile.lift,
    reflectionHeight = scenario.profile.floorDepth,
    reflectionAlpha = ShelfReflectionAlpha,
    shadow = ShelfContactShadow,
    bodyAlpha = { scenario.pose.bodyAlpha },
    groundAlpha = { scenario.pose.groundAlpha },
)

@OptIn(ExperimentalFoundationApi::class)
private fun candidateReflectionModifier(
    scenario: ShelfReflectionScenario,
    pagerState: PagerState,
    rowShift: () -> Float,
    mode: ShelfReflectionCandidateMode,
    pool: ShelfRecyclePool<GraphicsLayer>,
    recordPath: (ShelfReflectionPath) -> Unit,
    slotPlaced: (() -> Boolean)?,
): Modifier = Modifier.shelfReflection(
    state = pagerState,
    page = scenario.alphaPage,
    geometry = scenario.profile.geometry,
    rowShift = rowShift,
    rail = scenario.profile.rail,
    viewport = scenario.profile.viewport,
    offsetProvider = { scenario.offset },
    floorY = scenario.profile.floorY,
    bookHeight = scenario.profile.coverHeight,
    liftPx = scenario.profile.lift,
    reflectionHeight = scenario.profile.floorDepth,
    reflectionAlpha = ShelfReflectionAlpha,
    shadow = ShelfContactShadow,
    bodyAlpha = { scenario.pose.bodyAlpha },
    groundAlpha = { scenario.pose.groundAlpha },
    dissolveProgress = { scenario.pose.dissolveT },
    cached = {
        mode == ShelfReflectionCandidateMode.Warm ||
            (mode == ShelfReflectionCandidateMode.Scrolling && pagerState.isScrollInProgress)
    },
    contentIdentity = scenario.key,
    layerPool = pool.takeIf { mode != ShelfReflectionCandidateMode.Cold },
    onReflectionPath = recordPath,
    slotPlaced = slotPlaced,
)

/** 2a0b43de 的镜像和 DstIn 基线。独立保留条带指令和透明度叠加。 */
private fun Modifier.baselineReflection(
    realOffset: Float,
    geometry: ShelfGeometry,
    rowShift: () -> Float,
    rail: ShelfRail,
    viewport: Float,
    offsetProvider: () -> Float,
    floorY: Float,
    bookHeight: Float,
    liftPx: Float,
    reflectionHeight: Float,
    reflectionAlpha: Float,
    shadow: Color,
    bodyAlpha: () -> Float = { 1f },
    groundAlpha: () -> Float = { 1f },
): Modifier = drawWithCache {
    val width = size.width
    val height = size.height
    if (width <= 0f || height <= 0f) {
        return@drawWithCache onDrawWithContent { drawContent() }
    }
    val elevation = ElevationShadow()
    val bodyPaint = Paint()
    val reflectionPaint = Paint()
    val bodyBounds = Rect(0f, 0f, width, height)
    val sideMargin = maxOf(geometry.coverWidth * 0.35f, width * 0.5f)
    val bleed = REFLECTION_MASK_BLEED * density
    val maskStartY = floorY
    val maskEndY = floorY + reflectionHeight
    val maskTopLeft = Offset(-sideMargin - bleed, maskStartY - bleed)
    val maskSize = Size(width + (sideMargin + bleed) * 2f, reflectionHeight + bleed * 2f)
    val fullReflectionBounds = Rect(-sideMargin, floorY, width + sideMargin, maskEndY)
    val contactRadiusX = width * CONTACT_SPREAD / 2f
    val contactRadiusY = reflectionHeight * SHADOW_HEIGHT_RATIO / 2f
    val contactCenter = Offset(width / 2f, floorY)
    val contactScaleY = if (contactRadiusX > 0.5f) contactRadiusY / contactRadiusX else 1f
    val contactBrush = if (contactRadiusX > 0.5f && contactRadiusY > 0.5f && reflectionHeight > 0f) {
        Brush.radialGradient(
            0f to shadow,
            0.55f to shadow.copy(alpha = shadow.alpha * 0.6f),
            1f to Color.Transparent,
            center = contactCenter,
            radius = contactRadiusX,
        )
    } else {
        null
    }
    val maskBrush = if (reflectionHeight > 0f) {
        Brush.verticalGradient(
            0f to Color.Black,
            0.48f to Color.Black.copy(alpha = 0.56f),
            1f to Color.Transparent,
            startY = maskStartY,
            endY = maskEndY,
        )
    } else {
        null
    }
    val blurRadius = ELEVATION_BLUR * density
    val elevShift = ELEVATION_SHIFT * density
    val elevDrop = ELEVATION_DROP * density
    val elevBaseW = width * 0.84f
    val elevBaseH = bookHeight * (1f + HERO_SCALE)

    onDrawWithContent {
        val bAlpha = bodyAlpha().coerceIn(0f, 1f)
        val gAlpha = groundAlpha().coerceIn(0f, 1f)
        if (bAlpha <= 0.001f && gAlpha <= 0.001f) return@onDrawWithContent
        val localOffset = offsetProvider()
        val hero = shelfHeroness(localOffset)
        // 被抽出来的那一盒悬在背板前：身后一团向右下方散开的模糊投影，随书离开/落回平滑淡出渐显
        if (hero > 0.02f && gAlpha > 0.005f) {
            val h = bookHeight * (1f + HERO_SCALE * hero)
            val dx = elevShift * hero
            val shadowLeft = width * 0.08f + dx
            val shadowRight = width * 0.92f + dx
            if (shadowRight > shadowLeft && blurRadius > 0.5f) {
                elevation.draw(
                    this,
                    left = shadowLeft,
                    top = floorY - h - liftPx * hero + elevDrop,
                    right = shadowRight,
                    bottom = floorY - liftPx * hero * 0.4f,
                    radius = blurRadius,
                    color = shadow.copy(alpha = (shadow.alpha * ELEVATION_STRENGTH * hero * gAlpha).coerceAtMost(1f)),
                    baseW = elevBaseW,
                    baseH = elevBaseH,
                )
            }
        }
        // 接触阴影：书脚压在搁板线上的一道软影，渐变按椭圆压扁、边缘完全淡出，看不出轮廓。
        val contact = 1f - hero
        if (contactBrush != null && contact > 0.01f && gAlpha > 0.005f) {
            withTransform({ scale(1f, contactScaleY, pivot = contactCenter) }) {
                drawCircle(
                    brush = contactBrush,
                    radius = contactRadiusX,
                    center = contactCenter,
                    alpha = (contact * gAlpha).coerceIn(0f, 1f),
                )
            }
        }
        if (bAlpha >= 0.999f) {
            drawContent()
        } else if (bAlpha > 0.001f) {
            bodyPaint.alpha = bAlpha
            drawContext.canvas.saveLayer(bodyBounds, bodyPaint)
            drawContent()
            drawContext.canvas.restore()
        }
        if (maskBrush == null || gAlpha == 0f) return@onDrawWithContent
        val railX = geometry.centerX(realOffset) + rowShift()
        val centerScreenX = viewport * 0.5f + rail.screenX(railX)
        val halfW = 0.5f * geometry.visibleWidth(abs(geometry.yaw(realOffset))) *
            shelfPoseScale(realOffset) * rail.scale(railX)
        val alpha = shelfViewportReflectionAlpha(
            centerScreenX = centerScreenX,
            minScreenX = centerScreenX - halfW,
            maxScreenX = centerScreenX + halfW,
            viewport = viewport,
            baseAlpha = reflectionAlpha,
            hero = hero,
            groundAlpha = gAlpha,
        )
        if (alpha <= 0.01f) return@onDrawWithContent
        clipRect(left = -sideMargin, top = floorY, right = width + sideMargin, bottom = maskEndY) {
            // 固定使用完整倒影离屏尺寸，避免每帧动态变更 Bounds 引发 Skia 反复创建与驱逐 Scratch RenderTarget
            drawContext.canvas.saveLayer(fullReflectionBounds, reflectionPaint)
            withTransform({
                val overflow = shelfReflectionOverflow(liftPx * hero, reflectionHeight)
                if (overflow > 0f) translate(top = -overflow)
                scale(1f, -1f, pivot = contactCenter)
            }) {
                this@onDrawWithContent.drawContent()
            }
            drawRect(
                brush = maskBrush,
                topLeft = maskTopLeft,
                size = maskSize,
                alpha = alpha,
                blendMode = BlendMode.DstIn,
            )
            drawContext.canvas.restore()
        }
    }
}

private const val HERO_SCALE = 0.07f
private const val ELEVATION_BLUR = 16f
private const val ELEVATION_SHIFT = 10f
private const val ELEVATION_DROP = 14f
private const val ELEVATION_STRENGTH = 1.6f
private const val REFLECTION_MASK_BLEED = 2f
private const val SHADOW_HEIGHT_RATIO = 0.42f
private const val CONTACT_SPREAD = 1.1f

/** 书体：真实书脊 / 封面修饰符 + 不透明封面、半透明压暗、反光、细边、书脚字条与 2.2x 字体。 */
@Composable
private fun ShelfReflectionProbeBook(
    profile: ShelfReflectionProfile,
    offset: Float,
    shapes: ShelfBoxShapes,
) {
    val localDensity = LocalDensity.current
    val coverW = with(localDensity) { profile.coverWidth.toDp() }
    val coverH = with(localDensity) { profile.coverHeight.toDp() }
    val spineW = with(localDensity) { profile.spineDepth.toDp() }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .size(spineW, coverH)
                .shelfSpineFace({ offset }, profile.geometry)
                .drawBehind {
                    drawRect(Color(0xFF203040))
                    drawRect(Color(0xFF80C0FF), Offset(0f, size.height * 0.55f), Size(size.width, size.height * 0.06f))
                    drawRect(Color.White, size = Size(2f, size.height))
                    drawRect(Color.White, Offset(size.width - 2f, 0f), Size(2f, size.height))
                    drawRect(Color.White, Offset(0f, size.height - 6f), Size(size.width, 6f))
                },
        )
        Box(
            Modifier
                .size(coverW, coverH)
                .shelfFrontFace({ offset }, profile.geometry, shapes)
                .drawBehind {
                    drawRect(Color(0xFF6080A0))
                    drawRect(Color(0xFF203040).copy(alpha = 0.35f), size = size)
                    drawRect(
                        Brush.linearGradient(
                            0f to Color.Transparent,
                            0.5f to Color.White.copy(alpha = 0.22f),
                            1f to Color.Transparent,
                            start = Offset(size.width * 0.1f, size.height * 0.9f),
                            end = Offset(size.width, size.height),
                        ),
                    )
                    drawRect(Color.White, size = Size(size.width, 2f))
                    drawRect(Color.White, Offset(0f, size.height - 2f), Size(size.width, 2f))
                    drawRect(Color.White, size = Size(2f, size.height))
                    drawRect(Color.White, Offset(size.width - 2f, 0f), Size(2f, size.height))
                    val step = size.width / 16f
                    for (i in 0 until 16) {
                        if (i % 2 == 0) {
                            drawRect(
                                color = Color(0xFF00FF00),
                                topLeft = Offset(i * step, size.height * 0.88f),
                                size = Size(step, size.height * 0.12f),
                            )
                        }
                    }
                    drawCircle(Color.Yellow, radius = 3f, center = Offset(3f, size.height - 3f))
                    drawCircle(Color.Yellow, radius = 3f, center = Offset(size.width - 3f, size.height - 3f))
                },
        ) {
            Text(
                text = "Ag",
                color = Color.White,
                fontSize = 14.sp,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
            )
        }
    }
}

/** 与生产 `shelfBoxPose` 的 `LEAN_DEGREES` 同值；它是 private，夹具只能固定镜像。 */
private const val FLING_LEAN_DEGREES = 3.5f
