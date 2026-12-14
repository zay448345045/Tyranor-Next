package com.tyranor.next.ui.settings

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.tyranor.next.R
import com.tyranor.next.core.diagnostics.DiagnosticLogRepository
import com.tyranor.next.core.diagnostics.LogEntry
import com.tyranor.next.core.diagnostics.LogExportPreparation
import com.tyranor.next.core.diagnostics.LogExportResult
import com.tyranor.next.core.diagnostics.LogFilter
import com.tyranor.next.core.diagnostics.LogLevel
import com.tyranor.next.core.diagnostics.LogPage
import com.tyranor.next.core.diagnostics.LogPeriod
import com.tyranor.next.core.diagnostics.LogSource
import com.tyranor.next.theme.AppComponentCornerRadius
import com.tyranor.next.theme.DialogItemSurface
import com.tyranor.next.theme.MiuixSettingsTheme
import com.tyranor.next.theme.PageTextColor
import com.tyranor.next.theme.glassBorder
import com.tyranor.next.ui.common.AppAlertDialog
import com.tyranor.next.ui.common.AppNavItem
import com.tyranor.next.ui.common.AppScreenActivity
import com.tyranor.next.ui.common.AppSecondaryTopBar
import com.tyranor.next.ui.common.DialogActionButton
import com.tyranor.next.ui.common.DialogActionRole
import com.tyranor.next.ui.common.NoRippleTextButton
import com.tyranor.next.ui.common.OverlayDropdownPreference
import com.tyranor.next.ui.common.TopBarIcon
import com.tyranor.next.ui.common.motion.BlurCrossfade
import com.tyranor.next.ui.common.motion.ExpandVisibility
import com.tyranor.next.ui.common.motion.listItemMotion
import com.tyranor.next.ui.common.motion.pressSquishGroup
import com.tyranor.next.ui.common.notice.AppNotice
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold

class DiagnosticsActivity : AppScreenActivity() {
    private val model by lazy { ViewModelProvider(this)[DiagnosticsViewModel::class.java] }
    private val saveZip = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        model.deliver(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setAppScreenContent {
            DiagnosticsScreen(model) { filter ->
                lifecycleScope.launch {
                    val name = model.prepare(filter) ?: return@launch
                    try {
                        saveZip.launch(name)
                    } catch (_: RuntimeException) {
                        model.pickerFailed()
                    }
                }
            }
        }
    }

    companion object {
        fun createIntent(context: Context) = Intent(context, DiagnosticsActivity::class.java)
    }
}

internal data class LogScreenState(
    val filter: LogFilter = LogFilter(),
    val page: LogPage? = null,
    val reading: Boolean = false,
    val readFailed: Boolean = false,
    val clearing: Boolean = false,
    val exporting: Boolean = false,
    val notice: LogNotice? = null,
)

internal enum class LogNotice(val message: Int, val kind: AppNotice.Kind) {
    SAVED(R.string.diagnostics_exported, AppNotice.Kind.Success),
    EMPTY(R.string.diagnostics_empty, AppNotice.Kind.Info),
    BUSY(R.string.diagnostics_export_busy, AppNotice.Kind.Info),
    EXPORT_FAILED(R.string.diagnostics_export_failed, AppNotice.Kind.Failure),
    PARTIAL(R.string.diagnostics_export_partial, AppNotice.Kind.Failure),
    EXPIRED(R.string.diagnostics_export_expired, AppNotice.Kind.Failure),
    CLEARED(R.string.diagnostics_cleared, AppNotice.Kind.Success),
    CLEAR_FAILED(R.string.diagnostics_clear_failed, AppNotice.Kind.Failure),
}

