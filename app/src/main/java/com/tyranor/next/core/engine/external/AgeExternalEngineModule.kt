package com.tyranor.next.core.engine.external

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.tyranor.next.R
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.scan.AgeGameCatalog
import com.tyranor.next.core.game.scan.EngineScanner
import com.tyranor.next.core.i18n.AppLocaleController
import com.tyranor.next.core.settings.AgeSettings
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * AGE（OpenMaidEngine）外置 APK 引擎模块。
 *
 * 与内置 `XSYS4`（AliceSoft System 4）相互独立：AGE 承载 Eushully System4 / AGE 作品，
 * 运行库为独立 Godot + .NET / Mono Android 宿主 APK（`SIRENA-Core/Tyranor-Next-AGE`）。
 * 启动协议集中在本文件和 [AgeHostContract] 内。
 */
object AgeExternalEngineModule : ExternalEngineModule {
    override val id: String = AgeHostContract.ENGINE_ID
    override val engine: EngineType = EngineType.AGE
    override val displayName: String = "AGE"
    override val displayNameRes: Int = R.string.external_age_module_name
    override val packageName: String = AgeHostContract.PACKAGE
    override val action: String = AgeHostContract.ACTION_LAUNCH
    override val defaultAlias: String = "internal.age"
    override val supportedAliases: Set<String> = setOf("external.age")

    override val updateSource = ExternalEngineReleaseSource("SIRENA-Core/Tyranor-Next-AGE", "v")
    override val installUrl: String = "${updateSource.releasesUrl}/latest/download/Tyranor-Next-AGE.apk"
    override val minimumVersionCode: Long = AgeHostContract.VERSION_CODE
    override val requiresGameDirectoryPath: Boolean = true

    override fun prepareForLaunch(
        context: Context,
        request: ExternalEngineLaunchRequest,
    ): ExternalEngineLaunchResult? {
        val folder = normalizeGameDirectory(request.gameDirectoryPath)
        if (folder.isBlank() || !isValidGameDirectory(folder) || !File(folder).isDirectory) {
            return ExternalEngineLaunchResult.failure(
                ExternalEngineErrorCode.INVALID_GAME_PATH,
                engineName = displayName,
            )
        }
        return null
    }

    override fun buildLaunchIntent(context: Context, request: ExternalEngineLaunchRequest): Intent {
        val folder = normalizeGameDirectory(request.gameDirectoryPath)
        val profileTarget = resolveLaunchTarget(folder, request.launchTarget) { AgeGameCatalog.load(context) }
        val gameKey = gameKeyFor(folder, profileTarget ?: "")
        val gameId = request.game.uri.ifBlank { gameKey }
        val settings = (request.resolvedSettings?.age ?: AgeSettings.Defaults).toJson().toString()
        return Intent(action).setComponent(ComponentName(packageName, AgeHostContract.LAUNCH_ACTIVITY)).apply {
            putExtra(AgeHostContract.EXTRA_PROTOCOL_VERSION, AgeHostContract.PROTOCOL_VERSION)
            putExtra(AgeHostContract.EXTRA_ENGINE, id)
            putExtra(AgeHostContract.EXTRA_GAME_ID, gameId)
            putExtra(AgeHostContract.EXTRA_GAME_NAME, request.game.title)
            putExtra(AgeHostContract.EXTRA_GAME_KEY, gameKey)
            putExtra(AgeHostContract.EXTRA_GAME_DIR, folder)
            // 仅传递明确登记的 profileId；不要把扫描占位符 "DIR" 当作 profileId 下发，
            // 否则宿主 AgeRequest 校验会以 Unknown AGE profile 拒绝启动。
            profileTarget?.let { putExtra(AgeHostContract.EXTRA_LAUNCH_TARGET, it) }
            putExtra(AgeHostContract.EXTRA_SETTINGS_JSON, settings)
            putExtra(AgeHostContract.EXTRA_LOCALE, AppLocaleController.engineUiLanguageTag(context))
        }
    }

