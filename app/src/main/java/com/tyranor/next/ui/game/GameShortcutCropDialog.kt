package com.tyranor.next.ui.game

import com.tyranor.next.ui.common.DialogActionButtons
import com.tyranor.next.ui.common.limitDialogActionsHeight
import com.tyranor.next.ui.common.DialogActionRole
import com.tyranor.next.ui.common.DialogActionButton
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tyranor.next.R
import com.tyranor.next.core.game.shortcut.CropDestination
import com.tyranor.next.core.game.shortcut.CropImageMetrics
import com.tyranor.next.core.game.shortcut.CropTransform
import com.tyranor.next.core.game.shortcut.applyCropGesture
import com.tyranor.next.core.game.shortcut.cropRenderRect
import com.tyranor.next.core.game.shortcut.deleteShortcutCropBitmap
import com.tyranor.next.core.game.shortcut.decodeCropBitmap
import com.tyranor.next.core.game.shortcut.constrainCropTransform
import com.tyranor.next.core.game.shortcut.releaseBackgroundImage
import com.tyranor.next.core.game.shortcut.writeCropBitmap
import com.tyranor.next.theme.AppThemeColors
import com.tyranor.next.theme.GlassPanel
import com.tyranor.next.theme.MilkGlassPanelBackground
import com.tyranor.next.theme.NavWhite
import com.tyranor.next.theme.SecondaryTextColor
import com.tyranor.next.theme.TextColor
import com.tyranor.next.theme.glassBorder
import com.tyranor.next.theme.AppComponentShape
import com.tyranor.next.ui.common.AppAlertDialog
import com.tyranor.next.ui.common.LocalAppDialogHost
import com.tyranor.next.ui.common.privacy.DismissOnAppLockEffect
import java.util.concurrent.atomic.AtomicReference
import com.tyranor.next.ui.common.motion.BlurCrossfade
import com.tyranor.next.ui.common.motion.ExpandVisibility
import com.tyranor.next.ui.common.notice.NoticeHost
import com.tyranor.next.ui.common.motion.ProvideEntrance
import com.tyranor.next.ui.common.motion.bounceOnChange
import com.tyranor.next.ui.common.motion.breathing
import com.tyranor.next.ui.common.motion.shakeOnTrigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import com.tyranor.next.ui.common.motion.DelayedProgress

/** Displays the square crop editor used to prepare a launcher shortcut icon. */
@Composable
internal fun GameShortcutCropDialog(
    imageUri: Uri,
    onDismiss: () -> Unit,
    onPickImage: () -> Unit,
    onConfirm: (Uri) -> Unit,
) {
    ImageCropDialog(imageUri, onDismiss, onPickImage, onConfirm, CropDestination.Shortcut, aspectRatio = 1f)
}

@Composable
internal fun BackgroundImageCropDialog(
    imageUri: Uri,
    cropBoth: Boolean,
    landscapeStep: Boolean,
    onCropBothChange: ((Boolean) -> Unit)?,
    onDismiss: () -> Unit,
    onPickImage: (() -> Unit)?,
    onConfirm: (Uri) -> Unit,
) {
    val window = LocalWindowInfo.current.containerSize
    val windowAspect = window.width.coerceAtLeast(1).toFloat() / window.height.coerceAtLeast(1)
    val aspectRatio = when {
        !cropBoth -> windowAspect
        landscapeStep -> maxOf(windowAspect, 1f / windowAspect)
        else -> minOf(windowAspect, 1f / windowAspect)
    }
    val title = when {
        !cropBoth -> R.string.settings_background_image_crop_title
        landscapeStep -> R.string.settings_background_image_crop_landscape
        else -> R.string.settings_background_image_crop_portrait
    }
    val cropBothOption: (@Composable (Boolean) -> Unit)? = onCropBothChange?.let { onToggle ->
        { enabled ->
            Row(
                modifier = Modifier.fillMaxWidth()
                    .toggleable(value = cropBoth, enabled = enabled, role = Role.Checkbox, onValueChange = onToggle),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = cropBoth, onCheckedChange = null, enabled = enabled)
                Text(
                    stringResource(R.string.settings_background_image_crop_both),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                )
            }
        }
    }
    ImageCropDialog(
        imageUri = imageUri,
        onDismiss = onDismiss,
        onPickImage = onPickImage,
        onConfirm = onConfirm,
        destination = CropDestination.Background,
        aspectRatio = aspectRatio,
        title = title,
        confirmLabel = if (cropBoth && !landscapeStep) R.string.settings_background_image_crop_next else R.string.common_confirm,
        options = cropBothOption,
    )
}

