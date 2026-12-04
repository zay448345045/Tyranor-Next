package com.tyranor.next.ui.game

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tyranor.next.R
import com.tyranor.next.core.cover.CoverDownloadRetry
import com.tyranor.next.core.cover.CoverErrorCode
import com.tyranor.next.core.cover.CoverImageCache
import com.tyranor.next.core.cover.CoverSearchCandidate
import com.tyranor.next.core.cover.CoverSearchException
import com.tyranor.next.core.cover.NextMoeCoverService
import com.tyranor.next.core.game.guide.GuideCharacter
import com.tyranor.next.core.game.guide.GuideErrorCode
import com.tyranor.next.core.game.guide.GuideImage
import com.tyranor.next.core.game.guide.GuideLocalized
import com.tyranor.next.core.game.guide.GuideRating
import com.tyranor.next.core.game.guide.GuideResult
import com.tyranor.next.core.game.guide.GuideText
import com.tyranor.next.core.game.guide.GuideTag
import com.tyranor.next.core.game.guide.LocalGuide
import com.tyranor.next.core.game.guide.LocalGuideBlock
import com.tyranor.next.core.game.guide.LocalGuideCandidate
import com.tyranor.next.core.game.guide.LocalGuideError
import com.tyranor.next.core.game.guide.LocalGuideImport
import com.tyranor.next.core.game.guide.LocalGuidePage
import com.tyranor.next.core.game.guide.LocalGuideStore
import com.tyranor.next.core.game.guide.LocalGuideSlot
import com.tyranor.next.core.game.guide.Walkthrough
import com.tyranor.next.core.game.guide.WalkthroughEnding
import com.tyranor.next.core.game.guide.WalkthroughNode
import com.tyranor.next.core.game.guide.WalkthroughStep
import com.tyranor.next.core.game.guide.WalkthroughSummary
import com.tyranor.next.core.game.guide.WorkGuide
import com.tyranor.next.core.game.guide.WorkGuideService
import com.tyranor.next.core.game.guide.loadGuideEntry
import com.tyranor.next.core.game.model.GameTitleTags
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.notes.GameNotes
import com.tyranor.next.core.game.notes.GameNotesFailure
import com.tyranor.next.core.game.notes.GameNotesStore
import com.tyranor.next.core.i18n.AppLocaleController
import com.tyranor.next.core.settings.AppSettingsStore
import com.tyranor.next.core.status.PlayStatusService
import com.tyranor.next.theme.AppComponentShape
import com.tyranor.next.theme.CurrentBookPaperPalette
import com.tyranor.next.theme.SecondaryTextColor
import com.tyranor.next.theme.ShelfBookMarker
import com.tyranor.next.theme.ShelfBookTabIndicator
import com.tyranor.next.theme.TextColor
import com.tyranor.next.ui.common.ByteFormats
import com.tyranor.next.ui.common.motion.BlurCrossfade
import com.tyranor.next.ui.common.motion.BlurVisibility
import com.tyranor.next.ui.common.motion.CoverSurface
import com.tyranor.next.ui.common.motion.DelayedProgress
import com.tyranor.next.ui.common.motion.ExpandVisibility
import com.tyranor.next.ui.common.motion.MotionHaptics
import com.tyranor.next.ui.common.motion.breathing
import com.tyranor.next.ui.common.motion.pressSquish
import com.tyranor.next.ui.common.motion.rememberCoverReveal
import com.tyranor.next.ui.common.motion.shelfBookMarker
import com.tyranor.next.ui.common.notice.AppNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// ============================================================================================
// 取数状态
// ============================================================================================

/** 一份资料的加载状态：[Ready.refreshing] 为 true 时页面照常显示旧数据，后台正在回源。 */
internal sealed interface ReaderLoad<out T> {
    data object Idle : ReaderLoad<Nothing>
    data object Loading : ReaderLoad<Nothing>
    data class Ready<T>(val value: T, val refreshing: Boolean = false) : ReaderLoad<T>
    data class Failed(val error: GuideErrorCode) : ReaderLoad<Nothing>
}

/** 这本书对应 NextMoe 上哪部作品：已绑定 / 经 VNDB 精确反查到 / 都没有。 */
internal sealed interface ReaderBinding {
    data object Resolving : ReaderBinding
    data class Bound(val workId: String) : ReaderBinding
    data object Unbound : ReaderBinding
    data class Failed(val error: GuideErrorCode) : ReaderBinding
}

/**
 * 书里「导读」「攻略」两栏的取数：翻到才读缓存，未缓存或手动刷新才回源。
 * 作品身份按「已绑定的 NextMoe 作品 → 已绑定的 VNDB 作品精确反查」确定；都没有时按书名给几个候选，
 * 玩家确认后才写入条目绑定（与「游玩状态」里的手工绑定同一条路径）。
 */
@Stable
internal class ShelfBookReader(
    private val gameState: State<ScanGame>,
    private val context: Context,
    private val scope: CoroutineScope,
    private val onBound: (ScanGame) -> Unit,
) {
    val game: ScanGame get() = gameState.value

    var binding by mutableStateOf<ReaderBinding>(ReaderBinding.Resolving)
        private set
    var work by mutableStateOf<ReaderLoad<WorkGuide>>(ReaderLoad.Idle)
        private set
    var suggestions by mutableStateOf<ReaderLoad<List<CoverSearchCandidate>>>(ReaderLoad.Idle)
        private set
    var walkthroughs by mutableStateOf<ReaderLoad<WorkGuideService.CachedList>>(ReaderLoad.Idle)
        private set
    var selectedWalkthroughId by mutableStateOf<String?>(null)
        private set
    var chart by mutableStateOf<ReaderLoad<Walkthrough>>(ReaderLoad.Idle)
        private set

    /** 「手动查找作品」：书里翻到下一页的条目绑定搜索（[ShelfBookReaderDialogs]）。 */
    var bindDialogOpen by mutableStateOf(false)

    /** 正在写入绑定的候选（期间其它候选不可点）。 */
    var bindingCandidateId by mutableStateOf<String?>(null)
        private set

    /** 正在导入的 txt（游戏目录里的相对路径；期间其它文件不可点）。 */
    var importingPath by mutableStateOf<String?>(null)
        private set

    /** 书里翻开的读本小页（评分、制作人员、截图、角色、关联作品…）：后打开的在上面，返回一次撤掉一页。 */
    var details by mutableStateOf<List<ReaderDetail>>(emptyList())
        private set

    /** 这本书现在对应的作品（还没确定时为 null）。 */
    val currentWorkId: String? get() = (binding as? ReaderBinding.Bound)?.workId

    fun openDetail(detail: ReaderDetail) {
        val existing = details.indexOfFirst { it.key == detail.key }
        details = if (existing >= 0) details.take(existing + 1) else details + detail
    }

    fun closeDetail(detail: ReaderDetail) {
        val index = details.indexOfFirst { it.key == detail.key }
        if (index >= 0) details = details.take(index)
    }

    private var bindingJob: Deferred<String?>? = null
    private var chartJob: Job? = null
    private var workRequested = false
    private var guideRequested = false

    private fun resolveAsync(): Deferred<String?> {
        bindingJob?.let { if (!it.isCancelled) return it }
        return scope.async { resolve() }.also { bindingJob = it }
    }

    private suspend fun resolve(): String? {
        binding = ReaderBinding.Resolving
        game.nextmoeId?.trim()?.takeIf { it.isNotEmpty() }?.let { id ->
            binding = ReaderBinding.Bound(id)
            return id
        }
        game.vndbId?.trim()?.takeIf { it.isNotEmpty() }?.let { vndb ->
            when (val result = withContext(Dispatchers.IO) { WorkGuideService.resolveVndb(context, vndb) }) {
                is GuideResult.Success -> result.value?.let { id ->
                    binding = ReaderBinding.Bound(id)
                    return id
                }
                is GuideResult.Failure -> {
                    binding = ReaderBinding.Failed(result.error)
                    return null
                }
            }
        }
        binding = ReaderBinding.Unbound
        loadSuggestions()
        return null
    }

    /** 作品身份查失败后重试：清掉结果，重新跑一遍翻到过的栏。 */
    fun retryBinding() {
        bindingJob = null
        binding = ReaderBinding.Resolving
        work = ReaderLoad.Idle
        walkthroughs = ReaderLoad.Idle
        if (workRequested) ensureWork()
        if (guideRequested) ensureWalkthroughs()
    }

    // ---- 导读 ----

    fun ensureWork() {
        workRequested = true
        if (work != ReaderLoad.Idle) return
        work = ReaderLoad.Loading
        scope.launch { loadWork(force = false) }
    }

    fun refreshWork() {
        val current = work as? ReaderLoad.Ready ?: return
        if (current.refreshing) return
        work = current.copy(refreshing = true)
        scope.launch { loadWork(force = true) }
    }

    fun retryWork() {
        if (binding is ReaderBinding.Failed) return retryBinding()
        if (work !is ReaderLoad.Failed) return
        work = ReaderLoad.Idle
        ensureWork()
    }

    private suspend fun loadWork(force: Boolean) {
        val id = resolveAsync().await() ?: run {
            work = ReaderLoad.Idle
            return
        }
        val previous = (work as? ReaderLoad.Ready)?.value
        val result = withContext(Dispatchers.IO) {
            loadGuideEntry(force, { WorkGuideService.cachedWork(context, id) }, { WorkGuideService.fetchWork(context, id) })
        }
        work = when (result) {
            is GuideResult.Success -> ReaderLoad.Ready(result.value)
            is GuideResult.Failure -> if (previous != null) {
                showRefreshFailure()
                ReaderLoad.Ready(previous)
            } else {
                ReaderLoad.Failed(result.error)
            }
        }
    }

    // ---- 攻略 ----

    fun ensureWalkthroughs() {
        guideRequested = true
        if (walkthroughs != ReaderLoad.Idle) return
        walkthroughs = ReaderLoad.Loading
        scope.launch {
            val id = resolveAsync().await()
            if (id == null) {
                walkthroughs = ReaderLoad.Idle
                return@launch
            }
            when (val result = loadWalkthroughs(id, force = false)) {
                is GuideResult.Success -> {
                    walkthroughs = ReaderLoad.Ready(result.value)
                    selectDefault(result.value.items)
                }
                is GuideResult.Failure -> walkthroughs = ReaderLoad.Failed(result.error)
            }
        }
    }

    fun retryWalkthroughs() {
        if (binding is ReaderBinding.Failed) return retryBinding()
        if (walkthroughs !is ReaderLoad.Failed) return
        walkthroughs = ReaderLoad.Idle
        ensureWalkthroughs()
    }

    fun refreshGuide() {
        val current = walkthroughs as? ReaderLoad.Ready ?: return
        val id = currentWorkId ?: return
        if (current.refreshing || chart == ReaderLoad.Loading) return
        walkthroughs = current.copy(refreshing = true)
        scope.launch {
            val result = loadWalkthroughs(id, force = true)
            val list = (result as? GuideResult.Success)?.value ?: current.value
            val selected = selectedWalkthroughId
            val next = (list.items.firstOrNull { it.id == selected } ?: list.items.firstOrNull())?.id
            val chartResult = next?.let { readChart(it, force = it == selected) }
            if (chartResult is GuideResult.Failure && next != selected) {
                // 新列表移除了当前攻略，但替代正文读不到，继续显示上次读到的整页。
                walkthroughs = current
            } else {
                walkthroughs = ReaderLoad.Ready(list)
                selectedWalkthroughId = next
                chart = when (chartResult) {
                    null -> ReaderLoad.Idle
                    is GuideResult.Success -> ReaderLoad.Ready(chartResult.value)
                    is GuideResult.Failure -> chart
                }
            }
            if (result is GuideResult.Failure || chartResult is GuideResult.Failure) {
                showRefreshFailure()
            }
        }
    }

    private suspend fun loadWalkthroughs(id: String, force: Boolean): GuideResult<WorkGuideService.CachedList> =
        withContext(Dispatchers.IO) {
            loadGuideEntry(force, { WorkGuideService.cachedWalkthroughs(context, id) }) {
                WorkGuideService.fetchWalkthroughs(context, id, allowCachedPartial = !force)
            }
        }

    private fun selectDefault(items: List<WalkthroughSummary>) {
        if (items.isEmpty()) {
            chartJob?.cancel()
            selectedWalkthroughId = null
            chart = ReaderLoad.Idle
            return
        }
        val current = selectedWalkthroughId
        if (current != null && items.any { it.id == current }) return
        selectWalkthrough(items.first().id)
    }

    fun selectWalkthrough(id: String) {
        if ((walkthroughs as? ReaderLoad.Ready)?.refreshing == true) return
        if (selectedWalkthroughId == id && chart !is ReaderLoad.Failed) return
        selectedWalkthroughId = id
        chart = ReaderLoad.Loading
        chartJob?.cancel()
        chartJob = scope.launch { loadChart(id) }
    }

    fun retryChart() {
        if ((walkthroughs as? ReaderLoad.Ready)?.refreshing == true) return
        if (chart !is ReaderLoad.Failed) return
        selectedWalkthroughId?.let { id ->
            chart = ReaderLoad.Loading
            chartJob?.cancel()
            chartJob = scope.launch { loadChart(id) }
        }
    }

    private suspend fun readChart(id: String, force: Boolean): GuideResult<Walkthrough> =
        withContext(Dispatchers.IO) {
            loadGuideEntry(force, { WorkGuideService.cachedWalkthrough(context, id) }, { WorkGuideService.fetchWalkthrough(context, id) })
        }

    private suspend fun loadChart(id: String) {
        val result = readChart(id, force = false)
        if (selectedWalkthroughId != id) return
        chart = when (result) {
            is GuideResult.Success -> ReaderLoad.Ready(result.value)
            is GuideResult.Failure -> ReaderLoad.Failed(result.error)
        }
    }

    // ---- 未匹配：候选与绑定 ----

    private fun loadSuggestions() {
        if (suggestions != ReaderLoad.Idle) return
        suggestions = ReaderLoad.Loading
        scope.launch {
            val keyword = game.metadataTitle?.trim()?.takeIf { it.isNotEmpty() }
                ?: GameTitleTags.stripAll(game.title).trim().ifEmpty { game.title }
            suggestions = try {
                val found = withContext(Dispatchers.IO) {
                    NextMoeCoverService.searchCandidates(keyword, null, SUGGESTION_LIMIT, context)
                }
                ReaderLoad.Ready(found.distinctBy { it.id })
            } catch (e: CancellationException) {
                throw e
            } catch (e: CoverSearchException) {
                ReaderLoad.Failed(if (e.error == CoverErrorCode.NEXTMOE_RATE_LIMITED) GuideErrorCode.RATE_LIMITED else GuideErrorCode.NETWORK)
            } catch (e: Exception) {
                Log.w(TAG, "suggestion search failed", e)
                ReaderLoad.Failed(GuideErrorCode.NETWORK)
            }
        }
    }

    fun retrySuggestions() {
        suggestions = ReaderLoad.Idle
        loadSuggestions()
    }

    /** 玩家确认「就是它」：写入 NextMoe 条目绑定（与游玩状态里的手工绑定同一条路径），书随之换成这部作品的资料。 */
    fun bind(candidate: CoverSearchCandidate) {
        if (bindingCandidateId != null) return
        val workId = (candidate.nextmoeId ?: candidate.id).trim().takeIf { it.isNotEmpty() } ?: return
        bindingCandidateId = candidate.id
        scope.launch {
            val updated = try {
                withContext(Dispatchers.IO) {
                    PlayStatusService.bindSubject(context, game, AppSettingsStore.COVER_SOURCE_NEXTMOE, workId, candidate.metadataTitle)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "bind failed", e)
                null
            }
            bindingCandidateId = null
            if (updated != null) {
                PlayStatusSummaryCache.invalidate(game.uri)
                notice(R.string.game_book_reader_bound, AppNotice.Kind.Success)
                onBound(updated)
            } else {
                notice(R.string.game_book_reader_bind_failed, AppNotice.Kind.Failure)
            }
        }
    }

    // ---- 导入的 txt 攻略 ----

    /** 导入游戏目录里的一个 txt：成功后提示一句并交给 [onImported]（翻回攻略栏），失败给出原因。导入在读本的作用域里跑完，翻回不会打断它。 */
    fun importLocalGuide(candidate: LocalGuideCandidate, onImported: () -> Unit) {
        if (importingPath != null) return
        importingPath = candidate.relativePath
        scope.launch {
            val result = try {
                LocalGuideStore.import(context, game.uri, candidate)
            } catch (e: CancellationException) {
                importingPath = null
                throw e
            }
            importingPath = null
            when (result) {
                is LocalGuideImport.Success -> {
                    notice(R.string.game_book_local_imported, AppNotice.Kind.Success)
                    onImported()
                }
                is LocalGuideImport.Failure -> notice(localGuideErrorText(result.error), AppNotice.Kind.Failure)
            }
        }
    }

    /** 移除导入的攻略（只删本机副本）。 */
    fun removeLocalGuide() {
        val uri = game.uri
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val removed = withContext(NonCancellable) { LocalGuideStore.remove(context, uri) }
            if (removed) {
                notice(R.string.game_book_local_removed, AppNotice.Kind.Info)
            } else {
                notice(R.string.game_book_local_remove_failed, AppNotice.Kind.Failure)
            }
        }
    }

    private fun localGuideErrorText(error: LocalGuideError): String {
        val res = AppLocaleController.wrap(context)
        return when (error) {
            LocalGuideError.TOO_LARGE -> res.getString(
                R.string.game_book_local_error_too_large,
                ByteFormats.formatBinarySize(LocalGuideStore.MAX_BYTES),
            )
            LocalGuideError.EMPTY -> res.getString(R.string.game_book_local_error_empty)
            LocalGuideError.NOT_TEXT -> res.getString(R.string.game_book_local_error_not_text)
            LocalGuideError.UNREADABLE -> res.getString(R.string.game_book_local_error_unreadable)
        }
    }

    /** 手动搜索绑定成功（[SubjectBindDialog] 已写库）。 */
    fun onManualBound(updated: ScanGame) {
        bindDialogOpen = false
        notice(R.string.game_book_reader_bound, AppNotice.Kind.Success)
        onBound(updated)
    }

    private fun notice(text: Int, kind: AppNotice.Kind) {
        notice(AppLocaleController.wrap(context).getString(text), kind)
    }

    private fun notice(text: String, kind: AppNotice.Kind) {
        AppNotice.makeText(context, text, Toast.LENGTH_SHORT, kind).show()
    }

    fun showRefreshFailure() {
        notice(R.string.game_book_reader_refresh_failed, AppNotice.Kind.Failure)
    }

    private companion object {
        const val TAG = "ShelfBookReader"
        const val SUGGESTION_LIMIT = 3
    }
}