    internal fun resolveLaunchTarget(
        folder: String,
        savedTarget: String?,
        catalog: () -> AgeGameCatalog,
    ): String? {
        val loaded = catalog()
        val candidate = AgeGameCatalog.normalizeProfileId(savedTarget)
        if (candidate != null && (loaded.isEmpty() || loaded.containsProfile(candidate))) {
            return candidate
        }
        val dir = File(folder)
        if (!dir.isDirectory) return null
        val header = AgeGameCatalog.probeDirectory(dir) ?: return null
        return loaded.match(header)
    }

    internal fun isValidGameDirectory(folder: String): Boolean {
        if (folder.isEmpty() || folder.any { it == '\u0000' || it.isISOControl() }) return false
        val isAbsoluteUnix = folder.startsWith('/')
        val isAbsoluteWindows = folder.length >= 3 &&
            folder[0].isLetter() &&
            folder[1] == ':' &&
            (folder[2] == '/' || folder[2] == '\\')
        if (!isAbsoluteUnix && !isAbsoluteWindows) return false
        val segments = folder.split('/', '\\')
        if (segments.any { it == "." || it == ".." }) return false
        val normalizedSegments = segments.filter { it.isNotEmpty() }.map { it.lowercase(Locale.ROOT) }
        val hostPkgLower = AgeHostContract.PACKAGE.lowercase(Locale.ROOT)
        for (i in 0 until normalizedSegments.size - 1) {
            if (normalizedSegments[i] == "android") {
                when (normalizedSegments[i + 1]) {
                    "obb" -> return false
                    "data" -> if (normalizedSegments.getOrNull(i + 2) != hostPkgLower) return false
                }
            }
        }
        return true
    }

    internal fun normalizeGameDirectory(raw: String): String {
        var normalized = raw
        val isWindowsRoot = normalized.length >= 3 &&
            normalized[0].isLetter() &&
            normalized[1] == ':' &&
            (normalized[2] == '/' || normalized[2] == '\\')
        while (normalized.length > 1 && (normalized.endsWith('/') || normalized.endsWith('\\'))) {
            if (isWindowsRoot && normalized.length == 3) break
            normalized = normalized.substring(0, normalized.length - 1)
        }
        return normalized
    }

    /** 与宿主 `AgeRequest.computeGameKey(canonicalDir, profileOrTarget)` 完全对齐。 */
    internal fun gameKeyFor(folder: String, profileOrTarget: String): String {
        val trimmedDir = normalizeGameDirectory(folder)
        val trimmedTarget = profileOrTarget.trim()
        val payload = "$trimmedTarget\n$trimmedDir"
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(Locale.ROOT, byte.toInt() and 0xFF) }
    }
}

internal object AgeHostContract {
    const val PACKAGE = AgeGameCatalog.HOST_PACKAGE
    const val LAUNCH_ACTIVITY = "com.tyranor.next.age.AgeLaunchActivity"
    const val ACTION_LAUNCH = "com.tyranor.next.action.LAUNCH_AGE"
    const val ENGINE_ID = "age"
    const val PROTOCOL_VERSION = 1
    const val VERSION_CODE = 1L

    const val EXTRA_PROTOCOL_VERSION = "com.tyranor.next.extra.PROTOCOL_VERSION"
    const val EXTRA_ENGINE = "com.tyranor.next.extra.ENGINE"
    const val EXTRA_GAME_ID = "com.tyranor.next.extra.GAME_ID"
    const val EXTRA_GAME_NAME = "com.tyranor.next.extra.GAME_NAME"
    const val EXTRA_GAME_KEY = "com.tyranor.next.extra.GAME_KEY"
    const val EXTRA_GAME_DIR = "com.tyranor.next.extra.GAME_DIR"
    const val EXTRA_LAUNCH_TARGET = "com.tyranor.next.extra.LAUNCH_TARGET"
    const val EXTRA_SETTINGS_JSON = "com.tyranor.next.extra.SETTINGS_JSON"
    const val EXTRA_LOCALE = "com.tyranor.next.extra.LOCALE"
}
