package com.tyranor.next.ui.common

/** Format a positive duration for compact labels, with at least one minute below an hour. */
internal inline fun formatCompactPlaytime(millis: Long, formatMinutes: (Int) -> String): String {
    val minutes = millis / 60_000L
    return if (minutes < 60L) {
        formatMinutes(minutes.coerceAtLeast(1L).toInt())
    } else {
        formatPlaytimeHours(millis)
    }
}

/** Round to tenths of an hour without floating-point error or overflowing a millisecond value. */
internal fun formatPlaytimeHours(millis: Long): String {
    val positive = millis.coerceAtLeast(0L)
    val tenths = positive / 360_000L + if (positive % 360_000L >= 180_000L) 1L else 0L
    val hours = tenths / 10L
    val fraction = tenths % 10L
    return if (fraction == 0L) "${hours}h" else "$hours.${fraction}h"
}
