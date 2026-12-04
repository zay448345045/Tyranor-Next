package com.tyranor.next.ui.home

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.tyranor.next.R

/** Cumulative hours for a recent-list card. */
@Composable
internal fun RecentGamePlaytime(duration: String, color: Color, textStyle: TextStyle) {
    if (duration == "0h") return
    val description = stringResource(R.string.game_playtime_total_accessibility, duration)
    Text(
        text = duration,
        style = textStyle,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { contentDescription = description },
    )
}
