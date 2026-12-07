package io.github.artcraftandroid.pdfcraft.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scanner's testing options (#288) as the scanner reads them (#877). */
class ScanLabTest {
    @Test
    fun theDefaultsAreTheScannerAsMeantAndRoundTrip() {
        val d = ScanLab()
        assertFalse(d.keep)
        assertFalse(d.markupPatch)
        assertTrue(d.removeFingers && d.bookGutter && d.lineFlatten && d.captureCard && d.modelCameraBounds && d.useImportedScanPack && d.editFromViewer && d.sheetCheck)
        assertEquals(d, ScanLab.decode(null))
        assertEquals(d, ScanLab.decode("nonsense"))
        val changed = ScanLab(keep = true, removeFingers = false, editFromViewer = false, sheetCheck = false, markupPatch = true)
        assertEquals(changed, ScanLab.decode(changed.encode()))
    }

    @Test
    fun sharedPicturesGoStraightToTheDocumentUnlessSwitchedOff() {
        // #1042: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().sharedToDocument)
        assertTrue(ScanLab.decode("keep=1").sharedToDocument)
        val off = ScanLab(sharedToDocument = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("shared_to_document"))
    }

    @Test
    fun magicProFinishIsOnUnlessSwitchedOff() {
        // #1041: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().magicProCrisp)
        assertTrue(ScanLab.decode("keep=1").magicProCrisp)
        val off = ScanLab(magicProCrisp = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("magic_pro_finish"))
    }

    @Test
    fun theSecondFinderIsOnUnlessSwitchedOff() {
        assertTrue(ScanLab().secondFinder)
        assertTrue(ScanLab.decode("keep=1;sheet_check=0").secondFinder)
        val off = ScanLab(secondFinder = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("second_finder"))
    }

    @Test
    fun magicProSharpIsOnUnlessSwitchedOff() {
        // #1052: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().magicProSharp)
        assertTrue(ScanLab.decode("keep=1;magic_pro_finish=1").magicProSharp)
        val off = ScanLab(magicProSharp = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("magic_pro_sharp"))
    }

    @Test
    fun magicProShadowGreyIsOnUnlessSwitchedOff() {
        // #1054: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().magicProShadowGrey)
        assertTrue(ScanLab.decode("keep=1;magic_pro_finish=1;magic_pro_sharp=1").magicProShadowGrey)
        val off = ScanLab(magicProShadowGrey = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("magic_pro_shadow_grey"))
    }

    @Test
    fun filtersOfferNoWatermarkUnlessSwitchedOff() {
        // #1043: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().noWatermark)
        assertTrue(ScanLab.decode("keep=1").noWatermark)
        val off = ScanLab(noWatermark = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("no_watermark"))
    }

    @Test
    fun theEditorOffersPageTitleUnlessSwitchedOff() {
        // #1043: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().pageTitle)
        assertTrue(ScanLab.decode("keep=1").pageTitle)
        val off = ScanLab(pageTitle = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("page_title"))
    }

    @Test
    fun theEditorShowsTabsUnlessSwitchedOff() {
        // #1043: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().editorTabs)
        assertTrue(ScanLab.decode("keep=1").editorTabs)
        val off = ScanLab(editorTabs = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("editor_tabs"))
    }

    @Test
    fun theEditorOffersEditTextUnlessSwitchedOff() {
        // #1043: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().editText)
        assertTrue(ScanLab.decode("keep=1").editText)
        val off = ScanLab(editText = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("edit_text"))
    }

    @Test
    fun markupOffersWatermarkUnlessSwitchedOff() {
        // #1043: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().markupWatermark)
        assertTrue(ScanLab.decode("keep=1").markupWatermark)
        val off = ScanLab(markupWatermark = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("markup_watermark"))
    }

    @Test
    fun textSavedBeforeTheOldScannerWentIsStillRead() {
        // keys the Compose scanner's options used are skipped; the ones still read keep their names
        val old = ScanLab.decode("keep=1;finder=lines;steps=0;fingers=0;gutter=0;line_flatten=0;edit_viewer=0;sheet_check=0;use_imported_scan_pack=0")
        assertEquals(ScanLab(keep = true, removeFingers = false, bookGutter = false, lineFlatten = false, editFromViewer = false, sheetCheck = false, useImportedScanPack = false), old)
        assertEquals("keep", old.diag().first().first)
        assertTrue(old.json().getBoolean("keep"))
    }

    @Test
    fun theGridOffersDraggingAPageUnlessSwitchedOff() {
        // #1057: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().gridMove)
        assertTrue(ScanLab.decode("keep=1").gridMove)
        val off = ScanLab(gridMove = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("grid_move"))
    }

    @Test
    fun scannerScreensMoveUnlessSwitchedOff() {
        // #1061: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().screenMotion)
        assertTrue(ScanLab.decode("keep=1").screenMotion)
        val off = ScanLab(screenMotion = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("screen_motion"))
    }
}