internal class DiagnosticsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val mutableState = MutableStateFlow(LogScreenState())
    val state = mutableState.asStateFlow()
    private var pageJob: Job? = null
    private var ticket: String? = null

    init {
        refresh()
    }

    fun filterBy(filter: LogFilter) {
        if (filter != state.value.filter && !state.value.clearing) load(filter)
    }

    fun refresh() {
        if (!state.value.clearing) load(state.value.filter, refresh = true)
    }

    fun loadMore() {
        val current = state.value
        if (current.page?.next != null && !current.reading && !current.clearing) load(current.filter, more = true)
    }

    fun clear() {
        if (state.value.clearing) return
        pageJob?.cancel()
        mutableState.update { it.copy(clearing = true, reading = false) }
        viewModelScope.launch {
            try {
                DiagnosticLogRepository.clear(app)
                mutableState.update { it.copy(clearing = false, notice = LogNotice.CLEARED) }
                load(state.value.filter.copy(launchId = null), refresh = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableState.update { it.copy(clearing = false, notice = LogNotice.CLEAR_FAILED) }
                refresh()
            }
        }
    }

    suspend fun prepare(filter: LogFilter): String? {
        if (state.value.exporting || state.value.clearing) return null
        mutableState.update { it.copy(exporting = true) }
        var pickerStarted = false
        try {
            when (val prepared = DiagnosticLogRepository.prepare(app, filter)) {
                is LogExportPreparation.Ready -> {
                    ticket = prepared.ticket
                    pickerStarted = true
                    return prepared.fileName
                }
                LogExportPreparation.Empty -> notify(LogNotice.EMPTY)
                LogExportPreparation.Busy -> notify(LogNotice.BUSY)
                LogExportPreparation.Failed -> notify(LogNotice.EXPORT_FAILED)
            }
            return null
        } finally {
            if (!pickerStarted) mutableState.update { it.copy(exporting = false) }
        }
    }

    fun pickerFailed() {
        ticket?.let(DiagnosticLogRepository::abandon)
        ticket = null
        mutableState.update { it.copy(exporting = false, notice = LogNotice.EXPORT_FAILED) }
    }

    fun deliver(uri: Uri?) {
        val savedTicket = ticket
        ticket = null
        mutableState.update { it.copy(exporting = true) }
        // Enter the repository's cleanup path even when the Activity closes as the picker returns.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val result = DiagnosticLogRepository.deliver(app, savedTicket, uri)
                val notice = when (result) {
                    LogExportResult.SAVED -> LogNotice.SAVED
                    LogExportResult.CANCELLED -> null
                    LogExportResult.FAILED -> LogNotice.EXPORT_FAILED
                    LogExportResult.PARTIAL -> LogNotice.PARTIAL
                    LogExportResult.EXPIRED -> LogNotice.EXPIRED
                }
                if (notice != null) notify(notice)
            } finally {
                mutableState.update { it.copy(exporting = false) }
            }
        }
    }

    fun consumeNotice(notice: LogNotice) {
        mutableState.update { if (it.notice == notice) it.copy(notice = null) else it }
    }

    override fun onCleared() {
        ticket?.let(DiagnosticLogRepository::abandon)
        super.onCleared()
    }

    private fun notify(notice: LogNotice) {
        mutableState.update { it.copy(notice = notice) }
    }

    private fun load(filter: LogFilter, more: Boolean = false, refresh: Boolean = false) {
        pageJob?.cancel()
        val previous = state.value.page.takeIf { more }
        mutableState.update { it.copy(filter = filter, page = previous, reading = true, readFailed = false) }
        pageJob = viewModelScope.launch {
            try {
                val next = DiagnosticLogRepository.page(app, filter, previous?.next, refresh)
                val page = when {
                    previous == null -> next
                    previous.generation == next.generation -> next.copy(entries = previous.entries + next.entries)
                    else -> DiagnosticLogRepository.page(app, filter, after = null, refresh = false)
                }
                mutableState.update { it.copy(page = page, reading = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableState.update { it.copy(reading = false, readFailed = true) }
            }
        }
    }
}

@Composable
private fun DiagnosticsScreen(model: DiagnosticsViewModel, onExport: (LogFilter) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var chooseExport by rememberSaveable { mutableStateOf(false) }
    var selection by remember { mutableStateOf<LogEntry?>(null) }
    val filter = state.filter
    val entries = state.page?.entries.orEmpty()
    val dropped = state.page?.dropped ?: 0
    val canChange = !state.clearing
    val busy = state.exporting || state.clearing
    val hasMore = state.page?.next != null
    val readMessage = when {
        state.readFailed -> R.string.diagnostics_read_failed
        state.reading && entries.isEmpty() -> R.string.common_loading
        entries.isEmpty() -> R.string.diagnostics_empty
        else -> null
    }

    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        AppNotice.makeText(context, notice.message, Toast.LENGTH_SHORT, notice.kind).show()
        model.consumeNotice(notice)
    }

    MiuixSettingsTheme {
        MiuixScaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                AppSecondaryTopBar(title = stringResource(R.string.diagnostics_title), trailing = {
                    val tint = MaterialTheme.colorScheme.primary
                    TopBarIcon(
                        painterResource(R.drawable.ic_game_scan), stringResource(R.string.diagnostics_refresh), tint,
                        spin = true, enabled = canChange, onClick = model::refresh,
                    )
                    TopBarIcon(
                        painterResource(R.drawable.ic_settings_app), stringResource(R.string.diagnostics_export), tint,
                        enabled = canChange && !state.exporting, onClick = { chooseExport = true },
                    )
                    TopBarIcon(
                        painterResource(R.drawable.ic_sheet_delete), stringResource(R.string.diagnostics_clear), tint,
                        enabled = canChange, onClick = { confirmClear = true },
                    )
                })
            },
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).navigationBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            ) {
                item(key = "filters") {
                    LogFilters(filter, canChange, model::filterBy)
                }
                // Keep spacing inside visible content so retained empty slots leave no gaps.
                item(key = "busy") {
                    ExpandVisibility(
                        visible = busy,
                        modifier = if (busy) Modifier else Modifier.clearAndSetSemantics {},
                        label = "diagnosticsBusy",
                    ) {
                        PageText(stringResource(R.string.common_loading), Modifier.padding(top = 8.dp))
                    }
                }
                item(key = "dropped") {
                    BlurCrossfade(targetState = dropped.takeIf { it > 0 }, label = "diagnosticsDropped") { count ->
                        if (count != null) {
                            PageText(
                                stringResource(R.string.diagnostics_dropped, count),
                                Modifier.padding(top = 8.dp)
                                    .then(if (count == dropped) Modifier else Modifier.clearAndSetSemantics {}),
                            )
                        }
                    }
                }
                item(key = "read_status") {
                    BlurCrossfade(targetState = readMessage, label = "diagnosticsReadStatus") { message ->
                        if (message != null) {
                            val current = message == readMessage
                            Column(
                                Modifier.padding(top = 8.dp)
                                    .then(if (current) Modifier else Modifier.clearAndSetSemantics {}),
                            ) {
                                PageText(stringResource(message))
                                if (message == R.string.diagnostics_read_failed) {
                                    NoRippleTextButton(
                                        text = stringResource(R.string.common_retry),
                                        enabled = current && !state.reading && canChange,
                                        onClick = model::refresh,
                                    )
                                }
                            }
                        }
                    }
                }
                items(entries, key = { it.id }) { entry ->
                    AppNavItem(
                        modifier = Modifier.then(listItemMotion()).padding(top = 8.dp),
                        title = entry.code,
                        titleMaxLines = 2,
                        summary = stringResource(
                            R.string.diagnostics_entry_summary,
                            entryTime(entry.timeMs),
                            stringResource(entry.source.title),
                            stringResource(entry.level.title),
                        ),
                        showLeadingIcon = false,
                        onClick = { selection = entry },
                    )
                }
                item(key = "load_more") {
                    ExpandVisibility(
                        visible = hasMore,
                        modifier = if (hasMore) Modifier else Modifier.clearAndSetSemantics {},
                        label = "diagnosticsLoadMore",
                    ) {
                        NoRippleTextButton(
                            text = stringResource(R.string.diagnostics_load_more),
                            modifier = Modifier.padding(top = 8.dp),
                            enabled = hasMore && !state.reading && canChange,
                            onClick = model::loadMore,
                        )
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AppAlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.diagnostics_clear), style = MaterialTheme.typography.titleMedium) },
            text = { Text(stringResource(R.string.diagnostics_clear_description), style = MaterialTheme.typography.bodyMedium) },
            actions = listOf(
                DialogActionButton(
                    text = stringResource(R.string.diagnostics_clear),
                    role = DialogActionRole.Danger,
                    enabled = canChange,
                ) {
                    confirmClear = false
                    selection = null
                    model.clear()
                },
                DialogActionButton(stringResource(R.string.common_cancel), DialogActionRole.Cancel) { confirmClear = false },
            ),
        )
    }

    if (chooseExport) {
        ExportChoices(
            filter = filter,
            enabled = canChange && !state.exporting,
            onClose = { chooseExport = false },
            onChoose = {
                chooseExport = false
                onExport(it)
            },
        )
    }

    selection?.let { entry ->
        LogDetails(entry, onClose = { selection = null }, onTrace = { launchId ->
            selection = null
            model.filterBy(filter.forLaunch(launchId))
        })
    }
}

