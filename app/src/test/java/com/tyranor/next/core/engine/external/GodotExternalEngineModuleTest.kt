package com.tyranor.next.core.engine.external

import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.scan.godotPackHeader
import com.tyranor.next.core.settings.GodotSettings
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GodotExternalEngineModuleTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun bindsEachEngineToItsJoiPlayPackageActionAndVersion() {
        assertSame(Godot3ExternalEngineModule, ExternalEngineModuleRegistry.resolveModule(EngineType.GODOT3))
        assertSame(Godot4ExternalEngineModule, ExternalEngineModuleRegistry.resolveModule(EngineType.GODOT4))
        verifyModule(Godot3ExternalEngineModule, "godot3", 10060L)
        verifyModule(Godot4ExternalEngineModule, "godot4", 10100L)
        assertEquals(
            "https://github.com/Weiss-UltimateSavior/RinneMobile/releases/download/test/Godot3-Plugin-1.00.60.apk",
            Godot3ExternalEngineModule.installUrl,
        )
        assertEquals(
            "https://github.com/Weiss-UltimateSavior/RinneMobile/releases/download/test/Godot4-Plugin-1.01.00.apk",
            Godot4ExternalEngineModule.installUrl,
        )
    }

    @Test
    fun serializesTheDirectoryAndGameFieldsForTheSelectedHost() {
        val root = temporaryFolder.newFolder("My Story")
        val request = launchRequest(root, "story.pck").let { it.copy(game = it.game.copy(title = "A \"Story\"")) }

        val payload = JSONObject(Godot4ExternalEngineModule.buildGameJson(request))

        assertEquals("A \"Story\"", payload.getString("title"))
        assertEquals(root.absolutePath, payload.getString("folder"))
        assertEquals("story.pck", payload.getString("execFile"))
        assertEquals("godot4", payload.getString("type"))
        assertEquals(Integer.toHexString(root.absolutePath.hashCode()), payload.getString("id"))
    }

    @Test
    fun rejectsMissingRenamedChangedAndAmbiguousPacksBeforeDispatch() {
        val root = temporaryFolder.newFolder()
        val pack = root.resolve("story.pck")
        val request = launchRequest(root, pack.name)
        assertRejected(request)

        pack.writeBytes(godotPackHeader(4))
        assertNull(Godot4ExternalEngineModule.validateLaunchRequest(request))
        assertRejected(request.copy(launchTarget = "old-name.pck"))

        pack.writeBytes(godotPackHeader(3))
        assertRejected(request)

        pack.writeBytes(godotPackHeader(4))
        check(root.resolve("second.pck").mkdir())
        assertRejected(request)
    }

    @Test
    fun sendsTheThreeJoiPlaySettingsAsWrappedBooleans() {
        val settings = GodotSettings(diagonalMovement = true, hideGamepad = false, hapticFeedback = true)
        for (module in listOf(Godot3ExternalEngineModule, Godot4ExternalEngineModule)) {
            val payload = JSONObject(module.buildSettingsJson(settings))
            val others = payload.getJSONObject("others")
            assertEquals(1, payload.length())
            assertEquals(3, others.length())
            assertEquals(true, others.getJSONObject("diagonalMovement").get("boolean"))
            assertEquals(false, others.getJSONObject("hideGamepad").get("boolean"))
            assertEquals(true, others.getJSONObject("hapticFeedback").get("boolean"))

            val defaults = JSONObject(module.buildSettingsJson()).getJSONObject("others")
            for (key in listOf("diagonalMovement", "hideGamepad", "hapticFeedback")) {
                assertEquals(false, defaults.getJSONObject(key).get("boolean"))
            }
        }
    }

    private fun verifyModule(module: GodotExternalEngineModule, id: String, minimum: Long) {
        assertEquals("cyou.joiplay.runtime.$id", module.packageName)
        assertEquals("cyou.joiplay.runtime.$id.run", module.action)
        assertEquals(ExternalEngineErrorCode.PACKAGE_OUTDATED, ExternalEngineLauncher.versionCodeError(minimum - 1, module))
        assertNull(ExternalEngineLauncher.versionCodeError(minimum, module))
    }

    private fun assertRejected(request: ExternalEngineLaunchRequest) {
        assertEquals(
            ExternalEngineErrorCode.PREPARE_FAILED,
            Godot4ExternalEngineModule.validateLaunchRequest(request)?.error,
        )
    }

    private fun launchRequest(root: File, fileName: String) = ExternalEngineLaunchRequest(
        game = ScanGame(root.name, root.absolutePath, EngineType.GODOT4, fileName),
        gameDirectoryPath = root.absolutePath,
    )
}
