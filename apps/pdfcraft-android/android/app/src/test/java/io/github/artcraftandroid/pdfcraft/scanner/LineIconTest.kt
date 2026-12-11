package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The scanner's text glyphs map to Lucide line icons whose outlines parse (#829). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LineIconTest {
    private val glyphs = listOf("＋", "▣", "◉", "↶", "↷", "◐", "⌗", "⛶", "×", "→", "T", "H", "✏", "✐", "✎", "▤", "♧", "⋮", "←", "‹", "›", "⌫", "▧", "⊞", "◑", "☀", "◇", "❖")

    @Test
    fun everyScannerGlyphHasALineIconThatDraws() {
        for (glyph in glyphs) {
            val name = LineIcon.forGlyph(glyph)
            assertNotNull("no icon for $glyph", name)
            assertTrue(LineIcon.paths(name).isNotEmpty())
            val icon = LineIcon(name, 0xffffffff.toInt())
            icon.setBounds(0, 0, 48, 48)
            icon.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)))
        }
        for (name in listOf("undo-2", "redo-2", "check")) LineIcon(name, 0)
        // the Markup and Sign tools (#855)
        for (name in listOf("pen-line", "highlighter", "eraser", "square-dashed", "blend", "sliders-horizontal", "save", "signature", "palette", "pipette", "type", "stamp", "shapes", "brush-cleaning", "droplet", "whiteout")) {
            val icon = LineIcon(name, 0xffffffff.toInt())
            icon.setBounds(0, 0, 48, 48)
            icon.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)))
        }
        assertNull(LineIcon.forGlyph("?"))
        // one icon per scanner tool: Filter, Batch Edit and Contrast no longer share the wand, and
        // Markup is not the Pen inside it
        val tools = listOf("◐", "❖", "◑", "☀", "◇", "✎").map { LineIcon.forGlyph(it) }
        assertEquals(tools.size, tools.toSet().size)
        assertTrue("pen-line" !in tools)
    }

    @Test
    fun onlyDirectionalIconsMirrorInRightToLeft() {
        assertEquals(true, LineIcon.directional("undo-2"))
        assertEquals(true, LineIcon.directional("chevron-left"))
        assertEquals(false, LineIcon.directional("crop"))
        assertEquals(false, LineIcon.directional("plus"))
    }
}
