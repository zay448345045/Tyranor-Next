package com.tyranor.next.ui.game

import com.tyranor.next.ui.common.DialogActionButton
import com.tyranor.next.ui.common.DialogActionRole
import android.Manifest
import android.content.ClipData
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import kotlinx.coroutines.flow.conflate
import com.tyranor.next.ui.common.motion.ExpandVisibility
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tyranor.next.R
import com.tyranor.next.core.game.model.GameTitleTags
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.model.ScanGameIntents
import com.tyranor.next.core.game.notes.CoverFrame
import com.tyranor.next.core.game.notes.GameNotesFailure
import com.tyranor.next.core.game.notes.GameNotesStore
import com.tyranor.next.core.game.notes.NotesCardAccent
import com.tyranor.next.core.game.notes.NotesCardFrame
import com.tyranor.next.core.game.notes.NotesCardLayout
import com.tyranor.next.core.game.notes.NotesCardLines
import com.tyranor.next.core.game.notes.NotesCardOptions
import com.tyranor.next.core.game.notes.NotesCardPaper
import com.tyranor.next.core.game.notes.NotesCardPrefs
import com.tyranor.next.core.game.notes.NotesCardTemplate
import com.tyranor.next.core.game.notes.NotesCardTextSize
import com.tyranor.next.core.game.notes.NotesImageError
import com.tyranor.next.core.game.notes.NotesImageResult
import com.tyranor.next.core.game.notes.NotesImageSaver
import com.tyranor.next.core.game.notes.takeCodePoints
import com.tyranor.next.core.game.playtime.GamePlaytimeRepository
import com.tyranor.next.ui.common.RefreshRuntimeModulePlaytime
import com.tyranor.next.core.i18n.AppLocaleController
import com.tyranor.next.theme.AppComponentCornerRadius
import com.tyranor.next.theme.CoverBadgeBackground
import com.tyranor.next.theme.CoverBadgeText
import com.tyranor.next.theme.MiuixSettingsTheme
import com.tyranor.next.theme.PageTextColor
import com.tyranor.next.theme.SecondaryTextColor
import com.tyranor.next.ui.common.AppAlertDialog
import com.tyranor.next.ui.common.AppNavItem
import com.tyranor.next.ui.common.AppScreenActivity
import com.tyranor.next.ui.common.AppSearchField
import com.tyranor.next.ui.common.AppSecondaryTopBar
import com.tyranor.next.ui.common.ArrowPreference
import com.tyranor.next.ui.common.NoIndication
import com.tyranor.next.ui.common.NoRippleButton
import com.tyranor.next.ui.common.NoRippleTextButton
import com.tyranor.next.ui.common.OverlayDropdownPreference
import com.tyranor.next.ui.common.SwitchPreference
import com.tyranor.next.ui.common.TopBarIcon
import com.tyranor.next.theme.glassBorder
import com.tyranor.next.ui.common.motion.SlideSwap
import com.tyranor.next.ui.common.motion.BlurVisibility
import com.tyranor.next.ui.common.motion.CollapsingHeaderState
import com.tyranor.next.ui.common.motion.rememberLastNonNull
import com.tyranor.next.ui.common.motion.animateContentSizeSpring
import com.tyranor.next.ui.common.motion.ProvideEntrance
import com.tyranor.next.ui.common.motion.breathing
import com.tyranor.next.ui.common.motion.collapsingHeaderDetails
import com.tyranor.next.ui.common.motion.collapsingHeaderHeight
import com.tyranor.next.ui.common.motion.collapsingHeaderScroll
import com.tyranor.next.ui.common.motion.pressSquish
import com.tyranor.next.ui.common.motion.pressSquishGroup
import com.tyranor.next.ui.common.motion.rememberCollapsingHeaderState
import com.tyranor.next.ui.common.motion.staggeredEntrance
import com.tyranor.next.ui.common.motion.startActivityWithPageTransition
import com.tyranor.next.ui.common.notice.AppNotice
import com.tyranor.next.ui.common.shareImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.time.ZoneId
import java.time.YearMonth
import java.time.LocalDate
import androidx.compose.runtime.saveable.rememberSaveable
import com.tyranor.next.core.game.playtime.PlaytimeSummary
import com.tyranor.next.core.game.notes.PlayCardTemplate
import com.tyranor.next.core.game.notes.PlayCardPrefs
import com.tyranor.next.core.game.notes.PlayCardOptions
import com.tyranor.next.ui.common.SlidingTabRow
import com.tyranor.next.ui.common.motion.BlurCrossfade
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 分享：一个单独的二级页面（不在书里）。顶上两栏——「书笺」把书笺做成图片，「游玩数据」把这部游戏的游玩时长做成图片
 * （按天 / 按月 / 按钟点统计，精确到分）。每栏上面是预览（书笺多张时可翻），下面一排模板缩略图与选项，底部固定操作
 * （书笺：复制全文 · 分享 · 存到相册；游玩数据：分享 · 存到相册）。落款与署名两栏共用；选项全局记住；
 * 预览与缩略图在后台排版，改动后稍等一下再重画。
 */
class NotesShareActivity : AppScreenActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val game = ScanGameIntents.getGame(intent)
        if (game == null) {
            finish()
            return
        }
        val original = intent.getStringExtra(EXTRA_ORIGINAL)
        val openTime = intent.getLongExtra(EXTRA_OPEN_TIME, 0L)
        setAppScreenContent {
            NotesShareScreen(game, original, openTime)
        }
    }

    companion object {
        private const val EXTRA_ORIGINAL = "extra_notes_original"
        private const val EXTRA_OPEN_TIME = "extra_notes_open_time"

        fun createIntent(context: Context, game: ScanGame, original: String?): Intent =
            ScanGameIntents.putGame(Intent(context, NotesShareActivity::class.java), game)
                .putExtra(EXTRA_ORIGINAL, original)
                .putExtra(EXTRA_OPEN_TIME, game.openTime)
    }
}

/**
 * 书里「分享」：书留在原处（[ShelfBookMotion.stayDuringNavigation]），推入分享页，回来时翻回书笺。
 * 每次进入固定停在「书笺」的第一个模板，切换到「游玩数据」时也默认停在第一个模板。
 * 这是用户要求的、书里唯一拉起的应用内页面（见 AGENTS.md「卷首 / 攻略 / 书笺」）。
 */
@Composable
internal fun rememberNotesShareLauncher(reader: ShelfBookReader, motion: ShelfBookMotion): () -> Unit {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    return remember(reader, motion, context, owner) {
        {
            val game = reader.game
            val title = GameTitleTags.stripAll(game.title).trim().ifEmpty { game.title }
            val original = game.metadataTitle?.trim()?.takeIf { it.isNotEmpty() && it != title && it != game.title }
                ?: (reader.work as? ReaderLoad.Ready)?.value?.title?.original?.value?.takeIf { it.isNotBlank() && it != title }
            motion.stayDuringNavigation(owner)
            startActivityWithPageTransition(context, NotesShareActivity.createIntent(context, game, original))
        }
    }
}

/** 每次进入分享页时，书笺与游玩数据均重置到各自第一个模板，同时保留署名、点缀色等其它全局选项。 */
internal fun initialNotesShareOptions(saved: NotesCardOptions): NotesCardOptions =
    saved.copy(template = NotesCardTemplate.entries.first())

internal fun initialPlayShareOptions(saved: PlayCardOptions): PlayCardOptions =
    saved.copy(template = PlayCardTemplate.entries.first())

/** 平板/横屏双栏判定：宽度达到平板分栏阈值，或宽屏横屏时左右分栏（左实时预览、右模板与同页选项）。 */
internal fun isShareTwoPane(maxWidthDp: Float, maxHeightDp: Float): Boolean =
    maxWidthDp >= 720f || (maxWidthDp >= 640f && maxWidthDp > maxHeightDp)

private enum class ShareTextField { Signature, Seal }

internal class ShareGalleryPermission : ViewModel() {
    data class Export(val name: String, val card: NotesCard)

    var pending by mutableStateOf<Export?>(null)
}

