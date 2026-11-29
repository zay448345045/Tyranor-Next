package com.tyranor.next.ui.common

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.tyranor.next.R
import com.tyranor.next.core.i18n.AppLocaleController
import com.tyranor.next.theme.CoverCropBackground
import com.tyranor.next.theme.CoverCropForeground
import com.tyranor.next.ui.common.motion.ImageTransformSettle
import com.tyranor.next.ui.common.motion.PagerTickHaptics
import com.tyranor.next.ui.common.motion.breathing
import com.tyranor.next.ui.common.motion.detectImageTransform
import com.tyranor.next.ui.common.motion.pressSquish
import com.tyranor.next.ui.common.motion.rememberPagerSnapFling
import com.tyranor.next.ui.common.motion.zoomAround
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope

internal class ImageViewerPage(
    val image: ImageBitmap?,
    val sourceSize: Size,
    val placeholder: (@Composable (Size) -> Unit)? = null,
)

@Composable
internal fun rememberImageViewerPager(initialPage: Int, pageCount: Int): PagerState =
    rememberPagerState(initialPage = imageViewerPageIndex(initialPage, pageCount)) { pageCount }

@Composable
internal fun ImageViewer(
    pager: PagerState,
    active: Boolean,
    onClose: (Int) -> Unit,
    badge: (@Composable (Modifier) -> Unit)? = null,
    backHandler: @Composable (() -> Unit) -> Unit = { BackHandler(onBack = it) },
    @StringRes loadingText: Int = R.string.common_loading,
    placeholder: @Composable (Size) -> Unit = {
        Text(
            stringResource(loadingText),
            style = MaterialTheme.typography.bodyMedium,
            color = CoverCropForeground,
            modifier = Modifier.breathing(),
        )
    },
    page: @Composable (Int) -> ImageViewerPage,
) {
    val latestClose by rememberUpdatedState(onClose)
    val dismiss: () -> Unit = {
        if (active) latestClose(imageViewerPageIndex(pager.settledPage, pager.pageCount))
    }
    val latestDismiss by rememberUpdatedState(dismiss)
    val scope = rememberCoroutineScope()
    val dismissMotion = remember(scope) { ImageTransformSettle(0f, scope, ::interpolate) }
    val threshold = with(LocalDensity.current) { 120.dp.toPx() }
    ImageViewerSystemBars()
    backHandler(dismiss)
    val title = stringResource(R.string.game_book_share_viewer_open)
    Column(
        Modifier
            .fillMaxSize()
            .drawBehind { drawRect(CoverCropBackground, alpha = dismissAlpha(dismissMotion.displayed, threshold)) }
            .semantics { paneTitle = title }
            .pointerInput(active) {
                if (active) {
                    detectTapGestures { latestDismiss() }
                } else {
                    // 退场帧仍由覆盖层命中。
                    awaitPointerEventScope { while (true) awaitPointerEvent() }
                }
            }
            .safeDrawingPadding(),
    ) {
        Box(
            Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp)
                .graphicsLayer { alpha = dismissAlpha(dismissMotion.displayed, threshold) },
        ) {
            badge?.invoke(Modifier.align(Alignment.CenterStart))
            if (pager.pageCount > 1) {
                Text(
                    text = stringResource(R.string.game_book_share_viewer_page, pager.settledPage + 1, pager.pageCount),
                    color = CoverCropForeground,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            Image(
                painter = painterResource(R.drawable.ic_share_preview_close),
                contentDescription = stringResource(R.string.game_book_share_viewer_close),
                colorFilter = ColorFilter.tint(CoverCropForeground),
                modifier = Modifier.align(Alignment.CenterEnd)
                    .pressSquish(enabled = active)
                    .size(48.dp)
                    .clickable(enabled = active, interactionSource = null, indication = null, role = Role.Button, onClick = dismiss)
                    .padding(12.dp),
            )
        }
        PagerTickHaptics(pager)
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxWidth().weight(1f),
            flingBehavior = rememberPagerSnapFling(pager),
            userScrollEnabled = active && pager.pageCount > 1,
        ) { index ->
            val source = page(index)
            ImageViewerContent(
                image = source.image,
                sourceSize = source.sourceSize,
                placeholder = source.placeholder ?: placeholder,
                active = active,
                hasMultiplePages = pager.pageCount > 1,
                canTransform = { pager.settledPage == index && !pager.isScrollInProgress },
                dismissMotion = dismissMotion,
                threshold = threshold,
                onClose = dismiss,
            )
        }
    }
}

