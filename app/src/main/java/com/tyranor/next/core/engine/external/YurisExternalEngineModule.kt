package com.tyranor.next.core.engine.external

import android.content.Context
import android.content.Intent
import com.tyranor.next.R
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.settings.EngineSettingsStore
import org.json.JSONObject
import java.io.File

/**
 * YU-RIS（ユーリス）外置宿主 APK。
 *
 * 宿主独立运行，内核复用 yuris-kernel 的 `libyu_host_android.so`；本模块只负责
 * 启动协议、安装/版本判定与设置下发。协议键集中在 [YurisHostContract]，
 * 两端（本 App 与 `SIRENA-Core/Tyranor-Next-YU-RIS`）各持一份常量。
 */
object YurisExternalEngineModule : ExternalEngineModule {
    override val id: String = "yuris"
    override val engine: EngineType = EngineType.YURIS
    override val displayName: String = "YU-RIS"
    override val displayNameRes: Int = R.string.external_yuris_module_name
    override val packageName: String = YurisHostContract.PACKAGE
    override val action: String = YurisHostContract.ACTION_RUN
    override val defaultAlias: String = "internal.yuris"
    override val supportedAliases: Set<String> = setOf("external.yuris")

    override val updateSource =
        ExternalEngineReleaseSource("SIRENA-Core/Tyranor-Next-YU-RIS", "yuris-host-")

    /** 宿主仓库最新发布的 APK 直链（资产名固定）；宿主发新版后这里自动指向它。 */
    override val installUrl: String =
        "${updateSource.releasesUrl}/latest/download/Tyranor-Next-YU-RIS.apk"

    /**
     * 低于本版本的宿主不支持当前启动协议，按「已过期」处理并引导更新。
     * 13 对应宿主 0.2.0：转发 `compat_mode` / `font_lock`；更老的宿主会静默忽略
     * 这两个键，所以不再接受（见 [YurisHostContract.VERSION_CODE]）。
     */
    override val minimumVersionCode: Long = YurisHostContract.VERSION_CODE.toLong()

    override val requiresGameDirectoryPath: Boolean = true

    /**
     * 启动前只校验游戏目录；字体路径去空白后放在 `SETTINGS.font_file` 里下发，
     * 不复制、不转换——路径能否被读取由宿主负责。
     * 返回 null 表示可以启动。
     */
    override fun prepareForLaunch(
        context: Context,
        request: ExternalEngineLaunchRequest,
    ): ExternalEngineLaunchResult? = validateGameDirectoryPath(request.gameDirectoryPath)

    internal fun validateGameDirectoryPath(gameDirectoryPath: String): ExternalEngineLaunchResult? {
        val trimmed = gameDirectoryPath.trim()
        if (trimmed.isEmpty() || !File(trimmed).isAbsolute) {
            return ExternalEngineLaunchResult.failure(
                ExternalEngineErrorCode.INVALID_GAME_PATH,
                engineName = displayName,
            )
        }
        return null
    }

    internal fun resolveLaunchFolder(request: ExternalEngineLaunchRequest): String {
        val rawFolder = request.gameDirectoryPath.trim()
        return rawFolder.trimEnd('/').ifEmpty { if (rawFolder.startsWith("/")) "/" else "" }
    }

    internal fun resolveLaunchTitle(
        request: ExternalEngineLaunchRequest,
        folder: String = resolveLaunchFolder(request),
    ): String = request.game.title.ifBlank { File(folder).name.ifBlank { displayName } }

    override fun buildLaunchIntent(context: Context, request: ExternalEngineLaunchRequest): Intent {
        val folder = resolveLaunchFolder(request)
        val title = resolveLaunchTitle(request, folder)
        return Intent(action).setPackage(packageName).apply {
            putExtra(YurisHostContract.EXTRA_GAME_DIR, folder)
            putExtra(YurisHostContract.EXTRA_TITLE, title)
            putExtra(
                YurisHostContract.EXTRA_SETTINGS,
                buildSettingsJson(request.resolvedSettings?.yuris),
            )
        }
    }

    /**
     * 宿主 settings extra：扁平 JSON，字段与 [EngineSettingsStore.Yuris] 一一对应
     * （18 键）。`font_file` 按 `normalizeYurisPath` 去空白 / 限长后下发，主 App 不复制文件。
     */
    internal fun buildSettingsJson(settings: EngineSettingsStore.Yuris? = null): String {
        val s = settings ?: EngineSettingsStore.Yuris()
        return JSONObject()
            .put("fps", EngineSettingsStore.normalizeYurisFps(s.fps))
            .put("backend", EngineSettingsStore.normalizeYurisBackend(s.backend))
            .put("gpu_backend", EngineSettingsStore.normalizeYurisGpuBackend(s.gpuBackend))
            .put("movie_backend", EngineSettingsStore.normalizeYurisMovieBackend(s.movieBackend))
            .put("save_codec", EngineSettingsStore.normalizeYurisSaveCodec(s.saveCodec))
            .put("patch", EngineSettingsStore.normalizeYurisPatch(s.patch))
            .put("compat_mode", EngineSettingsStore.normalizeYurisCompatMode(s.compatMode))
            .put("font_lock", s.fontLock)
            .put("font_file", EngineSettingsStore.normalizeYurisPath(s.fontFile))
            .put("show_fps", s.showFps)
            .put("show_version", s.showVersion)
            .put("bilinear_scale", s.bilinearScale)
            .put("font_fallback", s.fontFallback)
            .put("prefetch", s.prefetch)
            .put("snapshot_defer", s.snapshotDefer)
            .put("debug_log", s.debugLog)
            .put("mouse_mode", s.mouseMode)
            .put("audio", s.audio)
            .toString()
    }
}

/**
 * YU-RIS 宿主 APK 的 Intent 协议键。
 * 两端（本 App 与宿主仓库 `SIRENA-Core/Tyranor-Next-YU-RIS`）各持一份，改动须同步。
 */
object YurisHostContract {
    const val PACKAGE = "com.tyranor.next.yuris"

    /**
     * 本 App 接受的最低宿主 versionCode。
     *
     * 这里冻结的是「协议最低要求」，不是宿主当前版本：宿主发版递增自己的 versionCode，
     * 这里只在协议出现破坏性变更 / 旧宿主会静默忽略新语义时抬。
     *
     * 13 = 宿主 0.2.0：`SETTINGS` 白名单转发 `compat_mode` / `font_lock`。
     */
    const val VERSION_CODE = 13
    const val ACTION_RUN = "com.tyranor.next.yuris.action.RUN"
    const val LAUNCH_ACTIVITY = "com.tyranor.next.yuris.YurisLaunchActivity"
    const val EXTRA_GAME_DIR = "com.tyranor.next.yuris.extra.GAME_DIR"
    const val EXTRA_TITLE = "com.tyranor.next.yuris.extra.TITLE"
    const val EXTRA_SETTINGS = "com.tyranor.next.yuris.extra.SETTINGS"
}