@Composable
private fun LogFilters(filter: LogFilter, enabled: Boolean, onChange: (LogFilter) -> Unit) {
    BlurCrossfade(
        targetState = filter,
        contentKey = { it.launchId != null },
        label = "diagnosticsFilters",
    ) { shownFilter ->
        val launchId = shownFilter.launchId
        val current = (launchId != null) == (filter.launchId != null)
        val contentModifier = if (current) Modifier else Modifier.clearAndSetSemantics {}
        val canChange = enabled && current
        if (launchId != null) {
            AppNavItem(
                modifier = contentModifier,
                title = stringResource(R.string.diagnostics_leave_launch),
                summary = stringResource(R.string.diagnostics_launch, launchId),
                showLeadingIcon = false,
                showArrow = false,
                onClick = if (canChange) ({ onChange(LogFilter()) }) else null,
            )
        } else {
            MiuixCard(
                modifier = contentModifier.fillMaxWidth().pressSquishGroup().glassBorder(),
                cornerRadius = AppComponentCornerRadius,
            ) {
                OverlayDropdownPreference(
                    items = LogSource.entries.map { stringResource(it.title) },
                    selectedIndex = LogSource.entries.indexOf(shownFilter.source),
                    title = stringResource(R.string.diagnostics_source),
                    enabled = canChange,
                    onSelectedIndexChange = { onChange(shownFilter.copy(source = LogSource.entries[it])) },
                )
                OverlayDropdownPreference(
                    items = LogLevel.entries.map { stringResource(it.title) },
                    selectedIndex = LogLevel.entries.indexOf(shownFilter.level),
                    title = stringResource(R.string.diagnostics_level),
                    enabled = canChange,
                    onSelectedIndexChange = { onChange(shownFilter.copy(level = LogLevel.entries[it])) },
                )
                OverlayDropdownPreference(
                    items = LogPeriod.entries.map { stringResource(it.title) },
                    selectedIndex = LogPeriod.entries.indexOf(shownFilter.period),
                    title = stringResource(R.string.diagnostics_period),
                    enabled = canChange,
                    onSelectedIndexChange = { onChange(shownFilter.copy(period = LogPeriod.entries[it])) },
                )
            }
        }
    }
}

