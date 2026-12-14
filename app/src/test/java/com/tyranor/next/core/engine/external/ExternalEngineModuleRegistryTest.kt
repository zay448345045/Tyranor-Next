package com.tyranor.next.core.engine.external

import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.settings.EngineSettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalEngineModuleRegistryTest {
    @Test
    fun resolvesRenPyByEngineAndAliases() {
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.moduleForEngine(EngineType.RENPY))
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("internal.renpy"))
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("external.renpy"))
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias(RenPyExternalEngineModule.packageName))
        assertTrue(ExternalEngineModuleRegistry.isExternalEngine(EngineType.RENPY))
        assertEquals("renpy85", RenPyExternalEngineModule.id)
        assertEquals("Ren'Py 8.5.0", RenPyExternalEngineModule.displayName)
        assertEquals("cyou.joiplay.runtime.renpy.v8d4d1", RenPyExternalEngineModule.packageName)
        assertEquals(10100L, RenPyExternalEngineModule.minimumVersionCode)
        assertEquals(10199L, RenPyExternalEngineModule.maximumVersionCode)
    }

    @Test
    fun resolvesRenPyVersions() {
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.moduleForRenpyVersion(EngineSettingsStore.RENPY_85))
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.moduleForRenpyVersion(EngineSettingsStore.RENPY_850))
        assertSame(RenPy853ExternalEngineModule, ExternalEngineModuleRegistry.moduleForRenpyVersion(EngineSettingsStore.RENPY_853))
        assertSame(RenPy77ExternalEngineModule, ExternalEngineModuleRegistry.moduleForRenpyVersion(EngineSettingsStore.RENPY_77))
        assertNull(ExternalEngineModuleRegistry.moduleForRenpyVersion(EngineSettingsStore.RENPY_AUTO))
        assertNull(ExternalEngineModuleRegistry.moduleForRenpyVersion("unknown"))
        assertNull(ExternalEngineModuleRegistry.moduleForRenpyVersion(""))
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.moduleForRenpyVersion(" 8.5 "))
    }

    @Test
    fun enginePageRenpyVersionUsesInstalledRuntimeOnlyForAuto() {
        // auto：按新代际优先取已安装的运行时（8.5.0/8.5.3 同包名，避免默认回落到 8.5.0）
        assertEquals(
            EngineSettingsStore.RENPY_86,
            ExternalEngineModuleRegistry.enginePageRenpyVersion(
                EngineSettingsStore.RENPY_AUTO, setOf("renpy86", "renpy853"),
            ),
        )
        // 原始 bug 场景：仅安装 8.5.3，auto 不再回落 8.5.0
        assertEquals(
            EngineSettingsStore.RENPY_853,
            ExternalEngineModuleRegistry.enginePageRenpyVersion(
                EngineSettingsStore.RENPY_AUTO, setOf("renpy853"),
            ),
        )
        // 下面是合成集合（同包名版本区间互斥，实际不会同时安装），仅用于固定优先级顺序
        assertEquals(
            EngineSettingsStore.RENPY_853,
            ExternalEngineModuleRegistry.enginePageRenpyVersion(
                EngineSettingsStore.RENPY_AUTO, setOf("renpy853", "renpy85"),
            ),
        )
        assertEquals(
            EngineSettingsStore.RENPY_850,
            ExternalEngineModuleRegistry.enginePageRenpyVersion(
                EngineSettingsStore.RENPY_AUTO, setOf("renpy85"),
            ),
        )
        assertEquals(
            EngineSettingsStore.RENPY_77,
            ExternalEngineModuleRegistry.enginePageRenpyVersion(
                EngineSettingsStore.RENPY_AUTO, setOf("renpy77"),
            ),
        )
        // 一个运行时都没装：回到 auto，由调用方按默认 8.5.0 显示未安装
        assertEquals(
            EngineSettingsStore.RENPY_AUTO,
            ExternalEngineModuleRegistry.enginePageRenpyVersion(
                EngineSettingsStore.RENPY_AUTO, emptySet(),
            ),
        )
        // 显式版本不受已安装集合影响（配置与安装不一致时仍按配置判定）
        assertEquals(
            EngineSettingsStore.RENPY_850,
            ExternalEngineModuleRegistry.enginePageRenpyVersion(
                EngineSettingsStore.RENPY_850, setOf("renpy853"),
            ),
        )
        // 传入未归一化的 auto 大小写也按 auto 处理
        assertEquals(
            EngineSettingsStore.RENPY_853,
            ExternalEngineModuleRegistry.enginePageRenpyVersion(
                " AUTO ", setOf("renpy853"),
            ),
        )
        // 8.5.0 优先于 7.7.1（合成集合，仅固定顺序）
        assertEquals(
            EngineSettingsStore.RENPY_850,
            ExternalEngineModuleRegistry.enginePageRenpyVersion(
                EngineSettingsStore.RENPY_AUTO, setOf("renpy85", "renpy77"),
            ),
        )
        // 显式 8.5.3 / 8.6 不受其它已安装代际影响
        assertEquals(
            EngineSettingsStore.RENPY_853,
            ExternalEngineModuleRegistry.enginePageRenpyVersion(
                EngineSettingsStore.RENPY_853, setOf("renpy86"),
            ),
        )
        assertEquals(
            EngineSettingsStore.RENPY_86,
            ExternalEngineModuleRegistry.enginePageRenpyVersion(
                EngineSettingsStore.RENPY_86, setOf("renpy853"),
            ),
        )
        // UI 实际路径：auto + 仅装 8.5.3 解析到 8.5.3 模块
        assertSame(
            RenPy853ExternalEngineModule,
            ExternalEngineModuleRegistry.resolveModule(
                EngineType.RENPY,
                ExternalEngineModuleRegistry.enginePageRenpyVersion(
                    EngineSettingsStore.RENPY_AUTO, setOf("renpy853"),
                ),
            ),
        )
    }

    @Test
    fun renpyEnginePageStatusTracksGenerationCoverage() {
        fun status(configured: String, vararg installed: String) =
            ExternalEngineModuleRegistry.renpyEnginePageStatus(configured, installed.toSet())

        // auto：8.5.x（二选一）+ 7.7.1 + 8.6 三格齐全才是已安装
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Installed, status(EngineSettingsStore.RENPY_AUTO, "renpy853", "renpy77", "renpy86"))
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Installed, status(EngineSettingsStore.RENPY_AUTO, "renpy85", "renpy77", "renpy86"))
        // 装了但不全
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Partial, status(EngineSettingsStore.RENPY_AUTO, "renpy853"))
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Partial, status(EngineSettingsStore.RENPY_AUTO, "renpy85"))
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Partial, status(EngineSettingsStore.RENPY_AUTO, "renpy77"))
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Partial, status(EngineSettingsStore.RENPY_AUTO, "renpy86"))
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Partial, status(EngineSettingsStore.RENPY_AUTO, "renpy853", "renpy86"))
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Partial, status(EngineSettingsStore.RENPY_AUTO, "renpy853", "renpy77"))
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Partial, status(EngineSettingsStore.RENPY_AUTO, "renpy77", "renpy86"))
        // 一个都没装
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Uninstalled, status(EngineSettingsStore.RENPY_AUTO))
        // 非 auto 的配置值同样按 auto 归组处理
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Partial, status(" AUTO ", "renpy853"))

        // 显式版本仍按该版本严格二态，不受其它已装代际影响
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Installed, status(EngineSettingsStore.RENPY_853, "renpy853"))
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Uninstalled, status(EngineSettingsStore.RENPY_850, "renpy853", "renpy77", "renpy86"))
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Uninstalled, status(EngineSettingsStore.RENPY_86, "renpy853", "renpy77"))
        assertEquals(ExternalEngineModuleRegistry.RenpyEnginePageStatus.Installed, status(EngineSettingsStore.RENPY_77, "renpy77"))
    }

    @Test
    fun resolveModulePicksVersionTargetForRenpy() {
        // 全局/生效版本决定 Ren'Py 目标模块（而非「任一版本已装」），与启动/下载一致
        assertSame(RenPy77ExternalEngineModule, ExternalEngineModuleRegistry.resolveModule(EngineType.RENPY, EngineSettingsStore.RENPY_77))
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.resolveModule(EngineType.RENPY, EngineSettingsStore.RENPY_85))
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.resolveModule(EngineType.RENPY, EngineSettingsStore.RENPY_AUTO))
        assertSame(
            RenPy77ExternalEngineModule,
            ExternalEngineModuleRegistry.resolveModule(
                EngineType.RENPY,
                EngineSettingsStore.RENPY_AUTO,
                detectedRenpyVersion = EngineSettingsStore.RENPY_77,
            ),
        )
        assertSame(
            RenPyExternalEngineModule,
            ExternalEngineModuleRegistry.resolveModule(
                EngineType.RENPY,
                EngineSettingsStore.RENPY_85,
                detectedRenpyVersion = EngineSettingsStore.RENPY_77,
            ),
        )
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.resolveModule(EngineType.RENPY, null))
        assertSame(RenPyExternalEngineModule, ExternalEngineModuleRegistry.resolveModule(EngineType.RENPY, "unknown"))
        // 其余引擎返回其唯一模块，忽略版本
        assertSame(RpgMakerExternalEngineModule, ExternalEngineModuleRegistry.resolveModule(EngineType.RPGMAKER, EngineSettingsStore.RENPY_77))
        assertNull(ExternalEngineModuleRegistry.resolveModule(EngineType.KIRIKIRI))
    }

    @Test
    fun renpyVersionModuleProtocols() {
        assertEquals(
            "https://github.com/Weiss-UltimateSavior/RinneMobile/releases/download/test/RenPy-Plugin-8.5.apk",
            RenPyExternalEngineModule.installUrl,
        )
        assertEquals(
            "https://github.com/Weiss-UltimateSavior/RinneMobile/releases/download/test/RenPyPlugin-8.5.3-1.02.00.apk",
            RenPy853ExternalEngineModule.installUrl,
        )
        assertEquals(
            "https://github.com/Weiss-UltimateSavior/RinneMobile/releases/download/test/RenPy-Plugin-7.7.1.apk",
            RenPy77ExternalEngineModule.installUrl,
        )
        assertEquals("cyou.joiplay.runtime.renpy.run", RenPy77ExternalEngineModule.action)
        assertEquals("cyou.joiplay.runtime.renpy.v7d7d1", RenPy77ExternalEngineModule.packageName)
    }

    @Test
    fun runtimeVersionsRequireGameDirectory() {
        assertTrue(RenPyExternalEngineModule.requiresGameDirectoryPath)
        assertTrue(RenPy77ExternalEngineModule.requiresGameDirectoryPath)
        // 版本选择链路：每游戏版本 → 对应模块 → 是否依赖目录解析
        assertSame(RenPy77ExternalEngineModule, ExternalEngineModuleRegistry.moduleForRenpyVersion(EngineSettingsStore.RENPY_77))
        assertTrue(ExternalEngineModuleRegistry.moduleForRenpyVersion(EngineSettingsStore.RENPY_77)!!.requiresGameDirectoryPath)
    }

    @Test
    fun legacyAndCurrentRenPyValuesKeepIndependentChoices() {
        assertSame(
            RenPyExternalEngineModule,
            ExternalEngineModuleRegistry.resolveRenpyModule(EngineSettingsStore.RENPY_85),
        )
        assertSame(
            RenPy853ExternalEngineModule,
            ExternalEngineModuleRegistry.resolveRenpyModule(EngineSettingsStore.RENPY_853),
        )
        assertSame(
            RenPyExternalEngineModule,
            ExternalEngineModuleRegistry.resolveRenpyModule(EngineSettingsStore.RENPY_850),
        )
        assertSame(
            RenPy853ExternalEngineModule,
            ExternalEngineModuleRegistry.resolveRenpyModule(EngineSettingsStore.RENPY_AUTO, EngineSettingsStore.RENPY_853),
        )
        assertSame(
            RenPyExternalEngineModule,
            ExternalEngineModuleRegistry.resolveRenpyModule(EngineSettingsStore.RENPY_850, EngineSettingsStore.RENPY_853),
        )
        assertEquals(RenPyExternalEngineModule.packageName, RenPy853ExternalEngineModule.packageName)
        assertEquals("renpy853", RenPy853ExternalEngineModule.id)
        assertSame(RenPy853ExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("internal.renpy853"))
        assertEquals("renpy85", RenPyExternalEngineModule.id)
    }

    @Test
    fun resolvesRpgMakerByEngineAndAliases() {
        assertSame(RpgMakerExternalEngineModule, ExternalEngineModuleRegistry.moduleForEngine(EngineType.RPGMAKER))
        assertSame(RpgMakerExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("internal.rpgmaker"))
        assertSame(RpgMakerExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("internal.rpgmxp"))
        assertSame(RpgMakerExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("internal.rpgmvx"))
        assertSame(RpgMakerExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("internal.rpgmvxace"))
        assertSame(RpgMakerExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("internal.mkxp-z"))
        assertSame(RpgMakerExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias(RpgMakerExternalEngineModule.packageName))
        assertTrue(ExternalEngineModuleRegistry.isExternalEngine(EngineType.RPGMAKER))
        assertTrue(RpgMakerExternalEngineModule.installUrl.orEmpty().endsWith("/RPGM-Plugin.apk"))
        assertFalse(RpgMakerExternalEngineModule.launchEntryIsFile)
    }

    @Test
    fun resolvesRuffleByEngineAndAliases() {
        assertSame(RuffleExternalEngineModule, ExternalEngineModuleRegistry.moduleForEngine(EngineType.RUFFLE))
        assertSame(RuffleExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("internal.flash"))
        assertSame(RuffleExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("external.flash"))
        assertSame(RuffleExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("internal.ruffle"))
        assertSame(RuffleExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("external.ruffle"))
        assertSame(RuffleExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias(RuffleExternalEngineModule.packageName))
        assertSame(RuffleExternalEngineModule, ExternalEngineModuleRegistry.resolveModule(EngineType.RUFFLE))
        assertTrue(ExternalEngineModuleRegistry.isExternalEngine(EngineType.RUFFLE))
        assertTrue(RuffleExternalEngineModule.requiresGameDirectoryPath)
        assertTrue(RuffleExternalEngineModule.launchEntryIsFile)
        assertEquals(
            "https://github.com/Weiss-UltimateSavior/RinneMobile/releases/download/test/RufflePlugin-1.02.00.apk",
            RuffleExternalEngineModule.installUrl,
        )
        assertFalse(RenPyExternalEngineModule.launchEntryIsFile)
        assertFalse(RenPy77ExternalEngineModule.launchEntryIsFile)
    }
}
