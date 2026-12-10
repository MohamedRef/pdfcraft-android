package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Markup's shapes come from the viewer's shape geometry (#862). */
class MarkupShapesTest {
    @Test
    fun everyOfferedShapeDrawsFromADrag() {
        for (key in MarkupShapes.keys) {
            val parts = MarkupShapes.parts(key, 100f, 100f, 300f, 220f, 595f, 842f)
            assertTrue("$key has parts", parts.isNotEmpty())
            assertTrue("$key parts are lines", parts.all { it.size >= 4 && it.size % 2 == 0 })
        }
    }

    @Test
    fun aLineRunsFromWhereTheDragBeganAndAnArrowHasItsHeadAtTheEnd() {
        val line = MarkupShapes.parts("line", 10f, 20f, 110f, 20f, 595f, 842f).single()
        assertEquals(10f, line[0], 1e-3f)
        assertEquals(110f, line[line.size - 2], 1e-3f)
        val arrow = MarkupShapes.parts("arrow", 10f, 20f, 110f, 20f, 595f, 842f).single()
        // shaft to the tip, then back along each side of the head
        assertEquals(110f, arrow[2], 1e-3f)
        assertTrue(arrow[4] < 110f && arrow[8] < 110f)
        assertEquals(2, MarkupShapes.parts("double_arrow", 10f, 20f, 110f, 20f, 595f, 842f).size)
    }

    @Test
    fun aTapOrAnUnknownShapeDrawsNothing() {
        assertEquals(0, MarkupShapes.parts("rectangle", 50f, 50f, 50.5f, 50.5f, 595f, 842f).size)
        assertEquals(0, MarkupShapes.parts("cube", 10f, 10f, 200f, 200f, 595f, 842f).size)
    }
}
