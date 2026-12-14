package com.tyranor.next.ui.patch

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.tyranor.next.R
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.model.ScanGameIntents
import com.tyranor.next.core.patch.GamePatchErrorCode
import com.tyranor.next.core.patch.GamePatchException
import com.tyranor.next.core.patch.GamePatchRecord
import com.tyranor.next.core.patch.GamePatchService
import com.tyranor.next.core.patch.GamePatchState
import com.tyranor.next.theme.CurrentBookPaperPalette
import com.tyranor.next.theme.MiuixSettingsTheme
import com.tyranor.next.theme.PageSecondaryTextColor
import com.tyranor.next.theme.PageTextColor
import com.tyranor.next.theme.SecondaryTextColor
import com.tyranor.next.ui.common.AppAlertDialog
import com.tyranor.next.ui.common.AppNavItem
import com.tyranor.next.ui.common.AppScreenActivity
import com.tyranor.next.ui.common.AppSecondaryTopBar
import com.tyranor.next.ui.common.AppSectionCard
import com.tyranor.next.ui.common.BottomInsetSpacer
import com.tyranor.next.ui.common.ByteFormats
import com.tyranor.next.ui.common.DialogActionButton
import com.tyranor.next.ui.common.DialogActionRole
import com.tyranor.next.ui.common.TimeFormats
import com.tyranor.next.ui.common.motion.BlurCrossfade
import com.tyranor.next.ui.common.motion.DelayedProgress
import com.tyranor.next.ui.common.motion.ExpandVisibility
import com.tyranor.next.ui.common.motion.ProvideEntrance
import com.tyranor.next.ui.common.motion.listItemMotion
import com.tyranor.next.ui.common.motion.pressSquishGroup
import com.tyranor.next.ui.common.motion.rememberLastNonNull
import com.tyranor.next.ui.common.motion.skipEntranceOnDrag
import com.tyranor.next.ui.common.motion.staggeredEntrance
import com.tyranor.next.ui.common.notice.AppNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold

class GamePatchActivity : AppScreenActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val game = intent.readScanGame()
        if (game == null) {
            finish()
            return
        }

        setAppScreenContent {
            GamePatchContent(game = game, inBook = false)
        }
    }

    companion object {
        fun createIntent(context: Context, game: ScanGame): Intent =
            ScanGameIntents.putGame(Intent(context, GamePatchActivity::class.java), game)

        private fun Intent.readScanGame(): ScanGame? = ScanGameIntents.getGame(this)
    }
}

/**
 * 「游戏盒」翻开的书里的补丁管理：不另开二级页面，补丁页翻在书的下一页上（章名「补丁管理」，正文是当前补丁
 * 与安装 / 卸载，页脚「关闭」先翻回再关；其中的确认弹窗继续往后翻）。内容与二级页面是同一份（[GamePatchContent]）。
 */
@Composable
internal fun GamePatchDialog(game: ScanGame, onDismiss: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    val canDismiss = { !busy }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        dismissEnabledNow = canDismiss,
        title = { Text(stringResource(R.string.game_dir_patch_title), style = MaterialTheme.typography.titleMedium) },
        text = { GamePatchContent(game = game, inBook = true, onBusyChange = { busy = it }) },
        actions = listOf(
            DialogActionButton(
                text = stringResource(R.string.common_close),
                role = DialogActionRole.Cancel,
                enabled = !busy,
                enabledNow = canDismiss,
                onClick = onDismiss,
            ),
        ),
    )
}

/**
 * 一个游戏的目录补丁页：显示当前生效的补丁，从压缩包或文件夹安装新的补丁，或者卸载并还原。
 * 安装前先把补丁包读完做一次预演，用户确认后才动游戏目录；安装 / 卸载串行执行。
 * [inBook]：书页里的版本——没有顶栏与整页脚手架，卡片底色取弹窗条目色。
 */
