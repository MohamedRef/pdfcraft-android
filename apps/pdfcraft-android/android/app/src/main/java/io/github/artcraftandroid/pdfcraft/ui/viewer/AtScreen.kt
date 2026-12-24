package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset

/**
 * Puts something at a point of the page as it is on the screen ([ViewerState.pageToScreen], a
 * finger's position): [at] is counted from the parent's left and top edge whatever the app's
 * language. `offset` counts from the right edge in Arabic, where a menu, a handle or a text box
 * then lands on the other side of the page from what it belongs to. It comes first in the chain,
 * and the parent is the page area; what follows it has its own size, and only that takes touches.
 */
fun Modifier.atScreen(at: Density.() -> IntOffset): Modifier =
    this.fillMaxSize().wrapContentSize(AbsoluteAlignment.TopLeft).absoluteOffset(at)
