package com.tyranor.next.ui.game

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.tyranor.next.R
import com.tyranor.next.ui.common.ImageViewer
import com.tyranor.next.ui.common.ImageViewerPage
import com.tyranor.next.ui.common.rememberImageViewerPager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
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
    val fullImages = remember(session) { mutableStateMapOf<Int, ImageBitmap>() }
    LaunchedEffect(session, pager, active) {
        if (!active) return@LaunchedEffect
        snapshotFlow {
            val page = pager.currentPage
            val adjacent = when {
                pager.currentPageOffsetFraction < 0f && page > 0 -> page - 1
                page < card.pageCount - 1 -> page + 1
                page > 0 -> page - 1
                else -> page
            }
            setOf(page, adjacent)
        }.collectLatest { wanted ->
            fullImages.keys.toList().filterNot(wanted::contains).forEach(fullImages::remove)
            for (page in wanted) {
                if (page !in fullImages) {
                    // 已提交给 Canvas 的位图交给系统回收，避免绘制线程还在读时提前 recycle。
                    fullImages[page] = withContext(Dispatchers.Default) { card.render(page, 1f).asImageBitmap() }
                }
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
        badge = { if (session.sample) ShareSampleBadge(it) },
        loadingText = R.string.game_book_notes_export_rendering,
    ) { page ->
        ImageViewerPage(
            image = fullImages[page] ?: session.thumbnail.takeIf { page == session.index },
            sourceSize = Size(NotesCard.CARD_WIDTH.toFloat(), card.pageHeight(page).toFloat()),
        )
    }
}
