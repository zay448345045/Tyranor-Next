package com.tyranor.next.core.engine.external

import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.save.GameSaveManager
import com.tyranor.next.core.game.scan.AgeGameCatalog
import com.tyranor.next.core.game.scan.EngineScanner
import com.tyranor.next.ui.settings.EngineSettingsKind
import com.tyranor.next.ui.settings.engineSettingsKindOf
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.Charset

class AgeExternalEngineModuleTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun registersModuleWithPublishedHostContract() {
        val module = AgeExternalEngineModule
        assertSame(module, ExternalEngineModuleRegistry.moduleForEngine(EngineType.AGE))
        assertSame(module, ExternalEngineModuleRegistry.moduleForAlias("internal.age"))
        assertSame(module, ExternalEngineModuleRegistry.moduleForAlias("external.age"))
        assertTrue(ExternalEngineModuleRegistry.isExternalEngine(EngineType.AGE))
        assertTrue(ExternalEngineModuleRegistry.isRegisteredPackage("com.tyranor.next.age"))
        assertEquals(EngineSettingsKind.AGE, engineSettingsKindOf(EngineType.AGE))

        assertEquals("com.tyranor.next.age", module.packageName)
        assertEquals("com.tyranor.next.action.LAUNCH_AGE", module.action)
        assertEquals("com.tyranor.next.age.AgeLaunchActivity", AgeHostContract.LAUNCH_ACTIVITY)
        assertEquals("age", AgeHostContract.ENGINE_ID)
        assertEquals(1, AgeHostContract.PROTOCOL_VERSION)
        assertEquals(1L, module.minimumVersionCode)
        assertEquals(ExternalEngineErrorCode.PACKAGE_OUTDATED, ExternalEngineLauncher.versionCodeError(0L, module))
        assertNull(ExternalEngineLauncher.versionCodeError(1L, module))
        assertEquals(
            "https://github.com/SIRENA-Core/Tyranor-Next-AGE/releases/latest/download/Tyranor-Next-AGE.apk",
            module.installUrl,
        )
        val release = JSONObject("""{"tag_name":"v0.1.0","assets":[{"name":"Tyranor-Next-AGE.apk"}]}""")
        assertEquals("0.1.0", ExternalEngineUpdateChecker.versionFromRelease(module.updateSource, release))
        assertFalse(GameSaveManager.supportsFileSaves(EngineType.AGE, 36))
    }

    @Test
    fun computesCanonicalGameKeyMatchingHostGoldenVector() {
        assertEquals(
            "45b63255c94779bb7a19684a74b292c54d248db2b30a77dc573b2b7ead9da0cb",
            AgeExternalEngineModule.gameKeyFor("/storage/emulated/0/Games/bg0", "bg0"),
        )
        assertEquals(
            "45b63255c94779bb7a19684a74b292c54d248db2b30a77dc573b2b7ead9da0cb",
            AgeExternalEngineModule.gameKeyFor("/storage/emulated/0/Games/bg0///", " bg0 "),
        )
    }

    @Test
    fun normalizeGameDirectoryPreservesTrailingSpacesAndRoots() {
        assertEquals(
            "/storage/emulated/0/Games/bg0 ",
            AgeExternalEngineModule.normalizeGameDirectory("/storage/emulated/0/Games/bg0 ///"),
        )
        assertEquals("/", AgeExternalEngineModule.normalizeGameDirectory("///"))
        assertEquals("C:\\", AgeExternalEngineModule.normalizeGameDirectory("C:\\\\\\"))
        assertEquals(
            AgeExternalEngineModule.gameKeyFor("/storage/emulated/0/Games/bg0 ", "bg0"),
            AgeExternalEngineModule.gameKeyFor("/storage/emulated/0/Games/bg0 ///", "bg0"),
        )
        assertNotEquals(
            AgeExternalEngineModule.gameKeyFor("/storage/emulated/0/Games/bg0", "bg0"),
            AgeExternalEngineModule.gameKeyFor("/storage/emulated/0/Games/bg0 ", "bg0"),
        )
    }

    @Test
    fun validatesSharedAbsolutePathAndRejectsTraversalAndForeignAppData() {
        val module = AgeExternalEngineModule
        assertTrue(module.isValidGameDirectory("/storage/emulated/0/Games/創刻のアテリアル"))
        assertTrue(module.isValidGameDirectory("/storage/emulated/0/Android/data/com.tyranor.next.age/files/games/bg0"))
        assertTrue(module.isValidGameDirectory("/storage/emulated/0/Android/data/com.tyranor.next.age"))
        assertFalse(module.isValidGameDirectory(""))
        assertFalse(module.isValidGameDirectory("content://example/tree/path"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/../game"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/game\u0000"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/Android/data"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/Android/data/com.other.app/files"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/Android/data/com.other.app/files/Android/data/com.tyranor.next.age/files"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/Android/obb"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/Android/obb/"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/Android/obb/com.tyranor.next.age"))
    }

    @Test
    fun resolvesProfileTargetFromSavedOrSys4IniAndOmitsDirPlaceholder() {
        val folder = temporaryFolder.newFolder()
        folder.resolve("SYS4INI.BIN").writeBytes(buildSys4IniHeader("S4IC415", "戦女神ZERO"))
        val module = AgeExternalEngineModule

        assertEquals("verita", module.resolveLaunchTarget(folder.path, "VERITA") { AgeGameCatalog.BUILTIN })
        assertEquals("bg0", module.resolveLaunchTarget(folder.path, EngineScanner.LAUNCH_TARGET_GAME_DIR) { AgeGameCatalog.BUILTIN })

        folder.resolve("SYS4INI.BIN").writeBytes(buildSys4IniHeader("S4IC499", "未登録タイトル"))
        assertNull(module.resolveLaunchTarget(folder.path, EngineScanner.LAUNCH_TARGET_GAME_DIR) { AgeGameCatalog.BUILTIN })
    }

    private fun buildSys4IniHeader(revision: String, title: String): ByteArray {
        val bytes = ByteArray(AgeGameCatalog.HEADER_READ_BYTES)
        val revBytes = revision.padEnd(8, ' ').toByteArray(Charsets.US_ASCII)
        System.arraycopy(revBytes, 0, bytes, 0, 8)
        val cp932 = runCatching { Charset.forName("MS932") }.getOrElse { Charset.forName("Shift_JIS") }
        val titleBytes = title.toByteArray(cp932)
        System.arraycopy(titleBytes, 0, bytes, 8, minOf(titleBytes.size, 255))
        return bytes
    }
}