@Composable
private fun ExportChoices(filter: LogFilter, enabled: Boolean, onClose: () -> Unit, onChoose: (LogFilter) -> Unit) {
    AppAlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.diagnostics_export), style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.diagnostics_export_description), style = MaterialTheme.typography.bodyMedium)
                AppNavItem(
                    title = stringResource(
                        if (filter.launchId == null) R.string.diagnostics_export_filter else R.string.diagnostics_export_launch,
                    ),
                    leadingIcon = R.drawable.ic_diagnostics_export,
                    showArrow = false,
                    containerColor = DialogItemSurface,
                    indication = null,
                    onClick = if (enabled) ({ onChoose(filter) }) else null,
                )
                AppNavItem(
                    title = stringResource(R.string.diagnostics_export_all),
                    leadingIcon = R.drawable.ic_diagnostics_export,
                    showArrow = false,
                    containerColor = DialogItemSurface,
                    indication = null,
                    onClick = if (enabled) ({ onChoose(LogFilter(level = LogLevel.ALL)) }) else null,
                )
            }
        },
        actions = listOf(
            DialogActionButton(stringResource(R.string.common_cancel), DialogActionRole.Cancel) { onClose() },
        ),
        textScrollEnabled = true,
    )
}

@Composable
private fun LogDetails(entry: LogEntry, onClose: () -> Unit, onTrace: (String) -> Unit) {
    AppAlertDialog(
        onDismissRequest = onClose,
        title = { Text(entry.code, style = MaterialTheme.typography.titleMedium) },
        text = {
            val information = listOfNotNull(
                entryTime(entry.timeMs),
                stringResource(R.string.diagnostics_stage, entry.operation, entry.stage),
                stringResource(R.string.diagnostics_process, entry.process),
                entry.engine?.let { stringResource(R.string.diagnostics_engine, it) },
                entry.launchId?.let { stringResource(R.string.diagnostics_launch, it) },
                entry.attempt?.let { stringResource(R.string.diagnostics_attempt, it) },
                entry.operationId?.let { stringResource(R.string.diagnostics_operation_id, it) },
                entry.versionCode?.let { stringResource(R.string.diagnostics_build, it) },
                entry.status?.let { stringResource(R.string.diagnostics_status, it) },
                entry.count?.let { stringResource(R.string.diagnostics_count, it) },
                entry.repetitions.takeIf { it > 1 }?.let { stringResource(R.string.diagnostics_repeated, it) },
                entry.exceptionType,
            ) + entry.frames
            Text(information.joinToString("\n"), style = MaterialTheme.typography.bodyMedium)
        },
        actions = entry.launchId?.let { launchId ->
            listOf(
                // 「查看启动」会把弹窗换成另一个筛选后的列表：保持原 confirm 的直接触发
                DialogActionButton(stringResource(R.string.diagnostics_view_launch), DialogActionRole.Primary) {
                    onTrace(launchId)
                },
                DialogActionButton(stringResource(R.string.common_close), DialogActionRole.Cancel) { onClose() },
            )
        } ?: listOf(
            DialogActionButton(stringResource(R.string.common_close), DialogActionRole.Cancel) { onClose() },
        ),
        textScrollEnabled = true,
    )
}

