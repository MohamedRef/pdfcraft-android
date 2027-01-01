package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Tables in reading mode: their header, their widths, and when they scroll sideways. */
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

    @Test fun onlyABoldFirstRowOverPlainOnesIsAHeader() {
        assertTrue(books.header)
        // a form's rows are all data
        assertFalse(table(listOf("Name", "Mona"), listOf("City", "Cairo"), bold = false).header)
    }

    @Test fun aRowIsNamedByItsFirstColumnOfWords() {
        assertEquals(1, books.nameColumn)
        assertTrue(books.readsAsCards)
        // four unnamed columns say nothing apart
        assertFalse(table(listOf("a", "b", "c", "d"), listOf("e", "f", "g", "h"), bold = false).readsAsCards)
        val arabic = table(listOf("السعر", "الصنف", "م"), listOf("٢٠", "قلم", "١"), listOf("٥٠", "دفتر", "٢"))
        assertEquals(listOf("م", "الصنف", "السعر"), arabic.row(0).map { it.text })
        assertEquals(1, arabic.nameColumn)
    }

    @Test fun cardsShowEachRowUnderItsNameWithTheColumnsNamed() {
        rule.setContent { ReaderTableView(books, 18f, Color.Black, Color.White, emptyList(), Modifier.width(360.dp), cards = true) }
        fun at(text: String) = rule.onNodeWithText(text, substring = true, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(at("Rivers").bottom <= at("210").top)
        assertTrue(at("210").bottom <= at("Clouds").top)
        // its number stands before the name
        assertTrue(rule.onNodeWithText("1", useUnmergedTree = true).getUnclippedBoundsInRoot().let { it.right <= at("Rivers").left && it.top == at("Rivers").top })
        assertEquals(2, rule.onAllNodesWithText("Pages", useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNodeWithText("Book", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theChoiceOfCardsIsKept() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("tables", Context.MODE_PRIVATE)
        assertFalse(ReaderState().apply { restore(prefs) }.tableCards)
        ReaderState().apply { tableCards = true }.remember(prefs)
        assertTrue(ReaderState().apply { restore(prefs) }.tableCards)
    }

    @Test fun anArabicTableTooWideOpensAtItsRight() {
        val t = table(listOf("السعر", "الصنف", "م"), listOf("٢٠", "قلم", "١"), listOf("٥٠", "دفتر", "٢"), widths = listOf(200, 200, 200))
        assertTrue(t.rtl)
        rule.setContent { ReaderTableView(t, 18f, Color.Black, Color.White, emptyList(), Modifier.width(360.dp)) }
        val number = rule.onNodeWithText("١").getUnclippedBoundsInRoot()
        assertTrue(number.right <= 360.dp && number.left > 0.dp)
        assertTrue(rule.onNodeWithText("٢٠").getUnclippedBoundsInRoot().left < 0.dp)
    }

    @Test fun columnsFillTheRoomOrGiveALittleButNeverBreakAWord() {
        assertEquals(listOf(100f, 300f), tableWidths(listOf(50f, 150f), listOf(20f, 20f), 400f))
        val squeezed = tableWidths(listOf(100f, 350f), listOf(90f, 60f), 400f)!!
        assertEquals(400f, squeezed.sum(), .01f)
        assertTrue(squeezed[0] >= 90f)
        assertNull(tableWidths(listOf(300f, 300f), listOf(20f, 20f), 400f))
        assertNull(tableWidths(listOf(200f, 250f), listOf(210f, 210f), 400f))
    }

    @Test fun aTableFillsAWideScreenAndScrollsSidewaysOnANarrowOne() {
        val wide = mutableStateOf(900.dp)
        rule.setContent { ReaderTableView(books, 18f, Color.Black, Color.White, emptyList(), Modifier.width(wide.value).testTag("table")) }
        fun at(text: String) = rule.onNodeWithText(text).getUnclippedBoundsInRoot()
        assertEquals(at("Rivers").top, at("210").top)
        assertTrue(at("210").right <= 900.dp)
        wide.value = 360.dp
        rule.waitForIdle()
        assertEquals(at("Rivers").top, at("210").top)
        assertTrue(at("210").left > 360.dp)
        rule.onNodeWithTag("table").performTouchInput { repeat(3) { swipeLeft() } }
        rule.waitForIdle()
        assertTrue(at("210").right <= 360.dp)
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
}
