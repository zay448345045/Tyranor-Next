package com.tyranor.next.core.game.launch

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import com.core.engine.LaunchContract
import com.tyranor.next.core.game.model.CmvsPaths
import com.tyranor.next.core.game.model.ScanGame
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * CMVS launch-side file contract.  The engine only reads the top-level
 * `filesDir/launch.cfg`; the App is the sole writer and uses an atomic rename.
 */
object CmvsLaunchFiles {
    private const val TOKEN_PREFIX = "token="
    private val profileIdPattern = Regex("[a-z0-9_-]{1,128}")

    fun ensureFont(context: Context, configured: String?): String? =
        CmvsPaths.validatedFont(context.filesDir, configured.orEmpty())

    fun write(
        context: Context,
        game: ScanGame,
        gameDirectory: File,
        fontPath: String,
        fontFace: Int,
        profileId: String?,
        token: String,
    ): Boolean {
        if (token.isBlank() || token.any { it == '\n' || it == '\r' }) return false
        if (profileId != null && !profileIdPattern.matches(profileId)) return false
        val filesDir = context.filesDir
        val font = File(fontPath).canonicalFile
        if (!font.startsWith(filesDir.canonicalFile)) {
            Log.e("CmvsLaunch", "write: font outside filesDir font=${font.absolutePath}")
            return false
        }
        val relativeFont = font.relativeTo(filesDir.canonicalFile).invariantSeparatorsPath
        if (relativeFont.startsWith("../") || relativeFont.contains("..")) {
            Log.e("CmvsLaunch", "write: font not under filesDir relative=$relativeFont")
            return false
        }
        val gamePath = gameDirectory.absolutePath
        if (gamePath.any { it == '\n' || it == '\r' }) {
            Log.e("CmvsLaunch", "write: game path contains newline")
            return false
        }
        val user = CmvsPaths.userDataDir(filesDir, game.uri).absoluteFile
        if (!user.isDirectory && !user.mkdirs()) return false
        if (user.absolutePath.any { it == '\n' || it == '\r' }) return false
        if (fontFace !in 0..1024) return false
        val config = buildString {
            append("game=").append(gamePath).append('\n')
            append("user=").append(user.absolutePath).append('\n')
            append("font=").append(relativeFont).append('\n')
            append("face=").append(fontFace).append('\n')
            if (profileId != null) append("profile=").append(profileId).append('\n')
            append(TOKEN_PREFIX).append(token).append('\n')
        }.toByteArray(StandardCharsets.UTF_8)
        if (config.size > LaunchContract.CMVS_LAUNCH_CONFIG_MAX_BYTES) return false
        val target = CmvsPaths.launchConfig(filesDir)
        val temporary = File(filesDir, "launch.cfg.tmp")
        return try {
            temporary.writeBytes(config)
            val installed = temporary.renameTo(target) || run {
                target.delete()
                temporary.renameTo(target)
            }
            if (!installed || !target.isFile || target.length() != config.size.toLong()) {
                Log.e("CmvsLaunch", "write: atomic rename failed target=$target")
                return false
            }
            File(filesDir, "launch-error.txt").delete()
            true
        } catch (t: Exception) {
            Log.e("CmvsLaunch", "write failed tmp=${temporary.absolutePath}", t)
            false
        } finally {
            temporary.delete()
        }
    }

    fun isRunning(context: Context): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return false
        val expected = context.packageName + ":cmvs"
        return try {
            manager.runningAppProcesses.orEmpty().any {
                it.processName == expected && it.uid == android.os.Process.myUid()
            }
        } catch (_: Exception) {
            false
        }
    }
}

/** Launch-time validation that does not require the native engine. */
object CmvsPreflight {
    private const val MAX_KEY_CFG_BYTES = 65536

    fun check(
        context: Context,
        game: ScanGame,
        gameDirectory: File,
        fontPath: String?,
        fontFace: Int,
    ): LaunchResult.Failure? {
        val data = File(gameDirectory, "data")
        val pack = File(data, "pack")
        if (!data.isDirectory || !pack.isDirectory) return LaunchResult.Failure.CmvsGameLayoutInvalid
        if (!File(pack, "script.cpz").isFile) return LaunchResult.Failure.CmvsGameLayoutInvalid
        val start = CmvsPaths.startScriptNames.filter { File(pack, it).isFile }.singleOrNull()
            ?: return LaunchResult.Failure.CmvsGameLayoutInvalid
        if (start != CmvsPaths.CVNS_START_SCRIPT && !hasValidKeyConfig(gameDirectory)) {
            return LaunchResult.Failure.CmvsGameLayoutInvalid
        }
        if (fontPath.isNullOrBlank() || !File(fontPath).isFile) {
            return LaunchResult.Failure.CmvsFontUnavailable
        }
        if (fontFace !in 0..1024) return LaunchResult.Failure.CmvsFontUnavailable
        val user = CmvsPaths.userDataDir(context.filesDir, game.uri)
        if (!user.isDirectory && !user.mkdirs()) {
            return LaunchResult.Failure.CmvsUserDataDirUnavailable
        }
        val hasVulkan = context.packageManager.hasSystemFeature(
            PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL,
        )
        if (!hasVulkan) return LaunchResult.Failure.CmvsVulkanUnavailable
        return null
    }

    private fun hasValidKeyConfig(gameDirectory: File): Boolean {
        val exact = File(gameDirectory, "key.cfg")
        val keyConfig = if (exact.exists()) exact else {
            gameDirectory.listFiles()
                ?.filter { file ->
                    file.name.all { it.code <= 0x7f } && file.name.equals(exact.name, ignoreCase = true)
                }
                ?.minByOrNull { it.name }
                ?: return false
        }
        if (!keyConfig.isFile || keyConfig.length() > MAX_KEY_CFG_BYTES) return false
        return try {
            keyConfig.inputStream().buffered().use { input ->
                repeat(MAX_KEY_CFG_BYTES + 1) { offset ->
                    val byte = input.read()
                    if (byte == -1) return true
                    if (byte > 0x7f || offset == MAX_KEY_CFG_BYTES) return false
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }
}
