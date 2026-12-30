package io.github.artcraftandroid.pdfcraft.ui

import org.json.JSONObject
import io.github.artcraftandroid.pdfcraft.scanner.StoredNames

/**
 * The scanner's testing options (#288), under Settings, About, Diagnostics. Each scanner feature
 * can be switched off or swapped for what it replaced, so a page that comes out wrong on a real
 * phone can be pinned on one of them, and the scans can be kept to be looked at afterwards.
 * The defaults are the scanner as it is meant to be used. Since the Compose scanner went (#877)
 * only the options the scanner (io.github.artcraftandroid.pdfcraft.scanner) reads are left; the saved text keeps its keys.
 */
internal data class ScanLab(
    /** Keep each scan's photos, corners, settings and results on the device (see [ScanTestStore]). */
    val keep: Boolean = false,
    /** Paper over fingers holding the page; off, the page keeps them, as before. */
    val removeFingers: Boolean = true,
    /** In book mode, cut a spread along the gutter found in the photo (#303); off cuts every spread at its centre line. */
    val bookGutter: Boolean = true,
    /** In book mode, the app's own page-ready networks say when a turned page lies ready (#1113). Off: the stillness rule, 0.6 s without movement, as before them. */
    val bookReadyNet: Boolean = true,
    /** Show a small rectified, filtered capture over the camera before sending it to the tray. */
    val captureCard: Boolean = true,
    val modelCameraBounds: Boolean = true,
    /** Edit as scan in the viewer (#513, #877): a PDF's page edited again in the scanner. Off: the viewer offers nothing. */
    val editFromViewer: Boolean = true,
    /** Outlines whose four corners land on different sheets of a pile are refused. Off: each corner's surest place, as before. */
    val sheetCheck: Boolean = true,
    /** A still photo whose page the first page finder misses or is unsure of is shown to a second one (#1055). Off: the first finder only, as before. */
    val secondFinder: Boolean = true,
    /** Refine supported edges in still photos. Searching for smaller sheets also requires the second finder. */
    val fitStillEdges: Boolean = true,
    /** Stop after matching still-photo outlines or skip redundant views. */
    val fastStillEdges: Boolean = false,
    /** Look for small coloured documents only when importing photos. */
    val smallSheets: Boolean = false,
    /** Markup's eraser offers "Continue lines and patterns" (#506), the patch fill. Off until judged on real pages. */
    val markupPatch: Boolean = false,
    /** The filter strip offers Remove Watermark (#1043). Off: hidden, except on a page that already uses it. */
    val removeWatermark: Boolean = true,
    /** Show progress while importing photos and open a single detected page in Enhance. */
    val quickPhotoScan: Boolean = true,
    /** A picture shared from another app goes from Enhance straight to the document (#1042). Off: the page review screen first, as before. */
    val sharedToDocument: Boolean = true,
    /** Markup offers Watermark (#1043): see-through words across the page. Off: the tool is hidden; watermarks already made stay. */
    val markupWatermark: Boolean = true,
    /** Pro Scan ends with white paper and darker print (#1041). Off: Pro Scan as it was. */
    val proScanCrisp: Boolean = true,
    /** Pro Scan's finish sharpens text edges first (#1052). Off: the finish reads each pixel alone, as before. */
    val proScanSharp: Boolean = true,
    /** The portable Pro Scan greys the colour noise that shadowed paper gets from the paper division (#1054). Off: as before. */
    val proScanShadowGrey: Boolean = true,
    /** Pro Scan's light step keeps printed grey fills out of the light, as pictures (#1112). Off: lifted with the light, as before. */
    val proScanFills: Boolean = true,
    /** Pro Scan's light step takes a flash's glare away (#1112). Off: the light's gain alone darkens a flash spot, as before. */
    val proScanGlare: Boolean = true,
    /** The page editor offers Page Title (#1043): a page's own title, on its tile and as the PDF's bookmark. Off: hidden; titles already set stay. */
    val pageTitle: Boolean = true,
    /** Offer Searchable PDFs, and put text already read into saved PDFs (#1220). */
    val textLayer: Boolean = true,
    /** The page editor's tools in tabs Images / Markup / Page (#1043). Off: every tool in one row, as before. */
    val editorTabs: Boolean = true,
    /** The page editor offers Edit Text (#1043): a recognized line changed on the page itself. Off: hidden, and lines change only as text. */
    val editText: Boolean = true,
    /** The document grid: a second long press on the one selected page lifts it to drag to a new place (#1057). Off: long press only selects. */
    val gridMove: Boolean = true,
    /** The scanner's screens move from one to the next: in, back, page to page (#1061). Off: they swap at once, as before. */
    val screenMotion: Boolean = true,
    /** Photos opens the phone's photo picker or gallery (#1073). Off: the file manager, as before. */
    val galleryPicker: Boolean = true,
    /** The page editor's page follows the finger while swiping and the next one slides in (#1208). Off: the page changes at once when the swipe ends. Forward follows the layout direction either way. */
    val pageDrag: Boolean = true,
    /** Remove Shadows makes paper white from 90 % of its level where the page was lit, 75 % in a deep shadow (#1114). Off: 75 % all over, as before. */
    val shadowsSoftWhite: Boolean = true,
    /** Reduce isolated colour noise only in strongly lifted shadow pixels. */
    val shadowsSpeckles: Boolean = false,
    /** Leave apparent printed graphics and long margins alone when removing fingers. */
    val fingerPrintGuard: Boolean = true,
    /** The document grid makes again, in order, every page whose tile is not its latest result each time it opens (#1123). Off: only tiles on screen, as they are drawn. */
    val gridRemake: Boolean = true,
    /** Pages of a PDF imported into the scanner come in as they are: no crop, no turn, Original look (#1206). Off: each page goes through the photo path (edges, upright, default look), as before. */
    val pdfPagesAsIs: Boolean = true,
    /** The document grid shows each page's look at once, made from a small copy, until the full page is made (#1207). Off: the straightened photo without its look, as before. */
    val gridLookDraft: Boolean = true,
    /** Every import shows its pages as they are read, with a count and Cancel: Import files, the camera's Import, Add pages (#1207). Off: only Photos and Share, the others a "Adding pages" dialog, as before. */
    val importScreenAll: Boolean = true,
    /** An imported photo is read once for its edges and its upright check (#1207). Off: read twice, as before. */
    val importReadOnce: Boolean = true,
    /** Several imported pages open the grid as soon as they are copied, and each page's edges are found after, page 1 first (#1207). Off: the grid opens once every page's edges are found, as before. */
    val importGridFirst: Boolean = true,
    /** The camera's preview frames (the live outline, and since #1212 Book mode and the live filter) are read from the camera's output on its own worker, not by copying the preview on the screen thread (#1207). Off: the preview copied on the screen thread, as before. */
    val cameraFramesOffUi: Boolean = true,
    /** Offer pages an earlier camera session never saved (#1221). */
    val batchRecovery: Boolean = true,
    /** The camera's shot waits for focus (and, with Flash Auto, the flash metering), keeps a tapped focus and asks for optical stabilisation (#1212). Off: the shot is taken at once, as before. */
    val cameraSteadyShot: Boolean = true,
    /** A tapped focus goes back to continuous autofocus after five seconds (#1212). Off: it stays until the camera reopens, as before. */
    val cameraFocusRelease: Boolean = true,
    /** The viewfinder streams at up to 1080p-class instead of about 1.2 MP (#1212). Off: about 1.2 MP, as before. */
    val cameraSharpPreview: Boolean = true,
    /** The live outline is drawn where the preview shows the page, through the preview's crop (#1212). Off: drawn over the whole camera picture squeezed into the view, as before. */
    val cameraOutlineOnView: Boolean = true,
    /** In a batch, Auto capture takes a page once and waits for it to leave or change (#1332). Off: again every few seconds, as before. */
    val cameraAutoOnce: Boolean = true,
    /** The Pro Scan page is straightened with bicubic sampling where magnified (to 3000 px), so text edges stay steeper. Off: bilinear, as before. */
    val sharpTrim: Boolean = true,
    /** The Pro Scan master, which is also the PDF's page image, is saved at JPEG quality 75 instead of 60 (70 at 2 MP or less). Off: 60, as before. */
    val masterQuality75: Boolean = true,
    /** In Book, tapping Auto after rotation finds the split in the displayed orientation. */
    val bookTurnAuto: Boolean = true,
    /** Select the closest matching book handle and allow it to slide along the photo edge. */
    val bookEdgeDrag: Boolean = true,
    /** When reviewing two pages, prefer a clear binding over a cut through print. */
    val bookAvoidPrint: Boolean = false,
) {
    /** The options as diagnostics fields: short lowercase words, booleans and numbers only. */
    fun diag(): Array<Pair<String, Any?>> = arrayOf(
        "keep" to keep, "remove_fingers" to removeFingers, "book_gutter" to bookGutter,
        "book_ready_net" to bookReadyNet, "book_turn_auto" to bookTurnAuto,
        "book_edge_drag" to bookEdgeDrag, "book_avoid_print" to bookAvoidPrint,
        "capture_card" to captureCard, "model_camera_bounds" to modelCameraBounds,
        "edit_from_viewer" to editFromViewer, "sheet_check" to sheetCheck, "second_finder" to secondFinder,
        "fit_still_edges" to fitStillEdges, "fast_still_edges" to fastStillEdges,
        "small_sheets" to smallSheets, "markup_patch" to markupPatch,
        "remove_watermark" to removeWatermark,
        "quick_photo_scan" to quickPhotoScan,
        "shared_to_document" to sharedToDocument, "pro_scan_finish" to proScanCrisp,
        "pro_scan_sharp" to proScanSharp,
        "pro_scan_shadow_grey" to proScanShadowGrey,
        "pro_scan_fills" to proScanFills, "pro_scan_glare" to proScanGlare,
        "page_title" to pageTitle, "text_layer" to textLayer,
        "editor_tabs" to editorTabs, "edit_text" to editText,
        "markup_watermark" to markupWatermark,
        "grid_move" to gridMove,
        "screen_motion" to screenMotion,
        "gallery_picker" to galleryPicker, "page_drag" to pageDrag,
        "shadows_soft_white" to shadowsSoftWhite,
        "shadows_speckles" to shadowsSpeckles,
        "finger_print_guard" to fingerPrintGuard,
        "grid_remake" to gridRemake,
        "pdf_pages_as_is" to pdfPagesAsIs,
        "grid_look_draft" to gridLookDraft,
        "import_screen_all" to importScreenAll, "import_read_once" to importReadOnce,
        "import_grid_first" to importGridFirst, "camera_frames_off_ui" to cameraFramesOffUi,
        "batch_recovery" to batchRecovery, "camera_steady_shot" to cameraSteadyShot, "camera_focus_release" to cameraFocusRelease,
        "camera_sharp_preview" to cameraSharpPreview, "camera_outline_on_view" to cameraOutlineOnView,
        "camera_auto_once" to cameraAutoOnce,
        "sharp_trim" to sharpTrim, "master_q75" to masterQuality75,
    )

    /** The options as JSON, for a kept scan. */
    fun json(): JSONObject = JSONObject().apply { for ((k, v) in diag()) put(k, v) }

    /** One line of text for the app's preferences. */
    fun encode(): String = listOf(
        "keep" to keep, "fingers" to removeFingers, "gutter" to bookGutter,
        "book_ready_net" to bookReadyNet, "book_turn_auto" to bookTurnAuto,
        "book_edge_drag" to bookEdgeDrag, "book_avoid_print" to bookAvoidPrint,
        "capture_card" to captureCard, "model_camera_bounds" to modelCameraBounds,
        "edit_viewer" to editFromViewer, "sheet_check" to sheetCheck, "second_finder" to secondFinder,
        "fit_still_edges" to fitStillEdges, "fast_still_edges" to fastStillEdges,
        "small_sheets" to smallSheets, "markup_patch" to markupPatch,
        "remove_watermark" to removeWatermark,
        "quick_photo_scan" to quickPhotoScan,
        "shared_to_document" to sharedToDocument, "pro_scan_finish" to proScanCrisp,
        "pro_scan_sharp" to proScanSharp,
        "pro_scan_shadow_grey" to proScanShadowGrey,
        "pro_scan_fills" to proScanFills, "pro_scan_glare" to proScanGlare,
        "page_title" to pageTitle, "text_layer" to textLayer,
        "editor_tabs" to editorTabs, "edit_text" to editText,
        "markup_watermark" to markupWatermark,
        "grid_move" to gridMove,
        "screen_motion" to screenMotion,
        "gallery_picker" to galleryPicker, "page_drag" to pageDrag,
        "shadows_soft_white" to shadowsSoftWhite,
        "shadows_speckles" to shadowsSpeckles,
        "finger_print_guard" to fingerPrintGuard,
        "grid_remake" to gridRemake,
        "pdf_pages_as_is" to pdfPagesAsIs,
        "grid_look_draft" to gridLookDraft,
        "import_screen_all" to importScreenAll, "import_read_once" to importReadOnce,
        "import_grid_first" to importGridFirst, "camera_frames_off_ui" to cameraFramesOffUi,
        "batch_recovery" to batchRecovery, "camera_steady_shot" to cameraSteadyShot, "camera_focus_release" to cameraFocusRelease,
        "camera_sharp_preview" to cameraSharpPreview, "camera_outline_on_view" to cameraOutlineOnView,
        "camera_auto_once" to cameraAutoOnce,
        "sharp_trim" to sharpTrim, "master_q75" to masterQuality75,
    ).joinToString(";") { (k, v) -> "$k=${if (v) "1" else "0"}" }

    companion object {
        /** The options in [text]; anything missing or not understood is the default. */
        fun decode(text: String?): ScanLab {
            val read = text.orEmpty().split(';').mapNotNull { part -> part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            // options saved before their keys were renamed
            val values = read + StoredNames.OLD_OPTION_KEYS.mapNotNull { (old, now) -> read[old]?.takeIf { now !in read }?.let { now to it } }
            val default = ScanLab()
            fun on(key: String, otherwise: Boolean) = when (values[key]) {
                "1" -> true
                "0" -> false
                else -> otherwise
            }
            return ScanLab(
                keep = on("keep", default.keep),
                removeFingers = on("fingers", default.removeFingers),
                bookGutter = on("gutter", default.bookGutter),
                bookTurnAuto = on("book_turn_auto", default.bookTurnAuto),
                bookEdgeDrag = on("book_edge_drag", default.bookEdgeDrag),
                bookAvoidPrint = on("book_avoid_print", default.bookAvoidPrint),
                bookReadyNet = on("book_ready_net", default.bookReadyNet),
                captureCard = on("capture_card", default.captureCard),
                modelCameraBounds = on("model_camera_bounds", default.modelCameraBounds),
                editFromViewer = on("edit_viewer", default.editFromViewer),
                sheetCheck = on("sheet_check", default.sheetCheck),
                secondFinder = on("second_finder", default.secondFinder),
                fitStillEdges = on("fit_still_edges", default.fitStillEdges),
                fastStillEdges = on("fast_still_edges", default.fastStillEdges),
                smallSheets = on("small_sheets", default.smallSheets),
                markupPatch = on("markup_patch", default.markupPatch),
                removeWatermark = on("remove_watermark", default.removeWatermark),
                markupWatermark = on("markup_watermark", default.markupWatermark),
                quickPhotoScan = on("quick_photo_scan", default.quickPhotoScan),
                sharedToDocument = on("shared_to_document", default.sharedToDocument),
                proScanCrisp = on("pro_scan_finish", default.proScanCrisp),
                proScanSharp = on("pro_scan_sharp", default.proScanSharp),
                proScanShadowGrey = on("pro_scan_shadow_grey", default.proScanShadowGrey),
                proScanFills = on("pro_scan_fills", default.proScanFills),
                proScanGlare = on("pro_scan_glare", default.proScanGlare),
                pageTitle = on("page_title", default.pageTitle),
                textLayer = on("text_layer", default.textLayer),
                editorTabs = on("editor_tabs", default.editorTabs),
                editText = on("edit_text", default.editText),
                gridMove = on("grid_move", default.gridMove),
                screenMotion = on("screen_motion", default.screenMotion),
                galleryPicker = on("gallery_picker", default.galleryPicker),
                pageDrag = on("page_drag", default.pageDrag),
                shadowsSoftWhite = on("shadows_soft_white", default.shadowsSoftWhite),
                shadowsSpeckles = on("shadows_speckles", default.shadowsSpeckles),
                fingerPrintGuard = on("finger_print_guard", default.fingerPrintGuard),
                gridRemake = on("grid_remake", default.gridRemake),
                pdfPagesAsIs = on("pdf_pages_as_is", default.pdfPagesAsIs),
                gridLookDraft = on("grid_look_draft", default.gridLookDraft),
                importScreenAll = on("import_screen_all", default.importScreenAll),
                importReadOnce = on("import_read_once", default.importReadOnce),
                importGridFirst = on("import_grid_first", default.importGridFirst),
                cameraFramesOffUi = on("camera_frames_off_ui", default.cameraFramesOffUi),
                batchRecovery = on("batch_recovery", default.batchRecovery),
                cameraSteadyShot = on("camera_steady_shot", default.cameraSteadyShot),
                cameraFocusRelease = on("camera_focus_release", default.cameraFocusRelease),
                cameraSharpPreview = on("camera_sharp_preview", default.cameraSharpPreview),
                cameraOutlineOnView = on("camera_outline_on_view", default.cameraOutlineOnView),
                cameraAutoOnce = on("camera_auto_once", default.cameraAutoOnce),
                sharpTrim = on("sharp_trim", default.sharpTrim),
                masterQuality75 = on("master_q75", default.masterQuality75),
            )
        }
    }
}
