package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Tables in reading mode: what is a header and a row's name, and when a table becomes cards. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1000dp-h1200dp-mdpi")
class ReaderTableTest {
    @get:Rule val rule = createComposeRule()

    private fun table(vararg rows: List<String>, widths: List<Int> = List(rows[0].size) { 100 }, bold: Boolean = true) = ReadTable(
        rows.flatMapIndexed { r, row ->
            row.mapIndexed { k, text ->
                val x = 50f + widths.take(k).sum()
                ReadCell(r, k, 1, 1, ReadBox(x, 100f + 30 * r, x + widths[k], 130f + 30 * r), text, bold && r == 0)
            }
        }, 10f)

    private val books = table(
        listOf("#", "Book", "What it is about", "Pages"),
        listOf("1", "Rivers", "How water shapes the land it crosses", "210"),
        listOf("2", "Clouds", "Why the sky looks the way it does", "95"),
        widths = listOf(30, 120, 250, 60),
    )

    @Test fun aRowIsNamedByItsFirstColumnOfWords() {
        assertTrue(books.header)
        assertEquals(1, books.nameColumn)
        assertTrue(books.readsAsCards)
        // a form's rows are all data
        assertFalse(table(listOf("Name", "Mona"), listOf("City", "Cairo"), bold = false).header)
        // four unnamed columns say nothing apart
        assertFalse(table(listOf("a", "b", "c", "d"), listOf("e", "f", "g", "h"), bold = false).readsAsCards)
    }

    @Test fun anArabicTableIsReadFromItsRight() {
        val t = table(listOf("السعر", "الصنف", "م"), listOf("٢٠", "قلم", "١"), listOf("٥٠", "دفتر", "٢"))
        assertTrue(t.rtl)
        assertEquals(listOf("م", "الصنف", "السعر"), t.row(0).map { it.text })
        assertEquals(1, t.nameColumn)
    }

    @Test fun columnsFillTheRoomOrGiveALittleButNeverBreakAWord() {
        assertEquals(listOf(100f, 300f), tableWidths(listOf(50f, 150f), listOf(20f, 20f), 400f))
        val squeezed = tableWidths(listOf(100f, 350f), listOf(90f, 60f), 400f)!!
        assertEquals(400f, squeezed.sum(), .01f)
        assertTrue(squeezed[0] >= 90f)
        assertNull(tableWidths(listOf(310f, 310f), listOf(20f, 20f), 400f))
        assertNull(tableWidths(listOf(200f, 250f), listOf(210f, 210f), 400f))
    }

    @Test fun aWideScreenShowsTheTableAndANarrowOneItsRows() {
        val wide = mutableStateOf(900.dp)
        rule.setContent { ReaderTableView(books, 18f, Color.Black, Color.White, emptyList(), Modifier.width(wide.value)) }
        val a = rule.onNodeWithText("Rivers").getUnclippedBoundsInRoot()
        val b = rule.onNodeWithText("210").getUnclippedBoundsInRoot()
        assertEquals(a.top, b.top)
        assertTrue(b.left > a.right)
        rule.onNodeWithText("Book").assertIsDisplayed()
        wide.value = 360.dp
        rule.waitForIdle()
        // one card: the number and name, then each column under its own name
        rule.onNodeWithText("1  Rivers", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Book").assertDoesNotExist()
        val card = rule.onNodeWithText("2  Clouds", substring = true).getUnclippedBoundsInRoot()
        assertTrue(card.top > rule.onNodeWithText("1  Rivers", substring = true).getUnclippedBoundsInRoot().bottom)
    }

    @Test fun aCellAcrossRowsBelongsToEachOfThem() {
        fun cell(r: Int, k: Int, rows: Int, text: String) = ReadCell(r, k, rows, 1, ReadBox(k * 100f, r * 30f, k * 100f + 100, (r + rows) * 30f), text)
        val t = ReadTable(listOf(cell(0, 0, 2, "Fruit"), cell(0, 1, 1, "Apple"), cell(1, 1, 1, "Fig")), 10f)
        assertEquals(listOf("Fruit", "Fig"), t.row(1).map { it.text })
        rule.setContent { ReaderTableView(t, 18f, Color.Black, Color.White, emptyList(), Modifier.fillMaxWidth()) }
        assertTrue(rule.onNodeWithText("Fig").getUnclippedBoundsInRoot().top >= rule.onNodeWithText("Apple").getUnclippedBoundsInRoot().bottom)
    }

    @Test fun aTableSplitsTheTextAroundItAndKeepsItsPlace() {
        fun line(text: String, y: Float) = ReadPart(ReadBox(50f, y, 500f, y + 12f), text)
        val page = ReadPage(600f, 800f, listOf(line("Before it", 60f), line("After it", 260f), ReadPart(books.box, books.text, table = books)))
        assertEquals(listOf(false, true, false), page.paragraphs(null, null, false).map { it.table != null })
    }

    @Test fun aWordTiedToTheNextLineStaysWhole() {
        assertEquals("15–40 GB", connect("15–", "40 GB"))
        assertEquals("Non-Commercial", connect("Non-", "Commercial"))
        assertEquals("closes sim-to-real gap", connect("closes sim-to-", "real gap"))
        assertEquals("photographs", connect("photo-", "graphs"))
        assertEquals("yes / no", connect("yes /", "no"))
    }

    @Test fun aTableTooWideForCardsScrollsSideways() {
        rule.setContent { ReaderTableView(books, 18f, Color.Black, Color.White, emptyList(), Modifier.width(360.dp), WideTable.Scroll) }
        val name = rule.onNodeWithText("Rivers").getUnclippedBoundsInRoot()
        val pages = rule.onNodeWithText("210").getUnclippedBoundsInRoot()
        assertEquals(name.top, pages.top)
        assertTrue(pages.left > 360.dp)
    }
}
