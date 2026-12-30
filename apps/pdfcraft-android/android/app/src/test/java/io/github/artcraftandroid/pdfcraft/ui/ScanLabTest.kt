package io.github.artcraftandroid.pdfcraft.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.artcraftandroid.pdfcraft.scanner.StoredNames

/** The scanner's testing options (#288) as the scanner reads them (#877). */
class ScanLabTest {
    @Test
    fun bookPrintAvoidanceRequiresOptIn() {
        assertFalse(ScanLab.decode("gutter=1").bookAvoidPrint)
        val on = ScanLab(bookAvoidPrint = true)
        assertEquals(on, ScanLab.decode(on.encode()))
        assertTrue(on.json().getBoolean("book_avoid_print"))
    }

    @Test
    fun bookEdgeDraggingDefaultsOnForSavedSettings() {
        assertTrue(ScanLab.decode("book_turn_auto=0").bookEdgeDrag)
        val off = ScanLab(bookEdgeDrag = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("book_edge_drag"))
    }

    @Test
    fun autoUsesTheVisibleBookOrientationUnlessDisabled() {
        assertTrue(ScanLab.decode("gutter=1").bookTurnAuto)
        val off = ScanLab(bookTurnAuto = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("book_turn_auto"))
    }

    @Test
    fun theDefaultsAreTheScannerAsMeantAndRoundTrip() {
        val d = ScanLab()
        assertFalse(d.keep)
        assertFalse(d.markupPatch)
        assertTrue(d.removeFingers && d.bookGutter && d.captureCard && d.modelCameraBounds && d.editFromViewer && d.sheetCheck)
        assertEquals(d, ScanLab.decode(null))
        assertEquals(d, ScanLab.decode("nonsense"))
        val changed = ScanLab(keep = true, removeFingers = false, editFromViewer = false, sheetCheck = false, markupPatch = true)
        assertEquals(changed, ScanLab.decode(changed.encode()))
    }

    @Test
    fun bookModeAsksThePageReadyNetworksUnlessSwitchedOff() {
        // #1113: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().bookReadyNet)
        assertTrue(ScanLab.decode("keep=1;gutter=0").bookReadyNet)
        val off = ScanLab(bookReadyNet = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("book_ready_net"))
    }

