package com.tyranor.next.core.engine.external

import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.settings.EngineSettingsStore
import java.util.Locale

/** 外置 APK 引擎模块单一注册表。 */
object ExternalEngineModuleRegistry {
    val modules: List<ExternalEngineModule> = listOf(
        RenPyExternalEngineModule,
        RenPy853ExternalEngineModule,
        RenPy86ExternalEngineModule,
        RenPy77ExternalEngineModule,
        RpgMakerExternalEngineModule,
        RuffleExternalEngineModule,
        Godot3ExternalEngineModule,
        Godot4ExternalEngineModule,
        ImpactoExternalEngineModule,
        EasyRpgExternalEngineModule,
        ShiinaRioExternalEngineModule,
        YurisExternalEngineModule,
        AgeExternalEngineModule,
        MinoriExternalEngineModule,
    )

    fun moduleForEngine(engine: EngineType): ExternalEngineModule? =
        modules.firstOrNull { it.engine == engine }

    /**
     * 解析某引擎实际生效的外置模块：
     * Ren'Py 显式版本优先；auto/null/未知时使用扫描探测版本；仍未知则默认 8.5.0 模块。
     */
    fun resolveModule(
        engine: EngineType,
        renpyVersion: String? = null,
        detectedRenpyVersion: String? = null,
    ): ExternalEngineModule? {
        if (engine == EngineType.RENPY) {
            return resolveRenpyModule(renpyVersion, detectedRenpyVersion)
        }
        return moduleForEngine(engine)
    }

    fun resolveRenpyModule(
        configuredVersion: String? = null,
        detectedVersion: String? = null,
    ): ExternalEngineModule =
        moduleForRenpyVersion(configuredVersion)
            ?: moduleForRenpyVersion(detectedVersion)
            ?: RenPyExternalEngineModule

    /** 按 Ren'Py 版本（EngineSettingsStore 的 RENPY_* 常量）查找模块；auto/未知返回 null，由调用方回退默认。 */
    fun moduleForRenpyVersion(version: String?): ExternalEngineModule? =
        when (version?.trim()?.lowercase(Locale.ROOT)) {
            EngineSettingsStore.RENPY_85, EngineSettingsStore.RENPY_850 -> RenPyExternalEngineModule
            EngineSettingsStore.RENPY_853 -> RenPy853ExternalEngineModule
            EngineSettingsStore.RENPY_86 -> RenPy86ExternalEngineModule
            EngineSettingsStore.RENPY_77 -> RenPy77ExternalEngineModule
            else -> null
        }

    /** 引擎页 auto 时优先展示的 Ren'Py 代际（新到旧）。 */
    private val RENPY_VERSION_PREFERENCE = listOf(
        EngineSettingsStore.RENPY_86,
        EngineSettingsStore.RENPY_853,
        EngineSettingsStore.RENPY_850,
        EngineSettingsStore.RENPY_77,
    )

    /**
     * 引擎页 Ren'Py 行在 auto 下使用的展示版本：按新代际优先返回已安装的运行时，显式版本原样返回。
     * 8.5.0 与 8.5.3 共用包名，auto 若固定回落到 8.5.0，会把已安装的 8.5.3 判成未安装；
     * 没有任何 Ren'Py 运行时安装时回到 auto，由调用方按默认 8.5.0 显示未安装。
     *
     * 只决定行的代表模块（弹窗入口与更新提示用）；行上打勾/问号/红叉由
     * [renpyEnginePageStatus] 按代际齐全度判定。启动链仍按每个游戏的 script_version 选择模块
     * （见 [resolveRenpyModule]），行状态不代表每个 auto 游戏都能启动。
     * [configuredVersion] 须为 `EngineSettingsStore.getRenpyVersion` 的归一化结果。
     */
    fun enginePageRenpyVersion(configuredVersion: String, installedModuleIds: Set<String>): String =
        if (configuredVersion.trim().lowercase(Locale.ROOT) != EngineSettingsStore.RENPY_AUTO) {
            configuredVersion
        } else {
            RENPY_VERSION_PREFERENCE.firstOrNull { version ->
                moduleForRenpyVersion(version)?.let { it.id in installedModuleIds } == true
            } ?: configuredVersion
        }

    /** 引擎页 Ren'Py 行的安装状态：代际齐全 / 部分安装 / 一个都没装。 */
    enum class RenpyEnginePageStatus { Installed, Partial, Uninstalled }

    /**
     * Ren'Py 代际分组：8.5.0 与 8.5.3 共用包名，设备上只能装其中一个，计为一格；
     * 7.7.1 与 8.6 各计一格。三格齐全才算引擎页 Ren'Py 行「全部就绪」。
     */
    private val RENPY_GENERATION_GROUPS = listOf(
        listOf(EngineSettingsStore.RENPY_850, EngineSettingsStore.RENPY_853),
        listOf(EngineSettingsStore.RENPY_77),
        listOf(EngineSettingsStore.RENPY_86),
    )

    /**
     * 引擎页 Ren'Py 行的安装状态。显式版本按该版本严格判定（装了即 Installed，否则 Uninstalled）；
     * `auto` 按代际分组统计：三组都装了 Installed，一组都没有 Uninstalled，其余 Partial。
     *
     * 行状态是引擎级汇总，与启动链无关：启动仍按每个游戏的 script_version 选模块（见 [resolveRenpyModule]），
     * Partial 只表示缺少部分代际运行时，不代表已装代际的游戏不能启动。
     * [configuredVersion] 须为 `EngineSettingsStore.getRenpyVersion` 的归一化结果。
     */
    fun renpyEnginePageStatus(configuredVersion: String, installedModuleIds: Set<String>): RenpyEnginePageStatus {
        if (configuredVersion.trim().lowercase(Locale.ROOT) != EngineSettingsStore.RENPY_AUTO) {
            val module = moduleForRenpyVersion(configuredVersion) ?: RenPyExternalEngineModule
            return if (module.id in installedModuleIds) {
                RenpyEnginePageStatus.Installed
            } else {
                RenpyEnginePageStatus.Uninstalled
            }
        }
        val installedGroups = RENPY_GENERATION_GROUPS.count { group ->
            group.any { version -> moduleForRenpyVersion(version)?.id?.let { it in installedModuleIds } == true }
        }
        return when (installedGroups) {
            0 -> RenpyEnginePageStatus.Uninstalled
            RENPY_GENERATION_GROUPS.size -> RenpyEnginePageStatus.Installed
            else -> RenpyEnginePageStatus.Partial
        }
    }

    /**
     * 按内部别名查找模块。仅用于兼容历史扫描数据与测试；当前启动不走此路径——
     * Ren'Py 按单游戏版本设置选模块，RPG Maker 直接读 ScanGame.externalModuleAlias，
     * Ruffle 由 [moduleForEngine] 按 EngineType 解析（默认别名只用于历史数据兼容）。
     */
    fun moduleForAlias(alias: String?): ExternalEngineModule? =
        modules.firstOrNull { it.supportsAlias(alias) }

    fun isExternalEngine(engine: EngineType): Boolean = moduleForEngine(engine) != null

    /**
     * 包名是否已由本注册表硬编码。这类 APK 即使同时满足第三方运行时模块的发现条件（如 Ren'Py 8.6 运行时），
     * 也只按内置外置模块处理，第三方模块发现会跳过它们，避免同一个包有两种身份。
     */
    fun isRegisteredPackage(packageName: String?): Boolean =
        !packageName.isNullOrBlank() && modules.any { it.packageName == packageName }
}
