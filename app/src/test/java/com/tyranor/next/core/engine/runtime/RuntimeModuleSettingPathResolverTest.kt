package com.tyranor.next.core.engine.runtime

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RuntimeModuleSettingPathResolverTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun mapsHomeDocumentsOnlyWithinTheCurrentPrimaryStorageRoot() {
        val primaryRoot = "/storage/emulated/150"
        assertEquals(
            "$primaryRoot/Documents",
            RuntimeModuleSettingPathResolver.homeDocumentIdToPath("home:", primaryRoot),
        )
        assertEquals(
            "$primaryRoot/Documents/Save Data/game",
            RuntimeModuleSettingPathResolver.homeDocumentIdToPath("HOME:Save Data/game", primaryRoot),
        )
        assertNull(RuntimeModuleSettingPathResolver.homeDocumentIdToPath("primary:Documents", primaryRoot))
        assertNull(RuntimeModuleSettingPathResolver.homeDocumentIdToPath("home:../outside", primaryRoot))
        assertNull(RuntimeModuleSettingPathResolver.homeDocumentIdToPath("home:Save/../../outside", primaryRoot))
        assertNull(RuntimeModuleSettingPathResolver.homeDocumentIdToPath("home:Save\\outside", primaryRoot))
    }

    @Test
    fun limitsPickerTargetsToSharedVolumeBoundariesAndExcludesPrivateAreas() {
        val primary = temporary.newFolder("primary")
        val removable = temporary.newFolder("removable")
        val volumes = listOf(primary, removable)
        fun resolve(file: File) = RuntimeModuleSettingPathResolver.sharedTarget(file, volumes)
        fun createFile(root: File, path: String) = File(root, path).apply {
            parentFile!!.mkdirs()
            check(createNewFile())
        }

        assertEquals(primary.canonicalFile, resolve(primary))
        val shared = createFile(removable, "Android/media/example/picture.png")
        assertEquals(shared.canonicalFile, resolve(shared))
        assertNull(resolve(File(primary, "missing")))
        assertNull(resolve(createFile(temporary.root, "primary-other/config")))
        assertNull(resolve(createFile(primary, "Android/DaTa/example/config")))
        assertNull(resolve(File(primary, "Android/DaTa")))
        assertNull(resolve(createFile(removable, "android/Obb/example/main.obb")))
    }

    @Test
    fun enforcesTheSelectedFileOrFolderKind() {
        val directory = temporary.newFolder("selected-folder")
        val file = temporary.newFile("selected-file.ini")

        assertTrue(
            RuntimeModuleSettingPathResolver.matchesExpectedPathType(file, RuntimeModuleSettingItemSpec.Type.FILE),
        )
        assertFalse(
            RuntimeModuleSettingPathResolver.matchesExpectedPathType(file, RuntimeModuleSettingItemSpec.Type.FOLDER),
        )
        assertTrue(
            RuntimeModuleSettingPathResolver.matchesExpectedPathType(directory, RuntimeModuleSettingItemSpec.Type.FOLDER),
        )
        assertFalse(
            RuntimeModuleSettingPathResolver.matchesExpectedPathType(directory, RuntimeModuleSettingItemSpec.Type.FILE),
        )
    }

    @Test
    fun cancelledProviderQueryDoesNotBlockOtherAuthorities() = runBlocking {
        withTimeout(5_000) {
            val querying = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val slowQuery = launch {
                RuntimeModuleSettingPathResolver.queryProvider("slow.provider") {
                    withContext(NonCancellable) {
                        querying.complete(Unit)
                        release.await()
                        "/slow"
                    }
                }
            }
            try {
                querying.await()
                slowQuery.cancelAndJoin()
                assertNull(withTimeoutOrNull(100) {
                    RuntimeModuleSettingPathResolver.queryProvider("slow.provider") { "/queued" }
                })
                assertEquals("/fast", RuntimeModuleSettingPathResolver.queryProvider("fast.provider") { "/fast" })
            } finally {
                release.complete(Unit)
            }
        }
    }

    @Test
    fun removesProviderTrailingSeparatorsButKeepsFilesystemRoot() {
        assertEquals("/storage/emulated/0/game", RuntimeModuleSettingPathResolver.normalize("/storage/emulated/0/game///"))
        assertEquals("/", RuntimeModuleSettingPathResolver.normalize("/"))
        assertNull(RuntimeModuleSettingPathResolver.normalize(null))
        assertNull(RuntimeModuleSettingPathResolver.normalize("relative/path/"))
        assertNull(RuntimeModuleSettingPathResolver.normalize("///"))
    }

    @Test
    fun rejectsPathsTheSettingsParserWouldRefuse() {
        assertNull(RuntimeModuleSettingPathResolver.normalize("/storage/emulated/0/../private"))
        assertNull(RuntimeModuleSettingPathResolver.normalize("/storage//emulated"))
        assertNull(RuntimeModuleSettingPathResolver.normalize("/storage/emulated/0/game\\data"))
        assertNull(RuntimeModuleSettingPathResolver.normalize("content://provider/document/1"))
        assertNull(RuntimeModuleSettingPathResolver.normalize("/" + "a".repeat(RuntimeModuleSettingsParser.MAX_PATH_LENGTH)))
        assertEquals("/storage/emulated/0/game", RuntimeModuleSettingPathResolver.normalize("/storage/emulated/0/game/"))
    }

    @Test
    fun acceptsLocalizedNamesAndSpacesButRejectsDotControlAndInvalidUnicodeSegments() {
        assertEquals(
            "/storage/emulated/0/我的 游戏/ゲーム セーブ",
            RuntimeModuleSettingPathResolver.normalize("/storage/emulated/0/我的 游戏/ゲーム セーブ"),
        )
        assertNull(RuntimeModuleSettingPathResolver.normalize("/storage/emulated/0/./game"))
        assertNull(RuntimeModuleSettingPathResolver.normalize("/storage/emulated/0/game\u0001save"))
        assertNull(RuntimeModuleSettingPathResolver.normalize("/storage/emulated/0/game\uD800save"))
    }
}
