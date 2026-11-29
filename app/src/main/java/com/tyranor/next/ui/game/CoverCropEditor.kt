package com.tyranor.next.ui.game

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tyranor.next.R
import com.tyranor.next.core.game.notes.CoverFrame
import com.tyranor.next.theme.CoverCropBackground
import com.tyranor.next.theme.CoverCropForeground
import com.tyranor.next.theme.CoverCropScrim
import com.tyranor.next.ui.common.ImageViewerSystemBars
import com.tyranor.next.ui.common.NoRippleButton
import com.tyranor.next.ui.common.NoRippleTextButton
import com.tyranor.next.ui.common.motion.ImageTransformSettle
import com.tyranor.next.ui.common.motion.detectImageTransform
import com.tyranor.next.ui.common.motion.zoomAround
import kotlinx.coroutines.CoroutineScope
import kotlin.math.abs

/** 同一个取景在编辑器坐标、封面像素和分享图之间的几何换算。 */
internal class CoverCropGeometry(val imageWidth: Int, val imageHeight: Int, private val aspect: Float) {
    private val base = baseCrop(imageWidth, imageHeight, aspect)
    private val baseWidth = base.first
    private val baseHeight = base.second
    val defaultFrame = defaultCoverFrame(imageWidth, imageHeight, aspect)

    fun aperture(viewport: Size): Rect {
        val scale = minOf(viewport.width / imageWidth, viewport.height / imageHeight)
        // 默认取景偏上时，框也跟着偏上，整张原图仍在视口正中。
        val center = Offset(
            viewport.width / 2f + (defaultFrame.cx - 0.5f) * imageWidth * scale,
            viewport.height / 2f + (defaultFrame.cy - 0.5f) * imageHeight * scale,
        )
        val half = Offset(baseWidth * scale / 2f, baseHeight * scale / 2f)
        return Rect(center - half, center + half)
    }

    fun imageBounds(aperture: Rect, frame: CoverFrame): Rect =
        withImageBounds(aperture, frame, ::Rect)

    inline fun <T> withImageBounds(aperture: Rect, frame: CoverFrame, block: (Float, Float, Float, Float) -> T): T =
        withCropBounds(imageWidth, imageHeight, baseWidth, baseHeight, frame) { left, top, right, bottom ->
            val sx = aperture.width / (right - left)
            val sy = aperture.height / (bottom - top)
            val x = aperture.left - left * sx
            val y = aperture.top - top * sy
            block(x, y, x + imageWidth * sx, y + imageHeight * sy)
        }

    fun clamp(frame: CoverFrame): CoverFrame {
        val zoom = frame.zoom.coerceIn(1f, CoverFrame.MAX_ZOOM)
        val halfWidth = baseWidth / (2f * zoom * imageWidth)
        val halfHeight = baseHeight / (2f * zoom * imageHeight)
        val cx = frame.cx.coerceIn(halfWidth, 1f - halfWidth)
        val cy = frame.cy.coerceIn(halfHeight, 1f - halfHeight)
        return if (zoom == frame.zoom && cx == frame.cx && cy == frame.cy) frame else CoverFrame(zoom, cx, cy)
    }

    fun transform(frame: CoverFrame, aperture: Rect, pivot: Offset, pan: Offset, zoomBy: Float): CoverFrame {
        val zoom = (frame.zoom * zoomBy).coerceIn(1f, CoverFrame.MAX_ZOOM)
        val focalShift = -zoomAround(Offset.Zero, pivot - aperture.center, pan, zoom / frame.zoom)
        return CoverFrame(
            zoom,
            frame.cx + focalShift.x / aperture.width * (baseWidth / (zoom * imageWidth)),
            frame.cy + focalShift.y / aperture.height * (baseHeight / (zoom * imageHeight)),
        )
    }

    fun adjust(frame: CoverFrame, panFraction: Offset, zoomBy: Float): CoverFrame {
        // 无障碍操作按取景框的比例移动，与屏幕尺寸无关。
        val unitAperture = Rect(0f, 0f, 1f, 1f)
        return clamp(transform(frame, unitAperture, unitAperture.center, panFraction, zoomBy))
    }

    fun doubleTap(frame: CoverFrame, aperture: Rect, tap: Offset): CoverFrame {
        val zoom = if (frame.zoom < 1.5f) 2f else 1f
        return clamp(transform(frame, aperture, tap, Offset.Zero, zoom / frame.zoom))
    }