@Composable
private fun ImageViewerContent(
    image: ImageBitmap?,
    sourceSize: Size,
    placeholder: @Composable (Size) -> Unit,
    active: Boolean,
    hasMultiplePages: Boolean,
    canTransform: () -> Boolean,
    dismissMotion: ImageTransformSettle<Float>,
    threshold: Float,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val geometry = remember(viewport, sourceSize) {
        ImageViewerGeometry(
            Size(viewport.width.toFloat(), viewport.height.toFloat()),
            sourceSize,
        )
    }
    val interaction = remember(geometry, scope) { ImageViewerInteraction(geometry, scope) }
    val latestCanTransform by rememberUpdatedState(canTransform)
    val latestClose by rememberUpdatedState(onClose)
    Box(
        Modifier.fillMaxSize().clipToBounds().onSizeChanged { viewport = it }
            .pointerInput(interaction, active) {
                if (active) {
                    detectTapGestures(
                        onTap = { tap ->
                            val frame = interaction.displayed
                            if (latestCanTransform() && (frame.zoom <= 1f || !geometry.bounds(frame).contains(tap))) latestClose()
                        },
                        onDoubleTap = { tap ->
                            if (latestCanTransform()) {
                                if (geometry.bounds(interaction.displayed).contains(tap)) interaction.doubleTap(tap) else latestClose()
                            }
                        },
                    )
                }
            }
            .pointerInput(interaction, active, threshold) {
                if (active) {
                    detectImageTransform(
                        claim = { _, pan, pinch ->
                            if (latestCanTransform()) {
                                geometry.gesture(interaction.displayed, pan, pinch, hasMultiplePages)
                            } else null
                        },
                        onStart = {
                            interaction.begin()
                            dismissMotion.interrupt()
                        },
                        onChange = { gesture, _, pivot, pan, zoom ->
                            when (gesture) {
                                ViewerGesture.Image -> interaction.drag(pivot, pan, zoom)
                                ViewerGesture.Dismiss -> dismissMotion.follow((dismissMotion.displayed + pan.y).coerceAtLeast(0f))
                                ViewerGesture.Ignore -> Unit
                            }
                        },
                        onEnd = { gesture, released ->
                            if (gesture == ViewerGesture.Dismiss && released && imageViewerShouldDismiss(dismissMotion.displayed, threshold)) {
                                latestClose()
                            } else {
                                dismissMotion.settle(0f)
                                interaction.settle()
                            }
                        },
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (image == null) {
            placeholder(sourceSize)
        } else {
            Spacer(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val drag = dismissMotion.displayed
                        val scale = 1f - dismissProgress(drag, threshold) * 0.16f
                        scaleX = scale
                        scaleY = scale
                        translationY = drag
                        alpha = dismissAlpha(drag, threshold)
                    }
                    .drawBehind {
                        geometry.withBounds(interaction.displayed) { left, top, right, bottom ->
                            val width = right - left
                            val height = bottom - top
                            if (width > 0f && height > 0f) {
                                val scale = minOf(width / image.width, height / image.height)
                                withTransform({
                                    translate(
                                        left + width / 2f - image.width * scale / 2f,
                                        top + height / 2f - image.height * scale / 2f,
                                    )
                                    scale(scale, scale, Offset.Zero)
                                }) {
                                    drawImage(image)
                                }
                            }
                        }
                    },
            )
        }
    }
}

internal data class ImageViewerTransform(val zoom: Float, val offset: Offset)

internal enum class ViewerGesture { Image, Dismiss, Ignore }

internal class ImageViewerGeometry(private val viewport: Size, image: Size) {
    private val widthScale = viewport.width / image.width
    private val isLong = image.height * widthScale > viewport.height * 1.35f
    val fitScale = if (isLong) widthScale else minOf(widthScale, viewport.height / image.height)
    private val fitted = Offset(image.width * fitScale, image.height * fitScale)
    private val center = Offset(viewport.width / 2f, viewport.height / 2f)
    val initial = ImageViewerTransform(1f, Offset(0f, if (isLong) limits(1f).y else 0f))

    fun bounds(frame: ImageViewerTransform): Rect = withBounds(frame, ::Rect)

    inline fun <T> withBounds(frame: ImageViewerTransform, block: (Float, Float, Float, Float) -> T): T {
        val imageCenter = center + frame.offset
        val half = fitted * (frame.zoom / 2f)
        return block(imageCenter.x - half.x, imageCenter.y - half.y, imageCenter.x + half.x, imageCenter.y + half.y)
    }

    private fun limits(zoom: Float): Offset {
        val excess = fitted * zoom - Offset(viewport.width, viewport.height)
        return Offset(excess.x.coerceAtLeast(0f) / 2f, excess.y.coerceAtLeast(0f) / 2f)
    }

    fun clamp(frame: ImageViewerTransform): ImageViewerTransform {
        val limit = limits(frame.zoom)
        val offset = Offset(clampAxis(frame.offset.x, limit.x), clampAxis(frame.offset.y, limit.y))
        return if (offset == frame.offset) frame else frame.copy(offset = offset)
    }

    fun transform(frame: ImageViewerTransform, pivot: Offset, pan: Offset, zoomBy: Float): ImageViewerTransform {
        val zoom = (frame.zoom * zoomBy).coerceIn(1f, 4f)
        return ImageViewerTransform(zoom, zoomAround(frame.offset, pivot - center, pan, zoom / frame.zoom))
    }

    fun doubleTap(frame: ImageViewerTransform, tap: Offset): ImageViewerTransform {
        val zoom = if (frame.zoom <= 1f) 2.5f else 1f
        return clamp(transform(frame, tap, Offset.Zero, zoom / frame.zoom))
    }

    fun gesture(frame: ImageViewerTransform, pan: Offset, pinching: Boolean, hasMultiplePages: Boolean): ViewerGesture? = when {
        pinching || frame.zoom > 1f -> ViewerGesture.Image
        abs(pan.x) >= abs(pan.y) -> if (hasMultiplePages) null else ViewerGesture.Ignore
        pan.y > 0f && frame.offset.y >= limits(1f).y - 1f -> ViewerGesture.Dismiss
        isLong -> ViewerGesture.Image
        // 消费无动作的滑动，防止手指抬起时被识别为关闭所用的单击。
        else -> ViewerGesture.Ignore
    }
}

private class ImageViewerInteraction(private val geometry: ImageViewerGeometry, scope: CoroutineScope) {
    private val motion = ImageTransformSettle(geometry.initial, scope) { from, to, fraction ->
        ImageViewerTransform(
            interpolate(from.zoom, to.zoom, fraction),
            from.offset + (to.offset - from.offset) * fraction,
        )
    }
    private var settled = geometry.initial
    val displayed get() = motion.displayed

    fun begin() = motion.interrupt()

    fun drag(pivot: Offset, pan: Offset, zoom: Float) {
        val requested = geometry.transform(displayed, pivot, pan, zoom)
        settled = geometry.clamp(requested)
        val overflow = requested.offset - settled.offset
        val offset = settled.offset + Offset(
            (overflow.x * 0.35f).coerceIn(-24f, 24f),
            (overflow.y * 0.35f).coerceIn(-24f, 24f),
        )
        motion.follow(if (offset == settled.offset) settled else settled.copy(offset = offset))
    }

    fun doubleTap(tap: Offset) {
        settled = geometry.doubleTap(displayed, tap)
        settle()
    }

    fun settle() = motion.settle(settled)
}

internal fun imageViewerPageIndex(index: Int, pageCount: Int): Int = index.coerceIn(0, pageCount - 1)

internal fun imageViewerShouldDismiss(distance: Float, threshold: Float): Boolean = distance >= threshold

private fun dismissProgress(distance: Float, threshold: Float): Float = (distance / threshold).coerceIn(0f, 1f)

private fun dismissAlpha(distance: Float, threshold: Float): Float = 1f - dismissProgress(distance, threshold) * 0.65f

private fun interpolate(from: Float, to: Float, fraction: Float): Float = from + (to - from) * fraction

private fun clampAxis(value: Float, limit: Float): Float = if (limit == 0f) 0f else value.coerceIn(-limit, limit)

/** 深色浮层显示期间保持浅色系统栏图标（含横竖屏切换），离开组合时恢复宿主窗口原设置。 */
@Composable
internal fun ImageViewerSystemBars() {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window
        ?: AppLocaleController.findActivity(view.context)?.window
    DisposableEffect(window, view) {
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        val lightStatus = bars?.isAppearanceLightStatusBars == true
        val lightNavigation = bars?.isAppearanceLightNavigationBars == true
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
        onDispose {
            bars?.isAppearanceLightStatusBars = lightStatus
            bars?.isAppearanceLightNavigationBars = lightNavigation
        }
    }
    SideEffect {
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
    }
}
