package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page the recognizer sees without photos, barcodes and rules, on drawn pages. */
class TextInkTest {
    private val w = 1200
    private val h = 800
    private val page = ByteArray(w * h) { -1 }

    private fun fill(x0: Int, y0: Int, x1: Int, y1: Int, grey: Int = 0) {
        for (y in y0 until y1) for (x in x0 until x1) page[y * w + x] = grey.toByte()
    }

    /** A letter 30 high: two uprights and a bar across. */
    private fun letter(x: Int, y: Int) {
        fill(x, y, x + 5, y + 30)
        fill(x + 13, y, x + 18, y + 30)
        fill(x, y + 12, x + 18, y + 17)
    }

    private fun line(x: Int, y: Int, letters: Int) = repeat(letters) { letter(x + it * 26, y) }

    private fun dark(picture: ByteArray, x0: Int, y0: Int, x1: Int, y1: Int) =
        (y0 until y1).sumOf { y -> (x0 until x1).count { x -> picture[y * w + x].toInt() and 255 < 128 } }

    @Test fun aPageOfTextIsReadAsItIs() {
        repeat(8) { line(100, 60 + it * 60, 30) }
        val ink = TextInk(page, w, h)
        assertEquals(30, ink.letter)
        assertNull(ink.textOnly())
    }

    @Test fun aPhotoGoesAndTheTextBesideItStays() {
        repeat(6) { line(500, 60 + it * 60, 20) }
        for (y in 60 until 360) for (x in 60 until 340) page[y * w + x] = (if ((x / 7 + y / 9) % 3 == 0) 150 else 20).toByte()
        fill(60, 60, 340, 64, 20)
        val ink = TextInk(page, w, h)
        val text = ink.textOnly()!!
        assertEquals(1, ink.pictures.size)
        assertArrayEquals(intArrayOf(60, 60, 340, 360), ink.pictures[0])
        assertEquals(0, dark(text, 0, 0, 400, h))
        assertEquals(dark(page, 480, 0, w, h), dark(text, 480, 0, w, h))
    }

    @Test fun aBarcodeGoesAndTheLineBesideItStays() {
        repeat(4) { line(500, 60 + it * 60, 20) }
        line(100, 505, 10)
        repeat(40) { fill(500 + it * 12, 500, 500 + it * 12 + 3 + it % 4, 545) }
        val ink = TextInk(page, w, h)
        val text = ink.textOnly()!!
        assertEquals(1, ink.barcodes.size)
        assertEquals(0, dark(text, 480, 480, w, 560))
        assertEquals(dark(page, 0, 480, 480, 560), dark(text, 0, 480, 480, 560))
    }

    @Test fun aRuleGoesAndTheDigitsHangingFromItStay() {
        repeat(4) { line(300, 200 + it * 60, 20) }
        repeat(12) { fill(300 + it * 40, 100, 300 + it * 40 + 6, 132) }
        // slightly turned, as a scan is
        for (x in 200 until 1000) fill(x, 98 + x / 400, x + 1, 102 + x / 400)
        val text = TextInk(page, w, h).textOnly()!!
        assertEquals(0, dark(text, 200, 90, 298, 140))
        assertTrue(dark(text, 298, 104, 800, 140) >= 12 * 6 * 27)
    }

    @Test fun theLinesOfATableStay() {
        repeat(4) { r -> repeat(4) { c -> line(120 + c * 250, 80 + r * 120, 6) } }
        for (i in 0..4) {
            fill(90, 40 + i * 120, 1094, 43 + i * 120)
            fill(90 + i * 250, 40, 93 + i * 250, 523)
        }
        assertNull(TextInk(page, w, h).textOnly())
    }

    @Test fun aPageInShadowIsLeftAlone() {
        repeat(6) { line(900, 60 + it * 60, 8) }
        fill(0, 0, 860, h, 30)
        assertNull(TextInk(page, w, h).textOnly())
    }

    @Test fun anEmptyPageHasNothingToFind() {
        val ink = TextInk(page, w, h)
        assertEquals(0, ink.letter)
        assertNull(ink.textOnly())
    }

    @Test fun digitsWideApartAreOneNumberAndTwoNumbersAreNot() {
        // eight digits 40 apart, then a gap five times as wide
        repeat(8) { fill(100 + it * 40, 100, 120 + it * 40, 130) }
        repeat(3) { fill(500 + it * 40, 100, 520 + it * 40, 130) }
        val ink = TextInk(page, w, h)
        assertTrue(ink.sameNumber(intArrayOf(100, 100, 200, 130), intArrayOf(220, 100, 400, 130)))
        assertFalse(ink.sameNumber(intArrayOf(220, 100, 400, 130), intArrayOf(500, 100, 600, 130)))
        // single figures, each its own: nothing to compare the gap with
        assertFalse(ink.sameNumber(intArrayOf(100, 100, 120, 130), intArrayOf(140, 100, 160, 130)))
    }

    @Test fun theMarksOfANumberAreCounted() {
        // digits 50 apart; the third is in two pieces parted at a thin joint
        for (i in 0 until 6) if (i != 2) fill(100 + i * 50, 100, 120 + i * 50, 130)
        fill(200, 100, 220, 114)
        fill(200, 116, 220, 130)
        val ink = TextInk(page, w, h)
        val figures = ink.figures(intArrayOf(98, 98, 372, 132), 0, w)
        assertEquals(6, figures.size)
        assertArrayEquals(intArrayOf(200, 100, 220, 130), figures[2])
        // the box missed the last two digits, which stand as far apart as the others
        assertEquals(6, ink.figures(intArrayOf(98, 98, 272, 132), 0, w).size)
        // but not those of another word
        assertEquals(4, ink.figures(intArrayOf(98, 98, 272, 132), 0, 290).size)
    }

    @Test fun theMarksOfANumberAreBroughtCloser() {
        for (i in 0 until 6) fill(100 + i * 50, 100, 120 + i * 50, 130)
        val ink = TextInk(page, w, h)
        val figures = ink.figures(intArrayOf(98, 98, 372, 132), 0, w)
        val near = ink.strip(figures, 8)
        val far = ink.strip(figures, 15)
        assertEquals(5 * 7, far.width - near.width)
        assertEquals(near.width * near.height, near.gray.size)
        assertEquals(6 * 20 * 30, near.gray.count { it.toInt() and 255 < 128 })
    }

    /** A stain beside a zero, which is itself only a dot, was read as one more zero. */
    @Test fun aSpeckBesideADigitIsNotCounted() {
        for (i in 0 until 6) if (i != 2) fill(100 + i * 50, 100, 120 + i * 50, 130)
        fill(205, 111, 215, 122)
        fill(220, 114, 227, 122)
        val figures = TextInk(page, w, h).figures(intArrayOf(98, 98, 372, 132), 0, w)
        assertEquals(6, figures.size)
        assertArrayEquals(intArrayOf(205, 111, 215, 122), figures[2])
    }
}
