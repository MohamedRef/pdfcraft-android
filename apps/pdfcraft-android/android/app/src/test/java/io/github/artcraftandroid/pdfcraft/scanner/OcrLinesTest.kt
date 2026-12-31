package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrLinesTest {
    private fun word(text: String, x0: Int, y0: Int, x1: Int, y1: Int, sure: Double = 90.0) = OcrLines.Word(text, intArrayOf(x0, y0, x1, y1), sure)

    private fun line(vararg words: OcrLines.Word) = OcrLines.Line(
        words.joinToString(" ") { it.text },
        intArrayOf(words.minOf { it.box[0] }, words.minOf { it.box[1] }, words.maxOf { it.box[2] }, words.maxOf { it.box[3] }), 90.0, words.toMutableList(),
    )

    @Test fun wordsAreMatchedWhicheverWayTheirLettersCome() {
        for (letters in listOf("مرحبا", "ابحرم")) {
            val words = OcrLines.matched("مرحبا PDF", listOf(word(letters, 600, 0, 800, 50), word("PDF", 400, 0, 550, 50)))!!
            assertEquals("مرحبا", words[0].text)
            assertEquals(600, words[0].box[0])
        }
        assertNull(OcrLines.matched("one two", listOf(word("one", 0, 0, 1, 1))))
        assertNull(OcrLines.matched("one two", listOf(word("one", 0, 0, 1, 1), word("three", 0, 0, 1, 1))))
    }

    @Test fun theSecondReadIsKeptWithTheWordsOnlyThePictureHas() {
        val picture = listOf(intArrayOf(0, 0, 1000, 200))
        val whole = listOf(line(word("Notice", 100, 50, 400, 100), word("ll", 500, 50, 600, 100, 20.0)), line(word("low", 0, 500, 100, 540)))
        val clear = mutableListOf(line(word("upper", 0, 300, 200, 340)), line(word("low", 0, 500, 100, 540)))
        assertEquals(listOf("Notice", "upper", "low"), OcrLines.combine(whole, clear, picture).map { it.text })
    }

    @Test fun aSecondReadThatSaysLessIsDropped() {
        val whole = listOf(line(word("everything", 0, 0, 400, 40)))
        assertSame(whole, OcrLines.combine(whole, listOf(line(word("thing", 200, 0, 400, 40))), emptyList()))
    }

    /** A number with wide spaces on an Arabic line: its pieces come from right to left. */
    @Test fun aNumberInPiecesIsPutBackTogether() {
        val page = ByteArray(1000 * 100) { -1 }
        // "١٢٣٤٥٦" 50 apart, and "٧٨" far to its left
        for (x in listOf(100, 150, 400, 450, 500, 550, 600, 650)) for (y in 30 until 70) for (k in 0 until 30) page[y * 1000 + x + k] = 0
        val lines = listOf(line(word("الرقم", 800, 20, 950, 80), word("٥٦", 600, 30, 680, 70), word("١٢٣٤", 400, 30, 580, 70), word("٧٨", 100, 30, 180, 70)))
        OcrLines.joinNumbers(lines, TextInk(page, 1000, 100))
        assertEquals("الرقم ١٢٣٤٥٦ ٧٨", lines[0].text)
        assertEquals(listOf(400, 30, 680, 70), lines[0].words[1].box.toList())
    }

    @Test fun neighbouringLinesDoNotOverlap() {
        val upper = line(word("first", 0, 100, 200, 150), word("line", 220, 104, 400, 156), word("|", 410, 90, 420, 230))
        val lower = line(word("second", 0, 146, 200, 196), word("line", 220, 150, 400, 200))
        OcrLines.separate(listOf(upper, lower))
        assertEquals(listOf(0, 100, 420, 151), upper.box.toList())
        assertEquals(listOf(0, 151, 400, 200), lower.box.toList())
    }

    @Test fun columnsSideBySideKeepTheirHeights() {
        val left = line(word("left", 0, 100, 200, 150))
        val right = line(word("right", 500, 130, 700, 180))
        OcrLines.separate(listOf(left, right))
        assertEquals(150, left.box[3])
        assertEquals(130, right.box[1])
    }

    @Test fun crumbsOfAPictureAreNotWords() {
        val picture = listOf(intArrayOf(500, 0, 1000, 400))
        val clear = listOf(line(word("words", 0, 100, 200, 140), word("ge", 600, 100, 640, 140, 30.0)), line(word("7", 700, 200, 720, 230)))
        assertEquals(listOf("words"), OcrLines.combine(emptyList(), clear, picture).map { it.text })
    }

    /** The slash reaches over the word after it: its box, on an Arabic line, is moved off. */
    @Test fun neighbouringWordsDoNotOverlap() {
        val one = line(word("المدير", 331, 0, 459, 80), word("/", 303, 0, 315, 80), word("كريم", 200, 0, 387, 80))
        OcrLines.separate(listOf(one))
        val (first, slash, last) = one.words
        assertEquals(listOf(335, 459), listOf(first.box[0], first.box[2]))
        assertEquals(303, slash.box[0])
        assertEquals(slash.box[0] - 20, last.box[2])
    }

    /** Digits 20 wide and 30 high, 50 apart, from x 100 on; a dot stands for a zero. */
    private fun numberInk(shapes: String): TextInk {
        val page = ByteArray(1000 * 100) { -1 }
        shapes.forEachIndexed { i, c ->
            val (top, bottom, wide) = if (c == '0') Triple(42, 50, 8) else Triple(30, 60, 20)
            for (y in top until bottom) for (x in 0 until wide) page[y * 1000 + 100 + i * 50 + x] = 0
        }
        return TextInk(page, 1000, 100)
    }

    @Test fun aNumberShortOfADigitIsReadAgain() {
        val lines = listOf(line(word("الرقم", 800, 20, 950, 70), word("١٢٣٥٦", 100, 28, 370, 62)))
        val asked = mutableListOf<Int>()
        OcrLines.checkNumbers(lines, numberInk("111111")) { strip ->
            asked += strip.width
            // the closest strip still drops a digit, a wider one is right
            OcrLines.Word(if (asked.size == 1) "١٢٣٥٦" else "١٢٣٤٥٦", IntArray(4), 80.0)
        }
        assertEquals("الرقم ١٢٣٤٥٦", lines[0].text)
        assertTrue("brought closer", asked.all { it < 370 })
    }

    @Test fun aNumberWithAsManyDigitsAsMarksIsNotReadAgain() {
        val lines = listOf(line(word("١٢٣٤٥٦", 100, 28, 370, 62)))
        OcrLines.checkNumbers(lines, numberInk("111111")) { error("not needed") }
        assertEquals("١٢٣٤٥٦", lines[0].text)
    }

    @Test fun aNumberThatStaysShortIsLeftAsItWas() {
        val lines = listOf(line(word("١٢٣٥٦", 100, 28, 370, 62)))
        OcrLines.checkNumbers(lines, numberInk("111111")) { OcrLines.Word("١٢", IntArray(4), 90.0) }
        assertEquals("١٢٣٥٦", lines[0].text)
    }

    /** The Arabic zero is a dot in the middle of the line, and was read as a decimal point. */
    @Test fun aDotAboveTheFootOfTheLineIsAZero() {
        val lines = listOf(line(word("٢.٣٢", 100, 28, 270, 62)))
        OcrLines.checkNumbers(lines, numberInk("1011")) { error("not needed") }
        assertEquals("٢٠٣٢", lines[0].text)
    }

    @Test fun digitsThatTouchAreNotCounted() {
        val page = ByteArray(1000 * 100) { -1 }
        for ((from, to) in listOf(100 to 120, 150 to 170, 200 to 270, 300 to 320, 350 to 370)) for (y in 30 until 60) for (x in from until to) page[y * 1000 + x] = 0
        val lines = listOf(line(word("١٢٣٤٥٦", 100, 28, 370, 62)))
        OcrLines.checkNumbers(lines, TextInk(page, 1000, 100)) { error("not to be counted") }
        assertEquals("١٢٣٤٥٦", lines[0].text)
    }

    @Test fun aReadingItIsNotSureOfIsNotTaken() {
        val lines = listOf(line(word("١٢٣٥٦", 100, 28, 370, 62)))
        OcrLines.checkNumbers(lines, numberInk("111111")) { OcrLines.Word("١٢٣٤٥٦", IntArray(4), 20.0) }
        assertEquals("١٢٣٥٦", lines[0].text)
    }
}