    @Test
    fun quickImportCanBeDisabledIndependentlyOfWhereEnhanceGoes() {
        assertTrue(ScanLab.decode("shared_to_document=0").quickPhotoScan)
        val off = ScanLab(quickPhotoScan = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("quick_photo_scan"))
        assertTrue(off.sharedToDocument)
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
    fun proScanFinishIsOnUnlessSwitchedOff() {
        // #1041: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().proScanCrisp)
        assertTrue(ScanLab.decode("keep=1").proScanCrisp)
        val off = ScanLab(proScanCrisp = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("pro_scan_finish"))
    }

    @Test
    fun smallSheetsAreOptInAndIndependentOfTheFasterPasses() {
        val old = ScanLab.decode("fit_still_edges=1;fast_still_edges=1")
        assertFalse(old.smallSheets)
        val enabled = ScanLab(smallSheets = true)
        assertEquals(enabled, ScanLab.decode(enabled.encode()))
        assertTrue(enabled.json().getBoolean("small_sheets"))
        assertFalse(enabled.fastStillEdges)
    }

    @Test
    fun stillEdgeFitDefaultsOnAndIsIndependentOfTheSecondFinder() {
        assertTrue(ScanLab.decode("second_finder=0").fitStillEdges)
        val off = ScanLab(fitStillEdges = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("fit_still_edges"))
        assertTrue(off.json().getBoolean("second_finder"))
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
    fun proScanSharpIsOnUnlessSwitchedOff() {
        // #1052: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().proScanSharp)
        assertTrue(ScanLab.decode("keep=1;pro_scan_finish=1").proScanSharp)
        val off = ScanLab(proScanSharp = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("pro_scan_sharp"))
    }

    @Test
    fun proScanShadowGreyIsOnUnlessSwitchedOff() {
        // #1054: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().proScanShadowGrey)
        assertTrue(ScanLab.decode("keep=1;pro_scan_finish=1;pro_scan_sharp=1").proScanShadowGrey)
        val off = ScanLab(proScanShadowGrey = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("pro_scan_shadow_grey"))
    }

    @Test
    fun proScanKeepsPrintedFillsAndTakesFlashGlareUnlessSwitchedOff() {
        // #1112: both on by default; text saved before the options existed reads as on
        assertTrue(ScanLab().proScanFills && ScanLab().proScanGlare)
        val old = ScanLab.decode("keep=1;pro_scan_finish=1;pro_scan_shadow_grey=1")
        assertTrue(old.proScanFills && old.proScanGlare)
        for (off in listOf(ScanLab(proScanFills = false), ScanLab(proScanGlare = false))) {
            assertEquals(off, ScanLab.decode(off.encode()))
        }
        assertFalse(ScanLab(proScanFills = false).json().getBoolean("pro_scan_fills"))
        assertFalse(ScanLab(proScanGlare = false).json().getBoolean("pro_scan_glare"))
    }

    @Test
    fun filtersOfferRemoveWatermarkUnlessSwitchedOff() {
        // #1043: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().removeWatermark)
        assertTrue(ScanLab.decode("keep=1").removeWatermark)
        val off = ScanLab(removeWatermark = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("remove_watermark"))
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
        assertEquals(ScanLab(keep = true, removeFingers = false, bookGutter = false, editFromViewer = false, sheetCheck = false), old)
        assertEquals("keep", old.diag().first().first)
        assertTrue(old.json().getBoolean("keep"))
    }

    @Test
    fun optionsSavedUnderTheirOldKeysAreStillRead() {
        val old = ScanLab.decode(StoredNames.OLD_OPTION_KEYS.joinToString(";") { it[0] + "=0" })
        assertEquals(ScanLab(removeWatermark = false, proScanCrisp = false, proScanSharp = false, proScanShadowGrey = false), old)
        // a key saved under its new name wins over the old one
        assertTrue(ScanLab.decode(StoredNames.OLD_OPTION_KEYS[2][0] + "=0;" + StoredNames.OLD_OPTION_KEYS[2][1] + "=1").proScanSharp)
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

    @Test
    fun photosOpenTheGalleryUnlessSwitchedOff() {
        // #1073: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().galleryPicker)
        assertTrue(ScanLab.decode("keep=1").galleryPicker)
        val off = ScanLab(galleryPicker = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("gallery_picker"))
    }

    @Test
    fun reducedPassesAreOffForExistingAndFreshInstalls() {
        assertFalse(ScanLab().fastStillEdges)
        val old = ScanLab.decode("second_finder=1;fit_still_edges=1")
        assertFalse(old.fastStillEdges)
        val fast = old.copy(fastStillEdges = true)
        assertEquals(fast, ScanLab.decode(fast.encode()))
        assertTrue(fast.json().getBoolean("fast_still_edges"))
    }

    @Test
    fun shadowColourNoiseReductionIsOptInAndSurvivesARoundTrip() {
        val saved = ScanLab.decode("shadows_soft_white=1;fit_still_edges=1")
        assertFalse(saved.shadowsSpeckles)
        val option = saved.copy(shadowsSpeckles = true)
        assertEquals(option, ScanLab.decode(option.encode()))
        assertTrue(option.json().getBoolean("shadows_speckles"))
    }

    @Test
    fun removeShadowsKeepsASofterWhiteWhereLitUnlessSwitchedOff() {
        // #1114: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().shadowsSoftWhite)
        assertTrue(ScanLab.decode("keep=1;gallery_picker=0").shadowsSoftWhite)
        val off = ScanLab(shadowsSoftWhite = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("shadows_soft_white"))
    }

    @Test
    fun theGridRemakesOldTilesUnlessSwitchedOff() {
        // #1123: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().gridRemake)
        assertTrue(ScanLab.decode("keep=1;grid_move=0").gridRemake)
        val off = ScanLab(gridRemake = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("grid_remake"))
    }

    @Test
    fun gridTilesShowTheirLookFromASmallCopyUnlessSwitchedOff() {
        // #1207: on by default; text saved before the option existed reads as on
        assertTrue(ScanLab().gridLookDraft)
        assertTrue(ScanLab.decode("keep=1;grid_remake=0").gridLookDraft)
        val off = ScanLab(gridLookDraft = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("grid_look_draft"))
    }

    @Test
    fun theImportScreenAndOneReadAreOnUnlessSwitchedOff() {
        // #1207: on by default; text saved before the options existed reads as on
        assertTrue(ScanLab().importScreenAll)
        assertTrue(ScanLab().importReadOnce)
        assertTrue(ScanLab.decode("keep=1;grid_look_draft=0").importScreenAll)
        val off = ScanLab(importScreenAll = false, importReadOnce = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("import_screen_all"))
        assertFalse(off.json().getBoolean("import_read_once"))
    }

    @Test
    fun severalImportedPagesOpenTheGridFirstUnlessSwitchedOff() {
        assertTrue(ScanLab().importGridFirst)
        assertTrue(ScanLab.decode("keep=1;import_read_once=0").importGridFirst)
        val off = ScanLab(importGridFirst = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("import_grid_first"))
    }

    @Test
    fun cameraFramesAreReadOffTheScreenThreadUnlessSwitchedOff() {
        assertTrue(ScanLab().cameraFramesOffUi)
        assertTrue(ScanLab.decode("keep=1;import_grid_first=0").cameraFramesOffUi)
        val off = ScanLab(cameraFramesOffUi = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("camera_frames_off_ui"))
    }

    @Test
    fun theCamerasLiveCaptureFixesAreOnUnlessSwitchedOff() {
        val on = ScanLab()
        assertTrue(on.cameraSteadyShot && on.cameraFocusRelease && on.cameraSharpPreview && on.cameraOutlineOnView && on.cameraAutoOnce)
        assertEquals(on, ScanLab.decode("camera_frames_off_ui=1"))
        for (off in listOf(
            ScanLab(cameraSteadyShot = false) to "camera_steady_shot",
            ScanLab(cameraFocusRelease = false) to "camera_focus_release",
            ScanLab(cameraSharpPreview = false) to "camera_sharp_preview",
            ScanLab(cameraOutlineOnView = false) to "camera_outline_on_view",
            ScanLab(cameraAutoOnce = false) to "camera_auto_once",
        )) {
            assertEquals(off.first, ScanLab.decode(off.first.encode()))
            assertFalse(off.first.json().getBoolean(off.second))
        }
    }

    @Test
    fun theProScanTrimIsStraightenedSharpUnlessSwitchedOff() {
        assertTrue(ScanLab().sharpTrim)
        val off = ScanLab(sharpTrim = false)
        assertEquals(off, ScanLab.decode(off.encode()))
        assertFalse(off.json().getBoolean("sharp_trim"))
        assertTrue(ScanLab().masterQuality75)
        val low = ScanLab(masterQuality75 = false)
        assertEquals(low, ScanLab.decode(low.encode()))
        assertFalse(low.json().getBoolean("master_q75"))
    }
}
