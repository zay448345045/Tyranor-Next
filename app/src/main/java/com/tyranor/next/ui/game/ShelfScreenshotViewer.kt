package com.tyranor.next.ui.game

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tyranor.next.R
import com.tyranor.next.core.game.guide.GuideImage
import com.tyranor.next.theme.CoverCropForeground
import com.tyranor.next.ui.common.ImageViewer
import com.tyranor.next.ui.common.ImageViewerPage
import com.tyranor.next.ui.common.NoRippleTextButton
import com.tyranor.next.ui.common.imageViewerPageIndex
import com.tyranor.next.ui.common.motion.BlurVisibility
import com.tyranor.next.ui.common.motion.breathing
import com.tyranor.next.ui.common.motion.rememberLastNonNull
import com.tyranor.next.ui.common.rememberImageViewerPager

internal val LocalShelfScreenshotViewer = compositionLocalOf<ShelfScreenshotViewer?> { null }

internal class ShelfScreenshotSession(
    val images: List<GuideImage>,
    start: Int,
    val thumbnail: ImageBitmap?,
    private val onPage: (Int) -> Unit,
) {
    val initialPage = imageViewerPageIndex(start, images.size)
    private var synced = false

    fun syncPage(settledPage: Int) {
        if (synced) return
        synced = true
        onPage(imageViewerPageIndex(settledPage, images.size))
    }
}

/** 挂在书窗口的最上层。借用截图页的返回入口，书合上或翻到另一页时立即卸载。 */
internal class ShelfScreenshotViewer {
    private class Request(val owner: ShelfBookLeaf, val session: ShelfScreenshotSession)

    private var request by mutableStateOf<Request?>(null)
    val hasImage: Boolean get() = request != null

    fun open(owner: ShelfBookLeaf, session: ShelfScreenshotSession) {
        if (request == null && !owner.leaving) request = Request(owner, session)
    }

    private fun close(presented: Request) {
        if (request === presented) request = null
    }

    @Composable
    fun Overlay(isOwnerActive: (ShelfBookLeaf) -> Boolean) {
        val incoming = request
        val visible = incoming != null && isOwnerActive(incoming.owner)
        LaunchedEffect(incoming, visible) {
            if (incoming != null && !visible) close(incoming)
        }
        BlurVisibility(
            visible = visible,
            modifier = Modifier.fillMaxSize(),
            blur = 0.dp,
            initialScale = 1f,
            label = "ShelfScreenshotViewer",
        ) {
            val presented = rememberLastNonNull(incoming)
            if (presented != null && isOwnerActive(presented.owner)) {
                key(presented) {
                    CompositionLocalProvider(LocalShelfBookBackTarget provides presented.owner) {
                        ShelfScreenshotImages(
                            session = presented.session,
                            active = incoming === presented,
                            onClose = { close(presented) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfScreenshotImages(session: ShelfScreenshotSession, active: Boolean, onClose: () -> Unit) {
    val pager = rememberImageViewerPager(session.initialPage, session.images.size)
    DisposableEffect(session, pager) {
        onDispose { session.syncPage(pager.settledPage) }
    }
    ImageViewer(
        pager = pager,
        active = active,
        onClose = {
            session.syncPage(it)
            onClose()
        },
        backHandler = { ShelfBookLeafBackHandler(enabled = active, onBack = it) },
        placeholder = { source ->
            Box(
                Modifier.padding(24.dp).aspectRatio(source.width / source.height)
                    .background(CoverCropForeground.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.common_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = CoverCropForeground,
                    modifier = Modifier.breathing(),
                )
            }
        },
    ) { index ->
        val source = session.images[index]
        val aspect = screenshotViewerAspect(source)
        var retry by remember(source.url) { mutableIntStateOf(0) }
        val fullLoad by rememberGuideImageLoad(source.url, aspect, CoverDecodeTier.SCREENSHOT, retry)
        val full = fullLoad.bitmap
        val initialThumbnail = session.thumbnail.takeIf { index == session.initialPage }
        val thumbnailLoad = if (initialThumbnail == null && full == null) {
            rememberGuideImageLoad(source.url, 16f / 9f, CoverDecodeTier.GRID, retry).value
        } else null
        val thumbnail = initialThumbnail ?: thumbnailLoad?.bitmap
        val shownAspect = full?.takeIf { source.width <= 0 || source.height <= 0 }?.let {
            it.width.toFloat() / it.height
        } ?: aspect
        val failed = fullLoad == GuideImageLoad.Failed && thumbnailLoad == GuideImageLoad.Failed
        ImageViewerPage(
            image = full ?: thumbnail,
            sourceSize = Size(shownAspect, 1f),
            placeholder = if (failed) {
                { ScreenshotLoadFailure(enabled = active, onRetry = { retry++ }) }
            } else null,
        )
    }
}

@Composable
private fun ScreenshotLoadFailure(enabled: Boolean, onRetry: () -> Unit) {
    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(R.string.game_book_screens_load_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = CoverCropForeground,
            textAlign = TextAlign.Center,
        )
        NoRippleTextButton(
            text = stringResource(R.string.common_retry),
            contentColor = CoverCropForeground,
            enabled = enabled,
            onClick = onRetry,
        )
    }
}

internal fun screenshotViewerAspect(source: GuideImage): Float =
    if (source.width > 0 && source.height > 0) source.width.toFloat() / source.height else 16f / 9f
