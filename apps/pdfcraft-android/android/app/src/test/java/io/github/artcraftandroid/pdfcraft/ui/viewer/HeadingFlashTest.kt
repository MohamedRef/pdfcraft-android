package io.github.artcraftandroid.pdfcraft.ui.viewer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeadingFlashTest {
    @Test fun theTitleIsLookedForWithItsSpacesTidied() {
        assertEquals(listOf("1 Intro to it"), headingQueries("  1  Intro\nto it "))
        assertEquals(emptyList<String>(), headingQueries(null))
        assertEquals(emptyList<String>(), headingQueries("   "))
        assertEquals(emptyList<String>(), headingQueries("…"))
    }

    @Test fun aLongTitleFallsBackToItsFirstFiveWords() {
        assertEquals(listOf("a b c d e f", "a b c d e"), headingQueries("a b c d e f"))
    }

    @Test fun theHitNearestTheDestinationIsChosen() {
        val hits = listOf(floatArrayOf(0f, 100f, 50f, 112f), floatArrayOf(0f, 400f, 50f, 412f))
        assertEquals(1, nearestHeadingHit(hits, 390f))
        assertEquals(0, nearestHeadingHit(hits, 90f))
        assertEquals(0, nearestHeadingHit(hits, null))
        assertEquals(-1, nearestHeadingHit(emptyList(), 10f))
    }

    @Test fun aHeadingOverTwoLinesFlashesAsOneBox() {
        assertArrayEquals(floatArrayOf(10f, 100f, 300f, 130f), boundingRect(floatArrayOf(20f, 100f, 300f, 112f, 10f, 118f, 120f, 130f)), 0f)
        assertNull(boundingRect(floatArrayOf(1f, 2f)))
    }

    @Test fun theFlashWaitsOnlyWhileTheViewStaysWhereTheJumpLeftIt() {
        assertEquals(true, viewStayed(Triple(0f, 1200f, 1f), Triple(0.4f, 1200.5f, 1f)))
        assertEquals(false, viewStayed(Triple(0f, 1200f, 1f), Triple(0f, 900f, 1f)))
        assertEquals(false, viewStayed(Triple(0f, 1200f, 1f), Triple(0f, 1200f, 2f)))
    }
}
