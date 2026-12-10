package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertEquals
import org.junit.Test

/** The grid's spinner: the leading spoke is darkest and the ones behind it fade (#851). */
class SpokeSpinnerTest {
    @Test
    fun theLeadingSpokeIsSolidAndTheOnesBehindFade() {
        assertEquals(1f, SpokeSpinner.alpha(3, 3), 1e-6f)
        assertEquals(0.25f, SpokeSpinner.alpha(4, 3), 1e-6f)
        var last = 1f
        for (behind in 1..7) {
            val a = SpokeSpinner.alpha((3 - behind + 8) % 8, 3)
            assert(a < last)
            last = a
        }
    }
}