@Composable
private fun GamePatchContent(game: ScanGame, inBook: Boolean, onBusyChange: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val readingStatus = stringResource(R.string.game_dir_patch_status_reading)
    val writingStatusFormat = stringResource(R.string.game_dir_patch_status_writing)
    val restoringStatusFormat = stringResource(R.string.game_dir_patch_status_restoring)
    val installedNoticeFormat = stringResource(R.string.game_dir_patch_installed_notice)
    val restoredNotice = stringResource(R.string.game_dir_patch_uninstalled_notice)
    val recordRemovedNotice = stringResource(R.string.game_dir_patch_record_removed_notice)
    var snapshot by remember { mutableStateOf<GamePatchService.Snapshot?>(null) }
    // 安装 / 卸载互斥：并发操作会互相踩游戏目录
    var taskRunning by remember { mutableStateOf(false) }
    // 进行中的阶段文案与进度。进度用「已完成 / 总数」表示、由渲染侧格式化：不逐文件回传字符串，
    // 既省掉大量短协程，也不会在任务结束后被迟到的更新写回非空状态
    var phase by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var progressFormat by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<GamePatchException?>(null) }
    var pending by remember { mutableStateOf<GamePatchService.Prepared?>(null) }
    var showUninstallConfirm by remember { mutableStateOf(false) }
    // 用户点「卸载」那一刻看到的记录：确认框可能停留很久，期间别的页面可能换了补丁
    var uninstallTarget by remember { mutableStateOf<GamePatchRecord?>(null) }
    /** 点「移除安装记录」那一刻的记录快照：确认框停留期间可能被别的页面换掉。 */
    var forgetTarget by remember { mutableStateOf<GamePatchRecord?>(null) }
    var showForgetConfirm by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            onBusyChange(false)
            // 释放待确认的补丁包：关输入并删掉这一份暂存。每次 prepare 的目录名都带随机 token，
            // 「留给下一次清理」等于永不回收（单包可达数百 MB）。
            // 安装 / 卸载进行中不释放：那份输入正被 IO 协程读着，提前关掉会让它读到一半失败再回滚。
            if (!taskRunning) pending?.releaseInput()
        }
    }

    suspend fun refresh() {
        snapshot = GamePatchService.load(context, game)
    }

    /**
     * 串行执行一次安装 / 卸载：失败留在页面上，成功给一条提示；结束后重新读取安装状态。
     * [label] 是没有进度可报时的阶段文案；[format] 非空时用「%1$d/%2$d」把进度渲染成文字。
     */
    fun runTask(label: String, format: String? = null, block: suspend (onProgress: (Int, Int) -> Unit) -> String?) {
        if (taskRunning) return
        taskRunning = true
        onBusyChange(true)
        phase = label
        progressFormat = format
        progress = null
        failure = null
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val notice = try {
                    block { done, total -> progress = done to total }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    failure = error as? GamePatchException ?: GamePatchException(GamePatchErrorCode.IO, cause = error)
                    null
                }
                notice?.let { AppNotice.makeText(context, it, Toast.LENGTH_LONG, AppNotice.Kind.Success).show() }
            } finally {
                progress = null
                taskRunning = false
                onBusyChange(false)
                refresh()
            }
        }
    }

    // 每次回到前台都重读：游戏在别的界面跑过、或者就是从这里退出去的，中途状态与运行判定都会变
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(game.uri, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) scope.launch { refresh() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(game.uri) {
        refresh()
    }

    fun prepare(uri: Uri, directory: Boolean) {
        runTask(label = readingStatus) {
            GamePatchService.prepare(context, game, uri, directory = directory).also { staged -> pending = staged }
            null
        }
    }

    val archiveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) prepare(uri, directory = false)
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) prepare(uri, directory = true)
    }

    fun discardPending() {
        val staged = pending ?: return
        pending = null
        // 释放交给 Service 的进程级 IO scope：本页面紧接着可能被销毁，自己的 scope 会先被取消。
        GamePatchService.discard(staged)
    }

    val record = snapshot?.record
    val gameRunning = snapshot?.gameRunning == true
    // 记录处于中途状态而这次没被收尾（游戏在运行）：说明补丁是装了一半的样子，要让用户知道怎么收尾
    val pendingRecovery = snapshot?.record?.let { it.state != GamePatchState.INSTALLED } == true &&
        snapshot?.recovered == false && snapshot?.error == null
    val blockingError = snapshot?.error
    // 游戏目录不可用、记录损坏、上次的中断操作收不了尾时不能安装或卸载
    val canAct = snapshot != null && !taskRunning && !gameRunning && blockingError == null
    // 只让本次快照的错误决定恢复入口：上一轮失败的原因在用户收拾好之后已经失效，
    // 继续拿它配新快照会留着「移除安装记录」这类已经不成立的入口。
    val shownFailure = failure ?: blockingError
    val showForget = blockingError?.let { error ->
        error.code == GamePatchErrorCode.LEDGER_CORRUPT ||
            (record != null && error.leavesOnlyForgetting())
    } == true

    /**
     * 状态卡要显示的内容，先把三种情形收敛成一个自包含的值再交给 BlurCrossfade。
     * 不能在 crossfade 的内容 lambda 里读外层 [snapshot]：转场时旧状态的 lambda 会被重新调用，
     * 那时 snapshot 已经是新值，旧状态就会画出新状态的文案，两张文本叠在同一位置。
     */
    val statusView: PatchStatusView? = when {
        snapshot == null -> null
        record == null -> PatchStatusView.NoPatch
        else -> PatchStatusView.Installed(
            name = record.name,
            // AliceHub 写的记录没有安装时间
            installedAt = if (record.installedAt > 0) {
                stringResource(R.string.game_dir_patch_installed_at, TimeFormats.formatDateTime(record.installedAt))
            } else {
                null
            },
            summary = stringResource(R.string.game_dir_patch_file_summary, record.replacedCount, record.addedCount) +
                if (record.totalBytes > 0) {
                    " · " + stringResource(R.string.game_dir_patch_size, ByteFormats.formatBinarySize(record.totalBytes))
                } else {
                    ""
                },
        )
    }

    @Composable
    fun ListBody(listModifier: Modifier, listPadding: PaddingValues) {
        val noteInk = if (inBook) CurrentBookPaperPalette.inkSecondary else SecondaryTextColor
        LazyColumn(
            modifier = listModifier,
            contentPadding = listPadding,
            verticalArrangement = Arrangement.spacedBy(if (inBook) 10.dp else 12.dp),
        ) {
            item(key = "status") {
                AppSectionCard(
                    modifier = Modifier.then(listItemMotion()).staggeredEntrance(0),
                ) {
                    Column(Modifier.fillMaxWidth().padding(if (inBook) 4.dp else 16.dp)) {
                        Text(
                            game.title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        BlurCrossfade(targetState = statusView) { view ->
                            // BlurCrossfade 的内容放在 Box 里，多段文字必须自己竖排，否则会叠在同一原点。
                            Column(Modifier.fillMaxWidth()) {
                                when (view) {
                                    null -> Unit
                                    PatchStatusView.NoPatch -> Text(
                                        stringResource(R.string.game_dir_patch_none_installed),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = noteInk,
                                        modifier = Modifier.padding(top = 8.dp),
                                    )
                                    is PatchStatusView.Installed -> {
                                        Text(view.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (view.installedAt != null) {
                                            Text(
                                                view.installedAt,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = noteInk,
                                                modifier = Modifier.padding(top = 4.dp),
                                            )
                                        }
                                        Text(
                                            view.summary,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = noteInk,
                                            modifier = Modifier.padding(top = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                        ExpandVisibility(visible = snapshot?.recovered == true, label = "patchRecovered") {
                            Text(
                                stringResource(R.string.game_dir_patch_recovered),
                                style = MaterialTheme.typography.bodyMedium,
                                color = noteInk,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        ExpandVisibility(visible = pendingRecovery, label = "patchPendingRecovery") {
                            Text(
                                stringResource(R.string.game_dir_patch_pending_recovery),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        ExpandVisibility(visible = gameRunning, label = "patchRunning") {
                            Text(
                                stringResource(R.string.game_dir_patch_game_running),
                                style = MaterialTheme.typography.bodyMedium,
                                color = noteInk,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        // 失败提示：原位展开 / 收回，收起过程中保留最后一条文案
                        val shownMessage = rememberLastNonNull(shownFailure?.toGamePatchMessage(context))
                        ExpandVisibility(visible = shownFailure != null, label = "patchFailure") {
                            shownMessage?.let { message ->
                                Text(
                                    message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                        }
                        // 安装 / 卸载进行中：延迟出现的转圈加进度文字（文字变化时模糊替换）
                        ExpandVisibility(visible = taskRunning, label = "patchProgress") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                DelayedProgress { CircularProgressIndicator(Modifier.size(22.dp)) }
                                val progressText = progress
                                val format = progressFormat
                                BlurCrossfade(
                                    targetState = if (progressText != null && format != null) {
                                        format.format(progressText.first, progressText.second)
                                    } else {
                                        phase
                                    },
                                    modifier = Modifier.padding(start = 12.dp),
                                    label = "patchProgressText",
                                ) { text ->
                                    if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodyMedium, color = noteInk)
                                }
                            }
                        }
                    }
                }
            }

            item(key = "actions") {
                AppSectionCard(
                    modifier = Modifier.then(listItemMotion()).pressSquishGroup().staggeredEntrance(1),
                ) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        if (record == null && blockingError == null) {
                            AppNavItem(
                                title = stringResource(R.string.game_dir_patch_install_archive),
                                summary = stringResource(R.string.game_dir_patch_install_archive_summary),
                                showLeadingIcon = false,
                                showArrow = false,
                                drawSurface = false,
                                indication = null,
                                onClick = if (canAct) ({ archiveLauncher.launch(ARCHIVE_TYPES) }) else null,
                            )
                            AppNavItem(
                                title = stringResource(R.string.game_dir_patch_install_folder),
                                summary = stringResource(R.string.game_dir_patch_install_folder_summary),
                                showLeadingIcon = false,
                                showArrow = false,
                                drawSurface = false,
                                indication = null,
                                onClick = if (canAct) ({ folderLauncher.launch(null) }) else null,
                            )
                        }
                        if (record != null) {
                            AppNavItem(
                                title = stringResource(R.string.game_dir_patch_uninstall),
                                summary = stringResource(R.string.game_dir_patch_uninstall_summary),
                                showLeadingIcon = false,
                                showArrow = false,
                                drawSurface = false,
                                indication = null,
                                onClick = if (canAct) ({ uninstallTarget = record; showUninstallConfirm = true }) else null,
                            )
                        }
                        ExpandVisibility(visible = showForget, label = "patchForget") {
                            AppNavItem(
                                title = stringResource(R.string.game_dir_patch_forget),
                                showLeadingIcon = false,
                                showArrow = false,
                                drawSurface = false,
                                indication = null,
                                titleColor = MaterialTheme.colorScheme.error,
                                onClick = if (taskRunning || gameRunning) null else ({ forgetTarget = record; showForgetConfirm = true }),
                            )
                        }
                    }
                }
            }

            item(key = "patchBottomInset") { if (!inBook) BottomInsetSpacer() }
        }
    }

    MiuixSettingsTheme {
        if (inBook) {
            ListBody(Modifier.fillMaxSize(), PaddingValues(bottom = 8.dp))
        } else {
            ProvideEntrance {
                MiuixScaffold(
                    modifier = Modifier.fillMaxSize().skipEntranceOnDrag(),
                    containerColor = ComposeColor.Transparent,
                    contentWindowInsets = WindowInsets(0.dp),
                    topBar = {
                        AppSecondaryTopBar(
                            title = stringResource(R.string.game_dir_patch_title),
                            background = ComposeColor.Transparent,
                            contentColor = PageTextColor,
                        )
                    },
                ) { innerPadding ->
                    ListBody(
                        Modifier.fillMaxSize()
                            .padding(horizontal = 12.dp)
                            .padding(top = innerPadding.calculateTopPadding()),
                        PaddingValues(top = 12.dp, bottom = 24.dp),
                    )
                }
            }
        }
    }

    pending?.let { staged ->
        val plan = staged.plan
        AppAlertDialog(
            onDismissRequest = { discardPending() },
            // 正文是纯文本列（摘要 + 落点 + 跳过说明），大字号或横屏下会被高度上限截住，
            // 而它正是「覆盖 N / 新增 M」的确认依据，必须能滚到底。
            textScrollEnabled = true,
            title = { Text(stringResource(R.string.game_dir_patch_install_title), style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(
                            R.string.game_dir_patch_install_message,
                            plan.replacedCount,
                            plan.addedCount,
                            ByteFormats.formatBinarySize(plan.totalBytes),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val noteInk = if (inBook) CurrentBookPaperPalette.inkSecondary else PageSecondaryTextColor
                    if (plan.skipped > 0) {
                        Text(
                            stringResource(R.string.game_dir_patch_install_skipped, plan.skipped),
                            style = MaterialTheme.typography.bodyMedium,
                            color = noteInk,
                        )
                    }
                    // 先给出几条落点，外层目录有没有剥对一眼能看出来
                    plan.files.take(FILE_PREVIEW_COUNT).forEach { planned ->
                        Text(planned.file.path, style = MaterialTheme.typography.bodyMedium, color = noteInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (plan.files.size > FILE_PREVIEW_COUNT) {
                        Text(
                            stringResource(R.string.game_dir_patch_more_files, plan.files.size - FILE_PREVIEW_COUNT),
                            style = MaterialTheme.typography.bodyMedium,
                            color = noteInk,
                        )
                    }
                    Text(stringResource(R.string.game_dir_patch_install_note), style = MaterialTheme.typography.bodyMedium, color = noteInk)
                }
            },
            actions = listOf(
                DialogActionButton(text = stringResource(R.string.game_dir_patch_install_action), role = DialogActionRole.Primary) {
                    pending = null
                    runTask(label = writingStatusFormat.format(0, plan.files.size), format = writingStatusFormat) { onProgress ->
                        installedNoticeFormat.format(GamePatchService.install(context, game, staged, onProgress = onProgress).name)
                    }
                },
                DialogActionButton(stringResource(R.string.common_cancel), DialogActionRole.Cancel, onClick = { discardPending() }),
            ),
        )
    }

    if (showUninstallConfirm) {
        AppAlertDialog(
            onDismissRequest = { showUninstallConfirm = false },
            title = { Text(stringResource(R.string.game_dir_patch_uninstall_title), style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    // 用确认时捕获的快照而不是实时 record：期间别的页面换了补丁时，
                    // 弹窗显示的对象必须与随后提交的 expect 一致，否则用户会看到「B 被确认却报冲突」。
                    stringResource(R.string.game_dir_patch_uninstall_message, uninstallTarget?.name.orEmpty()),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            actions = listOf(
                DialogActionButton(
                    text = stringResource(R.string.game_dir_patch_uninstall_action),
                    role = DialogActionRole.Danger,
                    onClick = {
                        showUninstallConfirm = false
                        // 用点开确认框那一刻的记录做身份，避免把期间被换掉的补丁一起卸掉
                        val target = uninstallTarget
                        if (target != null) {
                            val total = target.files.size
                            runTask(label = restoringStatusFormat.format(0, total), format = restoringStatusFormat) { onProgress ->
                                GamePatchService.uninstall(context, game, expect = target, onProgress = onProgress)
                                restoredNotice
                            }
                        }
                    },
                ),
                DialogActionButton(stringResource(R.string.common_cancel), DialogActionRole.Cancel, onClick = { showUninstallConfirm = false }),
            ),
        )
    }

    if (showForgetConfirm) {
        AppAlertDialog(
            onDismissRequest = { showForgetConfirm = false },
            title = { Text(stringResource(R.string.game_dir_patch_forget), style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(stringResource(R.string.game_dir_patch_forget_message), style = MaterialTheme.typography.bodyMedium)
            },
            actions = listOf(
                DialogActionButton(
                    text = stringResource(R.string.game_dir_patch_forget_action),
                    role = DialogActionRole.Danger,
                    onClick = {
                        showForgetConfirm = false
                        runTask(label = "") {
                            GamePatchService.forget(context, game, expect = forgetTarget, expectCorrupt = forgetTarget == null)
                            recordRemovedNotice
                        }
                    },
                ),
                DialogActionButton(stringResource(R.string.common_cancel), DialogActionRole.Cancel, onClick = { showForgetConfirm = false }),
            ),
        )
    }
}

/** 安装确认里最多列出几条落点，其余只给数量。 */
private const val FILE_PREVIEW_COUNT = 5

/**
 * 状态卡要显示的内容。做成自包含的值是为了让转场里的旧状态只引用它自己那份文案，
 * 不依赖调用时外层的实时状态。
 */
private sealed interface PatchStatusView {
    /** 读完了，没有安装记录。 */
    data object NoPatch : PatchStatusView

    /** 有安装记录。 */
    data class Installed(
        val name: String,
        /** AliceHub 写的记录没有安装时间，此时为 null。 */
        val installedAt: String?,
        val summary: String,
    ) : PatchStatusView
}

private val ARCHIVE_TYPES = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
