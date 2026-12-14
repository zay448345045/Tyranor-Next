package com.tyranor.next.ui.common

import android.content.res.Configuration
import android.os.SystemClock
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.platform.app.InstrumentationRegistry
import com.tyranor.next.ui.common.motion.EntranceState
import com.tyranor.next.ui.common.motion.MotionMode
import com.tyranor.next.ui.common.motion.PageDepth
import com.tyranor.next.ui.common.motion.PageTransitions
import com.tyranor.next.ui.common.motion.rememberAfterPushStarts
import com.tyranor.next.ui.common.motion.rememberEntranceState
import com.tyranor.next.ui.common.motion.rememberPageDepth
import com.tyranor.next.ui.common.page.AppPage
import com.tyranor.next.ui.common.page.HostBackGuard
import com.tyranor.next.ui.common.page.LocalBaseInteractive
import com.tyranor.next.ui.common.page.PageStackHost
import com.tyranor.next.ui.common.page.PageStackHostState
import com.tyranor.next.ui.common.page.SavedPageStack
import com.tyranor.next.ui.common.page.blockCoveredPageFocus
import com.tyranor.next.ui.common.page.rememberPageStackHost
import com.tyranor.next.ui.main.MainTabMotion
import com.tyranor.next.ui.main.rememberMainTabMotion
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Tests only the isolated motion target; animation scaling never changes device settings. */
class MotionLifecycleDeviceTest {
    private val durationScale = object : MotionDurationScale {
        override val scaleFactor: Float = 4f
    }

    @get:Rule val compose = createComposeRule(effectContext = durationScale)

    @Test
    fun backBeforeTheNewPageIsComposedCancelsThePushWithoutLeavingTheTask() {
        MotionDeviceAcceptance.require()
        var transitionScale = 1f
        var leaveRequests = 0
        lateinit var host: PageStackHostState
        lateinit var dispatcher: OnBackPressedDispatcher
        compose.setContent {
            val holder = rememberSaveableStateHolder()
            val pageStack = remember(holder) {
                PageStackHostState(holder, { transitionScale }, Lifecycle.State.RESUMED)
            }
            val backGuard = remember { HostBackGuard() }
            val activityDispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            SideEffect {
                host = pageStack
                dispatcher = activityDispatcher
            }
            DisposableEffect(pageStack) {
                onDispose { pageStack.release() }
            }
            PageStackHost(pageStack, backGuard, locked = false, onLeaveBase = { leaveRequests++ }) {
                CompositionLocalProvider(LocalLifecycleOwner provides pageStack.baseHost) {
                    rememberPageDepth()
                }
            }
        }

        compose.runOnIdle {
            for (scale in listOf(1f, 0f)) {
                transitionScale = scale
                assertTrue(host.push(AppPage.About))
                dispatcher.onBackPressed()
                assertTrue("The unmounted page must be removed at scale $scale", host.entries.isEmpty())
                assertEquals(0, leaveRequests)
            }
            dispatcher.onBackPressed()
            assertEquals(1, leaveRequests)
        }
    }

