package io.github.artcraftandroid.pdfcraft.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NumbersTest {
    @Test
    fun arabicAndPersianDigitsAndCommasAreRead() {
        assertEquals(1.5, decimalOf(" ١٫٥ ")!!, 0.0)
        assertEquals(50.0, decimalOf("٥٠")!!, 0.0)
        assertEquals(12.25, decimalOf("۱۲٫۲۵")!!, 0.0)
        assertEquals(2.5, decimalOf("2,5")!!, 0.0)
        assertEquals(0.25, decimalOf("0.25")!!, 0.0)
        for (bad in listOf("", "abc", "1.2.3", "٫", "NaN", "Infinity")) assertNull(bad, decimalOf(bad))
    }
}
