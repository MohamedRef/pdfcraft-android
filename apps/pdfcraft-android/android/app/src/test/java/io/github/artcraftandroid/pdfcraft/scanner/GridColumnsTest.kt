package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertEquals
import org.junit.Test

/** The scanner's grid had two columns on every screen, so a tablet showed less than one row (#1335). */
class GridColumnsTest {
    @Test
    fun aWiderScreenHoldsMorePagesAcross() {
        assertEquals(listOf(2, 2, 3, 4, 6, 6), listOf(320, 411, 600, 800, 1280, 1920).map { DocumentSurface.columnsFor(it) })
    }
}
