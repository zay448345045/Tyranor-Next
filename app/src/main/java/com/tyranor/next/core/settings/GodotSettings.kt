package com.tyranor.next.core.settings

import org.json.JSONException
import org.json.JSONObject

/** A missing Godot setting inherits the corresponding value from the selected engine. */
data class GodotSettings(
    val diagonalMovement: Boolean? = null,
    val hideGamepad: Boolean? = null,
    val hapticFeedback: Boolean? = null,
) {
    fun withFallback(fallback: GodotSettings): GodotSettings = GodotSettings(
        diagonalMovement = diagonalMovement ?: fallback.diagonalMovement,
        hideGamepad = hideGamepad ?: fallback.hideGamepad,
        hapticFeedback = hapticFeedback ?: fallback.hapticFeedback,
    )

    internal fun toJson(): JSONObject = JSONObject()
        .put("diagonalMovement", diagonalMovement)
        .put("hideGamepad", hideGamepad)
        .put("hapticFeedback", hapticFeedback)

    companion object {
        val Defaults = GodotSettings(diagonalMovement = false, hideGamepad = false, hapticFeedback = false)

        internal fun fromStoredJson(raw: String?): GodotSettings = try {
            fromJson(raw?.let(::JSONObject))
        } catch (_: JSONException) {
            GodotSettings()
        }

        internal fun fromJson(json: JSONObject?): GodotSettings = GodotSettings(
            diagonalMovement = json?.opt("diagonalMovement") as? Boolean,
            hideGamepad = json?.opt("hideGamepad") as? Boolean,
            hapticFeedback = json?.opt("hapticFeedback") as? Boolean,
        )
    }
}
