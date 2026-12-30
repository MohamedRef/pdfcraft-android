package io.github.artcraftandroid.pdfcraft.scanner

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the scanner's error box says (#1334): never English alone, or a class name, in another language. */
class ScanNoticeTest {
    private val generic = "حدث خطأ ما."

    @Test
    fun aMessageWrittenForThePersonIsShownAsItIs() {
        assertEquals("لا توجد صفحات", ScanNotice.words(ScanNotice("لا توجد صفحات"), false, null, generic))
    }

    @Test
    fun anEnglishReasonFollowsASentenceInTheAppsLanguage() {
        val e = IOException("Could not write image")
        assertEquals("$generic\nCould not write image", ScanNotice.words(e, false, null, generic))
        assertEquals("Could not write image", ScanNotice.words(e, true, null, "Something went wrong."))
    }

    @Test
    fun aFailureWithNoReasonNeverShowsItsClassName() {
        assertEquals(generic, ScanNotice.words(NullPointerException(), false, null, generic))
        assertEquals("Something went wrong.", ScanNotice.words(OutOfMemoryError(), true, null, "Something went wrong."))
    }

    @Test
    fun aFullPhoneIsSaidSo() {
        assertEquals("لا توجد مساحة", ScanNotice.words(IOException("write failed: ENOSPC"), false, "لا توجد مساحة", generic))
    }
}
