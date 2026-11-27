package io.github.artcraftandroid.pdfcraft.ui.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the scanner still takes from the former Compose scanner (#877): the eyedropper's disc (#503). */
class ScanKeptTest {
    @Test
    fun theEyedropperTakesTheMeanOfADisc() {
        // a 10 × 10 picture: left half red, right half blue
        val w = 10
        val px = IntArray(w * w) { i -> if (i % w < 5) 0xFFC80000.toInt() else 0xFF0000C8.toInt() }
        assertEquals(0xC80000, scanDiscMean(px, w, w, 2f, 5f, 1.5f))
        assertEquals(0x0000C8, scanDiscMean(px, w, w, 8f, 5f, 1.5f))
        // across the border, half of each
        assertEquals(0x640064, scanDiscMean(px, w, w, 5f, 5f, 2f))
        // a disc partly off the picture counts only what is on it; one wholly off is nothing
        assertEquals(0xC80000, scanDiscMean(px, w, w, 0f, 0f, 2f))
        assertNull(scanDiscMean(px, w, w, -20f, -20f, 2f))
        assertNull(scanDiscMean(px, w, w, Float.NaN, 5f, 2f))
        assertNull(scanDiscMean(IntArray(3), w, w, 5f, 5f, 2f))
        assertEquals(1.5f, scanDropperRadius(100, 200))
        assertEquals(12f, scanDropperRadius(3000, 2000))
    }
}
