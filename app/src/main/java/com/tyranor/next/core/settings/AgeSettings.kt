package com.tyranor.next.core.settings

import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/** AGE（OpenMaidEngine）外置宿主设置。字段为 null 时表示单游戏覆盖场景下跟随全局配置。 */
data class AgeSettings(
    val renderBackend: String? = null,
    val chineseText: String? = null,
    val language: String? = null,
    val noMods: Boolean? = null,
    val allowBmpAsAgf: Boolean? = null,
    val touchControls: Boolean? = null,
) {
    fun withFallback(fallback: AgeSettings): AgeSettings = AgeSettings(
        renderBackend = renderBackend ?: fallback.renderBackend,
        chineseText = chineseText ?: fallback.chineseText,
        language = language ?: fallback.language,
        noMods = noMods ?: fallback.noMods,
        allowBmpAsAgf = allowBmpAsAgf ?: fallback.allowBmpAsAgf,
        touchControls = touchControls ?: fallback.touchControls,
    )

    fun toJson(): JSONObject = JSONObject().apply {
        renderBackend?.let { put("renderBackend", it) }
        chineseText?.let { put("chineseText", it) }
        language?.let { put("language", it) }
        noMods?.let { put("noMods", it) }
        allowBmpAsAgf?.let { put("allowBmpAsAgf", it) }
        touchControls?.let { put("touchControls", it) }
    }

    companion object {
        const val RENDER_GL = "gl"
        const val RENDER_SOFTWARE = "software"
        const val CHINESE_AUTO = "auto"
        const val CHINESE_ON = "on"
        const val CHINESE_OFF = "off"

        internal val RENDER_BACKENDS = listOf(RENDER_GL, RENDER_SOFTWARE)
        internal val CHINESE_TEXT_MODES = listOf(CHINESE_AUTO, CHINESE_ON, CHINESE_OFF)
        internal val LANGUAGES = listOf("", "zh-hans", "zh-hant", "ja", "en")

        val Defaults = AgeSettings(
            renderBackend = RENDER_GL,
            chineseText = CHINESE_AUTO,
            language = "",
            noMods = true,
            allowBmpAsAgf = false,
            touchControls = true,
        )

        internal fun fromStoredJson(raw: String?): AgeSettings = try {
            fromJson(raw?.let(::JSONObject))
        } catch (_: JSONException) {
            AgeSettings()
        }

        internal fun fromJson(json: JSONObject?): AgeSettings {
            if (json == null) return AgeSettings()
            return AgeSettings(
                renderBackend = parseRenderBackend(json.opt("renderBackend")),
                chineseText = parseChineseText(json.opt("chineseText")),
                language = parseLanguage(json.opt("language")),
                noMods = json.opt("noMods") as? Boolean,
                allowBmpAsAgf = json.opt("allowBmpAsAgf") as? Boolean,
                touchControls = json.opt("touchControls") as? Boolean,
            )
        }

        private fun parseRenderBackend(raw: Any?): String? {
            val v = (raw as? String)?.trim()?.lowercase(Locale.ROOT) ?: return null
            return when (v) {
                RENDER_GL, "gles", "opengl" -> RENDER_GL
                RENDER_SOFTWARE, "cpu" -> RENDER_SOFTWARE
                else -> null
            }
        }

        private fun parseChineseText(raw: Any?): String? = when (raw) {
            is Boolean -> if (raw) CHINESE_ON else CHINESE_OFF
            is String -> when (raw.trim().lowercase(Locale.ROOT)) {
                CHINESE_AUTO -> CHINESE_AUTO
                CHINESE_ON, "true" -> CHINESE_ON
                CHINESE_OFF, "false" -> CHINESE_OFF
                else -> null
            }
            else -> null
        }

        private fun parseLanguage(raw: Any?): String? {
            val s = raw as? String ?: return null
            val v = s.trim().replace('_', '-').lowercase(Locale.ROOT)
            return when {
                v.isEmpty() -> ""
                v.startsWith("zh-hans-") || v in setOf("zh-cn", "zh-sg", "zh-hans", "zh") -> "zh-hans"
                v.startsWith("zh-hant-") || v in setOf("zh-tw", "zh-hk", "zh-mo", "zh-hant") -> "zh-hant"
                v == "ja" || v.startsWith("ja-") -> "ja"
                v == "en" || v.startsWith("en-") -> "en"
                else -> null
            }
        }
    }
}