    @Test
    fun repeatedBackAndPendingBaseContentWaitUntilTheReturningPageSettles() {
        MotionDeviceAcceptance.require()
        val owner = resumedOwner()
        val pendingContent = "pending update"
        val visibilityDuringPop = mutableListOf<Boolean>()
        var pending by mutableStateOf(false)
        var transitionScale = 0f
        var leaveRequests = 0
        lateinit var host: PageStackHostState
        lateinit var dispatcher: OnBackPressedDispatcher
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                val holder = rememberSaveableStateHolder()
                val pageStack = remember(holder) {
                    PageStackHostState(holder, { transitionScale }, Lifecycle.State.RESUMED)
                }
                val backGuard = remember { HostBackGuard() }
                val activityDispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current)
                    .onBackPressedDispatcher
                SideEffect {
                    host = pageStack
                    dispatcher = activityDispatcher
                }
                DisposableEffect(pageStack) {
                    onDispose { pageStack.release() }
                }
                PageStackHost(pageStack, backGuard, locked = false, onLeaveBase = { leaveRequests++ }) {
                    val visible = pending && LocalBaseInteractive.current
                    val observingPop = pending && pageStack.popping
                    SideEffect {
                        if (observingPop) visibilityDuringPop += visible
                    }
                    if (visible) BasicText(pendingContent)
                }
            }
        }

        compose.runOnIdle { assertTrue(host.push(AppPage.About)) }
        compose.runOnIdle { pending = true }
        compose.onNodeWithText(pendingContent).assertDoesNotExist()
        compose.runOnIdle {
            transitionScale = 6f
            dispatcher.onBackPressed()
            assertTrue(host.popping)
            assertFalse(host.baseCovered)
            repeat(2) { dispatcher.onBackPressed() }
            assertEquals(0, leaveRequests)
            assertTrue(host.popping)
        }
        compose.waitUntil(timeoutMillis = 6_000) {
            compose.onAllNodes(hasText(pendingContent)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(pendingContent).assertExists()
        compose.runOnIdle {
            assertTrue("The returning page must be observed before it settles", visibilityDuringPop.isNotEmpty())
            assertFalse("Pending content must stay hidden throughout the return", visibilityDuringPop.any { it })
            assertFalse(host.popping)
            dispatcher.onBackPressed()
            assertEquals(1, leaveRequests)
        }
    }

    @Test
    fun mainLayerFollowsActivityPauseAndResumeWhenAnIndependentPageOpens() {
        MotionDeviceAcceptance.require()
        val owner = resumedOwner()
        lateinit var host: PageStackHostState
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                val pageStack = rememberPageStackHost()
                SideEffect { host = pageStack }
            }
        }

        compose.runOnIdle {
            val mainLayer = host.baseHost.lifecycle
            assertEquals(Lifecycle.State.RESUMED, mainLayer.currentState)

            owner.event(Lifecycle.Event.ON_PAUSE)
            assertEquals(Lifecycle.State.STARTED, mainLayer.currentState)
            owner.event(Lifecycle.Event.ON_STOP)
            assertEquals(Lifecycle.State.CREATED, mainLayer.currentState)

            owner.event(Lifecycle.Event.ON_START)
            assertEquals(Lifecycle.State.STARTED, mainLayer.currentState)
            owner.event(Lifecycle.Event.ON_RESUME)
            assertEquals(Lifecycle.State.RESUMED, mainLayer.currentState)
        }
    }

    @Test
    fun changingLocaleWhileCoveredPreservesTheUnfold() {
        MotionDeviceAcceptance.require()
        val owner = resumedOwner()
        val nextPage = Any()
        var locale by mutableStateOf(Locale.SIMPLIFIED_CHINESE)
        lateinit var host: PageStackHostState
        lateinit var pageDepth: PageDepth
        compose.setContent {
            val context = LocalContext.current
            val configuration = LocalConfiguration.current
            val localizedContext = remember(context, configuration, locale) {
                val localizedConfiguration = Configuration(configuration).apply { setLocale(locale) }
                context.createConfigurationContext(localizedConfiguration)
            }
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalLifecycleOwner provides owner,
            ) {
                val pageStack = rememberPageStackHost()
                CompositionLocalProvider(LocalLifecycleOwner provides pageStack.baseHost) {
                    val depth = rememberPageDepth()
                    SideEffect {
                        host = pageStack
                        pageDepth = depth
                    }
                }
            }
        }

        try {
            val previousHost = compose.runOnIdle {
                PageTransitions.beginWindowPush(nextPage)
                owner.event(Lifecycle.Event.ON_PAUSE)
                owner.event(Lifecycle.Event.ON_STOP)
                PageTransitions.notifyPushStarted()
                host
            }
            compose.mainClock.advanceTimeBy(2_000L)
            compose.runOnIdle {
                assertEquals(1f, pageDepth.progress.value, 0.001f)
                locale = Locale.ENGLISH
            }
            compose.runOnIdle {
                assertSame(previousHost, host)
                assertEquals(1f, pageDepth.progress.value, 0.001f)
                PageTransitions.notifyPopStarted(nextPage)
                owner.event(Lifecycle.Event.ON_START)
                owner.event(Lifecycle.Event.ON_RESUME)
            }
            compose.mainClock.advanceTimeBy(2_000L)
            compose.runOnIdle { assertEquals(0f, pageDepth.progress.value, 0.001f) }
        } finally {
            compose.runOnUiThread { PageTransitions.forgetWindowPage(nextPage) }
        }
    }

    @Test
    fun returningPageDraftIsExcludedFromSavedStateAtTheStartOfTheSlide() {
        MotionDeviceAcceptance.require()
        val owner = resumedOwner()
        val registry = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })
        val draft = "outgoing-page-draft"
        lateinit var host: PageStackHostState
        compose.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalSaveableStateRegistry provides registry,
            ) {
                val pageStack = rememberPageStackHost()
                SideEffect { host = pageStack }
                CompositionLocalProvider(LocalLifecycleOwner provides pageStack.baseHost) {
                    rememberPageDepth()
                }
                pageStack.entries.forEach { entry ->
                    key(entry.id) {
                        val enter = checkNotNull(pageStack.hostFor(entry.id)?.enter)
                        val enterScope = rememberCoroutineScope()
                        DisposableEffect(enter, enterScope) {
                            enter.scope = enterScope
                            onDispose { enter.scope = null }
                        }
                        pageStack.saveableStateHolder.SaveableStateProvider(entry.id) {
                            BasicText(rememberSaveable { draft })
                        }
                    }
                }
            }
        }

        compose.runOnIdle {
            assertTrue(host.push(AppPage.About))
            PageTransitions.notifyPushStarted()
        }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText(draft).assertExists()
        compose.runOnIdle {
            val saved = registry.performSave()
            assertTrue("Mounted page draft is missing from $saved", saved.toString().contains(draft))
            assertTrue(host.onBackPressed())
            assertFalse(registry.performSave().toString().contains(draft))
        }
    }

    @Test
    fun skippedRouteDoesNotRestoreItsDraftWhenAnotherPageReusesTheId() {
        MotionDeviceAcceptance.require()
        val oldId = 1L
        val oldDraft = "retired route draft"
        val newDraft = "new route draft"
        var controlMounted by mutableStateOf(true)
        var restoreRoute by mutableStateOf(false)
        var draftDefault by mutableStateOf(oldDraft)
        lateinit var host: PageStackHostState
        compose.setContent {
            val holder = rememberSaveableStateHolder()
            val draftId = if (restoreRoute) {
                val pageStack = remember(holder) {
                    PageStackHostState(
                        holder, { 0f }, Lifecycle.State.RESUMED,
                        saved = SavedPageStack(listOf(oldId), listOf("retired-route")),
                    )
                }
                SideEffect { host = pageStack }
                DisposableEffect(pageStack) {
                    onDispose { pageStack.release() }
                }
                pageStack.entries.singleOrNull()?.id
            } else {
                oldId.takeIf { controlMounted }
            }
            if (draftId != null) {
                holder.SaveableStateProvider(draftId) {
                    BasicText(rememberSaveable { draftDefault })
                }
            }
        }

        compose.onNodeWithText(oldDraft).assertExists()
        compose.runOnIdle {
            controlMounted = false
            draftDefault = newDraft
        }
        compose.onNodeWithText(oldDraft).assertDoesNotExist()
        compose.runOnIdle { controlMounted = true }
        // The same slot must return the old draft when no route cleanup has run.
        compose.onNodeWithText(oldDraft).assertExists()
        compose.runOnIdle { controlMounted = false }
        compose.onNodeWithText(oldDraft).assertDoesNotExist()
        compose.runOnIdle { restoreRoute = true }
        compose.runOnIdle {
            assertTrue(host.entries.isEmpty())
            assertTrue(host.push(AppPage.About))
            PageTransitions.notifyPushStarted()
            assertEquals(oldId, host.entries.single().id)
        }
        compose.onNodeWithText(newDraft).assertExists()
        compose.onNodeWithText(oldDraft).assertDoesNotExist()
    }

    @Test
    fun coveredPageCannotReceiveFocusThroughItsNestedFocusGroup() {
        MotionDeviceAcceptance.require()
        val underlyingControl = FocusRequester()
        val nestedControl = FocusRequester()
        val topControl = FocusRequester()
        var covered by mutableStateOf(false)
        lateinit var focusManager: FocusManager
        compose.setContent {
            val manager = LocalFocusManager.current
            SideEffect { focusManager = manager }
            Column {
                Column(Modifier.blockCoveredPageFocus(covered)) {
                    Box(Modifier.size(48.dp).focusRequester(underlyingControl).focusable())
                    Column(Modifier.focusGroup()) {
                        Box(Modifier.size(48.dp).focusRequester(nestedControl).focusable())
                    }
                }
                Box(Modifier.size(48.dp).focusRequester(topControl).focusable())
            }
        }

        compose.runOnIdle {
            assertTrue(nestedControl.requestFocus())
            focusManager.clearFocus(force = true)
            covered = true
        }
        compose.runOnIdle {
            assertFalse(underlyingControl.requestFocus())
            assertFalse(nestedControl.requestFocus())
            assertTrue(topControl.requestFocus())
            covered = false
        }
        compose.runOnIdle { assertTrue(nestedControl.requestFocus()) }
    }

    /** Disposes an overlay before pause and checks that its pending close never executes. */
    @Test
    fun disposingTheCompositionCancelsPendingClose() {
        MotionDeviceAcceptance.require()
        val owner = resumedOwner()
        val closes = AtomicInteger()
        var mounted by mutableStateOf(true)
        lateinit var afterPush: (() -> Unit) -> Unit
        compose.setContent {
            if (mounted) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    val deferred = rememberAfterPushStarts()
                    SideEffect { afterPush = deferred }
                }
            }
        }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle {
                afterPush { closes.incrementAndGet() }
                mounted = false
            }
            compose.mainClock.advanceTimeByFrame()
            compose.runOnIdle {
                owner.event(Lifecycle.Event.ON_PAUSE)
                owner.event(Lifecycle.Event.ON_STOP)
                owner.event(Lifecycle.Event.ON_DESTROY)
            }
            compose.mainClock.advanceTimeBy(600)
            // Coroutine delays may use wall time instead of the frame clock on a device.
            val observeUntil = SystemClock.uptimeMillis() + 600L
            compose.waitUntil(timeoutMillis = 2_000) { SystemClock.uptimeMillis() >= observeUntil }
            assertEquals("A disposed overlay must never execute its pending close", 0, closes.get())
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    /** Exercises slow tab motion so reselecting a still-visible page cannot restart its entrance. */
    @Test
    fun tabEntranceReplaysOnlyAfterTheLeavingPageIsActuallyHidden() {
        MotionDeviceAcceptance.require()
        var selectedPage by mutableIntStateOf(1)
        lateinit var tabMotions: List<MainTabMotion>
        lateinit var entrance: EntranceState
        compose.setContent {
            val transition = updateTransition(selectedPage, label = "mainTabLifecycle")
            val motions = rememberMainTabMotion(transition, pageCount = 2)
            val state = rememberEntranceState(playOnStart = false)
            SideEffect {
                tabMotions = motions
                entrance = state
            }
        }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { selectedPage = 0 }
            compose.mainClock.advanceTimeBy(704)
            compose.runOnIdle {
                val leaving = tabMotions[1]
                assertTrue(
                    "At four times normal duration the leaving page must remain partly visible after 704ms",
                    leaving.alpha.value > 0f && abs(leaving.offset.value) < 1f,
                )
                val generation = entrance.generation
                leaving.replayEntranceIfHidden(entrance, timeSinceLeft = 704L)
                assertEquals("Re-selecting a visible page must not restart its entrance", generation, entrance.generation)
            }
            compose.mainClock.advanceTimeBy(8_000)
            compose.runOnIdle {
                val leaving = tabMotions[1]
                assertTrue(
                    "The leaving page must eventually settle offscreen",
                    leaving.alpha.value <= 0f || abs(leaving.offset.value) >= 1f,
                )
                val generation = entrance.generation
                leaving.replayEntranceIfHidden(entrance, timeSinceLeft = 120L)
                assertEquals("The minimum replay gap must still apply to a hidden page", generation, entrance.generation)
                leaving.replayEntranceIfHidden(entrance, timeSinceLeft = 121L)
                assertEquals("A hidden page may replay once the minimum gap has elapsed", generation + 1, entrance.generation)
                assertTrue("Returning to a previously shown tab must use its quick entrance", entrance.quick)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    /** Builds a resumed test lifecycle on the main thread for deterministic pause and disposal checks. */
    private fun resumedOwner(): MotionTestLifecycleOwner {
        lateinit var owner: MotionTestLifecycleOwner
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            owner = MotionTestLifecycleOwner().apply {
                event(Lifecycle.Event.ON_CREATE)
                event(Lifecycle.Event.ON_START)
                event(Lifecycle.Event.ON_RESUME)
            }
        }
        return owner
    }

    private class MotionTestLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry

        /** Dispatches a lifecycle event through the registry used by the tested composition. */
        fun event(event: Lifecycle.Event) {
            registry.handleLifecycleEvent(event)
        }
    }
}