@Composable
internal fun rememberShelfBookReader(
    game: ScanGame,
    onBindingUpdated: (String, ScanGame) -> Unit,
): ShelfBookReader {
    val context = LocalContext.current.applicationContext
    val latest by rememberUpdatedState(onBindingUpdated)
    // 换了绑定就是换了一本「读本」：资料、攻略、选中项一起重来
    return key(game.uri, game.nextmoeId, game.vndbId) {
        val scope = rememberCoroutineScope()
        val currentGame = rememberUpdatedState(game)
        remember {
            ShelfBookReader(currentGame, context, scope) { updated ->
                latest(AppSettingsStore.COVER_SOURCE_NEXTMOE, updated)
            }
        }
    }
}

/** 读本相关的书页（读本小页、手动查找作品）：画在书的窗口里，经 [com.tyranor.next.ui.common.LocalAppDialogHost] 成为书的下一页。 */
@Composable
internal fun ShelfBookReaderDialogs(reader: ShelfBookReader) {
    reader.details.forEach { detail ->
        key(detail.key) { ShelfBookReaderDetailPage(reader, detail) }
    }
    if (reader.bindDialogOpen) {
        SubjectBindDialog(
            game = reader.game,
            source = AppSettingsStore.COVER_SOURCE_NEXTMOE,
            onDismiss = { reader.bindDialogOpen = false },
            onBound = reader::onManualBound,
        )
    }
}

private fun readerErrorText(error: GuideErrorCode): Int = when (error) {
    GuideErrorCode.NETWORK -> R.string.game_book_reader_error_network
    GuideErrorCode.RATE_LIMITED -> R.string.game_book_reader_error_rate
    GuideErrorCode.NOT_FOUND -> R.string.game_book_reader_error_missing
}

// ============================================================================================
// 共用排版
// ============================================================================================

/** 界面语言对应的资料语言优先级（NextMoe 的 BCP-47 键）。 */
@Composable
internal fun readerLanguages(): List<String> {
    val language = LocalConfiguration.current.locales[0]?.language.orEmpty()
    return remember(language) {
        when (language) {
            "zh" -> listOf("zh-Hans", "zh-Hant", "zh")
            "ja" -> listOf("ja")
            else -> listOf("en")
        }
    }
}

internal val ReaderBody: TextStyle
    @Composable get() = MaterialTheme.typography.bodyMedium.copy(fontFamily = BookSerif)

internal val ReaderStrong: TextStyle
    @Composable get() = MaterialTheme.typography.bodyMedium.copy(fontFamily = BookSerifBold, fontWeight = FontWeight.SemiBold)

internal val ReaderValue: TextStyle
    @Composable get() = MaterialTheme.typography.titleMedium.copy(fontFamily = BookSerifBold, fontWeight = FontWeight.Bold)

/** 书里的链接色：纸上的胡桃墨 / 烫古铜，不用主题色（与分栏笔锋同色）。 */
internal val ReaderLink: Color
    get() = ShelfBookTabIndicator

/** 分栏切换时逐块显影 / 散墨（静止时零开销）。 */
private fun Modifier.readerBlock(tabMotion: ShelfBookTabLayer?, role: ShelfBookTabRole, order: Int): Modifier =
    if (tabMotion == null) this else shelfBookTabItem(tabMotion, role, order)

/** 正文区：整页滚动（矮书页）时只是一列，否则自己滚动并在截住的一边淡出。 */
@Composable
private fun ReaderColumn(
    compact: Boolean,
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (compact) {
        Column(Modifier.fillMaxWidth().padding(bottom = 6.dp), content = content)
    } else {
        Column(
            Modifier
                .fillMaxSize()
                .shelfBookScrollFade(scroll)
                .verticalScroll(scroll)
                .padding(bottom = 10.dp),
            content = content,
        )
    }
}

/**
 * 一栏正文在几种状态（等待 / 失败 / 未匹配 / 内容…）之间切换：每种状态一层、同位叠放，新的一层从轻微的模糊里浮现，
 * 离开的那层（仍画它最后的样子）模糊淡出。整页**不做尺寸过渡**——书刚翻开时窗口尺寸还在确定，
 * 带尺寸过渡的替换（BlurCrossfade）会从一个极小的框开始长，正文被挤到页边看不见。
 */
@Composable
private fun <T : Any> ReaderPageSwap(
    state: T,
    kindOf: (T) -> Int,
    kinds: Int,
    compact: Boolean,
    content: @Composable (T) -> Unit,
) {
    val last = remember { HashMap<Int, T>() }
    val current = kindOf(state)
    last[current] = state
    val layer = if (compact) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
    Box(layer) {
        for (kind in 0 until kinds) {
            BlurVisibility(
                visible = kind == current,
                modifier = layer,
                blur = READER_SWAP_BLUR,
                initialScale = READER_SWAP_SCALE,
                label = "ShelfBookReaderPage",
            ) {
                last[kind]?.let { content(it) }
            }
        }
    }
}