@Composable
private fun PageText(value: String, modifier: Modifier = Modifier) {
    Text(value, modifier = modifier, color = PageTextColor, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun entryTime(timeMs: Long): String {
    val locale = LocalResources.current.configuration.locales[0]
    val twentyFourHour = DateFormat.is24HourFormat(LocalContext.current.applicationContext)
    return remember(timeMs, locale, twentyFourHour) {
        val pattern = DateFormat.getBestDateTimePattern(locale, if (twentyFourHour) "yMMMdHm" else "yMMMdhm")
        java.text.SimpleDateFormat(pattern, locale).format(Date(timeMs))
    }
}

private val LogSource.title: Int
    get() = when (this) {
        LogSource.ALL -> R.string.diagnostics_all
        LogSource.APP -> R.string.diagnostics_app
        LogSource.ENGINE -> R.string.diagnostics_engines
        LogSource.SYSTEM -> R.string.diagnostics_system
    }

private val LogLevel.title: Int
    get() = when (this) {
        LogLevel.FAILURES -> R.string.diagnostics_failures
        LogLevel.ALL -> R.string.diagnostics_all
        LogLevel.FATAL -> R.string.diagnostics_fatal
        LogLevel.ERROR -> R.string.diagnostics_error
        LogLevel.WARNING -> R.string.diagnostics_warning
        LogLevel.INFO -> R.string.diagnostics_info
    }

private val LogPeriod.title: Int
    get() = when (this) {
        LogPeriod.DAY -> R.string.diagnostics_last_day
        LogPeriod.WEEK -> R.string.diagnostics_last_week
    }