    // 小幅拉伸给边缘留出跟手空间。把可见画面夹在加大后的范围内，框里始终有图。
    fun elastic(requested: CoverFrame, settled: CoverFrame): CoverFrame {
        if (requested === settled) return settled
        val overflow = maxOf(
            abs(requested.cx - settled.cx) * imageWidth / baseWidth,
            abs(requested.cy - settled.cy) * imageHeight / baseHeight,
        ) * settled.zoom
        val zoom = (settled.zoom * (1f + overflow.coerceAtMost(MAX_EDGE_STRETCH))).coerceAtMost(CoverFrame.MAX_ZOOM)
        return clamp(requested.copy(zoom = zoom))
    }

    private companion object {
        const val MAX_EDGE_STRETCH = 0.08f
    }
}

internal class CoverCropSession(val bitmap: Bitmap, val region: CardCoverRegion, val initialFrame: CoverFrame?)

@Composable
internal fun CoverCropEditor(
    session: CoverCropSession,
    active: Boolean,
    onCancel: () -> Unit,
    onDone: (CoverFrame?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val geometry = remember(session) {
        CoverCropGeometry(session.bitmap.width, session.bitmap.height, session.region.width / session.region.height)
    }
    val crop = remember(session, scope) { CoverCropInteraction(geometry, session.initialFrame, scope) }
    val image = remember(session) { session.bitmap.asImageBitmap() }
    val title = stringResource(R.string.game_book_notes_crop_adjust)
    val cropDescription = stringResource(R.string.game_book_notes_crop_area)
    ImageViewerSystemBars()
    BackHandler(enabled = active, onBack = onCancel)

    Column(
        Modifier
            .fillMaxSize()
            .background(CoverCropBackground)
            .semantics { paneTitle = title }
            .pointerInput(Unit) {
                // 标题、按钮间隙和退场期间也截住命中，由子节点处理实际交互。
                awaitPointerEventScope { while (true) awaitPointerEvent() }
            }
            .safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            color = CoverCropForeground,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Spacer(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .clipToBounds()
                .then(if (active) cropAccessibility(crop, cropDescription) else Modifier)
                .pointerInput(crop, active) {
                    if (!active) return@pointerInput
                    detectTapGestures(onDoubleTap = { tap ->
                        if (size.width > 0 && size.height > 0) {
                            crop.doubleTap(geometry.aperture(Size(size.width.toFloat(), size.height.toFloat())), tap)
                        }
                    })
                }
                .pointerInput(crop, active) {
                    if (active) {
                        detectImageTransform(
                            claim = { _, _, _ -> Unit },
                            onStart = crop::begin,
                            onChange = { _, viewport, pivot, pan, zoom ->
                                crop.drag(viewport, pivot, pan, zoom)
                            },
                            onEnd = { _, _ -> crop.settle() },
                        )
                    }
                }
                .drawWithCache {
                    val aperture = geometry.aperture(size)
                    val path = session.region.outline(aperture)
                    val stroke = Stroke(1.dp.toPx())
                    onDrawBehind {
                        if (aperture.width > 0f && aperture.height > 0f) {
                            geometry.withImageBounds(aperture, crop.displayed) { left, top, right, bottom ->
                                withTransform({
                                    translate(left, top)
                                    scale((right - left) / image.width, (bottom - top) / image.height, Offset.Zero)
                                }) {
                                    drawImage(image)
                                }
                            }
                            clipPath(path, ClipOp.Difference) { drawRect(CoverCropScrim) }
                            drawPath(path, CoverCropForeground, style = stroke)
                        }
                    }
                },
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NoRippleTextButton(
                text = stringResource(R.string.game_book_notes_crop_reset),
                enabled = active,
                contentColor = CoverCropForeground,
                onClick = crop::reset,
            )
            NoRippleTextButton(
                text = stringResource(R.string.game_book_notes_crop_cancel),
                enabled = active,
                contentColor = CoverCropForeground,
                onClick = onCancel,
            )
            NoRippleButton(
                text = stringResource(R.string.game_book_notes_crop_done),
                enabled = active,
                onClick = { onDone(crop.result) },
            )
        }
    }
}

@Composable
private fun cropAccessibility(crop: CoverCropInteraction, label: String): Modifier {
    val zoomIn = stringResource(R.string.game_book_notes_crop_zoom_in)
    val zoomOut = stringResource(R.string.game_book_notes_crop_zoom_out)
    val left = stringResource(R.string.game_book_notes_crop_move_left)
    val right = stringResource(R.string.game_book_notes_crop_move_right)
    val up = stringResource(R.string.game_book_notes_crop_move_up)
    val down = stringResource(R.string.game_book_notes_crop_move_down)
    val step = 0.12f
    val zoomStep = 1.25f
    return Modifier
        .semantics {
            contentDescription = label
            customActions = listOf(
                CustomAccessibilityAction(zoomIn) { crop.adjust(zoomBy = zoomStep) },
                CustomAccessibilityAction(zoomOut) { crop.adjust(zoomBy = 1f / zoomStep) },
                CustomAccessibilityAction(left) { crop.adjust(panFraction = Offset(-step, 0f)) },
                CustomAccessibilityAction(right) { crop.adjust(panFraction = Offset(step, 0f)) },
                CustomAccessibilityAction(up) { crop.adjust(panFraction = Offset(0f, -step)) },
                CustomAccessibilityAction(down) { crop.adjust(panFraction = Offset(0f, step)) },
            )
        }
        .onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (event.key) {
                Key.DirectionLeft -> crop.adjust(panFraction = Offset(-step, 0f))
                Key.DirectionRight -> crop.adjust(panFraction = Offset(step, 0f))
                Key.DirectionUp -> crop.adjust(panFraction = Offset(0f, -step))
                Key.DirectionDown -> crop.adjust(panFraction = Offset(0f, step))
                Key.Plus, Key.Equals, Key.NumPadAdd -> crop.adjust(zoomBy = zoomStep)
                Key.Minus, Key.NumPadSubtract -> crop.adjust(zoomBy = 1f / zoomStep)
                else -> false
            }
        }
        .focusable()
}

