package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A scanned page's own title (#1043): kept with the page and written as the PDF's bookmark. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PageTitlesTest {
    @Test
    fun aTitleIsOneTidyLineOfAtMostEightyCharacters() {
        assertEquals("Chapter 2 exercises", PageTitles.clean("  Chapter 2\n  exercises "))
        assertEquals("", PageTitles.clean("   \n"))
        assertEquals("", PageTitles.clean(null))
        assertEquals(80, PageTitles.clean("x".repeat(200)).length)
        // an emoji's two halves are never cut apart
        val cut = PageTitles.clean("a".repeat(79) + "😀")
        assertEquals("a".repeat(79), cut)
    }

    @Test
    fun titlesAreWrittenSoAnyScriptReads() {
        assertEquals("<FEFF0041>", PageTitles.pdfString("A"))
        // Arabic "ص" is U+0635
        assertEquals("<FEFF0635>", PageTitles.pdfString("ص"))
    }

    @Test
    fun onlyTitledPagesBecomeBookmarksInPageOrder() {
        assertTrue(PageTitles.outline(listOf("", ""), 9) { 3 + it * 3 }.isEmpty())
        val objects = PageTitles.outline(listOf("One", "", "Three"), 12) { 3 + it * 3 }
        assertEquals(3, objects.size)
        assertEquals("<< /Type /Outlines /First 13 0 R /Last 14 0 R /Count 2 >>", objects[0])
        assertEquals("<< /Title ${PageTitles.pdfString("One")} /Parent 12 0 R /Next 14 0 R /Dest [3 0 R /XYZ null null null] >>", objects[1])
        assertEquals("<< /Title ${PageTitles.pdfString("Three")} /Parent 12 0 R /Prev 13 0 R /Dest [9 0 R /XYZ null null null] >>", objects[2])
    }

    @Test
    fun aTitleIsKeptWhenThePageIsEditedAndReopened() {
        val app = RuntimeEnvironment.getApplication()
        val document = Store(app).use { store ->
            val id = store.append(0, "Titled", listOf("titled.jpg"))
            val page = store.pages(id).single()
            assertEquals("", page.title)
            store.titlePage(page.id, "  Receipts\n March ")
            val titled = store.pages(id).single()
            titled.filter = 2
            store.edit(titled, true)
            id
        }
        Store(app).use { reopened ->
            val page = reopened.pages(document).single()
            assertEquals("Receipts March", page.title)
            assertEquals(2, page.filter)
            reopened.titlePage(page.id, " ")
            assertEquals("", reopened.pages(document).single().title)
        }
    }

    @Test
    fun theDocumentListStillReadsOnceTitledPagesExist() {
        // pages.title made the list query's unqualified "title" ambiguous: the list failed to load
        val app = RuntimeEnvironment.getApplication()
        Store(app).use { store ->
            val id = store.append(0, "Bills", listOf("bills.jpg"))
            store.titlePage(store.pages(id).single().id, "March")
            val listed = store.docs("").single { it.id == id }
            assertEquals("Bills", listed.title)
            assertEquals(1, listed.count)
            assertEquals(id, store.docs("bill").single { it.id == id }.id)
        }
    }
}
