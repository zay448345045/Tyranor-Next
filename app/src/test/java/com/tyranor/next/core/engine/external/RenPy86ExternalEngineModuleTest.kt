package com.tyranor.next.core.engine.external

import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.engine.runtime.RuntimeModuleContract
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.settings.EngineSettingsStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RenPy86ExternalEngineModuleTest {
    @Test
    fun identityMatchesTheRuntimeRelease() {
        assertTrue(RenPy86ExternalEngineModule in ExternalEngineModuleRegistry.modules)
        assertEquals("renpy86", RenPy86ExternalEngineModule.id)
        assertEquals("Ren'Py 8.6", RenPy86ExternalEngineModule.displayName)
        assertEquals(EngineType.RENPY, RenPy86ExternalEngineModule.engine)
        assertEquals("com.tyranor.runtime.renpy86", RenPy86ExternalEngineModule.packageName)
        // 运行时沿用第三方模块 v1 的启动入口，接口不变
        assertEquals(RuntimeModuleContract.ACTION_LAUNCH, RenPy86ExternalEngineModule.action)
        assertEquals(8060003L, RenPy86ExternalEngineModule.minimumVersionCode)
        assertEquals(
            "https://github.com/t-satoru-Studio/renpy-android-runtime/releases/latest",
            RenPy86ExternalEngineModule.installUrl,
        )
        // 运行时自己检查更新
        assertNull(RenPy86ExternalEngineModule.updateSource)
        assertTrue(RenPy86ExternalEngineModule.requiresGameDirectoryPath)
        assertFalse(RenPy86ExternalEngineModule.launchEntryIsFile)
        assertSame(RenPy86ExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("internal.renpy86"))
        assertSame(RenPy86ExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("external.renpy86"))
        // Ren'Py 的默认模块不变：8.6 只在显式选择或探测到 8.6+ 时使用
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.moduleForEngine(EngineType.RENPY))
    }

    @Test
    fun routesByConfiguredOrDetectedVersion() {
        assertSame(RenPy86ExternalEngineModule, ExternalEngineModuleRegistry.moduleForRenpyVersion(EngineSettingsStore.RENPY_86))
        assertSame(
            RenPy86ExternalEngineModule,
            ExternalEngineModuleRegistry.resolveRenpyModule(EngineSettingsStore.RENPY_AUTO, EngineSettingsStore.RENPY_86),
        )
        // 显式选择优先于探测结果
        assertSame(
            RenPy853ExternalEngineModule,
            ExternalEngineModuleRegistry.resolveRenpyModule(EngineSettingsStore.RENPY_853, EngineSettingsStore.RENPY_86),
        )
        assertSame(
            RenPy86ExternalEngineModule,
            ExternalEngineModuleRegistry.resolveRenpyModule(EngineSettingsStore.RENPY_86, EngineSettingsStore.RENPY_77),
        )
        // 探测为 8.6 以下的 8.x 或未知时不走 8.6
        assertSame(
            RenPy853ExternalEngineModule,
            ExternalEngineModuleRegistry.resolveRenpyModule(EngineSettingsStore.RENPY_AUTO, EngineSettingsStore.RENPY_853),
        )
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.resolveRenpyModule(EngineSettingsStore.RENPY_AUTO, null))
    }

    @Test
    fun registeredPackagesAreExcludedFromThirdPartyDiscovery() {
        assertTrue(ExternalEngineModuleRegistry.isRegisteredPackage("com.tyranor.runtime.renpy86"))
        // debug 构建与其他第三方模块仍按第三方模块发现
        assertFalse(ExternalEngineModuleRegistry.isRegisteredPackage("com.tyranor.runtime.renpy86.debug"))
        assertFalse(ExternalEngineModuleRegistry.isRegisteredPackage("com.tyranor.runtime.example"))
        assertFalse(ExternalEngineModuleRegistry.isRegisteredPackage(null))
        assertFalse(ExternalEngineModuleRegistry.isRegisteredPackage(""))
    }

    @Test
    fun launchArgumentsUseTheGameFolderAndTitle() {
        val request = request(title = "8.6 游戏", path = "/storage/emulated/0/Games/Koi/")
        val folder = RenPy86ExternalEngineModule.resolveLaunchFolder(request)
        assertEquals("/storage/emulated/0/Games/Koi", folder)
        assertEquals("8.6 游戏", RenPy86ExternalEngineModule.resolveLaunchTitle(request, folder))

        val untitled = request(title = "", path = "/storage/emulated/0/Games/Koi")
        assertEquals("Koi", RenPy86ExternalEngineModule.resolveLaunchTitle(untitled, "/storage/emulated/0/Games/Koi"))
        assertEquals("/", RenPy86ExternalEngineModule.resolveLaunchFolder(request(title = "", path = "/")))
        // 目录名末尾的空白是路径的一部分，不能去掉
        assertEquals(
            "/storage/emulated/0/Games/Koi ",
            RenPy86ExternalEngineModule.resolveLaunchFolder(request(title = "", path = "/storage/emulated/0/Games/Koi /")),
        )
    }

    @Test
    fun settingsPayloadUsesTheRuntimeFormat() {
        val defaults = JSONObject(RenPy86ExternalEngineModule.buildSettingsJson(null))
        assertEquals(1, defaults.getInt("version"))
        val values = defaults.getJSONObject("values")
        assertEquals(
            setOf(
                "hw_video", "autosave", "phone_small_variant", "vsync", "less_memory",
                "less_updates", "recompile", "virtual_keys", "gamepad", "update_check",
            ),
            values.keys().asSequence().toSet(),
        )
        // 默认值与运行时自己的默认值一致：不改变游戏行为
        assertEquals("game", values.getString("hw_video"))
        assertEquals("game", values.getString("autosave"))
        assertTrue(values.getBoolean("vsync"))
        assertTrue(values.getBoolean("virtual_keys"))

        val custom = JSONObject(
            RenPy86ExternalEngineModule.buildSettingsJson(
                EngineSettingsStore.RenPy86(autosave = "off", hwVideo = "bogus", gamepad = false),
            ),
        ).getJSONObject("values")
        assertEquals("off", custom.getString("autosave"))
        assertEquals("game", custom.getString("hw_video"))
        assertFalse(custom.getBoolean("gamepad"))
    }

    private fun request(title: String, path: String) = ExternalEngineLaunchRequest(
        game = ScanGame(
            title = title,
            uri = "file://$path",
            engine = EngineType.RENPY,
            launchTarget = "[游戏目录]",
        ),
        gameDirectoryPath = path,
    )
}