/** 「复制全文」：放进剪贴板。Android 13 起系统自己会提示已复制，就不再叠一条。 */
internal fun copyNotesText(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    val res = AppLocaleController.wrap(context)
    clipboard.setPrimaryClip(ClipData.newPlainText(res.getString(R.string.game_book_tab_notes), text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        AppNotice.makeText(context, res.getString(R.string.game_book_notes_copied, text.codePointCount(0, text.length)), Toast.LENGTH_SHORT, AppNotice.Kind.Success).show()
    }
}

@Composable
private fun NotesShareScreen(game: ScanGame, original: String?, openTime: Long) {
    RefreshRuntimeModulePlaytime(game)
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT
    val notes by remember(game.uri) { GameNotesStore.observe(app, game.uri) }.collectAsStateWithLifecycle(initialValue = null)
    val notesFailure by remember(game.uri) { GameNotesStore.observeFailure(game.uri) }.collectAsStateWithLifecycle()
    val stats by remember(game.uri) { GamePlaytimeRepository.observe(app, game.uri) }.collectAsStateWithLifecycle(initialValue = null)
    var options by remember { mutableStateOf(initialNotesShareOptions(NotesCardPrefs.load(app))) }
    var play by remember { mutableStateOf(initialPlayShareOptions(PlayCardPrefs.load(app))) }

    fun updateNotesOptions(next: NotesCardOptions) {
        if (options == next) return
        NotesCardPrefs.save(app, next)
        options = next
    }

    fun updatePlayOptions(next: PlayCardOptions) {
        if (play == next) return
        PlayCardPrefs.save(app, next)
        play = next
    }

    val assets by produceState<NotesCardAssets?>(initialValue = null, game.coverUri) {
        value = withContext(Dispatchers.IO) { NotesCardAssets.load(app, game.coverUri) }
    }
    // 封面取景：每本书一份（两栏共用），编辑器确认后写回。
    var frame by remember(game.uri) { mutableStateOf(NotesCardPrefs.loadFrame(app, game.uri)) }
    var cropSession by remember(game.uri) { mutableStateOf<CoverCropSession?>(null) }
    var viewerSession by remember(game.uri) { mutableStateOf<SharePreviewSession?>(null) }

    fun updateCoverFrame(next: CoverFrame?) {
        if (frame == next) return
        // apply() 立即更新偏好值，磁盘写入异步执行。确认后直接返回也会保留取景。
        NotesCardPrefs.saveFrame(app, game.uri, next)
        frame = next
    }
    val strings = notesCardStrings()
    val playStrings = playCardStrings()
    val text = notes?.text.orEmpty()
    val notesIsSample = notes?.text?.isBlank()
    val sampleNotesBody = stringResource(R.string.game_book_share_sample_notes_body)
    val content by remember(game, original, openTime) {
        derivedStateOf(structuralEqualityPolicy()) {
            val entry = notes
            NotesCardContent(
                title = GameTitleTags.stripAll(game.title).trim().ifEmpty { game.title },
                original = original,
                engine = game.engine.displayName,
                text = entry?.text.orEmpty(),
                writtenAt = entry?.updatedAt ?: 0L,
                reached = entry?.reachedEndings?.values?.sumOf { it.size } ?: 0,
                playtimeMillis = stats?.totalMillis ?: 0L,
                lastOpenedAt = openTime,
                coverUri = game.coverUri,
                coverFrame = frame,
            )
        }
    }
    val notesContentState = remember(game, original, openTime, sampleNotesBody) {
        derivedStateOf(structuralEqualityPolicy()) {
            when {
                notes == null -> null
                content.text.isBlank() -> sampleNotesContent(content, sampleNotesBody)
                else -> content
            }
        }
    }
    val notesRenderContent by notesContentState
    // 加载完成且没有游玩记录时，用内置样张。月份默认最近玩过的那个月。
    val shareDate by rememberShareDate()
    val zone = shareDate.second
    val historyState = key(app, game.uri, zone) {
        remember { GamePlaytimeRepository.observeHistory(app, game.uri, zone) }
            .collectAsStateWithLifecycle(initialValue = null)
    }
    val zonedHistory by rememberUpdatedState(zone to historyState.value)
    val summary by remember(game.uri) {
        derivedStateOf {
            val (today, zone) = shareDate
            val (historyZone, history) = zonedHistory
            history?.takeIf { historyZone == zone }?.let { PlaytimeSummary.of(it, today, zone) }
        }
    }
    val sampleSummary by remember {
        derivedStateOf {
            val (today, zone) = shareDate
            samplePlaytimeSummary(today, zone)
        }
    }
    val effectiveSummary by remember(game.uri) {
        derivedStateOf { summary?.let { if (it.isEmpty) sampleSummary else it } }
    }
    val playedMonths = effectiveSummary?.playedMonths.orEmpty()
    var pickedMonth by remember { mutableStateOf<YearMonth?>(null) }
    val month by remember(game.uri) {
        derivedStateOf {
            val months = effectiveSummary?.playedMonths.orEmpty()
            pickedMonth?.takeIf { it in months } ?: months.firstOrNull() ?: YearMonth.from(shareDate.first)
        }
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    var previewWidthPx by remember { mutableFloatStateOf(0f) }
    val latestNotesContent by rememberUpdatedState(notesContentState)
    val latestStrings by rememberUpdatedState(strings)
    val latestPlayStrings by rememberUpdatedState(playStrings)
    val latestLocale by rememberUpdatedState(locale)

    fun currentRequest(shown: Int): PreviewRequest? {
        val coverAssets = assets ?: return null
        val width = previewWidthPx.takeIf { it > 0f } ?: return null
        return if (shown == 0) {
            val input = latestNotesContent.value ?: return null
            PreviewRequest.Notes(coverAssets, input, latestStrings, options, latestLocale, page, width, content.text.isBlank())
        } else {
            val data = effectiveSummary ?: return null
            PreviewRequest.Play(
                coverAssets, content, latestStrings, options, latestLocale, width,
                latestPlayStrings, play, data, month, summary?.isEmpty == true,
            )
        }
    }

    // 保留正在画的一张，中间的变更合并为最新请求。只有当前请求的结果可以替换预览。
    var preview by remember { mutableStateOf<NotesPreviewFrame?>(null) }
    var playPreview by remember { mutableStateOf<NotesPreviewFrame?>(null) }
    LaunchedEffect(tab) {
        val shown = tab
        snapshotFlow { currentRequest(shown) }
            .conflate()
            .collect { request ->
                request ?: return@collect
                val cached = if (shown == 0) preview else playPreview
                if (cached?.request == request) return@collect
                val rendered = withContext(Dispatchers.Default) { request.render() }
                if (shown == tab && request == currentRequest(shown)) {
                    if (shown == 0) preview = rendered else playPreview = rendered
                }
            }
    }

    fun isActivePreview(shown: Int, displayed: NotesPreviewFrame?): Boolean =
        displayed != null && shown == tab && displayed === (if (shown == 0) preview else playPreview)

    fun isCurrentPreview(shown: Int, displayed: NotesPreviewFrame?): Boolean =
        isActivePreview(shown, displayed) && displayed?.request == currentRequest(shown)

    val thumbAssets = assets
    val thumbNotesContent = notesRenderContent
    val thumbPlayContent = content
    val thumbSummary = effectiveSummary
    val thumbMonth = month
    val playIsSample = summary?.isEmpty
    val sharedOptions = options
    val notesBase = sharedOptions.copy(template = NotesCardTemplate.Custom)
    val notesThumbs = rememberCardThumbs(
        entries = NotesCardTemplate.entries,
        enabled = tab == 0 && isCurrentPreview(0, preview),
        inputs = listOf(thumbAssets, thumbNotesContent, strings, notesBase, locale),
    ) { template ->
        thumbOf(createNotesCard(checkNotNull(thumbAssets), checkNotNull(thumbNotesContent), strings, notesBase.copy(template = template), locale))
    }
    val playBase = play.copy(template = PlayCardTemplate.Dossier)
    val playThumbs = rememberCardThumbs(
        entries = PlayCardTemplate.entries,
        enabled = tab == 1 && isCurrentPreview(1, playPreview),
        inputs = listOf(thumbAssets, thumbPlayContent, strings, playStrings, sharedOptions, playBase, thumbSummary, thumbMonth, locale),
    ) { template ->
        thumbOf(createPlayCard(checkNotNull(thumbAssets), thumbPlayContent, strings, playStrings, playBase.copy(template = template), checkNotNull(thumbSummary), sharedOptions, thumbMonth, locale))
    }
    var busy by remember { mutableStateOf(false) }
    val galleryPermission: ShareGalleryPermission = viewModel()

    // 默认简洁模式。高级选项与文字编辑从分享页原地打开。
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    var editingField by remember { mutableStateOf<ShareTextField?>(null) }
    var editDraft by remember { mutableStateOf("") }

    fun canExport(shown: Int, displayed: NotesPreviewFrame?): Boolean =
        !busy && galleryPermission.pending == null && cropSession == null && viewerSession == null && editingField == null &&
            isActivePreview(shown, displayed) && canExportShareImage(displayed?.request, currentRequest(shown))

    fun showGalleryFailure(error: NotesImageError) {
        val res = AppLocaleController.wrap(app)
        AppNotice.makeText(
            app,
            res.getString(if (error == NotesImageError.PERMISSION) R.string.game_book_notes_save_permission else R.string.game_book_notes_save_failed),
            Toast.LENGTH_SHORT,
            AppNotice.Kind.Failure,
        ).show()
    }

    fun saveToGallery(export: ShareGalleryPermission.Export) {
        val target = export.card
        busy = true
        scope.launch {
            val result = try {
                NotesImageSaver.saveToGallery(app, export.name, target.pageCount) { target.render(it) }
            } finally {
                busy = false
            }
            val res = AppLocaleController.wrap(app)
            when (result) {
                is NotesImageResult.Saved ->
                    AppNotice.makeText(app, res.getString(R.string.game_book_notes_saved, result.folder, result.count), Toast.LENGTH_SHORT, AppNotice.Kind.Success).show()
                is NotesImageResult.Failed -> showGalleryFailure(result.error)
                is NotesImageResult.Shared -> Unit
            }
        }
    }

    val requestGalleryPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val export = galleryPermission.pending ?: return@rememberLauncherForActivityResult
        galleryPermission.pending = null
        if (granted) saveToGallery(export) else showGalleryFailure(NotesImageError.PERMISSION)
    }

    fun save(shown: Int, displayed: NotesPreviewFrame?) {
        if (displayed == null || !canExport(shown, displayed)) return
        val export = ShareGalleryPermission.Export(displayed.request.fileName, displayed.card)
        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(app, permission) != PackageManager.PERMISSION_GRANTED
        ) {
            galleryPermission.pending = export
            requestGalleryPermission.launch(permission)
        } else {
            saveToGallery(export)
        }
    }

    fun share(shown: Int, displayed: NotesPreviewFrame?) {
        if (displayed == null || !canExport(shown, displayed)) return
        val target = displayed.card
        val name = displayed.request.fileName
        busy = true
        scope.launch {
            val result = try {
                NotesImageSaver.writeForShare(app, name, target.pageCount) { target.render(it) }
            } finally {
                busy = false
            }
            val res = AppLocaleController.wrap(app)
            when (result) {
                is NotesImageResult.Shared -> if (!shareImages(context, result.uris, res.getString(
                    if (shown == 0) R.string.game_book_notes_share_chooser else R.string.game_book_share,
                ))) {
                    AppNotice.makeText(app, res.getString(R.string.game_book_notes_share_failed), Toast.LENGTH_SHORT, AppNotice.Kind.Failure).show()
                }
                is NotesImageResult.Failed ->
                    AppNotice.makeText(app, res.getString(R.string.game_book_notes_save_failed), Toast.LENGTH_SHORT, AppNotice.Kind.Failure).show()
                is NotesImageResult.Saved -> Unit
            }
        }
    }

    fun openCrop(shown: Int, displayed: NotesPreviewFrame): Boolean {
        if (cropSession != null || viewerSession != null || !isCurrentPreview(shown, displayed)) return false
        val region = displayed.coverRegion ?: return false
        val bitmap = displayed.request.assets.cover ?: return false
        focus.clearFocus(force = true)
        cropSession = CoverCropSession(bitmap, region, displayed.request.content.coverFrame)
        return true
    }

    fun openViewer(shown: Int, displayed: NotesPreviewFrame): Boolean {
        if (cropSession != null || viewerSession != null || !isCurrentPreview(shown, displayed)) return false
        focus.clearFocus(force = true)
        viewerSession = SharePreviewSession(displayed.card, displayed.index, displayed.image, displayed.request.sample) {
            val viewed = displayed.request as? PreviewRequest.Notes
            val current = currentRequest(shown) as? PreviewRequest.Notes
            if (shown == tab && viewed != null && current != null && viewed.copy(widthPx = current.widthPx) == current) {
                page = it
            }
        }
        return true
    }

    fun openTextEdit(field: ShareTextField) {
        focus.clearFocus(force = true)
        editDraft = when (field) {
            ShareTextField.Signature -> options.signature
            ShareTextField.Seal -> options.sealText
        }
        editingField = field
    }

    fun commitTextEdit(field: ShareTextField) {
        updateNotesOptions(
            when (field) {
                ShareTextField.Signature -> options.copy(signature = editDraft.takeCodePoints(NotesCardOptions.MAX_SIGNATURE))
                ShareTextField.Seal -> options.copy(sealText = editDraft.filterNot(Char::isWhitespace).takeCodePoints(NotesCardOptions.MAX_SEAL))
            },
        )
        editingField = null
    }

    MiuixSettingsTheme {
        ProvideEntrance {
            MiuixScaffold(
                modifier = Modifier.fillMaxSize().then(
                    if (cropSession != null || viewerSession != null) Modifier.clearAndSetSemantics {} else Modifier,
                ),
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0.dp),
                topBar = {
                    AppSecondaryTopBar(
                        title = stringResource(R.string.game_book_share_title),
                        background = Color.Transparent,
                        contentColor = PageTextColor,
                        trailing = {
                            TopBarIcon(
                                painter = painterResource(R.drawable.ic_graphics_parameters),
                                contentDescription = stringResource(R.string.game_book_share_advanced_title),
                                stateDescription = stringResource(
                                    if (showAdvanced) R.string.game_book_share_advanced_collapse else R.string.game_book_share_advanced_expand,
                                ),
                                tint = if (showAdvanced) MiuixTheme.colorScheme.primary else PageTextColor.copy(alpha = 0.72f),
                                onClick = { showAdvanced = !showAdvanced },
                            )
                        },
                    )
                },
            ) { inner ->
                Column(
                    Modifier.fillMaxSize().padding(top = inner.calculateTopPadding()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SlidingTabRow(
                        tabs = listOf(stringResource(R.string.game_book_tab_notes), stringResource(R.string.game_book_share_tab_play)),
                        selectedIndex = tab,
                        onTabSelected = { tab = it },
                        modifier = Modifier
                            .widthIn(max = SHARE_TAB_MAX_WIDTH)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .staggeredEntrance(0),
                    )
                    BoxWithConstraints(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
                    ) {
                        val twoPane = isShareTwoPane(maxWidth.value, maxHeight.value)
                        val tabletSize = twoPane || maxWidth >= 600.dp
                        val previewHeight = maxHeight * PREVIEW_SHARE
                        val header = rememberCollapsingHeaderState(
                            expandedHeight = previewHeight,
                            collapsedHeight = maxOf(160.dp, previewHeight * COLLAPSED_PREVIEW_SHARE),
                        )
                        val collapsingHeader = header.takeUnless { twoPane }
                        // 两个标签各自的选项列表滚动位置放在页面层：点开折叠的预览时把当前标签的列表一起滚回顶部，
                        // 否则模板条的上半截会被展开的预览盖住、像被切掉一截
                        val controlScrolls = listOf(rememberScrollState(), rememberScrollState())
                        val expandPreview: () -> Unit = {
                            collapsingHeader?.expand()
                            scope.launch { controlScrolls[tab].animateScrollTo(0) }
                        }
                        val previewHorizontalPadding = if (twoPane) 20.dp else 16.dp
                        val previewVerticalPadding = if (twoPane) 16.dp else 8.dp
                        val previewWeight = if (maxWidth >= 840.dp) 0.48f else 0.5f
                        val controlsWeight = 1f - previewWeight
                        // 按展开尺寸渲染。折叠只修改 Image 的布局约束，继续使用已经画好的图。
                        val paneWidth = if (twoPane) maxWidth * previewWeight else maxWidth
                        val paneHeight = if (twoPane) maxHeight else previewHeight
                        val renderWidth = minOf(
                            paneWidth - previewHorizontalPadding * 2,
                            (paneHeight - previewVerticalPadding * 2) * 0.62f,
                        ).coerceAtLeast(0.dp)
                        val renderWidthPx = with(LocalDensity.current) { renderWidth.toPx() }
                        SideEffect { previewWidthPx = renderWidthPx }

                        val previewPane: @Composable (Modifier) -> Unit = { modifier ->
                            SlideSwap(
                                tab,
                                direction = { from, to -> to.compareTo(from) },
                                modifier = modifier.padding(horizontal = previewHorizontalPadding, vertical = previewVerticalPadding),
                                label = "SharePreview",
                            ) { shown ->
                                val rendered = if (shown == 0) preview else playPreview
                                val sample = if (shown == 0) notesIsSample else playIsSample
                                val displayed = rendered?.takeIf { it.request.sample == sample }
                                key(sample) {
                                    NotesPreview(
                                        preview = displayed,
                                        interactive = isCurrentPreview(shown, displayed),
                                        onPage = { result, index ->
                                            if (shown == 0 && isCurrentPreview(shown, result)) page = index
                                        },
                                        emptyText = if (shown == 0) R.string.game_book_share_sample_notes_hint else R.string.game_book_share_sample_play_hint,
                                        onRetryLoad = if (shown == 0 && notesFailure == GameNotesFailure.Read) {
                                            { GameNotesStore.retry(app, game.uri) }
                                        } else null,
                                        framed = frame != null,
                                        collapsingHeader = collapsingHeader,
                                        onExpand = expandPreview,
                                        onOpenViewer = { openViewer(shown, it) },
                                        onOpenCrop = { openCrop(shown, it) },
                                        onResetFrame = { result ->
                                            if (isCurrentPreview(shown, result)) updateCoverFrame(null)
                                        },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                        val controls: @Composable (Modifier) -> Unit = { modifier ->
                            Box(
                                modifier = modifier.collapsingHeaderScroll(collapsingHeader),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                SlideSwap(
                                    tab,
                                    direction = { from, to -> to.compareTo(from) },
                                    modifier = Modifier
                                        .widthIn(max = SHARE_CONTROLS_MAX_WIDTH)
                                        .fillMaxSize(),
                                    label = "ShareControls",
                                ) { shown ->
                                    Column(Modifier.fillMaxSize()) {
                                        Column(
                                            Modifier
                                                .weight(1f)
                                                .verticalScroll(controlScrolls[shown])
                                                .padding(horizontal = if (twoPane) 16.dp else 12.dp),
                                        ) {
                                            val thumbWidth = if (tabletSize) 96.dp else 86.dp
                                            if (shown == 0) {
                                                TemplateStrip(
                                                    NotesCardTemplate.entries,
                                                    options.template,
                                                    notesThumbs,
                                                    ::templateLabel,
                                                    itemWidth = thumbWidth,
                                                    sample = notesIsSample,
                                                ) {
                                                    page = 0
                                                    updateNotesOptions(options.copy(template = it))
                                                    if (it == NotesCardTemplate.Custom && !showAdvanced) showAdvanced = true
                                                }
                                            } else {
                                                TemplateStrip(
                                                    PlayCardTemplate.entries,
                                                    play.template,
                                                    playThumbs,
                                                    ::playTemplateLabel,
                                                    itemWidth = thumbWidth,
                                                    sample = playIsSample,
                                                ) {
                                                    updatePlayOptions(play.copy(template = it))
                                                }
                                            }
                                            Spacer(Modifier.height(12.dp))
                                            AdvancedEntryCard(
                                                expanded = showAdvanced,
                                                summary = stringResource(
                                                    when {
                                                        showAdvanced -> R.string.game_book_share_advanced_expanded_summary
                                                        shown == 0 -> R.string.game_book_share_advanced_notes_summary
                                                        else -> R.string.game_book_share_advanced_play_summary
                                                    },
                                                ),
                                                showMonthPicker = shown == 1 && play.template == PlayCardTemplate.Calendar && playedMonths.isNotEmpty(),
                                                months = playedMonths,
                                                month = month,
                                                onMonth = { pickedMonth = it },
                                                onToggle = { showAdvanced = !showAdvanced },
                                            )
                                            ExpandVisibility(visible = showAdvanced, label = "ShareAdvancedOptions") {
                                                Column(
                                                    Modifier.padding(top = 12.dp),
                                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                                ) {
                                                    if (shown == 0) {
                                                        OptionCards(
                                                            options = options,
                                                            defaultSeal = strings.defaultSeal,
                                                            onEditText = ::openTextEdit,
                                                        ) { updateNotesOptions(it) }
                                                    } else {
                                                        PlayOptionCards(play, ::updatePlayOptions)
                                                        SignCard(
                                                            options = options,
                                                            defaultSeal = playStrings.defaultSeal,
                                                            showWritten = false,
                                                            onEditText = ::openTextEdit,
                                                        ) { updateNotesOptions(it) }
                                                    }
                                                }
                                            }
                                            Spacer(Modifier.height(16.dp))
                                        }
                                        val displayed = if (shown == 0) preview else playPreview
                                        ActionBar(
                                            enabled = canExport(shown, displayed),
                                            busy = busy,
                                            onCopy = if (shown == 0) ({
                                                val currentText = notes?.text.orEmpty()
                                                if (tab == 0 && currentText.isNotBlank()) copyNotesText(context, currentText)
                                            }) else null,
                                            canCopy = shown == tab && text.isNotBlank(),
                                            onShare = { share(shown, displayed) },
                                            onSave = { save(shown, displayed) },
                                        )
                                    }
                                }
                            }
                        }
                        if (twoPane) {
                            Row(
                                Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = if (maxWidth >= 840.dp) 12.dp else 4.dp),
                            ) {
                                previewPane(Modifier.weight(previewWeight).fillMaxHeight())
                                controls(Modifier.weight(controlsWeight).fillMaxHeight())
                            }
                        } else {
                            Column(Modifier.fillMaxSize()) {
                                previewPane(Modifier.fillMaxWidth().collapsingHeaderHeight(header))
                                controls(Modifier.weight(1f).fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
        editingField?.let { field ->
            val defaultSeal = if (tab == 0) strings.defaultSeal else playStrings.defaultSeal
            ShareTextEditDialog(
                field = field,
                draft = editDraft,
                defaultSeal = defaultSeal,
                onDraftChange = { editDraft = it },
                onConfirm = { commitTextEdit(field) },
                onDismiss = { editingField = null },
            )
        }
        val lastSession = rememberLastNonNull(cropSession)
        BlurVisibility(
            visible = cropSession != null,
            modifier = Modifier.fillMaxSize(),
            blur = 0.dp,
            initialScale = 1f,
            label = "CoverCropEditor",
        ) {
            if (lastSession != null) {
                CoverCropEditor(
                    session = lastSession,
                    active = cropSession != null,
                    onCancel = { cropSession = null },
                    onDone = {
                        updateCoverFrame(it)
                        cropSession = null
                    },
                )
            }
        }
        BlurVisibility(
            visible = viewerSession != null,
            modifier = Modifier.fillMaxSize(),
            blur = 0.dp,
            initialScale = 1f,
            label = "SharePreviewViewer",
        ) {
            // 只在进退场的组合内保留会话，退场完成后释放卡片和位图引用。
            val session = rememberLastNonNull(viewerSession)
            if (session != null) {
                key(session) {
                    SharePreviewViewer(session, active = viewerSession != null, onClose = { viewerSession = null })
                }
            }
        }
    }
}

@Composable
private fun rememberShareDate(): State<Pair<LocalDate, ZoneId>> {
    fun currentDate(): Pair<LocalDate, ZoneId> {
        val zone = ZoneId.systemDefault()
        return LocalDate.now(zone) to zone
    }
    val context = LocalContext.current
    val date = remember { mutableStateOf(currentDate()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { date.value = currentDate() }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                date.value = currentDate()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    return date
}

/** 游玩数据分享图上的固定字样。 */
@Composable
private fun playCardStrings(): PlayCardStrings {
    val ids = intArrayOf(
        R.string.game_book_play_card_brand, R.string.game_book_play_card_as_of, R.string.game_book_play_card_total,
        R.string.game_book_play_card_days, R.string.game_book_play_card_sessions, R.string.game_book_play_card_longest,
        R.string.game_book_play_card_average, R.string.game_book_play_card_best_day, R.string.game_book_play_card_streak,
        R.string.game_book_play_card_first, R.string.game_book_play_card_last, R.string.game_book_play_card_recent30,
        R.string.game_book_play_card_unit_hour, R.string.game_book_play_card_unit_minute, R.string.game_book_play_card_duration_hm,
        R.string.game_book_play_card_duration_h, R.string.game_book_play_card_duration_m, R.string.game_book_play_card_day_count,
        R.string.game_book_play_card_times_count, R.string.game_book_play_card_heatmap_title, R.string.game_book_play_card_months_title,
        R.string.game_book_play_card_hours_title, R.string.game_book_play_card_week_title, R.string.game_book_play_card_less,
        R.string.game_book_play_card_more, R.string.game_book_play_card_weekdays, R.string.game_book_play_card_month_total,
        R.string.game_book_play_card_month_days, R.string.game_book_play_card_late_night, R.string.game_book_play_card_peak_hour,
        R.string.game_book_play_card_save_banner, R.string.game_book_play_card_save_new, R.string.game_book_play_card_slot_last,
        R.string.game_book_play_card_slot_longest, R.string.game_book_play_card_slot_best, R.string.game_book_play_card_slot_first,
        R.string.game_book_play_card_since_unit, R.string.game_book_play_card_adv_line, R.string.game_book_play_card_seal,
        R.string.game_book_play_card_since_today, R.string.game_book_play_card_slot_only_session, R.string.game_book_play_card_slot_only_day,
    )
    val v = ids.map { stringResource(it) }
    return remember(v) {
        PlayCardStrings(
            brand = v[0], asOf = v[1], total = v[2], days = v[3], sessions = v[4], longest = v[5], average = v[6], bestDay = v[7],
            streak = v[8], first = v[9], last = v[10], recent30 = v[11], unitHour = v[12], unitMinute = v[13], durationHm = v[14],
            durationH = v[15], durationM = v[16], dayCount = v[17], timesCount = v[18], heatmapTitle = v[19], monthsTitle = v[20],
            hoursTitle = v[21], weekTitle = v[22], less = v[23], more = v[24],
            weekdays = v[25].split('|').map { it.trim() },
            monthTotal = v[26], monthDays = v[27], lateNight = v[28], peakHour = v[29], saveBanner = v[30], saveNew = v[31],
            slotLast = v[32], slotLongest = v[33], slotBest = v[34], slotFirst = v[35], sinceUnit = v[36], advLine = v[37],
            defaultSeal = v[38], sinceToday = v[39], slotOnlySession = v[40], slotOnlyDay = v[41],
        )
    }
}

/** 书笺图片上的固定字样（界面语言）。 */
@Composable
private fun notesCardStrings(): NotesCardStrings {
    val brand = stringResource(R.string.game_book_tab_notes)
    val continued = stringResource(R.string.game_book_notes_card_continued)
    val written = stringResource(R.string.game_book_notes_card_written)
    val playtime = stringResource(R.string.game_book_notes_card_playtime)
    val playtimeMinutes = stringResource(R.string.game_shelf_minutes)
    val lastOpened = stringResource(R.string.game_book_notes_card_last_opened)
    val reached = stringResource(R.string.game_book_notes_card_reached)
    val count = stringResource(R.string.game_book_notes_card_count)
    val creator = stringResource(R.string.game_book_notes_card_creator)
    val sharedFrom = stringResource(R.string.game_book_notes_card_shared_from)
    val appName = stringResource(R.string.app_name)
    val truncated = stringResource(R.string.game_book_notes_card_truncated)
    val seal = stringResource(R.string.game_book_notes_card_seal)
    val menu = stringResource(R.string.game_book_notes_card_menu)
    val admit = stringResource(R.string.game_book_notes_card_admit)
    val memo = stringResource(R.string.game_book_notes_card_memo)
    val byline = stringResource(R.string.game_book_notes_card_byline)
    return remember(brand, continued, written, playtime, playtimeMinutes, lastOpened, reached, count, creator, sharedFrom, appName, truncated, seal, menu, admit, memo, byline) {
        NotesCardStrings(
            brand = brand,
            continued = continued,
            written = written,
            statPlaytime = playtime,
            playtimeMinutes = playtimeMinutes,
            statLastOpened = lastOpened,
            statReached = reached,
            statCount = count,
            creator = creator,
            sharedFrom = sharedFrom,
            appName = appName,
            truncated = truncated,
            defaultSeal = seal,
            gridSpec = "20 × 20",
            menu = menu.split('|').map { it.trim() }.filter { it.isNotEmpty() },
            admit = admit,
            memo = memo,
            byline = byline,
        )
    }
}

// ---- 预览 ----

/** 每张预览附带完整的渲染请求，供预览操作与导出复核。 */
internal sealed interface PreviewRequest {
    val assets: NotesCardAssets
    val content: NotesCardContent
    val strings: NotesCardStrings
    val shared: NotesCardOptions
    val locale: Locale
    val widthPx: Float
    val sample: Boolean
    val fileName: String

    data class Notes(
        override val assets: NotesCardAssets,
        override val content: NotesCardContent,
        override val strings: NotesCardStrings,
        override val shared: NotesCardOptions,
        override val locale: Locale,
        val page: Int,
        override val widthPx: Float,
        override val sample: Boolean,
    ) : PreviewRequest {
        override val fileName get() = "${strings.brand}_${content.title}"
    }

    data class Play(
        override val assets: NotesCardAssets,
        override val content: NotesCardContent,
        override val strings: NotesCardStrings,
        override val shared: NotesCardOptions,
        override val locale: Locale,
        override val widthPx: Float,
        val playStrings: PlayCardStrings,
        val options: PlayCardOptions,
        val summary: PlaytimeSummary,
        val month: YearMonth,
        override val sample: Boolean,
    ) : PreviewRequest {
        override val fileName get() = "${playStrings.brand}_${content.title}"
    }
}

internal fun canExportShareImage(rendered: PreviewRequest?, current: PreviewRequest?): Boolean =
    rendered != null && !rendered.sample && rendered == current

private fun PreviewRequest.render(): NotesPreviewFrame {
    val card = when (this) {
        is PreviewRequest.Notes -> createNotesCard(assets, content, strings, shared, locale)
        is PreviewRequest.Play -> createPlayCard(assets, content, strings, playStrings, options, summary, shared, month, locale)
    }
    val index = if (this is PreviewRequest.Notes) page.coerceIn(0, card.pageCount - 1) else 0
    val scale = (widthPx / NotesCard.CARD_WIDTH).coerceIn(0.2f, 0.9f)
    return NotesPreviewFrame(this, card, index, card.render(index, scale))
}

/** 排好的书笺图片与画好的当前这一张。 */
private class NotesPreviewFrame(
    val request: PreviewRequest,
    val card: NotesCard,
    val index: Int,
    bitmap: android.graphics.Bitmap,
) {
    val coverRegion = card.coverRegion(index)
    val paper = NotesPreviewPaper(
        bitmap.asImageBitmap(),
        Color(bitmap.getPixel(bitmap.width / 2, (bitmap.height - 2).coerceAtLeast(0))),
    )
    val image get() = paper.image
}

private class NotesPreviewPaper(val image: ImageBitmap, val edge: Color)

/**
 * 预览：当前这一张，带一点投影像一张纸；多张时「‹ 张数 · 1 / 3 ›」。点封面调整取景，点其余区域查看大图。
 * 换模板 / 翻页时新的一张从排在它那一侧滑进来、旧的让出去（[SlideSwap]）；同一套模板里改选项、确认取景，
 * 同一张原地换成新画的。竖屏收起时，点预览图先展开预览。
 */
@Composable
private fun NotesPreview(
    preview: NotesPreviewFrame?,
    interactive: Boolean,
    onPage: (NotesPreviewFrame, Int) -> Unit,
    emptyText: Int,
    onRetryLoad: (() -> Unit)?,
    framed: Boolean,
    collapsingHeader: CollapsingHeaderState?,
    onExpand: () -> Unit,
    onOpenViewer: (NotesPreviewFrame) -> Boolean,
    onOpenCrop: (NotesPreviewFrame) -> Boolean,
    onResetFrame: (NotesPreviewFrame) -> Unit,
    modifier: Modifier,
) {
    val empty = preview?.request?.sample == true
    // 每个「模板 + 张」一份最新的图：旧的那份留给让出去的那一张，当前这份随选项原地换。
    val key: PreviewKey? = preview?.let { PreviewKey(it.card.templateKey, it.index) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            SlideSwap(key, direction = PreviewKey::order) { k ->
                val paper = rememberLastNonNull(preview?.paper?.takeIf { k != null && k == key })
                if (paper != null) {
                    val bitmap = paper.image
                    // 可折叠时，纸的显示尺寸直接跟随分到的空间。
                    val sizeMotion = if (collapsingHeader == null) {
                        Modifier.animateContentSizeSpring(Alignment.TopCenter)
                    } else Modifier
                    Box(
                        modifier = Modifier
                            .pressSquish(enabled = k == key && interactive)
                            .shadow(10.dp, PreviewShape)
                            .background(paper.edge, PreviewShape)
                            .then(sizeMotion)
                            .aspectRatio(bitmap.width / bitmap.height.toFloat(), matchHeightConstraintsFirst = bitmap.height > bitmap.width * 1.2f),
                    ) {
                        val collapsed = collapsingHeader?.isCollapsed == true
                        val imageAction = if (k == key && preview != null && (interactive || collapsed)) {
                            previewImageAction(
                                preview = preview,
                                collapsed = collapsed,
                                interactive = interactive,
                                onExpand = onExpand,
                                onOpenViewer = onOpenViewer,
                                onOpenCrop = onOpenCrop,
                            )
                        } else Modifier
                        Image(
                            bitmap = bitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().then(imageAction),
                        )
                    }
                } else if (onRetryLoad != null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            stringResource(R.string.game_book_notes_read_failed),
                            style = MaterialTheme.typography.bodyMedium,
                            color = PageTextColor,
                        )
                        NoRippleTextButton(stringResource(R.string.common_retry), onClick = onRetryLoad)
                    }
                } else {
                    Text(
                        stringResource(R.string.game_book_notes_export_rendering),
                        style = MaterialTheme.typography.bodyMedium,
                        color = PageTextColor,
                        modifier = Modifier.breathing(),
                    )
                }
            }
        }
        val card = preview?.card ?: return@Column
        val index = preview.index
        Column(
            Modifier.collapsingHeaderDetails(collapsingHeader),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.padding(top = 6.dp),
                horizontalArrangement = if (empty) Arrangement.spacedBy(6.dp) else Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (empty) ShareSampleBadge()
                if (card.pageCount > 1) {
                    val label = stringResource(R.string.game_book_share_previous_image)
                    NoRippleTextButton(
                        text = "‹",
                        modifier = Modifier.semantics {
                            contentDescription = label
                            role = Role.Button
                        },
                        enabled = interactive && index > 0,
                        onClick = { onPage(preview, index - 1) },
                    )
                }
                val info = if (empty) {
                    stringResource(emptyText)
                } else {
                    stringResource(R.string.game_book_notes_export_info, card.pageCount, NotesCard.CARD_WIDTH, card.pageHeight(index))
                }
                val pageLabel = if (card.pageCount > 1) {
                    stringResource(R.string.game_book_share_viewer_page, index + 1, card.pageCount)
                } else null
                Text(
                    if (pageLabel == null) info else "$info  ·  $pageLabel",
                    style = MaterialTheme.typography.bodyMedium,
                    color = PageTextColor.copy(alpha = 0.75f),
                    textAlign = TextAlign.Center,
                    modifier = if (empty) Modifier.weight(1f, fill = false) else Modifier,
                )
                if (card.pageCount > 1) {
                    val label = stringResource(R.string.game_book_share_next_image)
                    NoRippleTextButton(
                        text = "›",
                        modifier = Modifier.semantics {
                            contentDescription = label
                            role = Role.Button
                        },
                        enabled = interactive && index < card.pageCount - 1,
                        onClick = { onPage(preview, index + 1) },
                    )
                }
            }
            if (preview.coverRegion != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NoRippleTextButton(
                        text = stringResource(R.string.game_book_notes_crop_adjust),
                        enabled = interactive,
                        onClick = { onOpenCrop(preview) },
                    )
                    ExpandVisibility(framed) {
                        NoRippleTextButton(
                            text = stringResource(R.string.game_book_notes_crop_reset),
                            enabled = interactive,
                            onClick = { onResetFrame(preview) },
                        )
                    }
                }
            }
            card.shownChars?.let { shown ->
                Text(
                    stringResource(R.string.game_book_notes_export_truncated, shown, card.totalCharCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = PageTextColor.copy(alpha = 0.75f),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun previewImageAction(
    preview: NotesPreviewFrame,
    collapsed: Boolean,
    interactive: Boolean,
    onExpand: () -> Unit,
    onOpenViewer: (NotesPreviewFrame) -> Boolean,
    onOpenCrop: (NotesPreviewFrame) -> Boolean,
): Modifier {
    val label = stringResource(if (collapsed) R.string.game_book_share_viewer_expand else R.string.game_book_share_viewer_open)
    val cropLabel = stringResource(R.string.game_book_notes_crop_adjust)
    val open by rememberUpdatedState {
        if (collapsed) {
            onExpand()
            true
        } else onOpenViewer(preview)
    }
    val crop by rememberUpdatedState { onOpenCrop(preview) }
    val region = preview.coverRegion.takeIf { interactive && !collapsed }
    return Modifier
        .semantics {
            contentDescription = label
            role = Role.Button
            onClick { open() }
            if (region != null) customActions = listOf(CustomAccessibilityAction(cropLabel) { crop() })
        }
        .onKeyEvent { event ->
            when (event.key) {
                Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar -> {
                    if (event.type == KeyEventType.KeyUp) open()
                    true
                }
                else -> false
            }
        }
        .focusable()
        .pointerInput(preview, region) {
            detectTapGestures { position ->
                val image = preview.image
                val scale = minOf(size.width / image.width.toFloat(), size.height / image.height.toFloat())
                if (scale <= 0f) return@detectTapGestures
                val offset = Offset((size.width - image.width * scale) / 2f, (size.height - image.height * scale) / 2f)
                val point = (position - offset) / scale
                if (region?.containsBitmapPoint(point.x, point.y) == true) crop() else open()
            }
        }
}

@Composable
internal fun ShareSampleBadge(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.game_book_share_sample_badge),
        style = MaterialTheme.typography.bodyMedium,
        color = CoverBadgeText,
        modifier = modifier
            .background(CoverBadgeBackground, SampleBadgeShape)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

private val PreviewShape = RoundedCornerShape(2.dp)

private val SampleBadgeShape = RoundedCornerShape(percent = 50)

/** 预览里「换的是哪一张」：模板 + 第几张。模板之间按模板条的顺序、同一模板按张数排先后。 */
private data class PreviewKey(val template: Enum<*>, val page: Int) {
    companion object {
        fun order(from: PreviewKey?, to: PreviewKey?): Int {
            if (from == null || to == null || from.template.javaClass != to.template.javaClass) return 0
            return if (from.template != to.template) to.template.ordinal.compareTo(from.template.ordinal) else to.page.compareTo(from.page)
        }
    }
}

/** 缩略图是一张张纸的样子：圆角跟应用圆角走，但不超过 10dp（圆角调大时不会变成胶囊）。 */
private val ThumbShape: RoundedCornerShape
    @Composable get() = RoundedCornerShape(minOf(AppComponentCornerRadius, 10.dp))

// ---- 模板 ----

private fun thumbOf(card: NotesCard): ImageBitmap =
    card.renderThumbnail(THUMB_SCALE, THUMB_ASPECT).asImageBitmap()

/** 只为当前标签出图，每个模板格单独监听自己的结果。 */
@Composable
private fun <T : Enum<T>> rememberCardThumbs(
    entries: List<T>,
    enabled: Boolean,
    inputs: List<Any?>,
    render: (T) -> ImageBitmap,
): List<State<ImageBitmap?>> {
    val hadImages = remember(entries) { booleanArrayOf(false) }
    val slots = remember(entries, inputs) { List(entries.size) { mutableStateOf<ImageBitmap?>(null) } }
    // 切走时保留已出图的槽位，再切回来接着画。
    val next = remember(inputs) { IntArray(1) }
    LaunchedEffect(inputs, enabled) {
        if (!enabled || next[0] == entries.size) return@LaunchedEffect
        if (next[0] == 0 && hadImages[0]) delay(THUMB_DEBOUNCE)
        withFrameNanos { }
        while (next[0] < entries.size) {
            val index = next[0]
            val image = withContext(Dispatchers.Default) { render(entries[index]) }
            slots[index].value = image
            hadImages[0] = true
            next[0]++
        }
    }
    return slots
}

/** 一排模板缩略图，选中的那一个描主题色边。 */
@Composable
private fun <T : Enum<T>> TemplateStrip(
    entries: List<T>,
    selected: T,
    thumbs: List<State<ImageBitmap?>>,
    labelOf: (T) -> Int,
    itemWidth: Dp = 86.dp,
    sample: Boolean?,
    onPick: (T) -> Unit,
) {
    val primary = MiuixTheme.colorScheme.primary
    val state = rememberLazyListState()
    LazyRow(
        state = state,
        modifier = Modifier.fillMaxWidth().staggeredEntrance(1).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
    ) {
        items(entries, key = { it.name }, contentType = { "share_template" }) { template ->
            val isSelected = selected == template
            Column(
                Modifier
                    .width(itemWidth)
                    .pressSquish(enabled = !isSelected)
                    .selectable(
                        selected = isSelected,
                        interactionSource = null,
                        indication = null,
                        role = Role.RadioButton,
                        onClick = { if (!isSelected) onPick(template) },
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(THUMB_ASPECT)
                        .clip(ThumbShape)
                        .border(if (isSelected) 2.5.dp else 0.dp, if (isSelected) primary else Color.Transparent, ThumbShape),
                ) {
                    key(sample) {
                        BlurCrossfade(thumbs[template.ordinal].value) { bitmap ->
                            if (bitmap != null) {
                                Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Box(Modifier.fillMaxSize().breathing())
                            }
                        }
                    }
                }
                Text(
                    stringResource(labelOf(template)),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    color = if (isSelected) PageTextColor else PageTextColor.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
    LaunchedEffect(Unit) {
        val index = entries.indexOf(selected)
        if (index > 0) state.scrollToItem((index - 1).coerceAtLeast(0))
    }
}

private fun playTemplateLabel(template: PlayCardTemplate): Int = when (template) {
    PlayCardTemplate.Dossier -> R.string.game_book_play_template_dossier
    PlayCardTemplate.Calendar -> R.string.game_book_play_template_calendar
    PlayCardTemplate.SaveSlot -> R.string.game_book_play_template_save
    PlayCardTemplate.Orbit -> R.string.game_book_play_template_orbit
}

private fun templateLabel(template: NotesCardTemplate): Int = when (template) {
    NotesCardTemplate.Dialogue -> R.string.game_book_notes_template_dialogue
    NotesCardTemplate.Frost -> R.string.game_book_notes_template_frost
    NotesCardTemplate.Ticket -> R.string.game_book_notes_template_ticket
    NotesCardTemplate.Column -> R.string.game_book_notes_template_column
    NotesCardTemplate.Vertical -> R.string.game_book_notes_template_vertical
    NotesCardTemplate.Night -> R.string.game_book_notes_template_night
    NotesCardTemplate.Ivory -> R.string.game_book_notes_template_ivory
    NotesCardTemplate.Manuscript -> R.string.game_book_notes_template_manuscript
    NotesCardTemplate.Custom -> R.string.game_book_notes_template_custom
}

// ---- 选项 ----

/** 默认首屏可见的高级自定义入口卡片；选中月历模板时同步露出月份选择，常用操作一步到位。 */
@Composable
private fun AdvancedEntryCard(
    expanded: Boolean,
    summary: String,
    showMonthPicker: Boolean,
    months: List<YearMonth>,
    month: YearMonth,
    onMonth: (YearMonth) -> Unit,
    onToggle: () -> Unit,
) {
    MiuixCard(
        modifier = Modifier.fillMaxWidth().glassBorder().pressSquishGroup().staggeredEntrance(2),
        cornerRadius = AppComponentCornerRadius,
    ) {
        Column(Modifier.padding(vertical = 4.dp)) {
            ExpandVisibility(visible = showMonthPicker, label = "SharePrimaryMonth") {
                val labels = months.map { stringResource(R.string.game_book_play_month_label, it.year, it.monthValue) }
                OverlayDropdownPreference(
                    title = stringResource(R.string.game_book_play_month),
                    items = labels,
                    selectedIndex = months.indexOf(month).coerceAtLeast(0),
                    onSelectedIndexChange = { i -> months.getOrNull(i)?.let(onMonth) },
                )
            }
            AppNavItem(
                title = stringResource(R.string.game_book_share_advanced_title),
                summary = summary,
                summaryMaxLines = 1,
                trailingText = stringResource(
                    if (expanded) R.string.game_book_share_advanced_collapse else R.string.game_book_share_advanced_expand,
                ),
                leadingIcon = R.drawable.ic_graphics_parameters,
                leadingIconTint = MiuixTheme.colorScheme.primary,
                drawSurface = false,
                onClick = onToggle,
            )
        }
    }
}

@Composable
private fun OptionCards(
    options: NotesCardOptions,
    defaultSeal: String,
    onEditText: (ShareTextField) -> Unit,
    update: (NotesCardOptions) -> Unit,
) {
    val cardModifier = Modifier.fillMaxWidth().glassBorder()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(stringResource(R.string.game_book_notes_section_style))
        MiuixCard(modifier = cardModifier.pressSquishGroup(), cornerRadius = AppComponentCornerRadius) {
            Column(Modifier.padding(vertical = 4.dp)) {
                val style = options.style
                if (style != null) {
                    Dropdown(
                        stringResource(R.string.game_book_notes_style_paper),
                        NotesCardPaper.entries, style.paper, ::paperLabel,
                    ) { v -> update(options.customize { it.copy(paper = v) }) }
                    Dropdown(
                        stringResource(R.string.game_book_notes_style_layout),
                        NotesCardLayout.entries, style.layout, ::layoutLabel,
                        enabled = style.lines != NotesCardLines.Grid,
                        showValue = style.lines != NotesCardLines.Grid || style.layout != NotesCardLayout.Hero,
                        summary = if (style.lines == NotesCardLines.Grid && style.layout == NotesCardLayout.Hero) {
                            stringResource(R.string.game_book_notes_layout_grid_summary)
                        } else null,
                    ) { v -> update(options.customize { it.copy(layout = v) }) }
                    Dropdown(
                        stringResource(R.string.game_book_notes_style_lines),
                        NotesCardLines.entries, style.lines, ::linesLabel,
                    ) { v -> update(options.customize { it.copy(lines = v) }) }
                    Dropdown(
                        stringResource(R.string.game_book_notes_style_frame),
                        NotesCardFrame.entries, style.frame, ::frameLabel,
                    ) { v -> update(options.customize { it.copy(frame = v) }) }
                } else {
                    Text(
                        stringResource(R.string.game_book_notes_style_fixed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = SecondaryTextColor,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
                val accents = listOf<NotesCardAccent?>(null) + NotesCardAccent.entries
                Dropdown(
                    stringResource(R.string.game_book_notes_style_accent),
                    accents, options.accent, ::accentLabel,
                ) { v -> update(options.copy(accent = v)) }
                Dropdown(
                    stringResource(R.string.game_book_notes_style_size),
                    NotesCardTextSize.entries, options.textSize, ::sizeLabel,
                ) { v -> update(options.copy(textSize = v)) }
            }
        }
        SectionTitle(stringResource(R.string.game_book_notes_section_content))
        MiuixCard(modifier = cardModifier.pressSquishGroup(), cornerRadius = AppComponentCornerRadius) {
            Column(Modifier.padding(vertical = 4.dp)) {
                Toggle(R.string.game_book_notes_show_cover, options.cover) { update(options.copy(cover = it)) }
                val vertical = options.template == NotesCardTemplate.Vertical
                Toggle(
                    R.string.game_book_notes_show_original,
                    options.original && !vertical,
                    enabled = !vertical,
                    summary = if (vertical) stringResource(R.string.game_book_notes_vertical_fields_summary) else null,
                ) { update(options.copy(original = it)) }
                Toggle(R.string.game_book_notes_show_engine, options.engine) { update(options.copy(engine = it)) }
                Toggle(R.string.game_book_notes_show_playtime, options.playtime && !vertical, enabled = !vertical) { update(options.copy(playtime = it)) }
                Toggle(R.string.game_book_notes_show_last_opened, options.lastOpened) { update(options.copy(lastOpened = it)) }
                Toggle(R.string.game_book_notes_show_reached, options.reached) { update(options.copy(reached = it)) }
                Toggle(R.string.game_book_notes_show_count, options.count) { update(options.copy(count = it)) }
            }
        }
        SignCard(options, defaultSeal, showWritten = true, onEditText = onEditText, update = update)
    }
}

/** 落款与署名（书笺与游玩数据共用）：署名与印文默认以设置行呈现，点击打开统一输入弹窗。 */
@Composable
private fun SignCard(
    options: NotesCardOptions,
    defaultSeal: String,
    showWritten: Boolean,
    onEditText: (ShareTextField) -> Unit,
    update: (NotesCardOptions) -> Unit,
) {
    val cardModifier = Modifier.fillMaxWidth().glassBorder()
    val hasName = options.signatureText.isNotEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(stringResource(R.string.game_book_notes_section_sign))
        MiuixCard(modifier = cardModifier.pressSquishGroup(), cornerRadius = AppComponentCornerRadius) {
            Column(Modifier.padding(vertical = 4.dp)) {
                ArrowPreference(
                    title = stringResource(R.string.game_book_notes_signature),
                    summary = if (!hasName) stringResource(R.string.game_book_notes_signature_hint) else null,
                    value = options.signatureText.ifEmpty { stringResource(R.string.game_book_share_not_set) },
                    onClick = { onEditText(ShareTextField.Signature) },
                )
                Toggle(R.string.game_book_notes_show_sign_off, options.signOff, enabled = hasName) { update(options.copy(signOff = it)) }
                if (showWritten) Toggle(R.string.game_book_notes_show_written, options.written) { update(options.copy(written = it)) }
                Toggle(R.string.game_book_notes_show_seal, options.seal) { update(options.copy(seal = it)) }
                ExpandVisibility(visible = options.seal, label = "ShareSealTextRow") {
                    ArrowPreference(
                        title = stringResource(R.string.game_book_notes_seal_title),
                        value = options.sealText.ifBlank { defaultSeal },
                        onClick = { onEditText(ShareTextField.Seal) },
                    )
                }
                Toggle(R.string.game_book_notes_show_creator, options.creator, enabled = hasName) { update(options.copy(creator = it)) }
                Toggle(R.string.game_book_notes_show_app, options.app) { update(options.copy(app = it)) }
            }
        }
    }
}

/** 署名与印文共用的统一单行输入弹窗，遵循全 App `AppAlertDialog` + `AppSearchField` 规范。 */
@Composable
private fun ShareTextEditDialog(
    field: ShareTextField,
    draft: String,
    defaultSeal: String,
    onDraftChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isSignature = field == ShareTextField.Signature
    val maxLength = if (isSignature) NotesCardOptions.MAX_SIGNATURE else NotesCardOptions.MAX_SEAL
    val title = stringResource(if (isSignature) R.string.game_book_notes_signature else R.string.game_book_notes_seal_title)
    val hint = if (isSignature) {
        stringResource(R.string.game_book_notes_signature_dialog_hint)
    } else {
        stringResource(R.string.game_book_notes_seal_hint, defaultSeal)
    }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    hint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                CompositionLocalProvider(LocalIndication provides NoIndication) {
                    AppSearchField(
                        query = draft,
                        onQueryChange = { raw ->
                            onDraftChange(
                                (if (isSignature) raw else raw.filterNot(Char::isWhitespace)).takeCodePoints(maxLength),
                            )
                        },
                        onSearch = onConfirm,
                        leadingIcon = painterResource(R.drawable.ic_sheet_rename),
                        iconContentDescription = title,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        imeAction = ImeAction.Done,
                    )
                }
                Text(
                    "${draft.codePointCount(0, draft.length)} / $maxLength",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        actions = listOf(
            DialogActionButton(stringResource(R.string.common_confirm), role = DialogActionRole.Primary, onClick = onConfirm),
            DialogActionButton(stringResource(R.string.common_cancel), role = DialogActionRole.Cancel, onClick = onDismiss),
        ),
    )
}

/**
 * 游玩数据的高级选项：版式（点缀色）与印在图上的东西（封面 / 原名 / 引擎，各模板自己的几块图表与详细数据）。
 * 月历的月份选择已上提至默认卡片；换模板时只属于某套模板的几行展开 / 收起。
 */
@Composable
private fun PlayOptionCards(
    play: PlayCardOptions,
    update: (PlayCardOptions) -> Unit,
) {
    val cardModifier = Modifier.fillMaxWidth().glassBorder()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(stringResource(R.string.game_book_notes_section_style))
        MiuixCard(modifier = cardModifier.pressSquishGroup(), cornerRadius = AppComponentCornerRadius) {
            Column(Modifier.padding(vertical = 4.dp)) {
                val accents = listOf<NotesCardAccent?>(null) + NotesCardAccent.entries
                Dropdown(
                    stringResource(R.string.game_book_notes_style_accent),
                    accents, play.accent, ::accentLabel,
                ) { v -> update(play.copy(accent = v)) }
            }
        }
        SectionTitle(stringResource(R.string.game_book_notes_section_content))
        MiuixCard(modifier = cardModifier.pressSquishGroup(), cornerRadius = AppComponentCornerRadius) {
            Column(Modifier.padding(vertical = 4.dp)) {
                Toggle(R.string.game_book_notes_show_cover, play.cover) { update(play.copy(cover = it)) }
                Toggle(R.string.game_book_notes_show_original, play.original) { update(play.copy(original = it)) }
                Toggle(R.string.game_book_notes_show_engine, play.engine) { update(play.copy(engine = it)) }
                ExpandVisibility(play.template == PlayCardTemplate.Dossier) {
                    Column {
                        Toggle(R.string.game_book_play_show_heatmap, play.heatmap) { update(play.copy(heatmap = it)) }
                        Toggle(R.string.game_book_play_show_months, play.months) { update(play.copy(months = it)) }
                        Toggle(R.string.game_book_play_show_hours, play.hours) { update(play.copy(hours = it)) }
                    }
                }
                Toggle(R.string.game_book_play_show_details, play.details) { update(play.copy(details = it)) }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
        color = PageTextColor.copy(alpha = 0.8f),
        modifier = modifier.padding(start = 8.dp, top = 4.dp),
    )
}

@Composable
private fun <T> Dropdown(
    title: String,
    values: List<T>,
    selected: T,
    labelOf: (T) -> Int,
    enabled: Boolean = true,
    showValue: Boolean = true,
    summary: String? = null,
    onPick: (T) -> Unit,
) {
    OverlayDropdownPreference(
        title = title,
        items = values.map { stringResource(labelOf(it)) },
        selectedIndex = values.indexOf(selected).coerceAtLeast(0),
        enabled = enabled,
        showValue = showValue,
        summary = summary,
        onSelectedIndexChange = { i -> if (i in values.indices) onPick(values[i]) },
    )
}

@Composable
private fun Toggle(label: Int, checked: Boolean, enabled: Boolean = true, summary: String? = null, onChange: (Boolean) -> Unit) {
    SwitchPreference(checked = checked, onCheckedChange = onChange, title = stringResource(label), summary = summary, enabled = enabled)
}

private fun paperLabel(v: NotesCardPaper): Int = when (v) {
    NotesCardPaper.Ivory -> R.string.game_book_notes_paper_ivory
    NotesCardPaper.Snow -> R.string.game_book_notes_paper_snow
    NotesCardPaper.Sakura -> R.string.game_book_notes_paper_sakura
    NotesCardPaper.Ink -> R.string.game_book_notes_paper_ink
    NotesCardPaper.CoverTint -> R.string.game_book_notes_paper_cover_tint
    NotesCardPaper.CoverBackdrop -> R.string.game_book_notes_paper_cover_backdrop
}

private fun layoutLabel(v: NotesCardLayout): Int = when (v) {
    NotesCardLayout.Side -> R.string.game_book_notes_layout_side
    NotesCardLayout.Center -> R.string.game_book_notes_layout_center
    NotesCardLayout.Hero -> R.string.game_book_notes_layout_hero
    NotesCardLayout.Plain -> R.string.game_book_notes_layout_plain
}

private fun linesLabel(v: NotesCardLines): Int = when (v) {
    NotesCardLines.Plain -> R.string.game_book_notes_lines_plain
    NotesCardLines.Ruled -> R.string.game_book_notes_lines_ruled
    NotesCardLines.Grid -> R.string.game_book_notes_lines_grid
}

private fun accentLabel(v: NotesCardAccent?): Int = when (v) {
    null -> R.string.game_book_notes_accent_default
    NotesCardAccent.Vermilion -> R.string.game_book_notes_accent_vermilion
    NotesCardAccent.Gold -> R.string.game_book_notes_accent_gold
    NotesCardAccent.Indigo -> R.string.game_book_notes_accent_indigo
    NotesCardAccent.Rose -> R.string.game_book_notes_accent_rose
    NotesCardAccent.Cover -> R.string.game_book_notes_accent_cover
}

private fun frameLabel(v: NotesCardFrame): Int = when (v) {
    NotesCardFrame.None -> R.string.game_book_notes_frame_none
    NotesCardFrame.Hairline -> R.string.game_book_notes_frame_hairline
    NotesCardFrame.Gilt -> R.string.game_book_notes_frame_gilt
}

private fun sizeLabel(v: NotesCardTextSize): Int = when (v) {
    NotesCardTextSize.Small -> R.string.game_book_notes_size_small
    NotesCardTextSize.Medium -> R.string.game_book_notes_size_medium
    NotesCardTextSize.Large -> R.string.game_book_notes_size_large
}

// ---- 底部操作 ----

@Composable
private fun ActionBar(
    enabled: Boolean,
    busy: Boolean,
    onCopy: (() -> Unit)?,
    canCopy: Boolean,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (onCopy != null) {
            NoRippleButton(text = stringResource(R.string.game_book_notes_copy), enabled = canCopy, tonal = true, modifier = Modifier.weight(1f), onClick = onCopy)
        }
        NoRippleButton(text = stringResource(R.string.game_book_notes_share_image), enabled = enabled, tonal = true, modifier = Modifier.weight(1f), onClick = onShare)
        NoRippleButton(
            text = stringResource(if (busy) R.string.game_book_notes_saving else R.string.game_book_notes_save),
            enabled = enabled,
            modifier = Modifier.weight(1f),
            onClick = onSave,
        )
    }
}

private const val THUMB_DEBOUNCE = 420L
private const val THUMB_SCALE = 0.2f
private const val THUMB_ASPECT = 0.62f
private const val PREVIEW_SHARE = 0.46f
private const val COLLAPSED_PREVIEW_SHARE = 0.4f
private val SHARE_TAB_MAX_WIDTH = 440.dp
private val SHARE_CONTROLS_MAX_WIDTH = 560.dp
