package com.tyranor.next.core.settings

import org.json.JSONObject
import kotlin.math.abs

/** Null values let xsystem4 read the corresponding game configuration. */
data class Xs4AdvancedSettings(
    val gothicIndex: Int? = null,
    val minchoIndex: Int? = null,
    val fnlPath: String? = null,
    val fontScale: Float? = null,
    val proportional: Boolean? = null,
    val saveFormat: String? = null,
    val messageDelay: Int? = null,
    val echoMessage: Boolean = false,
) {
    internal fun encode(): JSONObject = JSONObject()
        .put("gothic_index", gothicIndex)
        .put("mincho_index", minchoIndex)
        .put("fnl_path", fnlPath)
        .put("font_scale", fontScale?.toDouble())
        .put("proportional", proportional)
        .put("save_format", saveFormat)
        .put("message_delay", messageDelay)
        .put("echo_message", echoMessage)

    companion object {
        internal fun decode(json: JSONObject?): Xs4AdvancedSettings {
            if (json == null) return Xs4AdvancedSettings()
            return Xs4AdvancedSettings(
                gothicIndex = parseIndex(json.optString("gothic_index")),
                minchoIndex = parseIndex(json.optString("mincho_index")),
                fnlPath = json.optString("fnl_path").takeIf { it.isNotBlank() },
                fontScale = parseScale(json.optString("font_scale")),
                proportional = json.opt("proportional") as? Boolean,
                saveFormat = json.optString("save_format").takeIf { it == "json" || it == "rsm" },
                messageDelay = parseDelay(json.optString("message_delay")),
                echoMessage = json.optBoolean("echo_message"),
            )
        }

        internal fun parseIndex(text: String): Int? = text.toIntOrNull()?.takeIf { it in 0..65535 }

        internal fun parseScale(text: String): Float? =
            text.toFloatOrNull()?.takeIf { it.isFinite() && abs(it) >= 0.01f }

        internal fun parseDelay(text: String): Int? = text.toIntOrNull()?.takeIf { it >= 0 }
    }
}
