package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/** The lasso's copy, duplicate and paste (#1218). */
class InkClipTest {
    private val look = InkAppearance(0xFF112233.toInt(), 1f, 2f, null, InkStyle.Ballpoint)

    private fun stroke(points: List<Offset>, group: Any? = null) = InkStroke(0, look, varies = true).also {
        it.points.addAll(points)
        it.scales.addAll(points.map { p -> p.x / 100f })
        it.group = group
    }

    @Test fun aCopyLandsWithItsMiddleWhereTheLassoTapped() {
        val by = inkPasteOffset(InkLassoBounds(10f, 20f, 30f, 60f), Offset(200f, 300f), 600f, 800f)
        assertEquals(Offset(180f, 260f), by)
    }

    @Test fun aCopyNearAnEdgeIsKeptOnThePage() {
        val b = InkLassoBounds(10f, 20f, 110f, 60f)
        assertEquals(Offset(-10f, -20f), inkPasteOffset(b, Offset(0f, 0f), 600f, 800f))
        assertEquals(Offset(490f, 740f), inkPasteOffset(b, Offset(600f, 800f), 600f, 800f))
        // wider than the page: from its left edge
        assertEquals(-10f, inkPasteOffset(b, Offset(40f, 40f), 50f, 800f).x, 0f)
    }

    @Test fun copiesAreTheirOwnStrokesOnTheNewPage() {
        val line = Any()
        val original = listOf(stroke(listOf(Offset(1f, 2f), Offset(3f, 4f)), group = line), stroke(listOf(Offset(5f, 6f), Offset(7f, 8f)), group = line), stroke(listOf(Offset(9f, 9f), Offset(10f, 10f))))
        val copies = copiedDrafts(original, 7, Offset(10f, 20f))
        assertEquals(listOf(7, 7, 7), copies.map { it.page })
        assertEquals(listOf(Offset(11f, 22f), Offset(13f, 24f)), copies[0].points.toList())
        assertEquals(original[0].scales.toList(), copies[0].scales.toList())
        assertEquals(look, copies[0].appearance)
        // the pieces of one dashed line stay one line, apart from the line they were copied from
        assertSame(copies[0].group, copies[1].group)
        assertNotSame(line, copies[0].group)
        assertEquals(null, copies[2].group)
        // moving the copy leaves the original alone
        copies[0].points[0] = Offset.Zero
        assertEquals(Offset(1f, 2f), original[0].points[0])
    }
}
