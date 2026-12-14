package com.tyranor.next.core.settings

import org.json.JSONException
import org.json.JSONObject

/**
 * Minori 外置宿主设置，协议见 `docs/Minori宿主启动协议.md`。
 *
 * Minori 游戏自带设置界面并按游戏持久化，因此除语言外的字段默认全部为 null，表示「不下发」，
 * 宿主沿用玩家在游戏内的现值；只有在 TYN 里显式设置过的项才会覆盖。
 * 单游戏覆盖场景下 null 同时表示跟随全局。
 *
 * 速度与音量均为 0..100；速度数值越大越快。
 */
data class MinoriSettings(
    val gameLanguage: String? = null,
    val textSpeed: Int? = null,
    val readTextSpeed: Int? = null,
    val autoSpeed: Int? = null,
    val bgmVolume: Int? = null,
    val voiceVolume: Int? = null,
    val seVolume: Int? = null,
    val stopVoiceOnAdvance: Boolean? = null,
    val screenEffects: Boolean? = null,
    val spriteAnimation: Boolean? = null,
    val quickBar: Boolean? = null,
) {
    fun withFallback(fallback: MinoriSettings): MinoriSettings = MinoriSettings(
        gameLanguage = gameLanguage ?: fallback.gameLanguage,
        textSpeed = textSpeed ?: fallback.textSpeed,
        readTextSpeed = readTextSpeed ?: fallback.readTextSpeed,
        autoSpeed = autoSpeed ?: fallback.autoSpeed,
        bgmVolume = bgmVolume ?: fallback.bgmVolume,
        voiceVolume = voiceVolume ?: fallback.voiceVolume,
        seVolume = seVolume ?: fallback.seVolume,
        stopVoiceOnAdvance = stopVoiceOnAdvance ?: fallback.stopVoiceOnAdvance,
        screenEffects = screenEffects ?: fallback.screenEffects,
        spriteAnimation = spriteAnimation ?: fallback.spriteAnimation,
        quickBar = quickBar ?: fallback.quickBar,
    )

    /** null 字段不写入键（`JSONObject.put` 对 null 值即删键）。 */
    fun toJson(): JSONObject = JSONObject()
        .put("gameLanguage", gameLanguage)
        .put("textSpeed", textSpeed)
        .put("readTextSpeed", readTextSpeed)
        .put("autoSpeed", autoSpeed)
        .put("bgmVolume", bgmVolume)
        .put("voiceVolume", voiceVolume)
        .put("seVolume", seVolume)
        .put("stopVoiceOnAdvance", stopVoiceOnAdvance)
        .put("screenEffects", screenEffects)
        .put("spriteAnimation", spriteAnimation)
        .put("quickBar", quickBar)

    companion object {
        const val LANGUAGE_AUTO = "auto"
        const val LANGUAGE_JA = "ja"
        const val LANGUAGE_ZH_CN = "zh-CN"

        internal val LANGUAGES = listOf(LANGUAGE_AUTO, LANGUAGE_JA, LANGUAGE_ZH_CN)
        internal val PERCENT = 0..100

        val Defaults = MinoriSettings(gameLanguage = LANGUAGE_AUTO)

        internal fun fromStoredJson(raw: String?): MinoriSettings = try {
            fromJson(raw?.let(::JSONObject))
        } catch (_: JSONException) {
            MinoriSettings()
        }

        internal fun fromJson(json: JSONObject?): MinoriSettings {
            if (json == null) return MinoriSettings()
            fun percent(key: String): Int? = (json.opt(key) as? Int)?.coerceIn(PERCENT)
            return MinoriSettings(
                gameLanguage = (json.opt("gameLanguage") as? String)?.takeIf { it in LANGUAGES },
                textSpeed = percent("textSpeed"),
                readTextSpeed = percent("readTextSpeed"),
                autoSpeed = percent("autoSpeed"),
                bgmVolume = percent("bgmVolume"),
                voiceVolume = percent("voiceVolume"),
                seVolume = percent("seVolume"),
                stopVoiceOnAdvance = json.opt("stopVoiceOnAdvance") as? Boolean,
                screenEffects = json.opt("screenEffects") as? Boolean,
                spriteAnimation = json.opt("spriteAnimation") as? Boolean,
                quickBar = json.opt("quickBar") as? Boolean,
            )
        }
    }
}
