package com.tyranor.next.ui.game

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.tyranor.next.R
import com.tyranor.next.ui.common.ImageViewer
import com.tyranor.next.ui.common.ImageViewerPage
import com.tyranor.next.ui.common.rememberImageViewerPager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

internal class SharePreviewSession(
    val card: NotesCard,
    val index: Int,
    val thumbnail: ImageBitmap,
    val sample: Boolean,
    val onPage: (Int) -> Unit,
)

@Composable
internal fun SharePreviewViewer(session: SharePreviewSession, active: Boolean, onClose: () -> Unit) {
    val card = session.card
    val pager = rememberImageViewerPager(session.index, card.pageCount)
    val pageWindow = remember(pager, card.pageCount) {
        derivedStateOf(structuralEqualityPolicy()) { viewerPageWindow(pager, card.pageCount) }
    }
    val fullImages = remember(session) { mutableStateMapOf<Int, ImageBitmap>() }
    LaunchedEffect(session, pager, active) {
        if (!active) return@LaunchedEffect
        // 方向变化时保留正在画的当前页，完成后直接处理最新的页与邻页。
        snapshotFlow { pageWindow.value }
            .conflate()
            .collect { wanted ->
                val current = (wanted ushr 32).toInt()
                val adjacent = wanted.toInt()
                fullImages.keys.toList().forEach { page ->
                    if (page != current && page != adjacent) fullImages.remove(page)
                }
                if (current !in fullImages) {
                    fullImages[current] = withContext(Dispatchers.Default) { card.render(current).asImageBitmap() }
                }
                if (adjacent !in fullImages && pageWindow.value == wanted) {
                    fullImages[adjacent] = withContext(Dispatchers.Default) { card.render(adjacent).asImageBitmap() }
                }
            }
    }

    ImageViewer(
        pager = pager,
        active = active,
        onClose = {
            session.onPage(it)
            onClose()
        },
        backHandler = { dismiss -> BackHandler(enabled = active, onBack = dismiss) },
        badge = { if (session.sample) ShareSampleBadge(it) },
        loadingText = R.string.game_book_notes_export_rendering,
    ) { page ->
        ImageViewerPage(
            image = fullImages[page] ?: session.thumbnail.takeIf { page == session.index },
            sourceSize = Size(NotesCard.CARD_WIDTH.toFloat(), card.pageHeight(page).toFloat()),
        )
    }
}

private fun viewerPageWindow(pager: PagerState, pageCount: Int): Long {
    val page = pager.currentPage
    val adjacent = when {
        pager.currentPageOffsetFraction < 0f && page > 0 -> page - 1
        page < pageCount - 1 -> page + 1
        page > 0 -> page - 1
        else -> page
    }
    return (page.toLong() shl 32) or adjacent.toLong()
}
