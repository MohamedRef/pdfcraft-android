package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.engine.Pictures
import io.github.artcraftandroid.pdfcraft.ui.viewer.EditImage
import io.github.artcraftandroid.pdfcraft.ui.viewer.Spacing
import io.github.artcraftandroid.pdfcraft.ui.viewer.parseCompare
import io.github.artcraftandroid.pdfcraft.ui.viewer.replacedRect
import io.github.artcraftandroid.pdfcraft.ui.viewer.spacingArgs
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Edit PDF, forms, Compare and Combine: what the screens ask of the engine (#1358). */
class EditAndFormFixesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun aDragOnATurnedPageFollowsTheFinger() {
        // 30 right and 10 down on screen, as right and up on the page itself
        assertEquals(30f to -10f, onPage(30f, 10f, 0))
        assertEquals(10f to 30f, onPage(30f, 10f, 90))
        assertEquals(-30f to 10f, onPage(30f, 10f, 180))
        assertEquals(-10f to -30f, onPage(30f, 10f, 270))
    }

    @Test
    fun addedTextStaysOnThePage() {
        // room to spare: the engine's own width, where it was tapped
        addedTextSpot("Hello", 12f, 50f, 60f, 612f, 792f).let { assertArrayEquals(floatArrayOf(50f, 60f, 200f), floatArrayOf(it.x, it.y, it.width), 0f) }
        // near the right edge it wraps sooner, and moves in only when little room is left
        addedTextSpot("Hello", 12f, 500f, 60f, 612f, 792f).let { assertEquals(500f, it.x, 0f); assertEquals(106f, it.width, 0f) }
        addedTextSpot("Hello", 12f, 600f, 60f, 612f, 792f).let { assertTrue(it.x + it.width <= 612f); assertTrue(it.width >= 72f) }
        // near the bottom it moves up by the lines it needs
        assertTrue(addedTextSpot("one\ntwo\nthree", 12f, 50f, 790f, 612f, 792f).y + 3 * 14.4f <= 792f)
        // a page narrower than any of this
        addedTextSpot("Hello", 12f, 39f, 39f, 40f, 40f).let { assertTrue(it.x >= 0f && it.y >= 0f && it.width > 0f) }
    }

    @Test
    fun arabicAndPersianDigitsAreTheSameNumbers() {
        assertEquals("1234.5", plainDigits("١٢٣٤٫٥"))
        assertEquals("1,234%", plainDigits("۱٬۲۳۴٪"))
        assertEquals("30/12/2026", plainDigits("٣٠/١٢/٢٠٢٦"))
        assertEquals("نص 7", plainDigits("نص 7"))
    }

    @Test
    fun onlyTheSpacingThatChangedIsSent() {
        assertEquals(mapOf("line_spacing" to 1.5), spacingArgs(Spacing(), Spacing(line = 1.5f)))
        assertEquals(mapOf("char_spacing" to 0.5), spacingArgs(Spacing(), Spacing(letter = 0.5f)))
        assertTrue(spacingArgs(Spacing(1.5f, 1f), Spacing(1.5f, 1f)).isEmpty())
    }

    @Test
    fun aReplacedPictureKeepsItsOwnShape() {
        val box = EditImage(0, 1, floatArrayOf(100f, 100f, 300f, 200f), pixels = 800 to 400)
        // a portrait photo in a wide box: as tall as the box, centred in it
        assertArrayEquals(floatArrayOf(175f, 100f, 225f, 200f), replacedRect(box, 300 to 600)!!, 0.01f)
        assertArrayEquals(floatArrayOf(100f, 125f, 300f, 175f), replacedRect(box, 800 to 200)!!, 0.01f)
        assertNull("the same shape", replacedRect(box, 1600 to 800))
        // the old one lay on its side, so the new one will too
        val turned = box.copy(pixels = 400 to 800)
        assertArrayEquals(floatArrayOf(175f, 100f, 225f, 200f), replacedRect(turned, 600 to 300)!!, 0.01f)
        assertNull("cropped", replacedRect(box.copy(hasCrop = true), 300 to 600))
        assertNull("stretched before", replacedRect(box.copy(pixels = 500 to 400), 300 to 600))
    }

    @Test
    fun aPhotoTakenUprightLiesDownInItsFile() {
        assertEquals(listOf(5, 6, 7, 8), (0..9).filter(Pictures::liesDown))
    }

    @Test
    fun compareShowsWhereThingsAreOnACroppedOrTurnedPage() {
        val o = JSONObject(
            """{"changes":[{"kind":"replaced","old":{"text":"a","page":1,"rects":[[0,0,1,1]],"view_rects":[[0,0,1,1]]},
            "new":{"text":"b","page":1,"rects":[[200,600,240,612]],"view_rects":[[100,50,140,62],[90,64,140,76]]}}],
            "visual":[{"page":1,"rect":[0,0,10,10],"view_rect":[5,6,7,8]}]}""",
        )
        val r = parseCompare(o, listOf(400f))
        assertArrayEquals(floatArrayOf(90f, 50f, 140f, 76f), r.changes[0].rect!!, 0f)
        assertArrayEquals(floatArrayOf(5f, 6f, 7f, 8f), r.changes[1].rect!!, 0f)
    }

    @Test
    fun aFileWithAPasswordIsToldWithoutOpeningIt() {
        fun file(text: String) = folder.newFile().apply { writeText(text, Charsets.ISO_8859_1) }
        assertTrue(mayBeEncrypted(file("%PDF-1.7\ntrailer << /Encrypt 5 0 R >>")))
        assertFalse(mayBeEncrypted(file("%PDF-1.7\ntrailer << /Root 1 0 R >>")))
        assertFalse("not a PDF", mayBeEncrypted(file("a note about /Encrypt")))
        assertFalse(mayBeEncrypted(file("")))
        // the name cut in two by the end of a read
        for (at in 65536 - 9..65536 + 1) assertTrue("at $at", mayBeEncrypted(file("%PDF-1.7".padEnd(at, 'x') + "/Encrypt" + "y".repeat(70000))))
    }
}