@Composable
private fun ImageCropDialog(
    imageUri: Uri,
    onDismiss: () -> Unit,
    onPickImage: (() -> Unit)?,
    onConfirm: (Uri) -> Unit,
    destination: CropDestination,
    aspectRatio: Float,
    title: Int = R.string.game_desktop_shortcut_crop_title,
    confirmLabel: Int = R.string.common_confirm,
    options: (@Composable (enabled: Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loadState by remember(imageUri) { mutableStateOf<CropImageLoadState>(CropImageLoadState.Loading) }
    var viewport by remember(imageUri, aspectRatio) { mutableStateOf(IntSize.Zero) }
    // Save zoom relative to fit and pan in viewport units, never old-window pixels or the bitmap.
    var framing by rememberSaveable(imageUri, stateSaver = CropFramingSaver) { mutableStateOf(CropTransform()) }
    var confirming by remember(imageUri) { mutableStateOf(false) }
    var cropFailed by remember(imageUri) { mutableStateOf(false) }
    // 导出失败计数：每失败一次错误提示抖一下
    var cropFailCount by remember(imageUri) { mutableIntStateOf(0) }
    LaunchedEffect(imageUri) {
        loadState = CropImageLoadState.Loading
        loadState = withContext(Dispatchers.IO) {
            decodeCropBitmap(context.applicationContext, imageUri)
                ?.let { CropImageLoadState.Ready(it) }
                ?: CropImageLoadState.Failed
        }
    }

    val bitmap = (loadState as? CropImageLoadState.Ready)?.bitmap
    val metrics = remember(bitmap, viewport) {
        CropImageMetrics(
            viewportWidth = viewport.width.toFloat(),
            viewportHeight = viewport.height.toFloat(),
            imageWidth = bitmap?.width?.toFloat() ?: 0f,
            imageHeight = bitmap?.height?.toFloat() ?: 0f,
        )
    }
    val transform = constrainCropTransform(
        CropTransform(framing.scale * metrics.minimumScale, framing.offsetX * metrics.viewportWidth, framing.offsetY * metrics.viewportHeight),
        metrics,
    )
    val updateViewport: (IntSize) -> Unit = { viewport = it }
    val updateTransform: (CropTransform) -> Unit = {
        if (metrics.isValid) framing = CropTransform(
            it.scale / metrics.minimumScale, it.offsetX / metrics.viewportWidth, it.offsetY / metrics.viewportHeight,
        )
    }
    /** Exports the current bounded crop off the main thread and returns it to the caller. */
    fun confirmCrop(onCropped: suspend (Uri, markHandedOff: () -> Unit) -> Unit) {
        val currentBitmap = bitmap ?: return
        if (!metrics.isValid || confirming) return
        confirming = true
        cropFailed = false
        val current = transform
        scope.launch {
            val createdUri = AtomicReference<Uri?>(null)
            var handedOff = false
            try {
                val croppedUri = withContext(Dispatchers.IO) {
                    writeCropBitmap(context.applicationContext, currentBitmap, current, metrics, destination, imageUri)
                        ?.also { createdUri.set(it) }
                }
                if (croppedUri == null) {
                    cropFailed = true
                    cropFailCount++
                } else {
                    onCropped(croppedUri) { handedOff = true }
                }
            } finally {
                confirming = false
                if (!handedOff) {
                    createdUri.get()?.let { stale ->
                        withContext(NonCancellable + Dispatchers.IO) {
                            when (destination) {
                                CropDestination.Shortcut -> deleteShortcutCropBitmap(context, stale)
                                CropDestination.Background -> releaseBackgroundImage(context, stale)
                            }
                        }
                    }
                }
            }
        }
    }

    val isBackground = destination == CropDestination.Background
    if (isBackground || LocalAppDialogHost.current != null) {
        val exitHandle = rememberGameDialogExitHandle()
        AppAlertDialog(
            onDismissRequest = onDismiss,
            dismissEnabledNow = { !confirming },
            title = { Text(stringResource(title), style = MaterialTheme.typography.titleMedium) },
            text = {
                exitHandle.capture()
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    options?.invoke(!confirming)
                    CropDialogContent(
                        loadState, metrics, transform, cropFailed, cropFailCount, updateViewport, updateTransform,
                        Modifier.weight(1f, fill = false).align(Alignment.CenterHorizontally).aspectRatio(aspectRatio),
                        aspectRatio = aspectRatio,
                    )
                }
            },
            actions = cropDialogActions(
                confirming = confirming,
                closing = false,
                canConfirm = loadState is CropImageLoadState.Ready && metrics.isValid,
                onPickImage = onPickImage,
                confirmLabel = confirmLabel,
                onDismiss = { if (!confirming) exitHandle.closeThen(onDismiss) },
                onConfirm = {
                    confirmCrop { croppedUri, markHandedOff ->
                        val delivered = CompletableDeferred<Unit>()
                        exitHandle.closeThen {
                            if (delivered.isActive) {
                                onConfirm(croppedUri)
                                markHandedOff()
                                delivered.complete(Unit)
                            }
                        }
                        try {
                            delivered.await()
                        } finally {
                            delivered.cancel()
                        }
                    }
                },
            ),
        )
        return
    }

    val overlay = rememberGameOverlayMotion(GameOverlay.ShortcutCrop)
    fun dismiss() {
        if (!confirming) overlay.dismiss(onDismiss)
    }

    Dialog(
        onDismissRequest = ::dismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !confirming && !overlay.isClosing,
            dismissOnClickOutside = !confirming && !overlay.isClosing,
        ),
    ) {
        overlay.BindWindow()
        // 独立 Window 层级在锁门之上：锁定后立即强制收起，不等待裁剪 / 导出结束
        DismissOnAppLockEffect { overlay.dismissImmediately(onDismiss) }
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            // Keep a wide landscape phone on its existing resting layout.
            val tablet = LocalConfiguration.current.smallestScreenWidthDp >= 600
            val dismissFromMargin by rememberUpdatedState { dismiss() }
            if (tablet) {
                Box(Modifier.matchParentSize().pointerInput(Unit) {
                    detectTapGestures { dismissFromMargin() }
                })
            }
            CropDialogCard(
                tablet = tablet,
                modifier = Modifier
                    .then(if (tablet) Modifier.safeDrawingPadding() else Modifier)
                    .padding(horizontal = 12.dp, vertical = 18.dp)
                    .then(overlay.panel(Modifier)),
                panelDim = overlay.panelDim(Modifier),
                loadState = loadState,
                metrics = metrics,
                transform = transform,
                confirming = confirming,
                closing = overlay.isClosing,
                cropFailed = cropFailed,
                cropFailCount = cropFailCount,
                onViewportSizeChanged = updateViewport,
                onTransform = updateTransform,
                onPickImage = { if (!confirming && !overlay.isClosing) onPickImage?.invoke() },
                onDismiss = ::dismiss,
                onConfirm = {
                    if (!overlay.isClosing) confirmCrop { croppedUri, markHandedOff ->
                        overlay.finishCropExport()
                        onConfirm(croppedUri)
                        markHandedOff()
                    }
                },
            )
            NoticeHost(Modifier.matchParentSize())
        }
    }
}

