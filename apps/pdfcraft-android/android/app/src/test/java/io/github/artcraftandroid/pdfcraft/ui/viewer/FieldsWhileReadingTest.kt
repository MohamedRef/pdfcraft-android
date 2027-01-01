package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.core.WidgetInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Form fields stay out of the way of reading, and keep the page's lines while filled in (#1418). */
class FieldsWhileReadingTest {
    private fun widget(field: String, page: UInt, rect: List<Float>) = WidgetInfo(
        field = field, kind = "text", page = page, rect = rect, export = null, on = false, value = null, options = emptyList(),
        readOnly = false, multiline = true, password = false, maxLength = null, editable = false, multiSelect = false,
    )

    @Test fun `reading leaves fields to the page, but not buttons and signed signatures`() {
        for (kind in listOf("text", "checkbox", "radio", "combo", "list")) assertFalse(kind, tapsWhileReading(kind, signed = false))
        assertFalse(tapsWhileReading("signature", signed = false))
        assertTrue(tapsWhileReading("signature", signed = true))
        assertTrue(tapsWhileReading("button", signed = false))
    }

    @Test fun `a field is found by its page and box`() {
        val widgets = listOf(widget("a", 0u, listOf(10f, 10f, 50f, 30f)), widget("b", 1u, listOf(10f, 10f, 50f, 30f)), widget("bad", 2u, emptyList()))
        assertEquals("b", fieldAt(widgets, PagePoint(1, 20f, 20f))?.field)
        assertNull(fieldAt(widgets, PagePoint(0, 60f, 20f)))
        assertNull(fieldAt(widgets, PagePoint(2, 20f, 20f)))
    }

    @Test fun `the page under a field is drawn at the size it shows, a huge one at fewer pixels`() {
        val small = fieldRegion(listOf(100f, 200f, 300f, 220f), 2.5f)!!
        assertEquals(listOf(250, 500, 500, 50), listOf(small.x, small.y, small.w, small.h))
        assertEquals(2.5f, small.scale)
        val huge = fieldRegion(listOf(0f, 0f, 600f, 800f), 12f)!!
        assertTrue(huge.scale < 12f)
        assertTrue(huge.w.toLong() * huge.h <= 3_010_000L)
        assertNull(fieldRegion(listOf(10f, 10f, 10f, 30f), 2f))
        assertNull(fieldRegion(emptyList(), 2f))
    }

    @Test fun `one finger scrolls only once it has gone past the slop`() {
        val scroll = OneFingerScroll(slop = 16f)
        scroll.down(Offset(100f, 100f), 0)
        assertEquals(Offset.Zero, scroll.move(Offset(104f, 108f), 10))
        assertFalse(scroll.scrolling)
        assertEquals(Offset(0f, -30f), scroll.move(Offset(100f, 70f), 20))
        assertEquals(Offset(0f, -10f), scroll.move(Offset(100f, 60f), 30))
        assertTrue(scroll.scrolling)
        scroll.down(Offset(5f, 5f), 40)
        assertFalse(scroll.scrolling)
    }

    @Test fun `a lifted finger's speed has the direction it went, with many points in one event`() {
        val scroll = OneFingerScroll(slop = 16f)
        scroll.down(Offset(100f, 1000f), 0)
        for (event in 1..6) for (point in 1..4) scroll.move(Offset(100f, 1000f - (event - 1) * 40f - point * 10f), event * 10L)
        assertEquals(-4000f, scroll.velocity().y, 400f)
        assertEquals(0f, scroll.velocity().x, 1f)
    }
}
