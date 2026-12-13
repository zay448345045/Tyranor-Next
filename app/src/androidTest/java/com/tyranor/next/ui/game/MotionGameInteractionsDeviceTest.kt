package com.tyranor.next.ui.game

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import com.tyranor.next.R
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.settings.AppSettingsStore
import com.tyranor.next.theme.TyranorNextTheme
import com.tyranor.next.ui.common.MotionDeviceAcceptance
import com.tyranor.next.ui.main.MainLibraryUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Synthetic UI fixtures only; requires the isolated package and explicit device acceptance opt-in. */
class MotionGameInteractionsDeviceTest {
    @get:Rule val compose = createComposeRule()

    private fun settingsAction(label: String): () -> Boolean {
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
        return requireNotNull(
            compose.onNodeWithText(label).fetchSemanticsNode().config[SemanticsActions.OnClick].action,
        )
    }

    /** Reuses a queued drawer activation during exit and verifies that no new navigation is dispatched. */
    @Test
    fun closingSheetRejectsRepeatedBusinessAction() {
        MotionDeviceAcceptance.require()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val settingsLabel = instrumentation.targetContext.getString(R.string.settings_engine_settings)
        var settingsRequests = 0
        var showSheet by mutableStateOf(true)
        compose.setContent {
            TyranorNextTheme {
                if (showSheet) {
                    GameActionsSheet(
                        game = fixtureGame.copy(engine = EngineType.KIRIKIRI),
                        onDismiss = { showSheet = false },
                        onGameUpdated = {},
                        onEngineSettings = { settingsRequests++ },
                    )
                }
            }
        }
        // Keep the original callback: a queued accessibility activation can outlive its semantics node.
        val activate = settingsAction(settingsLabel)
        compose.mainClock.autoAdvance = false
        try {
            pressBack()
            // The exit slide has to finish (sheet fully off-screen = point of no return) before activations are rejected.
            compose.mainClock.advanceTimeBy(1_000)
            compose.runOnIdle {
                activate()
                activate()
                assertEquals("Closing must reject even an already captured navigation callback", 0, settingsRequests)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    /** Before the exit slide leaves the screen, an activation brings the drawer back and runs exactly once. */
    @Test
    fun closingSheetReopensForActionBeforeExit() {
        MotionDeviceAcceptance.require()
        val settingsLabel = InstrumentationRegistry.getInstrumentation().targetContext
            .getString(R.string.settings_engine_settings)
        var settingsRequests = 0
        var showSheet by mutableStateOf(true)
        compose.setContent {
            TyranorNextTheme {
                if (showSheet) {
                    GameActionsSheet(
                        game = fixtureGame.copy(engine = EngineType.KIRIKIRI),
                        onDismiss = { showSheet = false },
                        onGameUpdated = {},
                        onEngineSettings = { settingsRequests++ },
                    )
                }
            }
        }
        val activate = settingsAction(settingsLabel)
        compose.mainClock.autoAdvance = false
        try {
            pressBack()
            compose.mainClock.advanceTimeBy(40)
            compose.runOnIdle {
                activate()
                assertEquals("A tap during the exit slide reopens the drawer and is not lost", 1, settingsRequests)
            }
            compose.mainClock.advanceTimeBy(1_000)
            compose.onNodeWithText(settingsLabel).assertExists()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    /** Accepted navigation retains its busy guard even before the owning Activity pauses. */
    @Test
    fun navigatingSheetRejectsRepeatedBusinessAction() {
        MotionDeviceAcceptance.require()
        val settingsLabel = InstrumentationRegistry.getInstrumentation().targetContext
            .getString(R.string.settings_engine_settings)
        var settingsRequests = 0
        compose.setContent {
            TyranorNextTheme {
                GameActionsSheet(
                    game = fixtureGame.copy(engine = EngineType.KIRIKIRI),
                    onDismiss = {},
                    onGameUpdated = {},
                    onEngineSettings = { settingsRequests++ },
                )
            }
        }
        val activate = settingsAction(settingsLabel)
        compose.runOnIdle {
            activate()
            activate()
            assertEquals(1, settingsRequests)
        }
    }

    /** Invokes a captured card callback while its content is leaving and verifies no action sheet opens. */
    @Test
    fun leavingLibraryContentRejectsStaleCardClick() {
        MotionDeviceAcceptance.require()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val launchLabel = instrumentation.targetContext.getString(R.string.game_launch_action)
        val originalCardStyle = AppSettingsStore.gameCardStyleState.value
        var libraryState by mutableStateOf(MainLibraryUiState(games = listOf(fixtureGame), loaded = true))
        instrumentation.runOnMainSync {
            AppSettingsStore.gameCardStyleState.value = AppSettingsStore.GAME_CARD_STYLE_GRID
        }
        try {
            compose.setContent {
                TyranorNextTheme {
                    GameScreen(
                        libraryState = libraryState,
                        onGameUpdated = {},
                        onGameDeleted = {},
                        onQuickLaunchToggle = { true },
                        onScanLibrary = {},
                        onScrapeEventShown = {},
                        onSearchQueryChanged = {},
                        onAddManualGame = { true },
                    )
                }
            }
            val activate = requireNotNull(
                compose.onNodeWithText(fixtureGame.title).fetchSemanticsNode().config[SemanticsActions.OnClick].action,
            )
            compose.mainClock.autoAdvance = false
            compose.runOnIdle { libraryState = libraryState.copy(scanning = true) }
            compose.mainClock.advanceTimeByFrame()
            // Assert that the outgoing card is still composed, so this exercises the exit interval.
            compose.onNodeWithText(fixtureGame.title).assertExists()
            compose.runOnIdle { activate() }
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText(launchLabel).assertDoesNotExist()
        } finally {
            compose.mainClock.autoAdvance = true
            instrumentation.runOnMainSync { AppSettingsStore.gameCardStyleState.value = originalCardStyle }
        }
    }


    private fun withShelf(
        restoration: StateRestorationTester = StateRestorationTester(compose),
        engine: EngineType = EngineType.UNKNOWN,
        block: (List<ScanGame>) -> Unit,
    ) {
        MotionDeviceAcceptance.require()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val style = AppSettingsStore.gameCardStyleState
        val savedStyle = style.value
        val savedConditions = AppSettingsStore.gameConditions.value.conditions
        val savedFocus = AppSettingsStore.gameShelfFocusUri(context)
        val prefix = "content://shelf-reopen/${System.nanoTime()}"
        val games = List(8) { fixtureGame.copy(title = "Sample $it", uri = "$prefix/$it", engine = engine) }
        var showShelf by mutableStateOf(true)
        try {
            instrumentation.runOnMainSync {
                AppSettingsStore.resetGameConditions(context)
                style.value = AppSettingsStore.GAME_CARD_STYLE_SHELF
            }
            restoration.setContent {
                if (showShelf) {
                    TyranorNextTheme {
                        GameScreen(
                            libraryState = MainLibraryUiState(games = games, loaded = true),
                            onGameUpdated = {}, onGameDeleted = {}, onQuickLaunchToggle = { true },
                            onScanLibrary = {}, onScrapeEventShown = {}, onSearchQueryChanged = {},
                            onAddManualGame = { true },
                        )
                    }
                }
            }
            compose.waitForIdle()
            block(games)
        } finally {
            compose.mainClock.autoAdvance = true
            try {
                instrumentation.runOnMainSync { showShelf = false }
                compose.waitForIdle()
            } finally {
                instrumentation.runOnMainSync {
                    AppSettingsStore.setGameSort(context, savedConditions.sortMode)
                    AppSettingsStore.setGameFilterEngine(context, savedConditions.engineFilter)
                    AppSettingsStore.setGameFilterPlayed(context, savedConditions.playedFilter)
                    AppSettingsStore.setGameShelfFocusUri(
                        context, savedFocus.orEmpty(), AppSettingsStore.gameConditions.value,
                    )
                    style.value = savedStyle
                }
            }
        }
    }

    @Test
    fun shelfRestoresEngineSettingsWithAnExistingPlayedFilter() {
        MotionDeviceAcceptance.require()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val originalConditions = AppSettingsStore.gameConditions.value.conditions
        val originalFocus = AppSettingsStore.gameShelfFocusUri(context)
        val playedOnly = AppSettingsStore.GAME_FILTER_PLAYED_ONLY
        val settingsLabel = context.getString(R.string.settings_engine_settings)
        val saveLabel = context.getString(R.string.common_save)
        val restoration = StateRestorationTester(compose)
        try {
            instrumentation.runOnMainSync { AppSettingsStore.setGameFilterPlayed(context, playedOnly) }
            withShelf(restoration, EngineType.KIRIKIRI) { games ->
                val focusUri = AppSettingsStore.gameShelfFocusUri(context)
                val cover = games.single { it.uri == focusUri }
                compose.onNodeWithContentDescription(cover.title).performTouchInput { click(center) }
                compose.onNode(hasText(settingsLabel) and hasClickAction() and hasAnyAncestor(isDialog()))
                    .performScrollTo().performClick()
                compose.onNode(hasText(saveLabel) and hasAnyAncestor(isDialog())).assertExists()
                restoration.emulateSavedInstanceStateRestore()
                compose.onNode(hasText(saveLabel) and hasAnyAncestor(isDialog())).assertExists()
            }
            assertEquals(originalConditions.copy(playedFilter = playedOnly), AppSettingsStore.gameConditions.value.conditions)
        } finally {
            instrumentation.runOnMainSync {
                AppSettingsStore.setGameFilterPlayed(context, originalConditions.playedFilter)
                AppSettingsStore.setGameShelfFocusUri(
                    context, originalFocus.orEmpty(), AppSettingsStore.gameConditions.value,
                )
            }
        }
    }

    @Test
    fun shelfOpensOnFirstTapAfterChangingBooks() = withShelf { games ->
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun selected() = games.single { it.uri == AppSettingsStore.gameShelfFocusUri(context) }
        repeat(40) { attempt ->
            val from = selected()
            val bounds = compose.onNodeWithContentDescription(from.title).fetchSemanticsNode().boundsInRoot
            val direction = if (games.indexOf(from) < games.size / 2) -1 else 1
            val slow = attempt % 4 >= 2
            compose.mainClock.autoAdvance = false
            compose.onRoot().performTouchInput {
                val delta = Offset(bounds.width * 0.30f * direction, 0f)
                swipe(bounds.center - delta, bounds.center + delta, durationMillis = if (slow) 680L else 175L)
            }
            // 手动推进到吸附尾段或完全停稳，防止测试框架在点击前自动等完动画。
            compose.mainClock.advanceTimeBy(if (attempt % 2 == 0) 320L else 1504L)
            compose.onNode(isDialog()).assertDoesNotExist()
            compose.onRoot().performTouchInput {
                val point = Offset(centerX, bounds.center.y)
                if (attempt % 8 < 4) {
                    click(point)
                } else {
                    down(point)
                    moveTo(point + Offset(2f, 1f), delayMillis = 64)
                    up()
                }
            }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            val target = selected()
            check(target != from) { "No page change on attempt $attempt from ${from.title}" }
            check(compose.onAllNodes(isDialog()).fetchSemanticsNodes().size == 1) { "Missed first tap on attempt $attempt" }
            compose.onNode(hasText(target.title) and hasAnyAncestor(isDialog())).assertExists()
            pressBack()
            compose.onNode(isDialog()).assertDoesNotExist()
        }
    }

    @Test
    fun draggingAgainDuringShelfSettleDoesNotOpenTheBook() = withShelf { games ->
        val uri = AppSettingsStore.gameShelfFocusUri(InstrumentationRegistry.getInstrumentation().targetContext)
        val first = games.single { it.uri == uri }
        val bounds = compose.onNodeWithContentDescription(first.title).fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput {
            val delta = Offset(bounds.width * 0.30f, 0f)
            swipe(bounds.center + delta, bounds.center - delta, durationMillis = 175)
        }
        compose.mainClock.advanceTimeBy(320L)
        compose.onRoot().performTouchInput {
            val point = Offset(centerX, bounds.center.y)
            down(point)
            moveTo(point - Offset(bounds.width * 0.25f, 0f))
            moveTo(point)
            up()
        }
        compose.mainClock.autoAdvance = true
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    @Test
    fun shelfReopensSameCoverDuringCloseHandoff() = withShelf { games ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        fun picture(name: String) {
            if (InstrumentationRegistry.getArguments().getString("shelf_screenshots") != "true") return
            instrumentation.waitForIdleSync()
            // 仅导出验收截图时等待系统合成独立的详情窗口。
            android.os.SystemClock.sleep(300)
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            context.openFileOutput("$name.png", 0).use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        val first = AppSettingsStore.gameShelfFocusUri(context)
        val initial = games.single { it.uri == first }
        compose.onNodeWithContentDescription(initial.title).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        val target = games.single { it.uri == AppSettingsStore.gameShelfFocusUri(context) }
        check(target != initial)
        val cover = compose.onNodeWithContentDescription(target.title)
        fun tap() = cover.performTouchInput { click(center) }
        picture("before")
        tap()
        compose.onNode(isDialog()).assertExists()
        compose.mainClock.advanceTimeBy(1200)
        compose.waitForIdle()
        picture("open")
        pressBack()
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(1200)
        assertEquals(target.uri, AppSettingsStore.gameShelfFocusUri(context))
        picture("after")
        tap()
        // 逐帧覆盖飞回、交还书架、窗口淡出和完全关闭后的再次点击。
        for (frame in 25..60) {
            compose.onNode(isDialog()).assertExists()
            compose.mainClock.autoAdvance = false
            pressBack()
            compose.mainClock.advanceTimeBy(frame * 16L)
            tap()
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            check(compose.onAllNodes(isDialog()).fetchSemanticsNodes().size == 1) { "Lost tap at frame $frame" }
        }
        pressBack()
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    private val fixtureGame = ScanGame(
        title = "Motion review fixture",
        uri = "content://motion-review-fixture/game",
        engine = EngineType.UNKNOWN,
        launchTarget = "",
    )
}
