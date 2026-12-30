package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Auto capture takes each page of a batch once (#1332). */
class AutoOnceTest {
    private fun view(shift: Int, light: Int = 0) =
        ByteArray(256) { ((if ((it + shift) / 4 % 2 == 0) 60 else 180) + light).toByte() }

    @Test
    fun theSamePageIsNotTakenAgainWhileItLies() {
        val once = AutoOnce()
        once.saw(view(0), true, 0)
        assertTrue(once.ready())
        once.taken()
        for (t in 1..40) assertFalse(once.saw(view(0, t % 5), true, t * 500L))
        assertFalse(once.ready())
    }

    @Test
    fun aChangedViewLetsTheNextPageBeTaken() {
        val once = AutoOnce()
        once.saw(view(0), true, 0)
        once.taken()
        assertTrue(once.saw(view(4), true, 500))
        assertTrue(once.ready())
        // said once, so the shutter's own wait for a still page starts afresh a single time
        assertFalse(once.saw(view(4), true, 1000))
    }

    @Test
    fun aPageThatLeftForAWhileLetsTheNextBeTakenButOneMissedFrameDoesNot() {
        val once = AutoOnce()
        once.saw(view(0), true, 0)
        once.taken()
        assertFalse(once.saw(view(0), false, 500))
        assertFalse(once.saw(view(0), true, 1000))
        assertFalse(once.saw(view(0), false, 1500))
        assertTrue(once.saw(view(0), false, 3000))
    }

    @Test
    fun aPhotoTurnedDownMayBeTakenAgain() {
        val once = AutoOnce()
        once.saw(view(0), true, 0)
        once.taken()
        once.clear()
        assertTrue(once.ready())
    }
}
