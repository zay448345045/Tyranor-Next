package com.tyranor.next.ui.common.motion

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 取景和大图查看共用输入识别。返回 null 将这一整段手势留给外层（如横向 Pager）。 */
internal suspend fun <T : Any> PointerInputScope.detectImageTransform(
    claim: (Size, Offset, Boolean) -> T?,
    onStart: () -> Unit,
    onChange: (T, Size, Offset, Offset, Float) -> Unit,
    onEnd: (T, released: Boolean) -> Unit,
) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var mode: T? = null
        var totalPan = Offset.Zero
        var released = false
        try {
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.any { it.isConsumed }) break
                val pressed = event.changes.count { it.pressed }
                if (pressed == 0) {
                    released = true
                    break
                }
                val viewport = Size(size.width.toFloat(), size.height.toFloat())
                if (viewport.isEmpty()) break
                val zoom = event.calculateZoom()
                val pan = event.calculatePan()
                if (mode == null) {
                    totalPan += pan
                    val pinching = pressed > 1
                    if (!pinching && totalPan.getDistance() <= viewConfiguration.touchSlop) continue
                    mode = claim(viewport, totalPan, pinching) ?: break
                    onStart()
                }
                if (pan != Offset.Zero || zoom != 1f) {
                    onChange(mode, viewport, event.calculateCentroid(useCurrent = false), pan, zoom)
                }
                event.changes.forEach { if (it.positionChanged() || !it.previousPressed) it.consume() }
            }
        } finally {
            mode?.let { onEnd(it, released) }
        }
    }
}

/** 拖动直接提交显示值，松手或双击只启动一条可打断的弹簧。 */
internal class ImageTransformSettle<T>(
    initial: T,
    private val scope: CoroutineScope,
    private val interpolate: (T, T, Float) -> T,
) {
    var displayed by mutableStateOf(initial)
        private set
    private var job: Job? = null

    fun interrupt() {
        job?.cancel()
    }

    fun follow(value: T) {
        displayed = value
    }

    fun settle(target: T) {
        interrupt()
        val from = displayed
        if (from == target) return
        job = scope.launch {
            animate(0f, 1f, animationSpec = MotionTokens.releaseCalm(0.001f)) { fraction, _ ->
                displayed = interpolate(from, target, fraction)
            }
            displayed = target
        }
    }
}

/** 缩放前后固定焦点的屏幕坐标，再加上双指质心或单指的平移。 */
internal fun zoomAround(imageOrigin: Offset, focus: Offset, pan: Offset, zoomRatio: Float): Offset =
    focus + (imageOrigin - focus) * zoomRatio + pan
