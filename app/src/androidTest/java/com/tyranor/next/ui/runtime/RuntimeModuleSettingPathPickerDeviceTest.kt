package com.tyranor.next.ui.runtime

import android.Manifest
import android.app.Activity
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.res.Resources
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import android.provider.MediaStore
import android.util.Log
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tyranor.next.R
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.engine.runtime.ISOLATED_RUNTIME_MODULE_PACKAGE
import com.tyranor.next.core.engine.runtime.RuntimeModuleDiscoveryResult
import com.tyranor.next.core.engine.runtime.RuntimeModuleRegistry
import com.tyranor.next.core.engine.runtime.RuntimeModuleSettingItemSpec
import com.tyranor.next.core.engine.runtime.RuntimeModuleSettingItemSpec.Type
import com.tyranor.next.core.engine.runtime.RuntimeModuleSettingsEntry
import com.tyranor.next.core.engine.runtime.RuntimeModuleSettingsParser
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.storage.GameLibraryFacade
import com.tyranor.next.core.game.storage.GameLibraryRepository
import com.tyranor.next.core.i18n.AppLocaleController
import com.tyranor.next.core.settings.AppSettingsStore
import com.tyranor.next.core.settings.PerGameSettingsStore
import com.tyranor.next.theme.TyranorNextTheme
import com.tyranor.next.ui.game.ShelfBookStage
import com.tyranor.next.ui.game.ShelfOpenBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RuntimeModuleSettingPathPickerDeviceTest {
    @get:Rule val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val sharedFolder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
        "runtime-picker-" + UUID.randomUUID())
    private val sharedFile = File(sharedFolder, "config.txt")
    private var mediaRow: Uri? = null

    private fun createSharedFixture() {
        assumePublicStorageAccess(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, sharedFile.name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Documents/${sharedFolder.name}/")
            }
            val resolver = context.contentResolver
            val uri = requireNotNull(resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values))
            mediaRow = uri
            requireNotNull(resolver.openOutputStream(uri)).use { it.write(1) }
        } else {
            check(sharedFolder.mkdirs())
            sharedFile.writeText("fixture")
        }
        check(sharedFile.isFile && sharedFolder.isDirectory)
    }

    @After fun removeSharedFixture() {
        try {
            mediaRow?.let { context.contentResolver.delete(it, null, null) }
        } finally {
            if (sharedFile.exists()) check(sharedFile.delete())
            if (sharedFolder.exists()) check(sharedFolder.delete())
        }
    }

    private fun fileDocument() = DocumentsContract.buildDocumentUri(
        EXTERNAL_STORAGE_AUTHORITY, "primary:Documents/${sharedFolder.name}/${sharedFile.name}",
    )

    @Test(timeout = 30_000)
    fun resultReceivedBeforeRefreshIsCheckedAgainstRefreshedDescriptor() {
        createSharedFixture()
        val picker = DocumentPicker()
        val file = pathItem("config_file", Type.FILE)
        val pickFileLabel = context.getString(R.string.runtime_settings_choose_file)
        val selected = mutableStateListOf<Pair<String, String>>()
        val completedRequests = mutableStateListOf<Boolean>()
        var currentFingerprint by mutableStateOf(FINGERPRINT)
        var settingsReady by mutableStateOf(true)
        val resolvedWhileWaiting = AtomicBoolean()

        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                TyranorNextTheme {
                    val actions = rememberRuntimeModuleSettingPathPicker(
                        gameUri = "content://runtime-test/stale-game",
                        packageName = MODULE_PACKAGE,
                        settingsReady = {
                            settingsReady.also { if (!it) resolvedWhileWaiting.set(true) }
                        },
                        descriptorFingerprint = currentFingerprint,
                    ) { key, path, fingerprint, type ->
                        val accepted = key == file.key &&
                            isRuntimeModuleSettingPathRequestCompatible(
                                fingerprint,
                                type,
                                currentFingerprint,
                                file.type,
                            ) && RuntimeModuleSettingsParser.isValidValue(file, path)
                        completedRequests += accepted
                        if (accepted) selected += key to path
                        if (accepted) RuntimeModulePathSelectionResult.APPLIED
                        else RuntimeModulePathSelectionResult.DESCRIPTION_CHANGED
                    }
                    Column {
                        Button(onClick = { actions.pick(file) }) { Text(stringResource(R.string.runtime_settings_choose_file)) }
                    }
                }
            }
        }

        compose.onNodeWithText(pickFileLabel).performClick()
        compose.waitUntil(5_000) { picker.requests.size == 1 }
        val request = picker.requests.single()
        assertTrue(request.contract is ActivityResultContracts.OpenDocument)
        val uri = fileDocument()
        compose.runOnIdle {
            settingsReady = false
            assertTrue(picker.deliver(request.requestCode, uri))
        }
        compose.waitUntil(5_000) { resolvedWhileWaiting.get() }
        compose.runOnIdle {
            assertTrue("A pending refresh must not consume the result", completedRequests.isEmpty())
            currentFingerprint = "runtime-path-picker-updated-descriptor"
            settingsReady = true
        }
        compose.waitUntil(10_000) { completedRequests.size == 1 }

        assertFalse("the result from the old declaration must be rejected", completedRequests.single())
        assertTrue("a stale selection must not mutate the settings draft", selected.isEmpty())
    }

    @Test(timeout = 30_000)
    fun lateResultStaysBoundToItsLauncherUntilItReturns() {
        createSharedFixture()
        val picker = DocumentPicker()
        val file = pathItem("config_file", Type.FILE)
        val nextFile = pathItem("fallback_file", Type.FILE)
        val folder = pathItem("data_folder", Type.FOLDER)
        val selected = mutableStateListOf<Pair<String, String>>()
        var settingsReady by mutableStateOf(true)
        lateinit var actions: RuntimeModuleSettingPathPickerActions

        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                TyranorNextTheme {
                    actions = rememberRuntimeModuleSettingPathPicker(
                        gameUri = "content://runtime-test/late-result-game",
                        packageName = MODULE_PACKAGE,
                        settingsReady = { settingsReady },
                        descriptorFingerprint = FINGERPRINT,
                    ) { key, path, requestFingerprint, requestType ->
                        val item = when (key) {
                            file.key -> file
                            nextFile.key -> nextFile
                            else -> folder
                        }
                        if (isRuntimeModuleSettingPathRequestCompatible(
                                requestFingerprint,
                                requestType,
                                FINGERPRINT,
                                item.type,
                            ) && RuntimeModuleSettingsParser.isValidValue(item, path)
                        ) {
                            selected += key to path
                            RuntimeModulePathSelectionResult.APPLIED
                        } else RuntimeModulePathSelectionResult.DESCRIPTION_CHANGED
                    }
                }
            }
        }

        compose.runOnIdle {
            actions.pick(file)
            settingsReady = false
        }
        compose.waitForIdle()
        compose.runOnIdle { settingsReady = true }
        compose.waitForIdle()
        Thread.sleep(1_000)
        assertEquals(1, picker.requests.size)
        val request = picker.requests.single()
        assertTrue(request.contract is ActivityResultContracts.OpenDocument)

        compose.runOnIdle {
            assertFalse("the file request must stay reserved while its result is outstanding", actions.canPick)
            actions.pick(nextFile)
            actions.pick(folder)
        }
        assertEquals("a same-kind or different-kind launcher must not replace the pending request", 1, picker.requests.size)

        compose.runOnIdle { assertTrue(picker.deliver(request.requestCode, fileDocument())) }
        compose.waitUntil(10_000) { selected.size == 1 }
        assertEquals(file.key, selected.single().first)

        compose.runOnIdle { actions.pick(folder) }
        compose.waitUntil(5_000) { picker.requests.size == 2 }
        val folderRequest = picker.requests.last()
        assertTrue(folderRequest.contract is ActivityResultContracts.OpenDocumentTree)
        val folderUri = DocumentsContract.buildTreeDocumentUri(
            EXTERNAL_STORAGE_AUTHORITY,
            "primary:Documents/${sharedFolder.name}",
        )
        compose.runOnIdle { assertTrue(picker.deliver(folderRequest.requestCode, folderUri)) }
        compose.waitUntil(10_000) { selected.size == 2 }
        assertEquals(folder.key, selected.last().first)
    }

    @Test(timeout = 30_000)
    fun abandonedRequestLateResultCannotApplyToReplacementRequest() {
        createSharedFixture()
        val picker = DocumentPicker()
        val file = pathItem("config_file", Type.FILE)
        val replacement = pathItem("fallback_file", Type.FILE)
        val selected = mutableStateListOf<Pair<String, String>>()
        lateinit var actions: RuntimeModuleSettingPathPickerActions

        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                TyranorNextTheme {
                    actions = rememberRuntimeModuleSettingPathPicker(
                        gameUri = "content://runtime-test/retry-game",
                        packageName = MODULE_PACKAGE,
                        settingsReady = { true },
                        descriptorFingerprint = FINGERPRINT,
                    ) { key, path, requestFingerprint, requestType ->
                        val item = if (key == file.key) file else replacement
                        if (isRuntimeModuleSettingPathRequestCompatible(
                                requestFingerprint,
                                requestType,
                                FINGERPRINT,
                                item.type,
                            ) && RuntimeModuleSettingsParser.isValidValue(item, path)
                        ) {
                            selected += key to path
                            RuntimeModulePathSelectionResult.APPLIED
                        } else RuntimeModulePathSelectionResult.DESCRIPTION_CHANGED
                    }
                }
            }
        }

        compose.runOnIdle { actions.pick(file) }
        compose.waitUntil(5_000) { picker.requests.size == 1 }
        val abandonedRequest = picker.requests.single()
        assertTrue(abandonedRequest.contract is ActivityResultContracts.OpenDocument)

        compose.runOnIdle {
            actions.invalidatePendingRequest()
            assertFalse("abandoning must free the picker slot", actions.busy)
            assertTrue(actions.canPick)
            actions.pick(replacement)
        }
        compose.waitUntil(5_000) { picker.requests.size == 2 }
        val replacementRequest = picker.requests.last()
        assertTrue(replacementRequest.contract is ActivityResultContracts.OpenDocument)
        assertFalse(
            "each request must use a distinct ActivityResult key",
            abandonedRequest.requestCode == replacementRequest.requestCode,
        )

        compose.runOnIdle { picker.deliver(abandonedRequest.requestCode, fileDocument()) }
        compose.waitForIdle()
        assertTrue("the abandoned result must not mutate the replacement field", selected.isEmpty())

        compose.runOnIdle { assertTrue(picker.deliver(replacementRequest.requestCode, fileDocument())) }
        compose.waitUntil(10_000) { selected.size == 1 }
        assertEquals(replacement.key, selected.single().first)
    }

    @Test(timeout = 60_000)
    fun fileAndFolderSelectionsSaveThroughRuntimeSettingsScreen() = runBlocking {
        assumeTrue("Dedicated runtime-module target only", context.packageName == ISOLATED_RUNTIME_MODULE_PACKAGE)
        assumeTrue(
            "Pass runtime_module_test=true to opt into the real example-module test",
            InstrumentationRegistry.getArguments().getString("runtime_module_test") == "true",
        )
        val wasEnabled = MODULE_PACKAGE in AppSettingsStore.getEnabledRuntimeModules(context)
        createSharedFixture()
        val root = File(context.cacheDir, "path-picker-e2e-${UUID.randomUUID()}").apply { check(mkdir()) }
        val gameFileName = "game.tyranor-example"
        File(root, gameFileName).writeText("fixture")
        val game = ScanGame(
            title = "Runtime path picker acceptance",
            uri = Uri.fromFile(root).toString(),
            engine = EngineType.RUNTIME_MODULE,
            launchTarget = gameFileName,
            runtimeModulePackage = MODULE_PACKAGE,
        )
        try {
            AppSettingsStore.setRuntimeModuleEnabled(context, MODULE_PACKAGE, true)
            assertTrue(RuntimeModuleRegistry.refresh(context) is RuntimeModuleDiscoveryResult.Success)
            val spec = requireNotNull(RuntimeModuleRegistry.find(MODULE_PACKAGE)?.settings)
            val fileItem = spec.items.single { it.key == "config_file" }
            val folderItem = spec.items.single { it.key == "data_folder" }
            assertEquals(Type.FILE, fileItem.type)
            assertEquals(Type.FOLDER, folderItem.type)
            GameLibraryFacade.registerGames(context) { existing -> existing + game }
            GameLibraryRepository.awaitPendingWrites()

            val picker = DocumentPicker()
            val declarationChanged = AtomicBoolean(false)
            val localized = AppLocaleController.wrap(context)
            val editorContext = object : ContextWrapper(localized) {
                override fun createPackageContext(packageName: String, flags: Int): Context {
                    val module = super.createPackageContext(packageName, flags)
                    if (packageName != MODULE_PACKAGE || !declarationChanged.get()) return module
                    // Simulate an updated declaration at the same PackageManager discovery entry point.
                    return object : ContextWrapper(module) {
                        override fun getResources(): Resources = object : Resources(
                            module.assets, module.resources.displayMetrics, module.resources.configuration,
                        ) {
                            override fun openRawResource(id: Int): InputStream {
                                val json = module.resources.openRawResource(id).bufferedReader().use { JSONObject(it.readText()) }
                                json.getJSONObject("settings").getJSONArray("items").getJSONObject(0).put("default", false)
                                return json.toString().byteInputStream()
                            }
                        }
                    }
                }
            }
            lateinit var editorLifecycle: LifecycleRegistry
            val owner = object : LifecycleOwner {
                override val lifecycle: Lifecycle get() = editorLifecycle
            }
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                editorLifecycle = LifecycleRegistry(owner).apply { currentState = Lifecycle.State.RESUMED }
            }
            lateinit var back: OnBackPressedDispatcher
            fun moveEditor(state: Lifecycle.State) = compose.runOnUiThread { editorLifecycle.currentState = state }
            compose.mainClock.autoAdvance = false
            compose.setContent {
                back = requireNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides picker,
                    LocalLifecycleOwner provides owner,
                    LocalContext provides editorContext,
                ) {
                    TyranorNextTheme { RuntimeModuleSettingsScreen(game) }
                }
            }
            compose.waitUntil(15_000) {
                compose.mainClock.advanceTimeBy(100)
                compose.onAllNodesWithText(spec.items.first().title).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }

            val saveDescription = localized.getString(R.string.runtime_settings_save)
            val settingsList = compose.onNode(hasScrollToIndexAction())
            val group = spec.entries.filterIsInstance<RuntimeModuleSettingsEntry.Card>().single().spec
            scrollToNode(settingsList, hasText(group.title))
            scrollToNode(settingsList, hasText(fileItem.title))
            compose.onNodeWithText(fileItem.title).performClick()
            compose.waitUntil(5_000) {
                compose.mainClock.advanceTimeBy(100)
                picker.requests.size == 1
            }
            val fileRequest = picker.requests.single()
            assertTrue(fileRequest.contract is ActivityResultContracts.OpenDocument)
            assertEquals(listOf("*/*"), (fileRequest.input as Array<*>).toList())
            val fileUri = fileDocument()
            compose.runOnIdle { assertTrue(picker.deliver(fileRequest.requestCode, fileUri)) }
            val filePath = sharedFile.canonicalPath
            compose.waitUntil(10_000) {
                compose.mainClock.advanceTimeBy(100)
                compose.onNodeWithContentDescription(saveDescription).isDisplayed()
            }
            scrollToNode(settingsList, hasText(filePath))
            assertEquals(0, PerGameSettingsStore.getRuntimeModuleSettings(context, game.uri, MODULE_PACKAGE).length())

            // The picker has finished. The next resume must compare the current draft with disk.
            moveEditor(Lifecycle.State.STARTED)
            declarationChanged.set(true)
            moveEditor(Lifecycle.State.RESUMED)
            scrollToIndex(settingsList, 0)
            val conflict = localized.getString(R.string.runtime_settings_description_changed)
            compose.waitUntil(10_000) {
                compose.mainClock.advanceTimeBy(100)
                compose.onAllNodesWithText(conflict).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
            moveEditor(Lifecycle.State.STARTED)
            declarationChanged.set(false)
            moveEditor(Lifecycle.State.RESUMED)
            compose.waitUntil(10_000) {
                compose.mainClock.advanceTimeBy(100)
                compose.onNodeWithContentDescription(saveDescription).isDisplayed()
            }
            scrollToNode(settingsList, hasText(folderItem.title))
            compose.waitUntil(5_000) {
                compose.mainClock.advanceTimeBy(100)
                compose.onAllNodes(hasText(folderItem.title) and hasClickAction() and isEnabled())
                    .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
            compose.mainClock.advanceTimeBy(1_200)
            compose.onNode(hasText(folderItem.title) and hasClickAction() and isEnabled()).performClick()
            compose.waitUntil(5_000) {
                compose.mainClock.advanceTimeBy(100)
                picker.requests.size == 2
            }
            val folderRequest = picker.requests.last()
            assertTrue("Folder row launched ${folderRequest.contract}", folderRequest.contract is ActivityResultContracts.OpenDocumentTree)
            val folderUri = DocumentsContract.buildTreeDocumentUri(
                EXTERNAL_STORAGE_AUTHORITY,
                "home:${sharedFolder.name}",
            )
            moveEditor(Lifecycle.State.STARTED)
            compose.runOnIdle { assertTrue(picker.deliver(folderRequest.requestCode, folderUri)) }
            val resolving = localized.getString(R.string.runtime_settings_resolving_path)
            compose.waitUntil(10_000) {
                compose.mainClock.advanceTimeBy(100)
                compose.onAllNodesWithText(resolving).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
            compose.onNodeWithContentDescription(saveDescription).assertDoesNotExist()
            compose.runOnIdle { back.onBackPressed() }
            compose.mainClock.advanceTimeBy(1_200)
            compose.onNodeWithText(localized.getString(R.string.runtime_settings_unsaved_title)).assertDoesNotExist()
            val chooseFolder = localized.getString(R.string.runtime_settings_choose_folder)
            scrollToNode(settingsList, hasText(chooseFolder))
            compose.onNodeWithText(chooseFolder).assertIsDisplayed()
            assertEquals(0, PerGameSettingsStore.getRuntimeModuleSettings(context, game.uri, MODULE_PACKAGE).length())
            moveEditor(Lifecycle.State.RESUMED)
            compose.waitUntil(10_000) {
                compose.mainClock.advanceTimeBy(100)
                compose.onNodeWithContentDescription(saveDescription).isDisplayed()
            }
            scrollToNode(settingsList, hasText(folderItem.title))
            compose.onNode(hasText(folderItem.title) and hasClickAction() and isEnabled()).performClick()
            compose.waitUntil(5_000) {
                compose.mainClock.advanceTimeBy(100)
                picker.requests.size == 3
            }
            val retryFolderRequest = picker.requests.last()
            assertTrue("Folder retry launched ${retryFolderRequest.contract}", retryFolderRequest.contract is ActivityResultContracts.OpenDocumentTree)
            compose.runOnIdle { assertTrue(picker.deliver(retryFolderRequest.requestCode, folderUri)) }
            val folderPath = sharedFolder.canonicalPath
            compose.waitUntil(10_000) {
                compose.mainClock.advanceTimeBy(100)
                compose.onAllNodesWithText(folderPath).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }

            compose.onNodeWithContentDescription(saveDescription).assertIsDisplayed()
            compose.onNodeWithContentDescription(saveDescription).performClick()
            compose.waitUntil(15_000) {
                compose.mainClock.advanceTimeBy(100)
                runBlocking(Dispatchers.IO) {
                    val saved = PerGameSettingsStore.getRuntimeModuleSettings(context, game.uri, MODULE_PACKAGE)
                    saved.optString(fileItem.key) == filePath && saved.optString(folderItem.key) == folderPath
                }
            }
            val saved = withContext(Dispatchers.IO) {
                PerGameSettingsStore.getRuntimeModuleSettings(context, game.uri, MODULE_PACKAGE)
            }
            assertEquals(filePath, saved.getString(fileItem.key))
            assertEquals(folderPath, saved.getString(folderItem.key))
        } finally {
            withContext(NonCancellable) {
                PerGameSettingsStore.clear(context, game.uri)
                GameLibraryFacade.updateGames(context) { current -> current.filterNot { it.uri == game.uri } }
                GameLibraryRepository.awaitPendingWrites()
                AppSettingsStore.setRuntimeModuleEnabled(context, MODULE_PACKAGE, wasEnabled)
                RuntimeModuleRegistry.refresh(context)
                root.deleteRecursively()
            }
        }
    }

    private fun pathItem(key: String, type: Type) = RuntimeModuleSettingItemSpec(
        key = key,
        type = type,
        title = key,
        defaultValue = "",
        maxLength = 1024,
    )

    private data class LaunchRequest(
        val requestCode: Int,
        val contract: ActivityResultContract<*, *>,
        val input: Any?,
    )

    private class DocumentPicker : ActivityResultRegistryOwner {
        val requests = CopyOnWriteArrayList<LaunchRequest>()

        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                requests += LaunchRequest(requestCode, contract, input)
            }
        }

        fun deliver(requestCode: Int, uri: Uri): Boolean = activityResultRegistry.dispatchResult(
            requestCode,
            Activity.RESULT_OK,
            Intent().setData(uri),
        )
    }

    private val module = MODULE_PACKAGE
    private enum class Action { SAVE, BACK, BOOK_CLOSE }

    @Test fun saveIsBlockedUntilPathResolutionCompletes() = probe(Action.SAVE)
    @Test fun backCancelsPendingPathSelectionWithoutApplyingIt() = probe(Action.BACK)
    @Test fun closeCancelsPendingPathSelectionWithoutApplyingIt() = probe(Action.BOOK_CLOSE)

    private fun probe(action: Action) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue("Dedicated runtime-module target only", context.packageName == ISOLATED_RUNTIME_MODULE_PACKAGE)
        assumeTrue(
            "Pass runtime_module_test=true to opt into the path picker tests",
            InstrumentationRegistry.getArguments().getString("runtime_module_test") == "true",
        )
        assumePublicStorageAccess(context)
        val localized = AppLocaleController.wrap(context)
        val enableBefore = module in AppSettingsStore.getEnabledRuntimeModules(context)
        val root = File(context.cacheDir, "busy-probe-${UUID.randomUUID()}").apply { check(mkdir()) }
        val game = ScanGame("Busy probe", Uri.fromFile(root).toString(), EngineType.RUNTIME_MODULE,
            "game.tyranor-example", runtimeModulePackage = module)
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val picked = File.createTempFile("busy-probe-", ".ini", downloads)
        val providerAuthority = "com.tyranor.probe.delayeddocuments"
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val provider = object : DocumentsProvider() {
            override fun onCreate() = true
            override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
                entered.countDown()
                check(release.await(15, TimeUnit.SECONDS))
                return MatrixCursor(arrayOf(MediaStore.MediaColumns.DATA)).apply { addRow(arrayOf(picked.absolutePath)) }
            }
            override fun queryRoots(projection: Array<out String>?): Cursor = error("roots")
            override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor = error("children")
            override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor = error("open")
        }
        provider.attachInfo(context, ProviderInfo().apply {
            this.authority = providerAuthority
            exported = true
            grantUriPermissions = true
            readPermission = Manifest.permission.MANAGE_DOCUMENTS
            writePermission = Manifest.permission.MANAGE_DOCUMENTS
        })
        val delayedResolver = ContentResolver.wrap(provider)
        val delayedApp = object : ContextWrapper(context) {
            override fun getContentResolver() = delayedResolver
            override fun getApplicationContext(): Context = this
        }
        val picker = object : ActivityResultRegistryOwner {
            var request: Int? = null
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                    input: I, options: ActivityOptionsCompat?) { request = requestCode }
            }
        }
        val exited = AtomicBoolean(false)
        var visible by mutableStateOf(true)
        lateinit var back: OnBackPressedDispatcher
        val chapter = localized.getString(R.string.settings_engine_settings)
        val saveMatcher = hasContentDescription(localized.getString(R.string.runtime_settings_save))
        val closeMatcher = hasText(localized.getString(R.string.common_close)) and hasClickAction()
        try {
            AppSettingsStore.setRuntimeModuleEnabled(context, module, true)
            RuntimeModuleRegistry.refresh(context)
            val spec = requireNotNull(RuntimeModuleRegistry.find(module)?.settings)
            GameLibraryFacade.registerGames(context) { it + game }
            GameLibraryRepository.awaitPendingWrites()
            compose.mainClock.autoAdvance = false
            compose.setContent {
                back = requireNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                val activityContext = LocalContext.current
                val uiContext = remember {
                    object : ContextWrapper(AppLocaleController.wrap(activityContext)) {
                        override fun getApplicationContext(): Context = delayedApp
                    }
                }
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker, LocalContext provides uiContext) {
                    TyranorNextTheme {
                        BackHandler { exited.set(true); visible = false }
                        if (visible) {
                            if (action == Action.BOOK_CLOSE) {
                                ShelfOpenBook(game = game, stage = remember { ShelfBookStage() }, quickLaunched = false,
                                    onDismiss = { error("Closed entire book") }, onGameUpdated = {}, onGameCoverUpdated = { _, _ -> },
                                    onGameLaunchFileUpdated = null, onGameBindingUpdated = { _, _ -> }, onGameRenamed = null,
                                    onDeleteGame = {}, onQuickLaunchToggle = { false })
                            } else RuntimeModuleSettingsScreen(game)
                        }
                    }
                }
            }
            if (action == Action.BOOK_CLOSE) {
                waitFor(hasText(chapter))
                compose.onNodeWithText(chapter).performScrollTo().performClick()
            }
            waitFor(hasText(spec.items.first().title))
            if (action == Action.SAVE) {
                val folderTitle = spec.items.single { it.key == "data_folder" }.title
                openRow(folderTitle)
                compose.waitUntil(4_000) { compose.mainClock.advanceTimeBy(100); picker.request != null }
                val fastUri = DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:Download")
                compose.runOnIdle {
                    assertTrue(picker.activityResultRegistry.dispatchResult(requireNotNull(picker.request), Activity.RESULT_OK, Intent().setData(fastUri)))
                    picker.request = null
                }
                waitFor(saveMatcher)
            }
            val fileTitle = spec.items.single { it.key == "config_file" }.title
            openRow(fileTitle)
            compose.waitUntil(5_000) { compose.mainClock.advanceTimeBy(100); picker.request != null }
            val delayedUri = DocumentsContract.buildDocumentUri(providerAuthority, "config")
            fun dispatchPickerResult(uri: Uri): Boolean {
                var dispatched = false
                compose.runOnIdle {
                    val requestCode = requireNotNull(picker.request)
                    dispatched = picker.activityResultRegistry.dispatchResult(
                        requestCode,
                        Activity.RESULT_OK,
                        Intent().setData(uri),
                    )
                    picker.request = null
                }
                return dispatched
            }

            fun assertSelectionNotApplied() {
                compose.onNode(hasText(picked.absolutePath)).assertDoesNotExist()
                compose.onNode(saveMatcher).assertDoesNotExist()
                assertEquals(0, PerGameSettingsStore.getRuntimeModuleSettings(context, game.uri, module).length())
            }
            when (action) {
                Action.SAVE -> {
                    assertTrue(dispatchPickerResult(delayedUri))
                    compose.waitUntil(5_000) {
                        compose.mainClock.advanceTimeBy(100)
                        entered.count == 0L
                    }
                    compose.onNode(saveMatcher).assertDoesNotExist()
                    assertEquals(0, PerGameSettingsStore.getRuntimeModuleSettings(context, game.uri, module).length())
                    release.countDown()
                    waitFor(hasText(picked.absolutePath))
                    compose.onNode(saveMatcher).performSemanticsAction(SemanticsActions.OnClick)
                    compose.waitUntil(5_000) {
                        compose.mainClock.advanceTimeBy(100)
                        runBlocking(Dispatchers.IO) {
                            val saved = PerGameSettingsStore.getRuntimeModuleSettings(context, game.uri, module)
                            saved.optString("config_file") == picked.absolutePath && saved.optString("data_folder") == downloads.absolutePath
                        }
                    }
                    Log.i("RuntimeModuleSettingPathPickerDeviceTest", "Path picker probe: first save includes the selected file and folder")
                }
                Action.BACK -> {
                    compose.runOnIdle { back.onBackPressed() }
                    compose.mainClock.advanceTimeBy(150)
                    assertFalse("Back exited while cancelling the selection", exited.get())
                    dispatchPickerResult(Uri.fromFile(picked))
                    compose.mainClock.advanceTimeBy(300)
                    assertSelectionNotApplied()
                    compose.runOnIdle { back.onBackPressed() }
                    compose.mainClock.advanceTimeBy(300)
                    assertTrue("Back should leave after cancelling the old request", exited.get())
                    Log.i("RuntimeModuleSettingPathPickerDeviceTest", "Path picker probe: back cancelled the pending request and ignored its late result")
                }
                Action.BOOK_CLOSE -> {
                    compose.onNode(closeMatcher).performClick()
                    compose.mainClock.advanceTimeBy(150)
                    dispatchPickerResult(Uri.fromFile(picked))
                    compose.mainClock.advanceTimeBy(300)
                    assertSelectionNotApplied()
                    Log.i("RuntimeModuleSettingPathPickerDeviceTest", "Path picker probe: close cancelled the pending request and ignored its late result")
                }
            }
        } finally {
            release.countDown()
            compose.runOnUiThread { visible = false }
            PerGameSettingsStore.clear(context, game.uri)
            GameLibraryFacade.updateGames(context) { games -> games.filterNot { it.uri == game.uri } }
            GameLibraryRepository.awaitPendingWrites()
            AppSettingsStore.setRuntimeModuleEnabled(context, module, enableBefore)
            RuntimeModuleRegistry.refresh(context)
            root.delete()
            picked.delete()
        }
        Unit
    }

    private fun assumePublicStorageAccess(context: Context) {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> assumeTrue(
                "Grant all-files access to the isolated test application",
                Environment.isExternalStorageManager(),
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> assumeTrue(
                "API 29 path-picker probes require legacy external-storage mode",
                Environment.isExternalStorageLegacy(),
            )
            else -> assumeTrue(
                "Grant WRITE_EXTERNAL_STORAGE before API 29",
                context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED,
            )
        }
    }

    private fun waitFor(matcher: SemanticsMatcher) {
        compose.waitUntil(15_000) {
            compose.mainClock.advanceTimeBy(100)
            compose.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.mainClock.advanceTimeBy(1_200)
    }

    private fun openRow(title: String) {
        withAutoAdvance {
            val settingsList = compose.onNode(hasScrollToIndexAction())
            scrollToNode(settingsList, hasText(title))
            compose.mainClock.advanceTimeBy(1_200)
            val row = hasText(title) and hasClickAction() and isEnabled()
            waitFor(row)
            compose.onNode(row).performScrollTo().assertIsDisplayed()
            compose.onNode(row).performSemanticsAction(SemanticsActions.OnClick)
        }
    }

    private fun scrollToNode(scrollable: SemanticsNodeInteraction, target: SemanticsMatcher) {
        withAutoAdvance {
            scrollable.performScrollToNode(target)
            compose.onNode(target).performScrollTo().assertIsDisplayed()
        }
    }

    private fun scrollToIndex(scrollable: SemanticsNodeInteraction, index: Int) {
        withAutoAdvance { scrollable.performScrollToIndex(index) }
    }

    private inline fun <T> withAutoAdvance(block: () -> T): T {
        val autoAdvanceBefore = compose.mainClock.autoAdvance
        compose.mainClock.autoAdvance = true
        return try {
            block()
        } finally {
            compose.mainClock.autoAdvance = autoAdvanceBefore
        }
    }


    private companion object {
        const val MODULE_PACKAGE = "com.tyranor.runtime.example"
        const val FINGERPRINT = "runtime-path-picker-device-test"
        const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    }
}
