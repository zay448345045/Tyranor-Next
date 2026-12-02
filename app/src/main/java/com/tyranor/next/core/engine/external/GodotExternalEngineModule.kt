package com.tyranor.next.core.engine.external

import android.content.Context
import android.content.Intent
import com.tyranor.next.R
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.scan.GodotPack
import com.tyranor.next.core.settings.GodotSettings
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import org.json.JSONObject

internal sealed class GodotExternalEngineModule(
    override val engine: EngineType,
    override val id: String,
    override val minimumVersionCode: Long,
    override val installUrl: String,
) : ExternalEngineModule {
    override val displayName: String get() = engine.displayName
    override val packageName: String = "cyou.joiplay.runtime.$id"
    override val action: String = "$packageName.run"
    override val defaultAlias: String = "internal.$id"
    override val supportedAliases: Set<String> = emptySet()

    override fun prepareForLaunch(
        context: Context,
        request: ExternalEngineLaunchRequest,
    ): ExternalEngineLaunchResult? = validateLaunchRequest(request)

    internal fun validateLaunchRequest(request: ExternalEngineLaunchRequest): ExternalEngineLaunchResult? {
        val pack = findPack(File(request.gameDirectoryPath))
        if (pack != null && pack.engine == engine && pack.name == request.launchTarget) return null
        return ExternalEngineLaunchResult.failure(
            ExternalEngineErrorCode.PREPARE_FAILED,
            messageRes = R.string.external_godot_pack_unavailable,
        )
    }

    override fun buildLaunchIntent(context: Context, request: ExternalEngineLaunchRequest): Intent =
        Intent(action).setPackage(packageName).apply {
            putExtra(ExternalEngineContract.GAME, buildGameJson(request))
            putExtra(ExternalEngineContract.SETTINGS, buildSettingsJson(request.resolvedSettings?.godot))
        }

    internal fun buildSettingsJson(settings: GodotSettings? = null): String {
        val values = settings ?: GodotSettings.Defaults
        val others = JSONObject()
            .put("diagonalMovement", JSONObject().put("boolean", values.diagonalMovement == true))
            .put("hideGamepad", JSONObject().put("boolean", values.hideGamepad == true))
            .put("hapticFeedback", JSONObject().put("boolean", values.hapticFeedback == true))
        return JSONObject().put("others", others).toString()
    }

    internal fun buildGameJson(request: ExternalEngineLaunchRequest): String {
        val folder = File(request.gameDirectoryPath)
        return JSONObject()
            .put("title", request.game.title.ifBlank { folder.name.ifBlank { displayName } })
            .put("id", Integer.toHexString(folder.path.hashCode()))
            .put("folder", folder.path)
            .put("execFile", request.launchTarget)
            .put("type", id)
            .toString()
    }

    private fun findPack(folder: File): GodotPack? = try {
        if (!folder.isAbsolute) {
            null
        } else {
            folder.listFiles()?.asIterable()?.let { entries ->
                GodotPack.detect(entries, File::getName, File::isFile) { pack ->
                    ByteArray(GodotPack.HEADER_SIZE).also { header ->
                        DataInputStream(pack.inputStream()).use { it.readFully(header) }
                    }
                }
            }
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}

internal object Godot3ExternalEngineModule :
    GodotExternalEngineModule(
        engine = EngineType.GODOT3,
        id = "godot3",
        minimumVersionCode = 10060L,
        installUrl = "https://github.com/Weiss-UltimateSavior/RinneMobile/releases/download/test/Godot3-Plugin-1.00.60.apk",
    )

internal object Godot4ExternalEngineModule :
    GodotExternalEngineModule(
        engine = EngineType.GODOT4,
        id = "godot4",
        minimumVersionCode = 10100L,
        installUrl = "https://github.com/Weiss-UltimateSavior/RinneMobile/releases/download/test/Godot4-Plugin-1.01.00.apk",
    )
