package com.tyranor.next.core.engine.external

import android.content.Context
import android.content.Intent
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.engine.runtime.RuntimeModuleContract
import com.tyranor.next.core.settings.EngineSettingsStore
import org.json.JSONObject
import java.io.File

/**
 * Ren'Py 8.6 运行时（SDL3），由 t-satoru-Studio/renpy-android-runtime 独立构建发布。
 *
 * 这个 APK 本身也是一个第三方运行时模块（包名前缀 `com.tyranor.runtime.`、action [RuntimeModuleContract.ACTION_LAUNCH]），
 * 本 App 改为在内置注册表里硬编码它：启动参数沿用第三方模块 v1 协议（游戏文件夹、标题、协议版本），
 * 第三方模块发现会排除这个包（见 [ExternalEngineModuleRegistry.isRegisteredPackage]），同一个包不会同时有两个身份。
 *
 * - settings 来自 Ren'Py 设置里单独的「Ren'Py 8.6 运行时」分区（[EngineSettingsStore.RenPy86]），按运行时的
 *   `{"version":1,"values":{...}}` 格式全量下发。JoiPlay 插件的 renpy_* 开关不下发：两者默认值不同
 *   （插件默认关闭自动存档与垂直同步，运行时默认跟随游戏）。
 * - 不同步 JoiPlay 的 configuration.json；存档由 Ren'Py 写到 `<游戏目录>/saves`。
 * - 运行时自己检查更新，这里不声明 [updateSource]；安装入口打开发布页，由用户下载 APK（资产名带版本号）。
 * - versionCode 至少 8060003（8.6.0-r3）：这是第一个使用当前包名与启动协议的版本。
 */
object RenPy86ExternalEngineModule : ExternalEngineModule {
    override val id: String = "renpy86"
    override val engine: EngineType = EngineType.RENPY
    override val displayName: String = "Ren'Py 8.6"
    override val packageName: String = "com.tyranor.runtime.renpy86"
    override val action: String = RuntimeModuleContract.ACTION_LAUNCH
    override val defaultAlias: String = "internal.renpy86"
    override val supportedAliases: Set<String> = setOf("external.renpy86")
    override val installUrl: String = "https://github.com/t-satoru-Studio/renpy-android-runtime/releases/latest"
    override val minimumVersionCode: Long = 8060003L

    override fun buildLaunchIntent(context: Context, request: ExternalEngineLaunchRequest): Intent {
        val folder = resolveLaunchFolder(request)
        return Intent(action).setPackage(packageName).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            putExtra(RuntimeModuleContract.EXTRA_FOLDER_PATH, folder)
            putExtra(RuntimeModuleContract.EXTRA_GAME_TITLE, resolveLaunchTitle(request, folder))
            putExtra(RuntimeModuleContract.EXTRA_PROTOCOL_VERSION, RuntimeModuleContract.PROTOCOL_VERSION)
            putExtra(RuntimeModuleContract.EXTRA_SETTINGS, buildSettingsJson(request.resolvedSettings?.renpy86))
        }
    }

    /**
     * 运行时 settings 载荷：`{"version":1,"values":{...}}`，键与运行时 `tyranor_runtime.json` 声明一一对应。
     * [settings] 为生效设置，为空时按默认模型全量下发（与运行时自身默认值相同）。
     */
    internal fun buildSettingsJson(settings: EngineSettingsStore.RenPy86? = null): String {
        val s = settings ?: EngineSettingsStore.RenPy86()
        val values = JSONObject()
            .put("hw_video", EngineSettingsStore.normalizeRenPy86TriState(s.hwVideo))
            .put("autosave", EngineSettingsStore.normalizeRenPy86TriState(s.autosave))
            .put("phone_small_variant", s.phoneSmallVariant)
            .put("vsync", s.vsync)
            .put("less_memory", s.lessMemory)
            .put("less_updates", s.lessUpdates)
            .put("recompile", s.recompile)
            .put("virtual_keys", s.virtualKeys)
            .put("gamepad", s.gamepad)
            .put("update_check", s.updateCheck)
        return JSONObject()
            .put("version", RuntimeModuleContract.PROTOCOL_VERSION)
            .put("values", values)
            .toString()
    }

    internal fun resolveLaunchFolder(request: ExternalEngineLaunchRequest): String {
        // 不 trim：目录名末尾可以是空白，路径解析器会原样保留
        val rawFolder = request.gameDirectoryPath
        return rawFolder.trimEnd('/').ifEmpty { if (rawFolder.startsWith("/")) "/" else "" }
    }

    internal fun resolveLaunchTitle(request: ExternalEngineLaunchRequest, folder: String): String =
        request.game.title.ifBlank { File(folder).name.ifBlank { displayName } }
}