/** 小节名：宋体粗体次要色 + 一道发丝线（与双页「目录」小节线同一画法），行尾可带一段说明。 */
@Composable
internal fun ReaderSectionLabel(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = 16.dp, bottom = 6.dp)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = ReaderStrong, color = SecondaryTextColor, maxLines = 1)
        Box(
            Modifier
                .weight(1f)
                .padding(horizontal = 8.dp)
                .height(0.6.dp)
                .background(TextColor.copy(alpha = 0.16f)),
        )
        if (trailing != null) {
            Text(trailing, style = ReaderBody, color = SecondaryTextColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 书里的文字链接：「刷新 ›」「展开全文 ›」，按下轻轻一缩。 */
@Composable
internal fun ReaderLink(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    chevron: Boolean = true,
    /** 「‹ 上一张」这类往回的链接：箭头画在字前面、朝左。 */
    backChevron: Boolean = false,
) {
    Row(
        modifier
            .heightIn(min = 32.dp)
            .pressSquish(enabled = enabled)
            .clickable(interactionSource = null, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp)
            .semantics(mergeDescendants = true) { },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = if (enabled) ReaderLink else SecondaryTextColor.copy(alpha = 0.5f)
        if (backChevron) ShelfBookChevron(color = color, forward = false, modifier = Modifier.padding(end = 6.dp))
        Text(label, style = ReaderStrong, color = color, maxLines = 1)
        if (chevron) ShelfBookChevron(color = color, modifier = Modifier.padding(start = 6.dp))
    }
}

/** 一句说明（来源图例、条件、路线提示…）：次要色宋体，前面一个小记号。 */
@Composable
internal fun ReaderNote(text: String, modifier: Modifier = Modifier, mark: String = "※") {
    Row(modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(mark, style = ReaderBody, color = SecondaryTextColor.copy(alpha = 0.8f), modifier = Modifier.padding(end = 6.dp))
        Text(text, style = ReaderBody, color = SecondaryTextColor)
    }
}

/** 等待：过一会儿还没好才浮现一行呼吸的字（快的加载不闪）。 */
@Composable
internal fun ReaderWaiting(text: String) {
    Box(Modifier.fillMaxWidth().padding(top = 28.dp), contentAlignment = Alignment.TopCenter) {
        DelayedProgress {
            Text(text, style = ReaderBody, color = SecondaryTextColor, modifier = Modifier.breathing())
        }
    }
}

/** 出错：一句原因 + 「重试」。 */
@Composable
internal fun ReaderFailure(error: GuideErrorCode, onRetry: () -> Unit, enabled: Boolean) {
    Column(
        Modifier.fillMaxWidth().padding(top = 24.dp, start = 8.dp, end = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(readerErrorText(error)),
            style = ReaderBody,
            color = SecondaryTextColor,
            textAlign = TextAlign.Center,
        )
        ReaderLink(stringResource(R.string.game_book_reader_retry), onClick = onRetry, enabled = enabled, modifier = Modifier.padding(top = 6.dp))
    }
}

/** 远程小图下载到读本专用目录，复用封面的下载与缩略图解码。 */
@Composable
internal fun rememberGuideImage(url: String?, aspect: Float, tier: CoverDecodeTier = CoverDecodeTier.GRID): State<ImageBitmap?> {
    val result = rememberGuideImageLoad(url, aspect, tier)
    return remember(result) { derivedStateOf { result.value.bitmap } }
}

internal sealed interface GuideImageLoad {
    val bitmap: ImageBitmap? get() = (this as? Ready)?.image

    data object Loading : GuideImageLoad
    data object Failed : GuideImageLoad
    data class Ready(val image: ImageBitmap) : GuideImageLoad
}

@Composable
internal fun rememberGuideImageLoad(
    url: String?,
    aspect: Float,
    tier: CoverDecodeTier,
    retry: Int = 0,
): State<GuideImageLoad> {
    val remote = url?.takeIf { it.isNotBlank() } ?: return missingGuideImage
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val targetAspect = quantizedCoverAspect(aspect)
    return key(remote, tier, targetAspect, retry) {
        produceState<GuideImageLoad>(initialValue = GuideImageLoad.Loading, context, lifecycle) {
            if (value is GuideImageLoad.Ready) return@produceState
            val wakeups = Channel<Unit>(Channel.CONFLATED)
            var observing = false
            val observer = LifecycleEventObserver { _, event ->
                if (observing && event == Lifecycle.Event.ON_RESUME) wakeups.trySend(Unit)
            }
            val networkWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
                CoverDownloadRetry.networkRecoveries(context).collect { wakeups.trySend(Unit) }
            }
            lifecycle.addObserver(observer)
            // addObserver 同步补发当前生命周期，无需用这次补发唤醒首次下载。
            observing = true
            try {
                var delayMillis = CoverDownloadRetry.INITIAL_DELAY_MILLIS
                while (true) {
                    val bitmap = CoverImageCache.loadGuideImage(context, remote) { uri ->
                        CoverThumbnailLoader.load(context, uri, tier, targetAspect)
                    }
                    if (bitmap != null) {
                        value = GuideImageLoad.Ready(bitmap.asImageBitmap())
                        return@produceState
                    }
                    value = GuideImageLoad.Failed
                    val wokeEarly = withTimeoutOrNull(delayMillis) { wakeups.receive() } != null
                    delayMillis = if (wokeEarly) CoverDownloadRetry.INITIAL_DELAY_MILLIS
                    else CoverDownloadRetry.nextDelayMillis(delayMillis)
                }
            } finally {
                lifecycle.removeObserver(observer)
                networkWatcher.cancel()
                wakeups.close()
            }
        }
    }
}

private val missingGuideImage: State<GuideImageLoad> = object : State<GuideImageLoad> {
    override val value: GuideImageLoad get() = GuideImageLoad.Failed
}

/** 带细框的小图：没取到时是一块淡墨底，取到后从模糊里浮现。 */
@Composable
internal fun ReaderPicture(
    url: String?,
    aspect: Float,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    tier: CoverDecodeTier = CoverDecodeTier.GRID,
) {
    val bitmap by rememberGuideImage(url, aspect, tier)
    ReaderPicture(bitmap = bitmap, modifier = modifier, placeholder = placeholder)
}

@Composable
internal fun ReaderPicture(bitmap: State<ImageBitmap?>, modifier: Modifier = Modifier) {
    ReaderPicture(bitmap = bitmap.value, modifier = modifier)
}

@Composable
internal fun ReaderPicture(bitmap: ImageBitmap?, modifier: Modifier = Modifier, placeholder: String? = null) {
    val reveal = rememberCoverReveal(bitmap != null, CoverSurface.Grid)
    val shape = remember { RoundedCornerShape(4.dp) }
    Box(
        modifier
            .clip(shape)
            .background(TextColor.copy(alpha = 0.06f))
            .border(0.6.dp, TextColor.copy(alpha = 0.22f), shape)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        if (placeholder != null && bitmap == null) {
            Text(placeholder, style = ReaderStrong, color = SecondaryTextColor.copy(alpha = 0.7f), maxLines = 1)
        }
        bitmap?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = reveal.image(Modifier.fillMaxSize()),
            )
        }
    }
}

// ============================================================================================
// 导读
// ============================================================================================

/** 「导读」栏：评分 → 作品资料（版权页式引导点）→ 简介 → 登场人物 → 标签 → 截图 → 关联作品 → 来源。 */
@Composable
internal fun ShelfBookAboutTab(
    reader: ShelfBookReader,
    compact: Boolean,
    tabMotion: ShelfBookTabLayer?,
    tabRole: ShelfBookTabRole,
    enabled: Boolean,
    onOpenLeaf: () -> Unit,
) {
    LaunchedEffect(reader) { reader.ensureWork() }
    val state = readerPageState(reader.binding, reader.work)
    ReaderPageSwap(state, kindOf = { it.kind }, kinds = ReaderPage.KINDS, compact = compact) { page ->
        when (page) {
            is ReaderPage.Waiting -> ReaderColumn(compact) { ReaderWaiting(stringResource(R.string.game_book_reader_loading)) }
            is ReaderPage.Failure -> ReaderColumn(compact) {
                ReaderFailure(page.error, onRetry = reader::retryWork, enabled = enabled)
            }
            is ReaderPage.Unbound -> ReaderColumn(compact) {
                ReaderUnbound(reader, enabled = enabled, onOpenLeaf = onOpenLeaf, tabMotion = tabMotion, tabRole = tabRole)
            }
            is ReaderPage.Ready -> AboutContent(
                guide = page.guide,
                refreshing = page.refreshing,
                reader = reader,
                compact = compact,
                tabMotion = tabMotion,
                tabRole = tabRole,
                enabled = enabled,
                onOpenLeaf = onOpenLeaf,
            )
        }
    }
}

/** 一栏正文当前该显示哪一种：等待 / 失败 / 未匹配 / 内容。 */
private sealed interface ReaderPage {
    val kind: Int

    companion object {
        const val KINDS = 4
    }

    data object Waiting : ReaderPage {
        override val kind = 0
    }

    data class Failure(val error: GuideErrorCode) : ReaderPage {
        override val kind = 1
    }

    data object Unbound : ReaderPage {
        override val kind = 2
    }

    data class Ready(val guide: WorkGuide, val refreshing: Boolean) : ReaderPage {
        override val kind = 3
    }
}

