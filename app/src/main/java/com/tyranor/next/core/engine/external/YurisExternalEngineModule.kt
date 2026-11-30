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

    /** 低于本版本的宿主不认识当前请求协议，按「已过期」处理并引导更新。 */
    override val minimumVersionCode: Long = YurisHostContract.VERSION_CODE.toLong()

    override val requiresGameDirectoryPath: Boolean = true

    /**
     * 启动前把字体 / 翻译文件复制到游戏目录；复制失败按 PREPARE_FAILED 中止启动。
     * 不把宿主读不到的路径下发过去：宿主拿不到文件时会静默回退内置字体 / 关闭翻译，
     * 用户看不出原因。返回 null 表示可以启动。
     */
    override fun prepareForLaunch(
        context: Context,
        request: ExternalEngineLaunchRequest,
    ): ExternalEngineLaunchResult? {
        validateGameDirectoryPath(request.gameDirectoryPath)?.let { return it }
        val settings = request.resolvedSettings?.yuris ?: return null
        return stageHostFiles(resolveLaunchFolder(request), settings)
    }

    /**
     * 把生效设置里的字体 / 翻译落到 [gameDir]。从 [prepareForLaunch] 抽出：
     * 单测不必拼装整份 `ResolvedEngineSettings` 即可驱动 PREPARE_FAILED 分支。
     */
    internal fun stageHostFiles(
        gameDir: String,
        settings: EngineSettingsStore.Yuris,
    ): ExternalEngineLaunchResult? {
        if (settings.fontFile.isNotBlank() &&
            !YurisHostFiles.prepareFont(gameDir, settings.fontFile)
        ) {
            return ExternalEngineLaunchResult.failure(
                ExternalEngineErrorCode.PREPARE_FAILED,
                engineName = displayName,
                messageRes = R.string.engine_settings_yuris_font_prepare_failed,
            )
        }
        if (settings.translate && settings.translateFile.isNotBlank() &&
            !YurisHostFiles.prepareTranslate(gameDir, settings.translateFile)
        ) {
            return ExternalEngineLaunchResult.failure(
                ExternalEngineErrorCode.PREPARE_FAILED,
                engineName = displayName,
                messageRes = R.string.engine_settings_yuris_translate_prepare_failed,
            )
        }
        return null
    }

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
                buildSettingsJson(request.resolvedSettings?.yuris, folder),
            )
        }
    }

    /**
     * 宿主 settings extra：扁平 JSON，字段与 [EngineSettingsStore.Yuris] 一一对应。
     * [gameDir] 非空时把字体 / 翻译文件映射到游戏目录内的宿主可读路径；为空时按原值输出（测试）。
     */
    internal fun buildSettingsJson(
        settings: EngineSettingsStore.Yuris? = null,
        gameDir: String? = null,
    ): String {
        val s = settings ?: EngineSettingsStore.Yuris()
        val fontPath = if (s.fontFile.isNotBlank()) {
            gameDir?.let { YurisHostFiles.fontTarget(it, s.fontFile) }
                ?: EngineSettingsStore.normalizeYurisPath(s.fontFile)
        } else {
            ""
        }
        val translatePath = if (s.translate && s.translateFile.isNotBlank()) {
            gameDir?.let { YurisHostFiles.translateTarget(it, s.translateFile) }
                ?: EngineSettingsStore.normalizeYurisPath(s.translateFile)
        } else {
            ""
        }
        return JSONObject()
            .put("fps", EngineSettingsStore.normalizeYurisFps(s.fps))
            .put("backend", EngineSettingsStore.normalizeYurisBackend(s.backend))
            .put("gpu_backend", EngineSettingsStore.normalizeYurisGpuBackend(s.gpuBackend))
            .put("movie_backend", EngineSettingsStore.normalizeYurisMovieBackend(s.movieBackend))
            .put("save_codec", EngineSettingsStore.normalizeYurisSaveCodec(s.saveCodec))
            .put("patch", EngineSettingsStore.normalizeYurisPatch(s.patch))
            .put("font_file", fontPath)
            .put("translate", translatePath)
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
     * 注意它与宿主仓库 `YurisHostContract.VERSION_CODE`（宿主自身版本，随每次发版递增）**不再同值**：
     * 这里冻结的是「协议最低要求」，等于 v4——对应 yuris-kernel v0.5.5，`movie_backend`（FFmpeg 软解）
     * 与单游戏翻译导出从这一版才有。更老的宿主会忽略 `SETTINGS` 里的新键，用户的选择静默失效，
     * 所以不能放宽到「能启动」的旧版本；但只要协议没破坏性变更，也不该跟着宿主发版一起抬。
     */
    const val VERSION_CODE = 4
    const val ACTION_RUN = "com.tyranor.next.yuris.action.RUN"
    const val ACTION_EXPORT_TRANSLATION = "com.tyranor.next.yuris.action.EXPORT_TRANSLATION"
    const val LAUNCH_ACTIVITY = "com.tyranor.next.yuris.YurisLaunchActivity"
    const val EXTRA_GAME_DIR = "com.tyranor.next.yuris.extra.GAME_DIR"
    const val EXTRA_TITLE = "com.tyranor.next.yuris.extra.TITLE"
    const val EXTRA_SETTINGS = "com.tyranor.next.yuris.extra.SETTINGS"
    /** 导出成功时回传的 `translate.json` 绝对路径；协议约定其位于 `<GAME_DIR>/tyranor/export/` 内，主 App 复制前按此校验。 */
    const val EXTRA_EXPORT_PATH = "com.tyranor.next.yuris.extra.EXPORT_PATH"

    /** 导出失败时回传的错误码（命中一个 `EXPORT_ERROR_*`；未知值按 [EXPORT_ERROR_INTERNAL]）。 */
    const val EXTRA_EXPORT_ERROR = "com.tyranor.next.yuris.extra.EXPORT_ERROR"

    /** 游戏目录缺失或已不存在。 */
    const val EXPORT_ERROR_NO_GAME_DIR = "no_game_dir"

    /** 内核拒绝导出（没有可导出的文本表等）。 */
    const val EXPORT_ERROR_ENGINE = "engine"

    /** 导出过程中抛出异常。 */
    const val EXPORT_ERROR_INTERNAL = "internal"
}
