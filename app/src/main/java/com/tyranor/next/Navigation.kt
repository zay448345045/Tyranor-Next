package com.tyranor.next

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import com.kyant.backdrop.Backdrop
import com.tyranor.next.ui.main.MainScreen

@Composable
fun MainNavigation(
  modifier: Modifier = Modifier,
  coachPage: Int? = null,
  onCoachAnchorChanged: (Int, Rect) -> Unit = { _, _ -> },
  retroGlassBackdrop: Backdrop? = null,
) {
  MainScreen(
    modifier = modifier,
    coachPage = coachPage,
    onCoachAnchorChanged = onCoachAnchorChanged,
    retroGlassBackdrop = retroGlassBackdrop,
  )
}