private fun readerPageState(binding: ReaderBinding, work: ReaderLoad<WorkGuide>): ReaderPage = when (binding) {
    ReaderBinding.Resolving -> ReaderPage.Waiting
    is ReaderBinding.Failed -> ReaderPage.Failure(binding.error)
    ReaderBinding.Unbound -> ReaderPage.Unbound
    is ReaderBinding.Bound -> when (work) {
        ReaderLoad.Idle, ReaderLoad.Loading -> ReaderPage.Waiting
        is ReaderLoad.Failed -> ReaderPage.Failure(work.error)
        is ReaderLoad.Ready -> ReaderPage.Ready(work.value, work.refreshing)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AboutContent(
    guide: WorkGuide,
    refreshing: Boolean,
    reader: ShelfBookReader,
    compact: Boolean,
    tabMotion: ShelfBookTabLayer?,
    tabRole: ShelfBookTabRole,
    enabled: Boolean,
    onOpenLeaf: () -> Unit,
) {
    val langs = readerLanguages()
    val separator = stringResource(R.string.game_book_list_separator)
    // 读本小页：先把书页翻到这一栏的名下（左上角回链印「‹ 导读」），再翻开那一页
    val open: (ReaderDetail) -> Unit = { detail ->
        if (enabled) {
            onOpenLeaf()
            reader.openDetail(detail)
        }
    }
    ReaderColumn(compact) {
        val ratings = remember(guide) { featuredRatings(guide.ratings) }
        if (ratings.isNotEmpty()) {
            ReaderRatingStrip(ratings, Modifier.padding(top = 2.dp).readerBlock(tabMotion, tabRole, 0))
        }
        if (guide.ratings.isNotEmpty() || guide.popularity.any { popularityLabelResource(it.metric) != null }) {
            ReaderLink(
                stringResource(R.string.game_book_ratings_detail),
                onClick = { open(ReaderDetail.Ratings) },
                enabled = enabled,
                modifier = Modifier.align(Alignment.End).readerBlock(tabMotion, tabRole, 0),
            )
        }
        ReaderFacts(
            guide,
            separator,
            Modifier.readerBlock(tabMotion, tabRole, 1),
            enabled = enabled,
            onStaff = if (guide.credits.isNotEmpty()) ({ open(ReaderDetail.Staff) }) else null,
        )
        if (guide.intros.isNotEmpty()) {
            ReaderIntroChooser(guide.intros, langs, enabled, Modifier.readerBlock(tabMotion, tabRole, 2))
        }
        if (guide.characters.isNotEmpty()) {
            ReaderCharacters(
                guide.characters,
                langs,
                separator,
                enabled,
                Modifier.readerBlock(tabMotion, tabRole, 3),
                onOpen = { character, name -> open(ReaderDetail.Character(character.id, name)) },
            )
        }
        if (guide.tags.isNotEmpty()) {
            ReaderTags(guide.tags, enabled, Modifier.readerBlock(tabMotion, tabRole, 4))
        }
        if (guide.screenshots.isNotEmpty()) {
            ReaderScreenshots(guide.screenshots, enabled, Modifier.readerBlock(tabMotion, tabRole, 5)) { index ->
                open(ReaderDetail.Screens(index))
            }
        }
        if (guide.relations.isNotEmpty()) {
            Column(Modifier.readerBlock(tabMotion, tabRole, 6)) {
                ReaderSectionLabel(stringResource(R.string.game_book_about_related))
                guide.relations.distinctBy { it.workId }.take(READER_MAX_RELATIONS).forEach { relation ->
                    val title = relation.title.pick(langs, allowMachine = false).value
                    ReaderEntryRow(
                        title = title,
                        subtitle = listOfNotNull(
                            relation.phrase.takeIf { it.isNotBlank() && langs.first().startsWith("zh") },
                            mediumLabel(relation.medium),
                            relation.releaseDate?.take(4),
                        ).joinToString(" · "),
                        trailing = null,
                        onClick = if (enabled && browsableMedium(relation.medium)) ({ open(ReaderDetail.Work(relation.workId, title)) }) else null,
                    )
                }
            }
        }
        ReaderSourceFooter(
            // 资料本来就来自 NextMoe：脚注括号里只列它汇总的外部站点
            sources = remember(guide) { guide.ratings.map { it.source }.filter { it != "nextmoe" }.distinct() },
            fetchedAt = guide.fetchedAt,
            refreshing = refreshing,
            enabled = enabled,
            onRefresh = reader::refreshWork,
            onRebind = {
                onOpenLeaf()
                reader.bindDialogOpen = true
            },
            modifier = Modifier.readerBlock(tabMotion, tabRole, 7),
        )
    }
}

/** 最多三格评分：Bangumi / VNDB / 批评空间优先，投票太少的不印。 */
internal fun featuredRatings(ratings: List<GuideRating>): List<GuideRating> {
    val order = listOf("bangumi", "vndb", "erogamescape", "nextmoe", "dlsite", "howlongtobeat")
    return ratings
        .filter { it.votes >= READER_MIN_VOTES }
        .sortedBy { order.indexOf(it.source).let { i -> if (i < 0) order.size else i } }
        .distinctBy { it.source }
        .take(3)
}

/** 评分按来源自己的量纲印：十分制保留一位小数，百分制取整。 */
internal fun formatScore(score: Double): String =
    if (score > 10.0) String.format(Locale.ROOT, "%.0f", score) else String.format(Locale.ROOT, "%.1f", score)

@Composable
internal fun ratingSourceLabel(source: String): String = when (source) {
    "vndb" -> stringResource(R.string.game_book_source_vndb)
    "bangumi" -> stringResource(R.string.game_book_source_bangumi)
    "erogamescape" -> stringResource(R.string.game_book_source_egs)
    "nextmoe" -> stringResource(R.string.game_book_source_nextmoe)
    "howlongtobeat" -> stringResource(R.string.game_book_source_hltb)
    else -> source.replaceFirstChar { it.uppercase(Locale.ROOT) }
}

/** 评分三格：来源 / 大字分数 / 人数与排名（与档案卡三格同一种版式）。 */
@Composable
internal fun ReaderRatingStrip(ratings: List<GuideRating>, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ratings.forEach { rating ->
            val label = ratingSourceLabel(rating.source)
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }) {
                Text(label, style = ReaderBody, color = SecondaryTextColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row {
                    Text(formatScore(rating.score), style = ReaderValue, color = TextColor, maxLines = 1, modifier = Modifier.alignByBaseline())
                    rating.rank?.let { rank ->
                        Text(
                            stringResource(R.string.game_book_rank, rank),
                            style = ReaderBody,
                            color = SecondaryTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 6.dp).alignByBaseline(),
                        )
                    }
                }
                Text(
                    stringResource(R.string.game_book_votes, rating.votes),
                    style = ReaderBody,
                    color = SecondaryTextColor.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // 不足三格时空出位置，三格的宽度与位置不随来源数变化
        repeat(3 - ratings.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** 作品资料：像书末的版权页，一行一项、引导点连到值。 */
@Composable
internal fun ReaderFacts(
    guide: WorkGuide,
    separator: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** 有「全部制作人员」那一页时传入：资料末尾印一条「全部制作人员 ›」。 */
    onStaff: (() -> Unit)? = null,
) {
    val rows = buildList {
        guide.releaseDate?.let { date ->
            val text = formatReleaseDate(date, guide.releasePrecision)
            val upcoming = guide.releaseStatus == "announced" || guide.releaseStatus == "dated"
            add(stringResource(R.string.game_book_fact_release) to if (upcoming) stringResource(R.string.game_book_release_upcoming, text) else text)
        }
        val developers = guide.companies.filter { it.role in DEVELOPER_ROLES }.map { it.name }.distinct()
        if (developers.isNotEmpty()) add(stringResource(R.string.game_book_fact_developer) to developers.take(2).joinToString(separator))
        val publishers = guide.companies.filter { it.role == "publisher" && it.name !in developers }.map { it.name }.distinct()
        if (publishers.isNotEmpty()) add(stringResource(R.string.game_book_fact_publisher) to publishers.take(2).joinToString(separator))
        preferredPlaytime(guide)?.let { minutes ->
            val text = if (minutes >= 90) {
                stringResource(R.string.game_book_playtime_hours, (minutes + 30) / 60)
            } else {
                stringResource(R.string.game_book_playtime_minutes, minutes)
            }
            add(stringResource(R.string.game_book_fact_playtime) to text)
        }
        when (guide.contentRating) {
            "all_ages" -> R.string.game_book_rating_all_ages
            "sensitive" -> R.string.game_book_rating_sensitive
            "r18" -> R.string.game_book_rating_r18
            else -> null
        }?.let { add(stringResource(R.string.game_book_fact_rating) to stringResource(it)) }
        guide.credit("scenario")?.let { add(stringResource(R.string.game_book_fact_scenario) to creditNames(it.names, 3, separator)) }
        guide.credit("illustration", "character-design")?.let { add(stringResource(R.string.game_book_fact_art) to creditNames(it.names, 3, separator)) }
        guide.credit("music", "composer")?.let { add(stringResource(R.string.game_book_fact_music) to creditNames(it.names, 2, separator)) }
        guide.credit("director")?.let { add(stringResource(R.string.game_book_fact_director) to creditNames(it.names, 2, separator)) }
    }
    if (rows.isEmpty() && onStaff == null) return
    Column(modifier.fillMaxWidth()) {
        ReaderSectionLabel(stringResource(R.string.game_book_about_facts))
        val leader = SecondaryTextColor.copy(alpha = 0.55f)
        rows.forEach { (label, value) ->
            ShelfBookLeaderLine(
                title = label,
                trailing = value,
                leader = leader,
                trailingShare = READER_FACT_TRAILING_SHARE,
                modifier = Modifier.fillMaxWidth().heightIn(min = 30.dp).padding(vertical = 3.dp),
            )
        }
        if (onStaff != null) {
            ReaderLink(
                stringResource(R.string.game_book_staff_all),
                onClick = onStaff,
                enabled = enabled,
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

private val DEVELOPER_ROLES = setOf("developer", "brand", "circle")

/**
 * 制作人员名单：去掉接口里名字后面括注的别名（「MANYO(まにょっ、Little Wing、六浦館)」→「MANYO」），
 * 去重后取前 [limit] 个。
 */
internal fun creditNames(names: List<String>, limit: Int, separator: String): String =
    names.map { it.replace(CREDIT_ALIAS, "").trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(limit)
        .joinToString(separator)

private val CREDIT_ALIAS = Regex("""\s*[（(][^（()）]*[）)]\s*$""")

/** 通关时长：投票够多的 VNDB 优先，其次批评空间、HowLongToBeat，最后任何一家。 */
internal fun preferredPlaytime(guide: WorkGuide): Int? {
    val order = listOf("vndb", "erogamescape", "howlongtobeat")
    val byVotes = guide.playtimes.filter { it.votes >= READER_MIN_VOTES }
        .sortedBy { order.indexOf(it.source).let { i -> if (i < 0) order.size else i } }
    return (byVotes.firstOrNull() ?: guide.playtimes.maxByOrNull { it.votes })?.minutes
}

/** 发售日按精度印：日 `2015-04-17`、月 `2015-04`、年 `2015`。 */
internal fun formatReleaseDate(date: String, precision: String?): String = when (precision) {
    "year" -> date.take(4)
    "month" -> date.take(7)
    else -> date
}

/**
 * 简介可以换着看：有几种语言（中文 / 日本語 / English…）就在小节名下排几个小签，默认按界面语言挑一份，
 * 点别的签模糊替换成那一份。只有一种语言时不出小签。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderIntroChooser(intros: List<GuideText>, langs: List<String>, enabled: Boolean, modifier: Modifier = Modifier) {
    val choices = remember(intros, langs) { introChoices(intros, langs) }
    val default = remember(intros, langs) { pickIntroFor(intros, langs) } ?: return
    var chosenLang by rememberSaveable(intros) { mutableStateOf(default.lang) }
    val intro = choices.firstOrNull { it.lang == chosenLang } ?: default
    ReaderIntro(intro, modifier, choices = choices, enabled = enabled, onChoose = { chosenLang = it.lang })
}

/** 每种语言留一份（人工的优先），界面语言在前。 */
internal fun introChoices(intros: List<GuideText>, langs: List<String>): List<GuideText> =
    intros.groupBy { it.lang }
        .mapNotNull { (_, versions) -> versions.firstOrNull { !it.machine } ?: versions.firstOrNull() }
        .sortedBy { text -> langs.indexOfFirst { com.tyranor.next.core.game.guide.sameLang(it, text.lang) }.let { if (it < 0) langs.size else it } }

private fun pickIntroFor(intros: List<GuideText>, langs: List<String>): GuideText? =
    com.tyranor.next.core.game.guide.pickIntro(intros, langs)

@Composable
private fun introLanguageLabel(lang: String): String = when {
    lang.equals("zh-Hant", ignoreCase = true) -> stringResource(R.string.game_book_lang_zh_hant)
    lang.startsWith("zh") -> stringResource(R.string.game_book_lang_zh_hans)
    lang.startsWith("ja") -> stringResource(R.string.game_book_lang_ja)
    lang.startsWith("en") -> stringResource(R.string.game_book_lang_en)
    else -> lang
}

/** 简介：中日文首行缩进两字，段落之间留一点空；长简介先印开头，其余收在「展开全文」后面。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderIntro(
    intro: GuideText,
    modifier: Modifier = Modifier,
    choices: List<GuideText> = emptyList(),
    enabled: Boolean = true,
    onChoose: ((GuideText) -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth()) {
        ReaderSectionLabel(
            stringResource(R.string.game_book_about_intro),
            trailing = if (intro.machine) stringResource(R.string.game_book_about_machine) else null,
        )
        if (choices.size >= 2 && onChoose != null) {
            FlowRow(
                Modifier.padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                choices.forEach { choice ->
                    GuideSourceChip(
                        label = introLanguageLabel(choice.lang),
                        selected = choice.lang == intro.lang,
                        enabled = enabled,
                        onClick = { onChoose(choice) },
                    )
                }
            }
        }
        BlurCrossfade(intro, Modifier.fillMaxWidth(), contentKey = { it.lang + it.value.length }) { shown ->
            ReaderIntroBody(shown)
        }
    }
}

@Composable
private fun ReaderIntroBody(intro: GuideText) {
    val paragraphs = remember(intro.value) { introParagraphs(intro.value) }
    if (paragraphs.isEmpty()) return
    val split = remember(paragraphs) { introLeadCount(paragraphs) }
    val preview = remember(paragraphs) { introFirstParagraphPreview(paragraphs.first()) }
    var expanded by rememberSaveable(intro.value) { mutableStateOf(false) }
    val cjk = intro.lang.startsWith("zh") || intro.lang.startsWith("ja")
    val style = ReaderBody.copy(
        lineHeight = 1.7.em,
        textIndent = if (cjk) TextIndent(firstLine = 2.em) else null,
    )
    Column(Modifier.fillMaxWidth()) {
        if (preview != null) {
            Text(if (expanded) paragraphs.first() else preview, style = style, color = TextColor, modifier = Modifier.padding(bottom = 6.dp))
        } else {
            paragraphs.take(split).forEach { Text(it, style = style, color = TextColor, modifier = Modifier.padding(bottom = 6.dp)) }
        }
        if (split < paragraphs.size) {
            ExpandVisibility(visible = expanded) {
                Column {
                    paragraphs.drop(split).forEach { Text(it, style = style, color = TextColor, modifier = Modifier.padding(bottom = 6.dp)) }
                }
            }
        }
        if (split < paragraphs.size || preview != null) {
            ReaderLink(
                label = stringResource(if (expanded) R.string.game_book_about_less else R.string.game_book_about_more),
                onClick = { expanded = !expanded },
                chevron = !expanded,
            )
        }
    }
}

internal fun introFirstParagraphPreview(paragraph: String): String? {
    if (paragraph.length <= READER_INTRO_FULL_CHARS) return null
    val end = if (paragraph[READER_INTRO_LEAD_CHARS - 1].isHighSurrogate()) READER_INTRO_LEAD_CHARS - 1
    else READER_INTRO_LEAD_CHARS
    return paragraph.take(end).trimEnd() + "…"
}

/** 简介分段（去掉空行与首尾空白）。 */
internal fun introParagraphs(text: String): List<String> =
    text.split('\n').map { it.trim().replace(CJK_PUNCTUATION_SPACE, "$1") }.filter { it.isNotEmpty() }

/** 中日文句读后面多出来的空格（有的来源把换行压成了空格）：「离她而去。 她极力」→「离她而去。她极力」。 */
private val CJK_PUNCTUATION_SPACE = Regex("""([。！？，、；：」』）】])[ 　]+""")

/** 先印几段：凑够约 [READER_INTRO_LEAD_CHARS] 字为止；总共也不长时全部印出。 */
internal fun introLeadCount(paragraphs: List<String>): Int {
    if (paragraphs.sumOf { it.length } <= READER_INTRO_FULL_CHARS) return paragraphs.size
    var chars = 0
    paragraphs.forEachIndexed { index, paragraph ->
        chars += paragraph.length
        if (chars >= READER_INTRO_LEAD_CHARS) return index + 1
    }
    return paragraphs.size
}

/** 登场人物：主要角色两列排开（窄页一列），其余角色收在「其余 N 位」后面。 */
@Composable
private fun ReaderCharacters(
    characters: List<GuideCharacter>,
    langs: List<String>,
    separator: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onOpen: (GuideCharacter, String) -> Unit,
) {
    val main = remember(characters) { characters.filter { it.main }.ifEmpty { characters.take(4) } }
    val rest = remember(characters, main) { characters.filter { it !in main } }
    var expanded by rememberSaveable(characters.size) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        ReaderSectionLabel(stringResource(R.string.game_book_about_characters))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth >= READER_TWO_COLUMN_WIDTH) 2 else 1
            Column {
                ReaderCharacterGrid(main.take(READER_MAX_CHARACTERS), columns, langs, separator, enabled, onOpen)
                val more = rest.take(READER_MAX_CHARACTERS)
                if (more.isNotEmpty()) {
                    ExpandVisibility(visible = expanded) {
                        Column { ReaderCharacterGrid(more, columns, langs, separator, enabled, onOpen) }
                    }
                    ReaderLink(
                        label = if (expanded) {
                            stringResource(R.string.game_book_about_less)
                        } else {
                            stringResource(R.string.game_book_about_more_characters, more.size)
                        },
                        onClick = { expanded = !expanded },
                        enabled = enabled,
                        chevron = !expanded,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReaderCharacterGrid(
    characters: List<GuideCharacter>,
    columns: Int,
    langs: List<String>,
    separator: String,
    enabled: Boolean,
    onOpen: (GuideCharacter, String) -> Unit,
) {
    characters.chunked(columns).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { character ->
                ReaderCharacterCard(character, langs, separator, enabled, onOpen, Modifier.weight(1f))
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun ReaderCharacterCard(
    character: GuideCharacter,
    langs: List<String>,
    separator: String,
    enabled: Boolean,
    onOpen: (GuideCharacter, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = characterDisplayName(character.name, langs)
    val original = character.name.original.value.takeIf { it != primary }
    val interaction = remember { MutableInteractionSource() }
    // 整张角色卡可点：点开这位角色的详情页（立绘、资料、特征、简介、出场作品）
    Row(
        modifier
            .then(if (enabled) Modifier.shelfBookMarker(interaction, ShelfBookMarker) else Modifier)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button) { onOpen(character, primary) }
            .padding(vertical = 3.dp)
            .semantics(mergeDescendants = true) { },
        verticalAlignment = Alignment.Top,
    ) {
        ReaderPicture(
            url = character.image?.url,
            aspect = READER_PORTRAIT_ASPECT,
            placeholder = primary.take(1),
            modifier = Modifier.size(READER_PORTRAIT_WIDTH, READER_PORTRAIT_WIDTH / READER_PORTRAIT_ASPECT),
        )
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(primary, style = ReaderStrong, color = TextColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (original != null) {
                Text(original, style = ReaderBody, color = SecondaryTextColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (character.voices.isNotEmpty()) {
                Text(
                    stringResource(R.string.game_book_about_cv, creditNames(character.voices, 2, separator)),
                    style = ReaderBody,
                    color = SecondaryTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ShelfBookChevron(color = SecondaryTextColor.copy(alpha = 0.7f), modifier = Modifier.padding(start = 4.dp, top = 6.dp))
    }
}

/**
 * 角色名：中文界面用人工中文译名；日文界面用原名；英文界面没有英文名时用罗马字转写
 * （NextMoe 把转写放在 `ja` 键里，只在它确实是拉丁字母时采用）。
 */
internal fun characterDisplayName(name: GuideLocalized, langs: List<String>): String {
    val picked = name.pick(langs, allowMachine = false)
    if (picked !== name.original || langs.firstOrNull() != "en") return picked.value
    val latin = name.translations["ja"]?.value?.takeIf { value -> value.all { it.code < 0x250 } }
    return latin ?: picked.value
}

@Composable
private fun ReaderTag(name: String, core: Boolean) {
    Text(
        name,
        style = ReaderBody,
        color = if (core) TextColor else SecondaryTextColor,
        maxLines = 1,
        modifier = Modifier
            .border(0.6.dp, TextColor.copy(alpha = if (core) 0.26f else 0.16f), AppComponentShape)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

/** 标签：先印核心的前 [READER_MAX_TAGS] 个，其余收在「全部 N 个标签」后面。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderTags(tags: List<GuideTag>, enabled: Boolean, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(tags.size) { mutableStateOf(false) }
    val more = tags.drop(READER_MAX_TAGS)
    Column(modifier.fillMaxWidth()) {
        ReaderSectionLabel(stringResource(R.string.game_book_about_tags))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            tags.take(READER_MAX_TAGS).forEach { tag -> ReaderTag(tag.name, tag.core) }
        }
        if (more.isNotEmpty()) {
            ExpandVisibility(visible = expanded) {
                FlowRow(
                    Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    more.forEach { tag -> ReaderTag(tag.name, tag.core) }
                }
            }
            ReaderLink(
                label = if (expanded) stringResource(R.string.game_book_about_less) else stringResource(R.string.game_book_tags_all, tags.size),
                onClick = { expanded = !expanded },
                enabled = enabled,
                chevron = !expanded,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** 截图：两列 16:9 小图，最多四张（只收全年龄图）；点哪张就翻开大图从哪张看起，更多的收在「全部 N 张截图」里。 */
@Composable
private fun ReaderScreenshots(images: List<GuideImage>, enabled: Boolean, modifier: Modifier = Modifier, onOpen: (Int) -> Unit) {
    Column(modifier.fillMaxWidth()) {
        ReaderSectionLabel(stringResource(R.string.game_book_about_screens))
        images.take(READER_MAX_SCREENSHOTS).chunked(2).forEachIndexed { rowIndex, row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEachIndexed { col, image ->
                    val aspect = screenAspect(image)
                    val index = rowIndex * 2 + col
                    val imageNumber = stringResource(R.string.game_book_share_viewer_page, index + 1, images.size)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(aspect)
                            .pressSquish(enabled = enabled)
                            .clickable(interactionSource = null, indication = null, enabled = enabled, role = Role.Button) {
                                onOpen(index)
                            }
                            .semantics { contentDescription = imageNumber },
                    ) {
                        ReaderPicture(url = image.url, aspect = aspect, modifier = Modifier.matchParentSize())
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (images.size > READER_MAX_SCREENSHOTS) {
            ReaderLink(
                stringResource(R.string.game_book_screens_all, images.size),
                onClick = { onOpen(READER_MAX_SCREENSHOTS) },
                enabled = enabled,
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

/** 来源脚注：资料来自哪些站、何时更新，后面是「刷新」「重新匹配」。 */
@Composable
internal fun ReaderSourceFooter(
    sources: List<String>,
    fetchedAt: Long,
    refreshing: Boolean,
    enabled: Boolean,
    onRefresh: () -> Unit,
    onRebind: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    attribution: String? = null,
) {
    val separator = stringResource(R.string.game_book_list_separator)
    val date = formatShelfBookDate(fetchedAt)
    val sourceText = if (sources.isEmpty()) {
        stringResource(R.string.game_book_reader_source_nextmoe, date)
    } else {
        val names = sources.take(4).map { ratingSourceLabel(it) }
        stringResource(R.string.game_book_reader_source, names.joinToString(separator), date)
    }
    Column(modifier.fillMaxWidth().padding(top = 18.dp)) {
        ShelfBookOrnamentDivider()
        if (attribution != null) {
            Text(
                attribution,
                style = ReaderBody,
                color = SecondaryTextColor,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
        Text(
            sourceText,
            style = ReaderBody,
            color = SecondaryTextColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = if (attribution == null) 8.dp else 2.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BlurCrossfade(refreshing) { busy ->
                if (busy) {
                    Text(
                        stringResource(R.string.game_book_reader_refreshing),
                        style = ReaderStrong,
                        color = SecondaryTextColor,
                        modifier = Modifier.heightIn(min = 32.dp).padding(vertical = 6.dp).breathing(),
                    )
                } else {
                    ReaderLink(
                        stringResource(R.string.game_book_reader_refresh),
                        onClick = onRefresh,
                        enabled = enabled && !refreshing,
                        chevron = false,
                    )
                }
            }
            if (onRebind != null) {
                ReaderLink(stringResource(R.string.game_book_reader_rebind), onClick = onRebind, enabled = enabled, chevron = false)
            }
        }
    }
}

/** 页尾两端渐隐、中心镶菱的饰线（与扉页同款）。 */
@Composable
internal fun ShelfBookOrnamentDivider() {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        ShelfBookOrnamentRule(width = 64.dp)
    }
}

/** 未匹配：一句说明 → 「可能是这部」候选 → 「手动查找作品」。 */
@Composable
private fun ReaderUnbound(
    reader: ShelfBookReader,
    enabled: Boolean,
    onOpenLeaf: () -> Unit,
    tabMotion: ShelfBookTabLayer?,
    tabRole: ShelfBookTabRole,
) {
    Column(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ShelfBookOrnamentRule(width = 64.dp, modifier = Modifier.readerBlock(tabMotion, tabRole, 0))
        Text(
            stringResource(R.string.game_book_reader_unbound),
            style = ReaderBody,
            color = SecondaryTextColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp, start = 8.dp, end = 8.dp).readerBlock(tabMotion, tabRole, 1),
        )
        Column(Modifier.fillMaxWidth().readerBlock(tabMotion, tabRole, 2)) {
            when (val found = reader.suggestions) {
                ReaderLoad.Idle, ReaderLoad.Loading -> ReaderWaiting(stringResource(R.string.game_book_reader_loading))
                is ReaderLoad.Failed -> ReaderFailure(found.error, onRetry = reader::retrySuggestions, enabled = enabled)
                is ReaderLoad.Ready -> if (found.value.isEmpty()) {
                    Text(
                        stringResource(R.string.game_book_reader_no_suggestion),
                        style = ReaderBody,
                        color = SecondaryTextColor.copy(alpha = 0.8f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                    )
                } else {
                    ReaderSectionLabel(stringResource(R.string.game_book_reader_suggest))
                    found.value.forEach { candidate ->
                        ReaderCandidateRow(
                            candidate = candidate,
                            busy = reader.bindingCandidateId == candidate.id,
                            enabled = enabled && reader.bindingCandidateId == null,
                            onClick = { reader.bind(candidate) },
                        )
                    }
                }
            }
        }
        ReaderLink(
            label = stringResource(R.string.game_book_reader_bind_search),
            onClick = {
                onOpenLeaf()
                reader.bindDialogOpen = true
            },
            enabled = enabled && reader.bindingCandidateId == null,
            modifier = Modifier.padding(top = 12.dp).readerBlock(tabMotion, tabRole, 3),
        )
    }
}

/** 一个候选：封面小图 + 书名 / 原名 / 发售日 + 「就是它」，整行荧光笔按压。 */
@Composable
private fun ReaderCandidateRow(candidate: CoverSearchCandidate, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val date = remember(candidate.detail) { CANDIDATE_DATE.find(candidate.detail)?.value }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .then(if (enabled) Modifier.shelfBookMarker(interaction, ShelfBookMarker) else Modifier)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp)
            .semantics(mergeDescendants = true) { },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReaderPicture(
            url = candidate.coverUrl.takeIf { it.isNotBlank() },
            aspect = 3f / 4f,
            placeholder = candidate.title.take(1),
            modifier = Modifier.size(36.dp, 48.dp),
        )
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(candidate.title, style = ReaderStrong, color = TextColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val sub = listOfNotNull(candidate.subtitle.takeIf { it.isNotBlank() }, date).joinToString(" · ")
            if (sub.isNotEmpty()) {
                Text(sub, style = ReaderBody, color = SecondaryTextColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val label = stringResource(R.string.game_book_reader_bind_action)
        Text(
            label,
            style = ReaderStrong,
            color = if (enabled || busy) ReaderLink else SecondaryTextColor.copy(alpha = 0.5f),
            modifier = if (busy) Modifier.breathing() else Modifier,
        )
    }
}

private val CANDIDATE_DATE = Regex("""\d{4}-\d{2}-\d{2}""")

// ============================================================================================
// 攻略
// ============================================================================================

/** 「攻略」栏：概要与达成进度 → 来源图例 / 提示 → 按路线分组的路线卡 → 出处。 */
@Composable
internal fun ShelfBookGuideTab(
    reader: ShelfBookReader,
    compact: Boolean,
    tabMotion: ShelfBookTabLayer?,
    tabRole: ShelfBookTabRole,
    enabled: Boolean,
    onOpenLeaf: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val notes by remember(reader.game.uri) { GameNotesStore.observe(context, reader.game.uri) }
        .collectAsStateWithLifecycle(initialValue = null)
    val notesFailure by remember(reader.game.uri) { GameNotesStore.observeFailure(reader.game.uri) }
        .collectAsStateWithLifecycle()
    val local by remember(reader.game.uri) { LocalGuideStore.observe(context, reader.game.uri) }
        .collectAsStateWithLifecycle(initialValue = null)
    val loadRemote = local != null && local?.guide == null
    LaunchedEffect(reader, loadRemote) {
        if (loadRemote) reader.ensureWalkthroughs()
    }
    val state = localGuidePageState(local) ?: guidePageState(reader)
    val openImport = {
        onOpenLeaf()
        reader.openDetail(ReaderDetail.LocalPicker)
    }
    ReaderPageSwap(state, kindOf = { it.kind }, kinds = GuidePage.KINDS, compact = compact) { page ->
        when (page) {
            is GuidePage.Waiting -> ReaderColumn(compact) {
                page.sources?.let { GuideSourceChoices(it, enabled, reader::selectWalkthrough) }
                ReaderWaiting(stringResource(R.string.game_book_guide_loading))
            }
            is GuidePage.Failure -> ReaderColumn(compact) {
                page.sources?.let { GuideSourceChoices(it, enabled, reader::selectWalkthrough) }
                ReaderFailure(page.error, onRetry = page.retry, enabled = enabled)
                GuideImportEntry(enabled = enabled, onImport = openImport, modifier = Modifier.readerBlock(tabMotion, tabRole, 3))
            }
            GuidePage.Unbound -> ReaderColumn(compact) {
                ReaderUnbound(reader, enabled = enabled, onOpenLeaf = onOpenLeaf, tabMotion = tabMotion, tabRole = tabRole)
                GuideImportEntry(enabled = enabled, onImport = openImport, modifier = Modifier.readerBlock(tabMotion, tabRole, 4))
            }
            is GuidePage.Empty -> ReaderColumn(compact) {
                GuideEmpty(tabMotion, tabRole)
                GuideImportEntry(enabled = enabled, onImport = openImport, modifier = Modifier.readerBlock(tabMotion, tabRole, 3))
                ReaderSourceFooter(
                    sources = emptyList(),
                    fetchedAt = page.fetchedAt,
                    refreshing = page.refreshing,
                    enabled = enabled,
                    onRefresh = reader::refreshGuide,
                    modifier = Modifier.readerBlock(tabMotion, tabRole, 4),
                )
            }
            is GuidePage.Local -> GuideLocalContent(
                reader = reader,
                guide = page.guide,
                compact = compact,
                tabMotion = tabMotion,
                tabRole = tabRole,
                enabled = enabled,
                onOpenLeaf = onOpenLeaf,
            )
            is GuidePage.Ready -> GuideContent(
                onOpenLeaf = onOpenLeaf,
                reader = reader,
                walkthrough = page.walkthrough,
                sources = page.sources,
                notes = notes,
                notesFailure = notesFailure,
                compact = compact,
                tabMotion = tabMotion,
                tabRole = tabRole,
                enabled = enabled,
            )
        }
    }
}

private data class GuideSources(
    val items: List<WalkthroughSummary>,
    val selectedId: String?,
    val refreshing: Boolean,
)

private sealed interface GuidePage {
    val kind: Int

    companion object {
        const val KINDS = 6
    }

    data class Waiting(val sources: GuideSources? = null) : GuidePage {
        override val kind = 0
    }

    data class Failure(val error: GuideErrorCode, val retry: () -> Unit, val sources: GuideSources? = null) : GuidePage {
        override val kind = 1
    }

    data object Unbound : GuidePage {
        override val kind = 2
    }

    data class Empty(val fetchedAt: Long, val refreshing: Boolean) : GuidePage {
        override val kind = 3
    }

    data class Ready(
        val walkthrough: Walkthrough,
        val sources: GuideSources,
    ) : GuidePage {
        override val kind = 4
    }

    /** 玩家从游戏目录导入的 txt 攻略（有就优先读它）。 */
    data class Local(val guide: LocalGuide) : GuidePage {
        override val kind = 5
    }
}

/** 导入的攻略还没读盘时先等；有导入的攻略就读它；没有时按信息源走（返回 null）。 */
private fun localGuidePageState(slot: LocalGuideSlot?): GuidePage? = when {
    slot == null -> GuidePage.Waiting()
    slot.guide != null -> GuidePage.Local(slot.guide)
    else -> null
}

private fun guidePageState(reader: ShelfBookReader): GuidePage = when (val binding = reader.binding) {
    ReaderBinding.Resolving -> GuidePage.Waiting()
    is ReaderBinding.Failed -> GuidePage.Failure(binding.error, reader::retryBinding)
    ReaderBinding.Unbound -> GuidePage.Unbound
    is ReaderBinding.Bound -> when (val list = reader.walkthroughs) {
        ReaderLoad.Idle, ReaderLoad.Loading -> GuidePage.Waiting()
        is ReaderLoad.Failed -> GuidePage.Failure(list.error, reader::retryWalkthroughs)
        is ReaderLoad.Ready -> if (list.value.items.isEmpty()) {
            GuidePage.Empty(list.value.fetchedAt, list.refreshing)
        } else {
            val sources = GuideSources(list.value.items, reader.selectedWalkthroughId, list.refreshing)
            when (val chart = reader.chart) {
                ReaderLoad.Idle, ReaderLoad.Loading -> GuidePage.Waiting(sources)
                is ReaderLoad.Failed -> GuidePage.Failure(chart.error, reader::retryChart, sources)
                is ReaderLoad.Ready -> GuidePage.Ready(chart.value, sources)
            }
        }
    }
}

@Composable
private fun GuideEmpty(tabMotion: ShelfBookTabLayer?, tabRole: ShelfBookTabRole) {
    Column(Modifier.fillMaxWidth().padding(top = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ShelfBookOrnamentRule(width = 64.dp, modifier = Modifier.readerBlock(tabMotion, tabRole, 0))
        Text(
            stringResource(R.string.game_book_guide_empty),
            style = ReaderBody,
            color = SecondaryTextColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp, start = 8.dp, end = 8.dp).readerBlock(tabMotion, tabRole, 1),
        )
        Text(
            stringResource(R.string.game_book_guide_empty_hint),
            style = ReaderBody,
            color = SecondaryTextColor.copy(alpha = 0.75f),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp, start = 8.dp, end = 8.dp).readerBlock(tabMotion, tabRole, 2),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuideContent(
    onOpenLeaf: () -> Unit,
    reader: ShelfBookReader,
    walkthrough: Walkthrough,
    sources: GuideSources,
    notes: GameNotes?,
    notesFailure: GameNotesFailure?,
    compact: Boolean,
    tabMotion: ShelfBookTabLayer?,
    tabRole: ShelfBookTabRole,
    enabled: Boolean,
) {
    val langs = readerLanguages()
    val context = LocalContext.current.applicationContext
    val gameUri = reader.game.uri
    val summary = walkthrough.summary
    val reached = notes?.reached(summary.id).orEmpty()
    val groups = remember(walkthrough) { walkthrough.routeGroups() }
    val reachedCount = remember(walkthrough, reached) { walkthrough.endings.count { it.key in reached } }
    // 每条路线展开与否（「全部展开 / 全部收起」一次改全部）；换一篇攻略就重来
    val expansionByKey = remember(summary.id) { mutableMapOf<String, MutableState<Boolean>>() }
    val expanded = remember(expansionByKey, walkthrough) {
        walkthrough.segments.map { segment -> expansionByKey.getOrPut(segment.key) { mutableStateOf(false) } }
    }
    ReaderColumn(compact) {
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp).readerBlock(tabMotion, tabRole, 0),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.game_book_guide_summary, walkthrough.endings.size, walkthrough.saves.size),
                style = ReaderBody,
                color = SecondaryTextColor,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BlurCrossfade(reachedCount, contentAlignment = Alignment.CenterEnd) { count ->
                Text(
                    stringResource(R.string.game_book_guide_progress, count, walkthrough.endings.size),
                    style = ReaderStrong,
                    color = if (count > 0) CurrentBookPaperPalette.dangerInk else SecondaryTextColor,
                    maxLines = 1,
                )
            }
        }
        GuideSourceChoices(sources, enabled, reader::selectWalkthrough, Modifier.readerBlock(tabMotion, tabRole, 1))
        if (notesFailure != null && walkthrough.endings.isNotEmpty()) {
            NotesFailure(notesFailure, enabled) { GameNotesStore.retry(context, gameUri) }
        }
        Column(Modifier.fillMaxWidth().padding(top = 8.dp).readerBlock(tabMotion, tabRole, 1)) {
            if (summary.routeHints) ReaderNote(stringResource(R.string.game_book_guide_route_hints))
            summary.releaseTitle?.let { ReaderNote(stringResource(R.string.game_book_guide_release, it)) }
            walkthrough.legend.forEach { line -> ReaderNote(line.pick(langs).value) }
            if (walkthrough.segments.size > 1) {
                GuideRouteExpandAll(
                    expanded,
                    enabled,
                    modifier = Modifier.align(Alignment.End),
                )
            }
        }
        groups.forEachIndexed { groupIndex, group ->
            val order = 2 + groupIndex
            Column(Modifier.fillMaxWidth().readerBlock(tabMotion, tabRole, order)) {
                val title = group.section?.title?.pick(langs)?.value ?: stringResource(R.string.game_book_guide_other_routes)
                ReaderSectionLabel(title)
                // 这条路线关于谁：钉到目录里的角色点开就是角色页
                val cast = group.section?.characterKeys.orEmpty()
                    .mapNotNull { key -> walkthrough.characters.firstOrNull { it.key == key } }
                    .distinctBy { it.key }
                if (cast.isNotEmpty()) {
                    FlowRow(
                        Modifier.padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        cast.forEach { character ->
                            val name = characterDisplayName(character.name, langs)
                            val id = character.characterId
                            ReaderLink(
                                label = name,
                                onClick = {
                                    if (id != null) {
                                        onOpenLeaf()
                                        reader.openDetail(ReaderDetail.Character(id, name))
                                    }
                                },
                                enabled = enabled && id != null,
                            )
                        }
                    }
                }
                group.segmentIndices.forEach { index ->
                    GuideRouteCard(
                        walkthrough = walkthrough,
                        index = index,
                        reached = reached,
                        langs = langs,
                        enabled = enabled,
                        endingEnabled = enabled && notes != null,
                        expanded = expanded[index],
                        onToggleEnding = { key ->
                            MotionHaptics.perform(MotionHaptics.Kind.Confirm)
                            GameNotesStore.toggleEnding(context, gameUri, summary.id, key)
                        },
                    )
                }
            }
        }
        val origin = listOfNotNull(sourceHost(summary), summary.sourceAuthor, summary.sourceUpdatedOn).joinToString(" · ")
        ReaderSourceFooter(
            sources = emptyList(),
            fetchedAt = walkthrough.fetchedAt,
            refreshing = sources.refreshing,
            enabled = enabled,
            onRefresh = reader::refreshGuide,
            modifier = Modifier.readerBlock(tabMotion, tabRole, 2 + groups.size),
            attribution = stringResource(R.string.game_book_guide_attribution, origin),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuideSourceChoices(
    sources: GuideSources,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (sources.items.size <= 1) return
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 8.dp).then(modifier),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        sources.items.forEachIndexed { index, item ->
            GuideSourceChip(
                label = "${index + 1} · ${sourceHost(item)}",
                selected = item.id == sources.selectedId,
                enabled = enabled && !sources.refreshing,
                onClick = { onSelect(item.id) },
            )
        }
    }
}

/** 信息源没有攻略时：一句说明 + 「从游戏目录导入 txt 攻略」。 */
@Composable
private fun GuideImportEntry(enabled: Boolean, onImport: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(top = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ShelfBookOrnamentDivider()
        Text(
            stringResource(R.string.game_book_local_import_hint),
            style = ReaderBody,
            color = SecondaryTextColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp, start = 8.dp, end = 8.dp),
        )
        ReaderLink(
            label = stringResource(R.string.game_book_local_import),
            onClick = onImport,
            enabled = enabled,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

// ---- 导入的 txt 攻略 ----

/** 导入的攻略正文：书名栏（文件名、大小与字数、章节目录）→ 这一页 → 翻页（页码）→ 出处（更换 / 移除）。换页时回到页首。 */
@Composable
private fun GuideLocalContent(
    reader: ShelfBookReader,
    guide: LocalGuide,
    compact: Boolean,
    tabMotion: ShelfBookTabLayer?,
    tabRole: ShelfBookTabRole,
    enabled: Boolean,
    onOpenLeaf: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val gameUri = reader.game.uri
    val document = guide.document
    val pageCount = document.pages.size
    val index = guide.page.coerceIn(0, pageCount - 1)
    val pageScroll = LocalShelfBookPageScroll.current
    val scroll = pageScroll ?: rememberScrollState()
    val currentPage = guide.importedAt to index
    var previousPage by remember { mutableStateOf(currentPage) }
    LaunchedEffect(scroll, currentPage) {
        if (pageScroll == null || previousPage != currentPage) {
            if (scroll.value != 0) scroll.scrollTo(0)
        }
        previousPage = currentPage
    }
    val turnTo = { target: Int -> LocalGuideStore.rememberPage(context, gameUri, target) }
    val open = { detail: ReaderDetail ->
        onOpenLeaf()
        reader.openDetail(detail)
    }
    ReaderColumn(compact, scroll) {
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp).readerBlock(tabMotion, tabRole, 0),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                guide.fileName.substringAfterLast('/'),
                style = ReaderStrong,
                color = TextColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            Modifier.fillMaxWidth().readerBlock(tabMotion, tabRole, 1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT
            Text(
                stringResource(
                    R.string.game_book_local_meta,
                    ByteFormats.formatBinarySize(guide.sourceBytes),
                    java.text.NumberFormat.getIntegerInstance(locale).format(document.charCount),
                ),
                style = ReaderBody,
                color = SecondaryTextColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (document.sections.size > 1) {
                ReaderLink(
                    stringResource(R.string.game_book_local_contents),
                    onClick = { open(ReaderDetail.LocalContents) },
                    enabled = enabled,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        Box(Modifier.fillMaxWidth().readerBlock(tabMotion, tabRole, 2)) {
            BlurCrossfade(index, contentAlignment = Alignment.TopStart) { shown ->
                document.pages.getOrNull(shown)?.let { LocalGuidePageBody(it) }
            }
        }
        LocalGuidePager(
            index = index,
            count = pageCount,
            enabled = enabled,
            onTurn = turnTo,
            modifier = Modifier.readerBlock(tabMotion, tabRole, 3),
        )
        Column(
            Modifier.fillMaxWidth().padding(top = 18.dp).readerBlock(tabMotion, tabRole, 4),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ShelfBookOrnamentDivider()
            Text(
                stringResource(R.string.game_book_local_source, guide.fileName),
                style = ReaderBody,
                color = SecondaryTextColor,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Text(
                stringResource(R.string.game_book_local_imported_on, formatShelfBookDate(guide.importedAt), localGuideCharsetLabel(guide.charset)),
                style = ReaderBody,
                color = SecondaryTextColor.copy(alpha = 0.75f),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                ReaderLink(
                    stringResource(R.string.game_book_local_replace),
                    onClick = { open(ReaderDetail.LocalPicker) },
                    enabled = enabled,
                    chevron = false,
                )
                ReaderLink(
                    stringResource(R.string.game_book_local_remove),
                    onClick = { open(ReaderDetail.LocalRemove) },
                    enabled = enabled,
                    chevron = false,
                )
            }
        }
    }
}

/** 攻略的一页：章名（一章分几页时带「本章第几页」）、段落、小标题、选项 / 步骤、注释与分隔线。 */
@Composable
private fun LocalGuidePageBody(page: LocalGuidePage) {
    Column(Modifier.fillMaxWidth()) {
        ReaderSectionLabel(
            page.title ?: stringResource(R.string.game_book_local_opening),
            trailing = if (page.parts > 1) "${page.part + 1}/${page.parts}" else null,
        )
        val prose = ReaderBody.copy(lineHeight = LOCAL_GUIDE_LINE_HEIGHT.em)
        page.blocks.forEach { block ->
            when (block) {
                is LocalGuideBlock.Paragraph -> Text(
                    block.text,
                    style = prose,
                    color = TextColor,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                )
                is LocalGuideBlock.Heading -> Text(
                    block.text,
                    style = ReaderStrong,
                    color = TextColor,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 2.dp).semantics { heading() },
                )
                is LocalGuideBlock.Choice -> Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(
                        localGuideMarker(block.marker),
                        style = ReaderStrong,
                        color = ReaderLink,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                    Text(block.text, style = prose, color = TextColor, modifier = Modifier.weight(1f))
                }
                is LocalGuideBlock.Note -> ReaderNote(block.text)
                LocalGuideBlock.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    ShelfBookOrnamentRule(width = 48.dp)
                }
            }
        }
    }
}

/** 选项 / 步骤前面的记号：编号原样，箭头类统一成「→」，其余项目符号统一成中点。 */
internal fun localGuideMarker(marker: String): String = when {
    marker.isEmpty() -> "\u30FB"
    marker.first().isDigit() || marker.first() in '①'..'⑳' || marker.startsWith("(") || marker.startsWith("（") -> marker
    marker in LOCAL_GUIDE_ARROWS -> "→"
    else -> "\u30FB"
}

private val LOCAL_GUIDE_ARROWS = setOf("→", "⇒", "⇨", "▶", "►", "▷", "＞", ">")

/** 编码名按大家熟悉的叫法印：Java 的 windows-31j 就是 Shift_JIS。 */
internal fun localGuideCharsetLabel(charset: String): String = when (charset.lowercase(Locale.ROOT)) {
    "windows-31j", "shift_jis", "ms932" -> "Shift_JIS"
    "utf-16le", "utf-16be" -> "UTF-16"
    else -> charset
}

/** 翻页：「‹ 上一页」「下一页 ›」，中间是页码。 */
@Composable
private fun LocalGuidePager(index: Int, count: Int, enabled: Boolean, onTurn: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        ReaderLink(
            stringResource(R.string.game_book_local_prev),
            onClick = { onTurn(index - 1) },
            enabled = enabled && index > 0,
            chevron = false,
            backChevron = true,
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            BlurCrossfade(index) { shown ->
                Text("${shown + 1} / $count", style = ReaderBody, color = SecondaryTextColor)
            }
        }
        ReaderLink(
            stringResource(R.string.game_book_local_next),
            onClick = { onTurn(index + 1) },
            enabled = enabled && index < count - 1,
        )
    }
}

/** 攻略站：取来源页的域名，没有页面（NextMoe 上直接写的攻略）时用来源名。 */
private fun sourceHost(summary: WalkthroughSummary): String =
    summary.sourceUrl?.substringAfter("://")?.substringBefore('/')?.removePrefix("www.")?.takeIf { it.isNotBlank() }
        ?: summary.source

@Composable
private fun GuideSourceChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = if (selected) ReaderStrong else ReaderBody,
        color = if (selected) TextColor else SecondaryTextColor,
        maxLines = 1,
        modifier = Modifier
            .pressSquish(enabled = enabled && !selected)
            .selectable(
                selected = selected,
                interactionSource = null,
                indication = null,
                enabled = enabled && !selected,
                role = Role.Tab,
                onClick = onClick,
            )
            .border(if (selected) 1.dp else 0.6.dp, TextColor.copy(alpha = if (selected) 0.4f else 0.18f), AppComponentShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun GuideRouteExpandAll(
    expanded: List<MutableState<Boolean>>,
    enabled: Boolean,
    modifier: Modifier,
) {
    val allExpanded by remember(expanded) { derivedStateOf(structuralEqualityPolicy()) { expanded.all { it.value } } }
    ReaderLink(
        stringResource(if (allExpanded) R.string.game_book_guide_collapse_all else R.string.game_book_guide_expand_all),
        onClick = {
            val target = !allExpanded
            expanded.forEach { it.value = target }
        },
        enabled = enabled,
        chevron = false,
        modifier = modifier,
    )
}

/**
 * 一条路线：「01  ユカリ END  HE  [已达成]」/「读取『存档 2』· 存于第 1 条第 7 步后」。轻点展开这条路线的选项
 * （默认收起，免得一翻开就被剧透结局以外的东西）；右侧的印记轻点即盖上 / 揭掉「已达成」朱印。
 */
@Composable
private fun GuideRouteCard(
    walkthrough: Walkthrough,
    index: Int,
    reached: Set<String>,
    langs: List<String>,
    enabled: Boolean,
    endingEnabled: Boolean,
    expanded: MutableState<Boolean>,
    onToggleEnding: (String) -> Unit,
) {
    val segment = walkthrough.segments[index]
    val ending = walkthrough.ending(segment.to.key)?.takeIf { segment.to.type == WalkthroughNode.ENDING }
    val destination = when {
        ending != null -> ending.name.pick(langs).value
        segment.to.type == WalkthroughNode.COLLECT -> stringResource(R.string.game_book_guide_to_collect)
        segment.to.type == WalkthroughNode.ENDING -> stringResource(R.string.game_book_guide_to_ending)
        else -> stringResource(R.string.game_book_guide_to_open)
    }
    val origin = routeOrigin(walkthrough, index, langs)
    val steps = remember(segment) { segment.steps.count { it.isNumbered } }
    val interaction = remember { MutableInteractionSource() }
    val stepsText = stringResource(R.string.game_book_guide_steps, steps)
    val badge = ending?.let { endingBadge(it) }
    val badgeColor = SecondaryTextColor
    val title = remember(destination, badge, badgeColor) {
        buildAnnotatedString {
            append(destination)
            if (badge != null) {
                append("  ")
                withStyle(SpanStyle(color = badgeColor, fontWeight = FontWeight.Normal)) { append(badge) }
            }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .shelfBookMarker(interaction, ShelfBookMarker)
                    .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button) {
                        expanded.value = !expanded.value
                    }
                    .padding(vertical = 5.dp)
                    .semantics(mergeDescendants = true) { stateDescription = stepsText },
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    remember(index) { String.format(Locale.ROOT, "%02d", index + 1) },
                    style = ReaderStrong,
                    color = SecondaryTextColor,
                    modifier = Modifier.width(READER_NUMBER_WIDTH),
                )
                Column(Modifier.weight(1f)) {
                    Text(title, style = ReaderStrong, color = TextColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        "$origin · $stepsText",
                        style = ReaderBody,
                        color = SecondaryTextColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (ending != null) {
                GuideSeal(
                    reached = ending.key in reached,
                    enabled = endingEnabled,
                    onClick = { onToggleEnding(ending.key) },
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        GuideRouteSteps(walkthrough, index, langs, expanded)
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = READER_NUMBER_WIDTH)
                .height(0.6.dp)
                .background(TextColor.copy(alpha = 0.08f)),
        )
    }
}

@Composable
private fun GuideRouteSteps(walkthrough: Walkthrough, index: Int, langs: List<String>, expanded: State<Boolean>) {
    ExpandVisibility(visible = expanded.value) {
        GuideSteps(walkthrough, index, langs, Modifier.padding(start = READER_NUMBER_WIDTH, bottom = 8.dp))
    }
}

/** 这条路线从哪里开始：「从『开始』开始」「读取『存档 2』· 存于第 1 条第 7 步后」「『X END』之后」。 */
@Composable
private fun routeOrigin(walkthrough: Walkthrough, index: Int, langs: List<String>): String {
    val segment = walkthrough.segments[index]
    val from = segment.from
    return when (from.type) {
        WalkthroughNode.SAVE -> {
            val label = from.key?.let { walkthrough.saves[it]?.pick(langs)?.value } ?: from.key.orEmpty()
            val load = stringResource(R.string.game_book_guide_from_save, label)
            val where = from.key?.let { walkthrough.saveOrigins[it] }?.takeIf { it.segmentIndex != index }
            when {
                where == null -> load
                where.stepNumber == 0 -> load + " · " + stringResource(R.string.game_book_guide_save_origin_start, where.segmentIndex + 1)
                else -> load + " · " + stringResource(R.string.game_book_guide_save_origin, where.segmentIndex + 1, where.stepNumber)
            }
        }
        WalkthroughNode.ENDING -> stringResource(
            R.string.game_book_guide_from_ending,
            walkthrough.ending(from.key)?.name?.pick(langs)?.value ?: from.key.orEmpty(),
        )
        else -> stringResource(
            R.string.game_book_guide_from_entry,
            from.key?.let { walkthrough.entries[it]?.pick(langs)?.value } ?: walkthrough.entries.values.firstOrNull()?.pick(langs)?.value.orEmpty(),
        )
    }
}

@Composable
private fun endingBadge(ending: WalkthroughEnding): String? = when (ending.type) {
    "heroine" -> stringResource(R.string.game_book_ending_heroine)
    "true" -> stringResource(R.string.game_book_ending_true)
    "normal" -> stringResource(R.string.game_book_ending_normal)
    "bad" -> stringResource(R.string.game_book_ending_bad)
    "harem" -> stringResource(R.string.game_book_ending_harem)
    "after" -> stringResource(R.string.game_book_ending_after)
    "other" -> ending.otherLabel ?: stringResource(R.string.game_book_ending_other)
    else -> null
}

/**
 * 「已达成」朱印：一方按字宽排的长方印。没盖时是同样大小的空白虚线印框（留着盖章的位置，不印字免得被读成已达成）；
 * 盖上后是朱砂色双线印、略歪一点，像手盖的。两种状态尺寸相同（换印不挤动旁边的字），换印用模糊替换，盖上时给一次确认触觉。
 */
@Composable
private fun GuideSeal(reached: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val ink = CurrentBookPaperPalette.dangerInk
    val idle = SecondaryTextColor.copy(alpha = 0.45f)
    val action = stringResource(if (reached) R.string.game_book_guide_unmark else R.string.game_book_guide_mark)
    val stamp = stringResource(R.string.game_book_guide_reached)
    val shape = remember { RoundedCornerShape(3.dp) }
    Box(
        modifier
            .heightIn(min = 44.dp)
            .pressSquish(enabled = enabled)
            .toggleable(
                value = reached,
                interactionSource = null,
                indication = null,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = { onClick() },
            )
            .semantics { contentDescription = action },
        contentAlignment = Alignment.Center,
    ) {
        BlurCrossfade(reached, contentAlignment = Alignment.Center) { on ->
            val text = @Composable { color: Color ->
                Text(
                    stamp,
                    style = ReaderStrong,
                    color = color,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp).clearAndSetSemantics { },
                )
            }
            if (on) {
                Box(
                    Modifier
                        .graphicsLayer { rotationZ = READER_SEAL_TILT }
                        .border(1.2.dp, ink.copy(alpha = 0.9f), shape)
                        .padding(2.dp)
                        .border(0.5.dp, ink.copy(alpha = 0.55f), shape),
                ) { text(ink) }
            } else {
                Box(
                    Modifier
                        .padding(2.dp)
                        .drawBehind {
                            drawRoundRect(
                                color = idle,
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(
                                    width = 1.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.5.dp.toPx())),
                                ),
                            )
                        },
                ) { text(Color.Transparent) }
            }
        }
    }
}

/** 一条路线展开后的步骤：条件 / 前置结局 → 编号选项（原文 + 译文、或选、备注、成就）· 存档记号 · 小标题。 */
@Composable
private fun GuideSteps(walkthrough: Walkthrough, index: Int, langs: List<String>, modifier: Modifier = Modifier) {
    val segment = walkthrough.segments[index]
    val separator = stringResource(R.string.game_book_list_separator)
    Column(modifier.fillMaxWidth()) {
        segment.condition?.let { condition ->
            ReaderNote(stringResource(R.string.game_book_guide_condition, condition.pick(langs).value))
        }
        if (segment.requiresEndings.isNotEmpty()) {
            val names = segment.requiresEndings.mapNotNull { key -> walkthrough.ending(key)?.name?.pick(langs)?.value }
            if (names.isNotEmpty()) ReaderNote(stringResource(R.string.game_book_guide_requires, names.joinToString(separator)))
        }
        var number = 0
        segment.steps.forEach { step ->
            when (step.type) {
                WalkthroughStep.CHOICE, WalkthroughStep.ACTION -> if (step.isNumbered) GuideStepRow(++number, step, langs)
                WalkthroughStep.SAVE -> {
                    val label = step.saveKey?.let { walkthrough.saves[it]?.pick(langs)?.value } ?: step.saveKey.orEmpty()
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        ShelfBookOrnamentRule(width = 18.dp)
                        Text(label, style = ReaderStrong, color = ReaderLink, modifier = Modifier.padding(start = 6.dp))
                    }
                }
                WalkthroughStep.HEADING -> step.text?.let { text ->
                    Text(
                        text.pick(langs).value,
                        style = ReaderStrong,
                        color = SecondaryTextColor,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                    )
                }
                else -> step.text?.let { text -> ReaderNote(text.pick(langs).value, mark = "·") }
            }
        }
    }
}

/** 一步选项：编号、原文（游戏里看到的字）、译文（与原文不同才印）、或选、攻略备注、成就记号。动作类步骤前加「◇」。 */
@Composable
private fun GuideStepRow(number: Int, step: WalkthroughStep, langs: List<String>) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).semantics(mergeDescendants = true) { }) {
        Text(
            String.format(Locale.ROOT, "%02d", number),
            style = ReaderBody,
            color = SecondaryTextColor.copy(alpha = 0.8f),
            modifier = Modifier.width(26.dp),
        )
        Column(Modifier.weight(1f)) {
            step.text?.let { text ->
                Text(
                    (if (step.type == WalkthroughStep.ACTION) "◇ " else "") + text.original.value,
                    style = ReaderBody.copy(fontWeight = FontWeight.Medium),
                    color = TextColor,
                )
                val translated = text.pick(langs).takeIf { it !== text.original && it.value != text.original.value }
                translated?.let { Text(it.value, style = ReaderBody, color = SecondaryTextColor) }
            }
            step.alternatives.forEach { alt ->
                Text(stringResource(R.string.game_book_guide_alternative, alt.original.value), style = ReaderBody, color = SecondaryTextColor)
            }
            step.remark?.let { remark ->
                Text(stringResource(R.string.game_book_guide_remark, remark.pick(langs).value), style = ReaderBody, color = SecondaryTextColor)
            }
            if (step.achievement) {
                Text("★ " + stringResource(R.string.game_book_guide_achievement), style = ReaderBody, color = ReaderLink)
            }
        }
    }
}

// ============================================================================================
// 手记
// ============================================================================================

/**
 * 「手记」栏：一张横线纸，写下这部作品的感想、进度或备忘；停笔一会儿自动保存，翻到别的栏 / 合上书时立即保存。
 * 页脚是最后编辑时间、字数与攻略里盖过的「已达成」数。只存在本机。
 */
@Composable
internal fun ShelfBookNotesTab(
    reader: ShelfBookReader,
    compact: Boolean,
    tabMotion: ShelfBookTabLayer?,
    tabRole: ShelfBookTabRole,
    enabled: Boolean,
    onOpenShare: () -> Unit,
) {
    val game = reader.game
    val context = LocalContext.current.applicationContext
    val notes = remember(game.uri) { GameNotesStore.observe(context, game.uri) }
        .collectAsStateWithLifecycle(initialValue = null)
    val notesFailure by remember(game.uri) { GameNotesStore.observeFailure(game.uri) }.collectAsStateWithLifecycle()
    // 本地编辑稿：没动过笔时直接显示存档里的字；一旦输入就以编辑稿为准（流里的回写不打断光标）
    val draft = rememberSaveable(game.uri) { mutableStateOf<String?>(null) }
    val loaded by remember(notes) { derivedStateOf { notes.value != null } }
    if (!loaded) {
        val failure = notesFailure
        ReaderColumn(compact) {
            if (failure == null) {
                ReaderWaiting(stringResource(R.string.common_loading))
            } else {
                NotesFailure(failure, enabled) { GameNotesStore.retry(context, game.uri) }
                Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
                    ReaderLink(stringResource(R.string.game_book_share), enabled = enabled, onClick = onOpenShare)
                }
            }
        }
        return
    }
    val text = { draft.value ?: notes.value?.text }
    NotesDraftSave(game.uri, draft)
    val focus = LocalFocusManager.current
    DisposableEffect(game.uri) {
        onDispose {
            draft.value?.let { GameNotesStore.submitText(context, game.uri, it) }
            focus.clearFocus(force = true)
        }
    }
    val column: @Composable ColumnScope.() -> Unit = {
        NotesHeader(notes, Modifier.readerBlock(tabMotion, tabRole, 0))
        notesFailure?.let { failure ->
            NotesFailure(failure, enabled) {
                draft.value?.let { GameNotesStore.submitText(context, game.uri, it) }
                GameNotesStore.retry(context, game.uri)
            }
        }
        NotesPaper(
            text = text,
            onValueChange = { draft.value = it.take(GameNotesStore.MAX_TEXT_CHARS) },
            enabled = enabled,
            minHeight = if (compact) NOTES_COMPACT_MIN_HEIGHT else 0.dp,
            modifier = (if (compact) Modifier else Modifier.weight(1f)).readerBlock(tabMotion, tabRole, 1),
        )
        // 分享：推入单独的分享页（书笺图片 / 游玩数据，复制全文也在那里），每次进入固定停在书笺第一个模板
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).readerBlock(tabMotion, tabRole, 2), contentAlignment = Alignment.Center) {
            ReaderLink(
                stringResource(R.string.game_book_share),
                onClick = {
                    // 先把还在防抖里的最后几笔交出去，分享页读到的就是屏幕上的字
                    draft.value?.let { GameNotesStore.submitText(context, game.uri, it) }
                    focus.clearFocus(force = true)
                    onOpenShare()
                },
                enabled = enabled,
            )
        }
        NotesCount(text, Modifier.fillMaxWidth().readerBlock(tabMotion, tabRole, 3))
    }
    if (compact) {
        Column(Modifier.fillMaxWidth(), content = column)
    } else {
        Column(Modifier.fillMaxSize(), content = column)
    }
}

@Composable
private fun NotesFailure(failure: GameNotesFailure, enabled: Boolean, onRetry: () -> Unit) {
    val message = when (failure) {
        GameNotesFailure.Read -> R.string.game_book_notes_read_failed
        GameNotesFailure.Write -> R.string.game_book_notes_write_failed
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(message), style = ReaderBody, color = SecondaryTextColor, textAlign = TextAlign.Center)
        ReaderLink(stringResource(R.string.common_retry), onClick = onRetry, enabled = enabled)
    }
}

@Composable
private fun NotesDraftSave(uri: String, draft: State<String?>) {
    val context = LocalContext.current.applicationContext
    val text = draft.value
    // 停笔一会儿再存；退出组合由外层立刻提交最后一笔。
    LaunchedEffect(uri, text) {
        if (text == null) return@LaunchedEffect
        delay(NOTES_SAVE_DEBOUNCE_MILLIS)
        GameNotesStore.submitText(context, uri, text)
    }
}

@Composable
private fun NotesCount(text: () -> String?, modifier: Modifier) {
    val body = text().orEmpty()
    Text(
        stringResource(R.string.game_book_notes_count, body.codePointCount(0, body.length)) + " · " +
            stringResource(R.string.game_book_notes_local),
        style = ReaderBody,
        color = SecondaryTextColor.copy(alpha = 0.7f),
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun NotesHeader(state: State<GameNotes?>, modifier: Modifier = Modifier) {
    val notes = state.value
    val edited = notes?.updatedAt?.takeIf { it > 0L }
    val reached = notes?.reachedEndings?.values?.sumOf { it.size } ?: 0
    Row(modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BlurCrossfade(edited, Modifier.weight(1f)) { at ->
            Text(
                if (at != null) stringResource(R.string.game_book_notes_edited, formatNoteTime(at)) else stringResource(R.string.game_book_notes_never),
                style = ReaderBody,
                color = SecondaryTextColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (reached > 0) {
            Text(
                stringResource(R.string.game_book_notes_reached, reached),
                style = ReaderStrong,
                color = CurrentBookPaperPalette.dangerInk,
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

private data class ShelfBookDateFormat(val locale: Locale, val zone: TimeZone, val formatter: SimpleDateFormat)

private val shelfBookDateFormat = ThreadLocal<ShelfBookDateFormat>()
private val noteShortTimeFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)
private val noteLongTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)

internal fun formatShelfBookDate(
    timestamp: Long,
    locale: Locale = Locale.getDefault(),
    zone: TimeZone = TimeZone.getDefault(),
): String {
    if (timestamp <= 0L) return ""
    return runCatching {
        val cached = shelfBookDateFormat.get()
        val formatter = if (cached != null && cached.locale == locale && cached.zone == zone) {
            cached.formatter
        } else {
            SimpleDateFormat("yyyy-MM-dd", locale).apply { timeZone = zone }.also {
                shelfBookDateFormat.set(ShelfBookDateFormat(locale, zone, it))
            }
        }
        formatter.format(Date(timestamp))
    }.getOrDefault("")
}

/** 手记的编辑时间：今年内印「11-28 01:29」，跨年印完整日期。 */
internal fun formatNoteTime(timestamp: Long, now: Long = System.currentTimeMillis()): String {
    val zone = java.time.ZoneId.systemDefault()
    val at = java.time.Instant.ofEpochMilli(timestamp).atZone(zone)
    val sameYear = at.year == java.time.Instant.ofEpochMilli(now).atZone(zone).year
    return (if (sameYear) noteShortTimeFormat else noteLongTimeFormat).format(at)
}

/**
 * 横线纸：每一行文字都落在一道淡墨横线上，写满后线一直延伸到纸底，左侧一道朱色页边线。
 * 书页够高时纸在自己的区域里滚动，点纸上任何空白处都能落笔；矮书页（整页一起滚动）时纸随字数长高，
 * 不再套一层同向滚动。
 */
@Composable
private fun NotesPaper(
    text: () -> String?,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    minHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val style = ReaderBody.copy(color = TextColor, lineHeight = NOTES_LINE_HEIGHT)
    val rule = TextColor.copy(alpha = 0.13f)
    val margin = CurrentBookPaperPalette.dangerInk.copy(alpha = 0.22f)
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var editing by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val retainHorizontalDrag = remember(density, ime) {
        derivedStateOf { editing && ime.getBottom(density) > 0 }
    }
    val scroll = rememberScrollState()
    val label = stringResource(R.string.game_book_notes_label)
    val placeholder = stringResource(R.string.game_book_notes_placeholder)
    val growing = minHeight > 0.dp
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .padding(top = 4.dp)
            .drawBehind {
                val lineHeight = NOTES_LINE_HEIGHT.toPx()
                val firstBaseline = layout?.takeIf { it.lineCount > 0 }?.getLineBaseline(0) ?: (lineHeight * 0.74f)
                drawLine(margin, Offset(0f, 0f), Offset(0f, size.height), 1.dp.toPx())
                var y = firstBaseline + 5.dp.toPx() - scroll.value
                while (y < 0f) y += lineHeight
                while (y <= size.height) {
                    drawLine(rule, Offset(10.dp.toPx(), y), Offset(size.width, y), 0.7.dp.toPx())
                    y += lineHeight
                }
            },
    ) {
        val value = text()
        val paperHeight = if (growing) minHeight else maxHeight
        BasicTextField(
            value = value.orEmpty(),
            onValueChange = onValueChange,
            enabled = enabled && value != null,
            textStyle = style,
            cursorBrush = SolidColor(ReaderLink),
            onTextLayout = { layout = it },
            modifier = Modifier
                .fillMaxWidth()
                .then(if (growing) Modifier else Modifier.fillMaxHeight().verticalScroll(scroll))
                .onFocusChanged { editing = it.hasFocus }
                .shelfBookRetainHorizontalDrag(retainHorizontalDrag)
                .semantics { contentDescription = label },
            decorationBox = { field ->
                Box(Modifier.fillMaxWidth().heightIn(min = paperHeight).padding(start = 14.dp, end = 4.dp)) {
                    if (value.isNullOrEmpty()) {
                        Text(placeholder, style = style.copy(color = SecondaryTextColor.copy(alpha = 0.6f)))
                    }
                    field()
                }
            },
        )
    }
}

// ============================================================================================
// 尺寸与上限
// ============================================================================================

private const val READER_SWAP_SCALE = 0.97f
private val READER_SWAP_BLUR = 6.dp
private const val READER_MIN_VOTES = 3
private const val READER_MAX_TAGS = 14
private const val READER_MAX_CHARACTERS = 12
private const val READER_MAX_SCREENSHOTS = 4
private const val READER_MAX_RELATIONS = 6
private const val READER_INTRO_FULL_CHARS = 260
private const val READER_INTRO_LEAD_CHARS = 150
private const val READER_FACT_TRAILING_SHARE = 0.64f
private const val READER_PORTRAIT_ASPECT = 0.82f
private const val NOTES_SAVE_DEBOUNCE_MILLIS = 700L
private const val READER_SEAL_TILT = -7f

/** 导入攻略正文的行高（倍）：攻略多是一行一步，行距放宽一点更好对着读。 */
private const val LOCAL_GUIDE_LINE_HEIGHT = 1.7f
private val READER_PORTRAIT_WIDTH = 42.dp
private val READER_TWO_COLUMN_WIDTH = 270.dp
private val READER_NUMBER_WIDTH = 30.dp
private val NOTES_COMPACT_MIN_HEIGHT = 220.dp
private val NOTES_LINE_HEIGHT = 28.sp
