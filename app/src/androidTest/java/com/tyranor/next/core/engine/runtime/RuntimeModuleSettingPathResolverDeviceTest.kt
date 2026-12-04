package com.tyranor.next.core.engine.runtime

import android.Manifest
import android.content.ContentUris
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import android.provider.MediaStore
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

import kotlinx.coroutines.runBlocking

@RunWith(AndroidJUnit4::class)
class RuntimeModuleSettingPathResolverDeviceTest {
    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun folderPickerAcceptsSharedProviderPathAndRejectsPrivateProviderPath() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val authority = "com.tyranor.test.localdocuments"
        val id = "selected-directory"
        val sharedParent = context.externalMediaDirs.filterNotNull().first { it.isDirectory }
        var path = context.cacheDir.absolutePath
        val provider = object : DocumentsProvider() {
            override fun onCreate() = true
            override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
                assertEquals(id, documentId)
                return MatrixCursor(arrayOf(MediaStore.MediaColumns.DATA)).apply { addRow(arrayOf(path)) }
            }

            override fun queryRoots(projection: Array<out String>?): Cursor = error("Unexpected roots query")
            override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
                error("Unexpected children query")
            override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
                error("Unexpected document open")
        }
        provider.attachInfo(context, ProviderInfo().apply {
            this.authority = authority
            exported = true
            grantUriPermissions = true
            readPermission = Manifest.permission.MANAGE_DOCUMENTS
            writePermission = Manifest.permission.MANAGE_DOCUMENTS
        })
        val resolver = ContentResolver.wrap(provider)
        val providerContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getContentResolver(): ContentResolver = resolver
        }
        val tree = DocumentsContract.buildTreeDocumentUri(authority, id)
        assertNull(RuntimeModuleSettingPathResolver.resolveLocalPath(providerContext, tree.toString()))
        val shared = Files.createTempDirectory(sharedParent.toPath(), "runtime-setting-provider")
        try {
            path = shared.toString()
            assertEquals(shared.toRealPath().toString(), RuntimeModuleSettingPathResolver.resolveLocalPath(providerContext, tree.toString()))
        } finally {
            Files.delete(shared)
        }
        assertNull(RuntimeModuleSettingPathResolver.resolveLocalPath(providerContext, tree.toString()))
    }

    @Test
    fun rejectsSymlinkThatLeavesTheSelectedVolume() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val volume = Files.createTempDirectory(cache.toPath(), "runtime-setting-volume")
        val link = volume.resolve("link")
        try {
            Files.createSymbolicLink(link, cache.toPath())
            assertNull(RuntimeModuleSettingPathResolver.sharedTarget(link.toFile(), listOf(volume.toFile())))
            Files.delete(link)
            Files.createSymbolicLink(link, volume.resolve("missing"))
            assertNull(RuntimeModuleSettingPathResolver.sharedTarget(link.toFile(), listOf(volume.toFile())))
        } finally {
            Files.deleteIfExists(link)
            Files.deleteIfExists(volume)
        }
    }

    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val mediaAuthority = "com.android.providers.media.documents"
    private val storageAuthority = "com.android.externalstorage.documents"
    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun sameImageThroughMediaAndStorageDocuments() = runBlocking {
        assumeTrue("Dedicated runtime-module target only", context.packageName == ISOLATED_RUNTIME_MODULE_PACKAGE)
        val album = "RuntimeProbe-" + UUID.randomUUID().toString().take(8)
        val name = "$album.png"
        val relative = "Pictures/$album"
        val resolver = context.contentResolver
        var ungrantedMediaDocument: Uri? = null
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "$relative/")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val image = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        try {
            checkNotNull(resolver.openOutputStream(image)).use { stream ->
                check(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, stream))
            }
            resolver.update(image, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            val expected = checkNotNull(dataPath(image))
            val ungrantedMediaDoc = DocumentsContract.buildDocumentUri(
                mediaAuthority,
                "image:${ContentUris.parseId(image)}",
            )
            ungrantedMediaDocument = ungrantedMediaDoc
            val ungrantedPermission = context.checkUriPermission(
                ungrantedMediaDoc,
                android.os.Process.myPid(),
                android.os.Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
            assertEquals(PackageManager.PERMISSION_DENIED, ungrantedPermission)
            val ungrantedPlatformMapping = runCatching {
                MediaStore.getMediaUri(context, ungrantedMediaDoc)
            }
            val forcedFallbackPath = RuntimeModuleSettingPathResolver.resolveMediaDocumentPath(
                context,
                ungrantedMediaDoc,
                mediaUri = null,
            )
            assertEquals(expected, forcedFallbackPath)
            val ungrantedPath = RuntimeModuleSettingPathResolver.resolveLocalPath(context, ungrantedMediaDoc.toString())
            report("Synthetic ungranted media document=$ungrantedMediaDoc platformEquivalent=${ungrantedPlatformMapping.getOrNull()} platformError=${ungrantedPlatformMapping.exceptionOrNull()} forcedFallbackPath=$forcedFallbackPath branchPath=$ungrantedPath")
            assertEquals(expected, ungrantedPath)
            assertFalse(resolver.persistedUriPermissions.any {
                it.uri == ungrantedMediaDoc && it.isReadPermission
            })
            assertFalse(context.getSharedPreferences(
                RuntimeModuleSettingPathResolver.PERSISTED_GRANT_PREFERENCES,
                Context.MODE_PRIVATE,
            ).getStringSet(RuntimeModuleSettingPathResolver.PERSISTED_GRANT_URIS, emptySet())
                .orEmpty().contains(ungrantedMediaDoc.toString()))
            val bucket = resolver.query(image, arrayOf(MediaStore.Images.Media.BUCKET_ID), null, null, null)!!.use {
                check(it.moveToFirst())
                it.getString(0)
            }
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                val mediaSelection = pick(scenario, DocumentsContract.buildDocumentUri(mediaAuthority, "images_bucket:$bucket"),
                    mediaAuthority, album, name)
                val mediaDoc = checkNotNull(mediaSelection.data)
                fun persistedRead() = resolver.persistedUriPermissions.any { it.uri == mediaDoc && it.isReadPermission }
                val original = persistedRead()
                assertFalse(original)
                val uriReadPermission = context.checkUriPermission(
                    mediaDoc,
                    android.os.Process.myPid(),
                    android.os.Process.myUid(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
                val mediaRead = runCatching { resolver.openInputStream(mediaDoc)?.use { it.readBytes().size } }
                val platformMapping = runCatching { MediaStore.getMediaUri(context, mediaDoc)?.toString() }
                val directMedia = RuntimeModuleSettingPathResolver.resolveLocalPath(context, mediaDoc.toString())
                report("Media document=$mediaDoc branchPath=$directMedia platformEquivalent=${platformMapping.getOrNull()} platformError=${platformMapping.exceptionOrNull()} uriReadPermission=$uriReadPermission mediaReadBytes=${mediaRead.getOrNull()} mediaReadError=${mediaRead.exceptionOrNull()} resultFlags=0x${mediaSelection.flags.toString(16)}")
                assertEquals(expected, directMedia)
                assertEquals(original, persistedRead())
                val storageDoc = checkNotNull(pick(scenario, DocumentsContract.buildDocumentUri(storageAuthority, "primary:$relative"),
                    storageAuthority, album, name).data)
                val directStorage = RuntimeModuleSettingPathResolver.resolveLocalPath(context, storageDoc.toString())
                report("Storage document=$storageDoc branchPath=$directStorage expected=$expected samePath=${directMedia == directStorage}")
                assertEquals(storageAuthority, storageDoc.authority)
                assertEquals(mediaAuthority, mediaDoc.authority)
                assertEquals(expected, directStorage)
                val preferences = context.getSharedPreferences(
                    RuntimeModuleSettingPathResolver.PERSISTED_GRANT_PREFERENCES,
                    Context.MODE_PRIVATE,
                )
                try {
                    val ownedUris = preferences.getStringSet(
                        RuntimeModuleSettingPathResolver.PERSISTED_GRANT_URIS,
                        emptySet(),
                    ).orEmpty().toMutableSet().apply { add(storageDoc.toString()) }
                    assertTrue(preferences.edit()
                        .putStringSet(RuntimeModuleSettingPathResolver.PERSISTED_GRANT_URIS, ownedUris)
                        .commit())
                    resolver.takePersistableUriPermission(storageDoc, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    assertTrue(resolver.persistedUriPermissions.any { it.uri == storageDoc && it.isReadPermission })
                    RuntimeModuleSettingPathResolver.cleanupOwnedPersistedGrants(context)
                    assertFalse(resolver.persistedUriPermissions.any { it.uri == storageDoc && it.isReadPermission })
                    assertFalse(preferences.getStringSet(
                        RuntimeModuleSettingPathResolver.PERSISTED_GRANT_URIS,
                        emptySet(),
                    ).orEmpty().contains(storageDoc.toString()))
                } finally {
                    runCatching {
                        resolver.releasePersistableUriPermission(storageDoc, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val stillPersisted = resolver.persistedUriPermissions.any {
                        it.uri == storageDoc && it.isReadPermission
                    }
                    val remainingOwnedUris = preferences.getStringSet(
                        RuntimeModuleSettingPathResolver.PERSISTED_GRANT_URIS,
                        emptySet(),
                    ).orEmpty().toMutableSet().apply {
                        if (stillPersisted) add(storageDoc.toString()) else remove(storageDoc.toString())
                    }
                    preferences.edit()
                        .putStringSet(RuntimeModuleSettingPathResolver.PERSISTED_GRANT_URIS, remainingOwnedUris)
                        .commit()
                }
                val mediaBytes = checkNotNull(resolver.openInputStream(mediaDoc)).use { it.readBytes() }
                val storageBytes = checkNotNull(resolver.openInputStream(storageDoc)).use { it.readBytes() }
                check(mediaBytes.isNotEmpty() && mediaBytes.contentEquals(storageBytes))
                assertNotNull(storageDoc)
            }
        } finally {
            ungrantedMediaDocument?.let(::cleanupPersistedGrant)
            resolver.delete(image, null, null)
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), album).delete()
        }
    }

    private fun cleanupPersistedGrant(uri: Uri) {
        val resolver = context.contentResolver
        runCatching { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val stillPersisted = resolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission
        }
        val preferences = context.getSharedPreferences(
            RuntimeModuleSettingPathResolver.PERSISTED_GRANT_PREFERENCES,
            Context.MODE_PRIVATE,
        )
        val ownedUris = preferences.getStringSet(
            RuntimeModuleSettingPathResolver.PERSISTED_GRANT_URIS,
            emptySet(),
        ).orEmpty().toMutableSet().apply {
            if (stillPersisted) add(uri.toString()) else remove(uri.toString())
        }
        preferences.edit()
            .putStringSet(RuntimeModuleSettingPathResolver.PERSISTED_GRANT_URIS, ownedUris)
            .commit()
    }

    private fun dataPath(uri: Uri): String? = context.contentResolver.query(uri,
        arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

    private fun pick(scenario: ActivityScenario<ComponentActivity>, start: Uri, authority: String, album: String, name: String): Intent {
        val result = LinkedBlockingQueue<Intent>()
        scenario.onActivity { activity ->
            val launcher = activity.activityResultRegistry.register(UUID.randomUUID().toString(), ActivityResultContracts.StartActivityForResult()) {
                it.data?.let(result::offer)
            }
            launcher.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(DocumentsContract.EXTRA_INITIAL_URI, start))
        }
        val openPhoto = {
            choose(if (authority == mediaAuthority) 5_000 else 700) {
                it.text?.toString() == name || it.text?.toString() == name.substringBeforeLast('.')
            }
        }
        if (!openPhoto()) {
            val albumVisible = authority != mediaAuthority && choose(700) { it.text?.toString() == album }
            if (!albumVisible) {
                check(choose(5_000) { node ->
                    node.className?.toString()?.endsWith("ImageButton") == true &&
                        (node.contentDescription?.toString()?.let { d -> listOf("root", "drawer", "位置", "根目录", "导航").any { d.contains(it, true) } } == true ||
                            node.parent?.viewIdResourceName?.endsWith("/toolbar") == true)
                }) { "Could not open DocumentsUI root drawer" }
                val options = if (authority == mediaAuthority) listOf("Images", "图片", "图像", "圖片") else
                    listOf(Build.MODEL, "Internal storage", "内部存储", "内部存储空间", "设备存储")
                check(choose(5_000) { it.text?.toString() in options }) { "Missing expected root $authority" }
                if (authority == storageAuthority) {
                    check(choose(5_000) { it.text?.toString() == "Pictures" }) { "Missing Pictures in device storage" }
                }
                check(choose(7_000) { it.text?.toString() == album }) { "Missing fixture album $album in $authority" }
            }
            check(choose(7_000) { it.text?.toString() == name || it.text?.toString() == name.substringBeforeLast('.') }) {
                "Missing fixture image in $authority"
            }
        }
        return result.poll(1, TimeUnit.SECONDS) ?: run {
            choose(1_000) { it.text?.toString()?.lowercase() in listOf("open", "打开", "開啟") }
            checkNotNull(result.poll(5, TimeUnit.SECONDS)) { "DocumentsUI did not return the $authority fixture" }
        }
    }

    private fun choose(timeout: Long, match: (AccessibilityNodeInfo) -> Boolean): Boolean {
        fun find(node: AccessibilityNodeInfo): Boolean {
            if (node.isVisibleToUser && match(node)) {
                var target: AccessibilityNodeInfo? = node
                while (target != null) {
                    if (target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                    target = target.parent
                }
            }
            return (0 until node.childCount).any { node.getChild(it)?.let(::find) == true }
        }
        val end = SystemClock.uptimeMillis() + timeout
        do {
            val root = inst.uiAutomation.rootInActiveWindow
            if (root?.packageName?.toString()?.contains("documentsui") == true && find(root)) {
                SystemClock.sleep(350)
                return true
            }
            SystemClock.sleep(80)
        } while (SystemClock.uptimeMillis() < end)
        return false
    }

    private fun report(line: String) {
        Log.i("RuntimeModuleSettingPathResolverDeviceTest", line)
        inst.sendStatus(0, Bundle().apply { putString("stream", "\n$line\n") })
    }

}
