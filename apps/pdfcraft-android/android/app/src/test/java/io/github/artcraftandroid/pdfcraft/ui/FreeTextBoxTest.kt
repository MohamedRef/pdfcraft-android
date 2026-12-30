package io.github.artcraftandroid.pdfcraft.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Typed text near a page's edge stays whole. */
class FreeTextBoxTest {
    @Test fun textStaysWhereItWasPlacedWhenItFits() =
        assertEquals(listOf(50f, 60f, 90f, 160f), freeTextBox(50f, 60f, 40f, 100f, 600f, 800f))

    @Test fun nearTheBottomAndTheRightItMovesIn() =
        assertEquals(listOf(560f, 700f, 600f, 800f), freeTextBox(580f, 780f, 40f, 100f, 600f, 800f))

    @Test fun textLargerThanThePageStartsAtItsTop() =
        assertEquals(listOf(50f, 0f, 90f, 800f), freeTextBox(50f, 780f, 40f, 900f, 600f, 800f))
}