private val CropFramingSaver = listSaver<CropTransform, Float>(
    save = { listOf(it.scale, it.offsetX, it.offsetY) },
    restore = { CropTransform(it[0], it[1], it[2]) },
)

// 扣除两处间距后，为预览和滚动按钮各留 64dp。极短窗口按三等份降级。
private fun Modifier.limitCropHeaderHeight(): Modifier = layout { measurable, constraints ->
    val bounds = if (constraints.hasBoundedHeight) {
        val available = (constraints.maxHeight - 2 * 10.dp.roundToPx()).coerceAtLeast(0)
        val reserve = minOf(64.dp.roundToPx(), available / 3)
        constraints.copy(maxHeight = (available - 2 * reserve).coerceAtLeast(constraints.minHeight))
    } else constraints
    val header = measurable.measure(bounds)
    layout(header.width, header.height) { header.placeRelative(0, 0) }
}

/** Renders the crop card while keeping the stateful dialog shell small. */
@Composable
private fun CropDialogCard(
    tablet: Boolean,
    loadState: CropImageLoadState,
    metrics: CropImageMetrics,
    transform: CropTransform,
    confirming: Boolean,
    closing: Boolean,
    cropFailed: Boolean,
    cropFailCount: Int,
    onViewportSizeChanged: (IntSize) -> Unit,
    onTransform: (CropTransform) -> Unit,
    onPickImage: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    panelDim: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .then(if (tablet) Modifier.widthIn(max = 420.dp) else Modifier)
            .fillMaxWidth()
            .imePadding()
            .then(panelDim)
            .then(if (tablet) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier)
            .glassBorder(),
        colors = CardDefaults.cardColors(
            // 玻璃风格用高不透明度面板保证浮层内文字可读
            containerColor = when {
                AppThemeColors.isGlass -> GlassPanel
                AppThemeColors.isMilkGlass -> Color.Transparent
                else -> NavWhite
            },
            contentColor = TextColor,
        ),
        shape = AppComponentShape,
    ) {
        Box(Modifier.fillMaxWidth().clip(AppComponentShape)) {
            if (AppThemeColors.isMilkGlass) {
                MilkGlassPanelBackground(Modifier.matchParentSize())
            }
            // 卡片内部编排：标题 → 说明 → 裁剪区 → 按钮依次升起（与统一弹窗同一节拍）
            ProvideEntrance {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 标题与提示独立滚动，避免大字号挤占预览和操作区。
                Column(
                    modifier = Modifier.fillMaxWidth().limitCropHeaderHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.game_desktop_shortcut_crop_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.enterGamePanel(GameOverlay.ShortcutCrop, GamePanelPart.Title),
                    )
                    CropHint(Modifier.enterGamePanel(GameOverlay.ShortcutCrop, GamePanelPart.Input))
                    CropFailure(cropFailed, cropFailCount)
                }
                CropDialogImage(
                    loadState = loadState,
                    metrics = metrics,
                    transform = transform,
                    onViewportSizeChanged = onViewportSizeChanged,
                    onTransform = onTransform,
                    modifier = Modifier.weight(1f, fill = false)
                        .align(Alignment.CenterHorizontally).aspectRatio(1f)
                        .enterGamePanel(GameOverlay.ShortcutCrop, GamePanelPart.Content),
                    inAppDialog = false,
                    aspectRatio = 1f,
                )
                DialogActionButtons(
                    actions = cropDialogActions(
                        confirming = confirming,
                        closing = closing,
                        canConfirm = loadState is CropImageLoadState.Ready && metrics.isValid,
                        onPickImage = onPickImage,
                        onDismiss = onDismiss,
                        onConfirm = onConfirm,
                    ),
                    modifier = Modifier.limitDialogActionsHeight().enterGamePanel(GameOverlay.ShortcutCrop, GamePanelPart.Actions),
                )
            }
            }
        }
    }
}

