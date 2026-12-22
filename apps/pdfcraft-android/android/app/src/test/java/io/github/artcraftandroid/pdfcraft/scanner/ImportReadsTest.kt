package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1207: the edge finder's copy is made from the upright check's read in halving steps. */
class ImportReadsTest {
    private fun sizes(w: Int, h: Int, side: Int) = ImportReads.steps(w, h, side).map { it[0] to it[1] }

    @Test
    fun theUprightReadComesDownToTheEdgeSizeByHalvingThenOneLastStep() {
        assertEquals(listOf(560 to 420, 350 to 263), sizes(1120, 840, 350))
        assertEquals(listOf(420 to 560, 263 to 350), sizes(840, 1120, 350))
    }

    @Test
    fun aSmallPhotoIsLeftAsItIs() {
        assertTrue(sizes(350, 200, 350).isEmpty())
        assertEquals(listOf(350 to 175), sizes(600, 300, 350))
    }

    @Test
    fun noStepEverHalvesBelowTheWantedSide() {
        for ((w, h) in listOf(1120 to 1120, 1120 to 90, 4000 to 3000, 701 to 700)) {
            var last = w to h
            for ((sw, sh) in sizes(w, h, 350)) {
                assertTrue(maxOf(sw, sh) >= 350 || (sw to sh) == sizes(w, h, 350).last())
                assertTrue(sw <= last.first && sh <= last.second)
                last = sw to sh
            }
            assertEquals(350, maxOf(last.first, last.second))
        }
    }
}
