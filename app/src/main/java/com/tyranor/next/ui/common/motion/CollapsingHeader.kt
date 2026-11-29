package com.tyranor.next.ui.common.motion

import android.animation.ValueAnimator
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 纵向预览与选项列表共用的折叠状态，换内容或更新高度时保留折叠进度。 */
@Stable
class CollapsingHeaderState internal constructor(
    private val scope: CoroutineScope,
    private val expandedPx: State<Float>,
    private val collapsedPx: State<Float>,
) {
    private var progress by mutableFloatStateOf(0f)
    private var settleJob: Job? = null
    private var needsSettle = false
    private val rangePx get() = expandedPx.value - collapsedPx.value

    internal val heightPx get() = expandedPx.value - rangePx * progress
    internal val layoutHeightPx by derivedStateOf(structuralEqualityPolicy()) { heightPx.roundToInt() }
    internal val expandedFraction get() = if (rangePx > 0f) 1f - progress else 1f

    /** 可用于折叠端的点击入口，只有到达或离开这一端才触发重组。 */
    val isCollapsed by derivedStateOf(structuralEqualityPolicy()) { expandedFraction == 0f }

    fun expand() {
        needsSettle = false
        settleTo(0f)
    }

    fun collapse() {
        needsSettle = false
        settleTo(1f)
    }

    internal val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
            if (settleJob?.isActive == true) {
                settleJob?.cancel()
                needsSettle = isBetweenEnds()
            }
            val collapsed = rangePx * progress
            val consumed = collapsingHeaderPreScroll(collapsed, rangePx, available.y)
            return resize(collapsed, consumed)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            val collapsed = rangePx * progress
            return resize(collapsed, collapsingHeaderPostScroll(collapsed, available.y))
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            // 向上松手时预览仍在两端之间，优先交给预览吸附。已到端点时列表照常甩动。
            if (available.y > 0f || !settleDrag(available.y)) return Velocity.Zero
            return Velocity(0f, available.y)
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            // 向下时先由列表使用速度，再用剩余速度为已经拖动过的预览选端点。
            if (!settleDrag(available.y)) return Velocity.Zero
            return Velocity(0f, available.y)
        }
    }

    private fun resize(collapsed: Float, consumedY: Float): Offset {
        if (consumedY == 0f) return Offset.Zero
        progress = ((collapsed - consumedY) / rangePx).coerceIn(0f, 1f)
        needsSettle = isBetweenEnds()
        return Offset(0f, consumedY)
    }

    private fun isBetweenEnds(): Boolean = rangePx > 0f && progress > 0f && progress < 1f

    private fun settleDrag(velocityY: Float): Boolean {
        if (!needsSettle) return false
        needsSettle = false
        if (!isBetweenEnds()) return false
        settleTo(collapsingHeaderSnapTarget(progress, rangePx, velocityY))
        return true
    }

    private fun settleTo(target: Float) {
        settleJob?.cancel()
        if (progress == target || !ValueAnimator.areAnimatorsEnabled()) {
            progress = target
            return
        }
        settleJob = scope.launch {
            animate(progress, target, animationSpec = MotionTokens.reflow(0.001f)) { value, _ ->
                progress = value.coerceIn(0f, 1f)
            }
            progress = target
        }
    }
}

@Composable
fun rememberCollapsingHeaderState(expandedHeight: Dp, collapsedHeight: Dp): CollapsingHeaderState {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val expandedPx = rememberUpdatedState(with(density) { expandedHeight.toPx() })
    val collapsedPx = rememberUpdatedState(with(density) { collapsedHeight.coerceIn(0.dp, expandedHeight).toPx() })
    return remember { CollapsingHeaderState(scope, expandedPx, collapsedPx) }
}

/** 挂在列表的父层，按嵌套滚动顺序分配纵向距离。 */
fun Modifier.collapsingHeaderScroll(state: CollapsingHeaderState?): Modifier =
    if (state == null) this else nestedScroll(state.connection)

/** 在测量阶段读取当前高度，头部内容按得到的实际约束布局。 */
fun Modifier.collapsingHeaderHeight(state: CollapsingHeaderState): Modifier = layout { measurable, constraints ->
    val height = constraints.constrainHeight(state.layoutHeightPx)
    val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(placeable.width, height) { placeable.placeRelative(0, 0) }
}

/** 头部附加内容随展开比例缩短、淡出，完全收起时不再放置。 */
fun Modifier.collapsingHeaderDetails(state: CollapsingHeaderState?): Modifier {
    if (state == null) return this
    return graphicsLayer {
        alpha = state.expandedFraction
        clip = alpha < 1f
    }.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val height = constraints.constrainHeight((placeable.height * state.expandedFraction).roundToInt())
        layout(placeable.width, height) {
            if (height > 0) placeable.placeRelative(0, 0)
        }
    }
}

internal fun collapsingHeaderPreScroll(collapsedPx: Float, rangePx: Float, availableY: Float): Float =
    maxOf(availableY.coerceAtMost(0f), collapsedPx - rangePx)

internal fun collapsingHeaderPostScroll(collapsedPx: Float, availableY: Float): Float =
    minOf(availableY.coerceAtLeast(0f), collapsedPx)

internal fun collapsingHeaderSnapTarget(progress: Float, rangePx: Float, velocityY: Float): Float {
    if (rangePx <= 0f) return 0f
    val projected = progress - velocityY * SNAP_PROJECTION_SECONDS / rangePx
    return if (projected >= 0.5f) 1f else 0f
}

private const val SNAP_PROJECTION_SECONDS = 0.12f