@Composable
private fun CropDialogContent(
    loadState: CropImageLoadState,
    metrics: CropImageMetrics,
    transform: CropTransform,
    cropFailed: Boolean,
    cropFailCount: Int,
    onViewportSizeChanged: (IntSize) -> Unit,
    onTransform: (CropTransform) -> Unit,
    imageModifier: Modifier,
    aspectRatio: Float = 1f,
) {
    CropHint(Modifier)
    CropDialogImage(
        loadState = loadState,
        metrics = metrics,
        transform = transform,
        onViewportSizeChanged = onViewportSizeChanged,
        onTransform = onTransform,
        modifier = imageModifier,
        inAppDialog = true,
        aspectRatio = aspectRatio,
    )
    CropFailure(cropFailed, cropFailCount)
}

@Composable
private fun CropHint(modifier: Modifier) {
    Text(
        text = stringResource(R.string.game_desktop_shortcut_crop_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = SecondaryTextColor,
        modifier = modifier,
    )
}

@Composable
private fun CropFailure(cropFailed: Boolean, cropFailCount: Int) {
    ExpandVisibility(cropFailed, modifier = Modifier.shakeOnTrigger(cropFailCount)) {
        Text(
            text = stringResource(R.string.game_desktop_shortcut_crop_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/** Renders loading, failure, or interactive image content for the crop card. */
@Composable
private fun CropDialogImage(
    loadState: CropImageLoadState,
    metrics: CropImageMetrics,
    transform: CropTransform,
    onViewportSizeChanged: (IntSize) -> Unit,
    onTransform: (CropTransform) -> Unit,
    modifier: Modifier = Modifier,
    inAppDialog: Boolean,
    aspectRatio: Float,
) {
    // 加载中 / 失败 / 可编辑 之间模糊替换（按状态类别切换，换图重新加载时才触发）
    BlurCrossfade(loadState, modifier = modifier, contentKey = { it::class }) { state ->
    when (state) {
        CropImageLoadState.Loading -> Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(aspectRatio),
            contentAlignment = Alignment.Center,
        ) {
            DelayedProgress { CircularProgressIndicator() }
        }

        CropImageLoadState.Failed -> Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(aspectRatio),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.game_desktop_shortcut_crop_image_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }

        is CropImageLoadState.Ready -> CropPreview(
            bitmap = state.bitmap,
            metrics = metrics,
            transform = transform,
            onViewportSizeChanged = onViewportSizeChanged,
            onTransform = onTransform,
            inAppDialog = inAppDialog,
            aspectRatio = aspectRatio,
        )
    }
    }
}

/** Provides the same actions for the window and book hosts. */
@Composable
private fun cropDialogActions(
    confirming: Boolean,
    closing: Boolean,
    canConfirm: Boolean,
    onPickImage: (() -> Unit)?,
    confirmLabel: Int = R.string.common_confirm,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
): List<DialogActionButton> {
    val interactive = !confirming && !closing
    return buildList {
        add(
            DialogActionButton(
                text = stringResource(if (confirming) R.string.common_loading else confirmLabel),
                role = DialogActionRole.Primary,
                enabled = canConfirm && interactive,
                modifier = Modifier.bounceOnChange(canConfirm, depth = 0.12f).breathing(active = confirming),
                animateLabel = true,
                onClick = onConfirm,
            ),
        )
        if (onPickImage != null) {
            add(
                DialogActionButton(
                    text = stringResource(R.string.game_desktop_shortcut_crop_choose_image),
                    role = DialogActionRole.Secondary,
                    enabled = interactive,
                    onClick = onPickImage,
                ),
            )
        }
        add(
            DialogActionButton(
                text = stringResource(R.string.common_cancel),
                role = DialogActionRole.Cancel,
                enabled = interactive,
                closeBeforeClick = false,
                onClick = onDismiss,
            ),
        )
    }
}

private sealed interface CropImageLoadState {
    data object Loading : CropImageLoadState
    data object Failed : CropImageLoadState
    data class Ready(val bitmap: Bitmap) : CropImageLoadState
}

/** Draws the image and crop frame using the same bounded rectangle as export. */
@Composable
private fun CropPreview(
    bitmap: Bitmap,
    metrics: CropImageMetrics,
    transform: CropTransform,
    onViewportSizeChanged: (IntSize) -> Unit,
    onTransform: (CropTransform) -> Unit,
    inAppDialog: Boolean,
    aspectRatio: Float,
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val currentTransform by rememberUpdatedState(transform)
    val renderRect = cropRenderRect(currentTransform, metrics)
    val guides = rememberCropGuides()
    Canvas(
        modifier = Modifier
            .testTag("shortcutCropPreview")
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .clip(AppComponentShape)
            .background(Color.Black)
            .onSizeChanged(onViewportSizeChanged)
            .then(guides.observe(Modifier))
            .then(if (inAppDialog) Modifier.reserveCropPreviewDrag() else Modifier)
            .pointerInput(bitmap, metrics) {
                // MOVE events can arrive in a batch before the next composition. Accumulate
                // each delta here; the last rendered transform may be several events behind.
                var gestureTransform = currentTransform
                detectTransformGestures { centroid, pan, zoom, _ ->
                    gestureTransform = applyCropGesture(
                        transform = gestureTransform,
                        metrics = metrics,
                        centroidX = centroid.x,
                        centroidY = centroid.y,
                        panX = pan.x,
                        panY = pan.y,
                        zoom = zoom,
                    )
                    onTransform(gestureTransform)
                }
            },
    ) {
        if (size.width <= 0f || size.height <= 0f || renderRect == null) return@Canvas
        val destinationWidth = ceil(renderRect.width).toInt().coerceAtLeast(size.width.toInt())
        val destinationHeight = ceil(renderRect.height).toInt().coerceAtLeast(size.height.toInt())
        drawImage(
            image = imageBitmap,
            dstOffset = androidx.compose.ui.unit.IntOffset(
                floor(renderRect.left).toInt(),
                floor(renderRect.top).toInt(),
            ),
            dstSize = androidx.compose.ui.unit.IntSize(destinationWidth, destinationHeight),
        )
        with(guides) { drawThirds() }
        drawRect(
            color = Color.White.copy(alpha = 0.92f),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Square),
        )
    }
}

private fun Modifier.reserveCropPreviewDrag(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        do {
            val event = awaitPointerEvent()
            event.changes.forEach { change -> if (change.positionChanged()) change.consume() }
        } while (event.changes.any { it.pressed })
    }
}