private fun CardCoverRegion.outline(rect: Rect): Path = Path().apply {
    when (val type = shape) {
        CardCoverShape.Rectangle -> addRect(rect)
        CardCoverShape.Circle -> addOval(rect)
        is CardCoverShape.Rounded -> {
            val limit = minOf(rect.width, rect.height) / 2f
            val scale = rect.width / width
            val top = CornerRadius((type.topRadius * scale).coerceAtMost(limit))
            val bottom = CornerRadius((type.bottomRadius * scale).coerceAtMost(limit))
            addRoundRect(RoundRect(rect, top, top, bottom, bottom))
        }
    }
}

/** 手势只更新画面参数；手指松开后才启动用于归位的一次弹簧。 */
private class CoverCropInteraction(
    private val geometry: CoverCropGeometry,
    initial: CoverFrame?,
    scope: CoroutineScope,
) {
    private val motion = ImageTransformSettle(initial?.let(geometry::clamp) ?: geometry.defaultFrame, scope) { from, to, fraction ->
        CoverFrame(
            from.zoom + (to.zoom - from.zoom) * fraction,
            from.cx + (to.cx - from.cx) * fraction,
            from.cy + (to.cy - from.cy) * fraction,
        )
    }
    val displayed get() = motion.displayed
    var result = initial
        private set
    private var requested = displayed
    private var dragViewport = Size.Unspecified
    private var dragAperture = Rect.Zero

    fun begin() {
        motion.interrupt()
        requested = displayed
    }

    fun drag(viewport: Size, pivot: Offset, pan: Offset, zoom: Float) {
        if (dragViewport != viewport) {
            dragViewport = viewport
            dragAperture = geometry.aperture(viewport)
        }
        val next = geometry.transform(requested, dragAperture, pivot, pan, zoom)
        val settled = geometry.clamp(next)
        motion.follow(geometry.elastic(next, settled))
        // 只积累这一帧实际显示出的位移，反向拖动时不会先消耗屏幕外的位移。
        val visible = displayed
        requested = if (visible.zoom == settled.zoom) visible else visible.copy(zoom = settled.zoom)
        if (settled != geometry.clamp(result ?: geometry.defaultFrame)) result = settled
    }

    fun settle() = motion.settle(result?.let(geometry::clamp) ?: geometry.defaultFrame)

    fun doubleTap(aperture: Rect, tap: Offset) {
        result = geometry.doubleTap(displayed, aperture, tap)
        settle()
    }

    fun adjust(panFraction: Offset = Offset.Zero, zoomBy: Float = 1f): Boolean {
        val current = result?.let(geometry::clamp) ?: geometry.defaultFrame
        val next = geometry.adjust(current, panFraction, zoomBy)
        if (next == current) return false
        result = next
        settle()
        return true
    }

    fun reset() {
        result = null
        settle()
    }
}
