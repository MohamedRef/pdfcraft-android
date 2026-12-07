package io.github.artcraftandroid.pdfcraft.ui

import org.json.JSONObject

/**
 * The scanner's testing options (#288), under Settings, About, Diagnostics. Each scanner feature
 * can be switched off or swapped for what it replaced, so a page that comes out wrong on a real
 * phone can be pinned on one of them, and the scans can be kept to be looked at afterwards.
 * The defaults are the scanner as it is meant to be used. Since the Compose scanner went (#877)
 * only the options the scanner (org.folioscan.mobile) reads are left; the saved text keeps its keys.
 */
internal data class ScanLab(
    /** Keep each scan's photos, corners, settings and results on the device (see [ScanTestStore]). */
    val keep: Boolean = false,
    /** Paper over fingers holding the page; off, the page keeps them, as before. */
    val removeFingers: Boolean = true,
    /** In book mode, cut a spread along the gutter found in the photo (#303); off cuts every spread at its centre line. */
    val bookGutter: Boolean = true,
    /**
     * When a page is flattened and the network is not installed or its page was not straighter,
     * flatten it from its lines of text instead, and keep that only when it is straighter (#303,
     * part B). Off: such a page stays straightened by its corners, as before.
     */
    val lineFlatten: Boolean = true,
    /** Show a small rectified, filtered capture over the camera before sending it to the tray. */
    val captureCard: Boolean = true,
    val modelCameraBounds: Boolean = true,
    val useImportedScanPack: Boolean = true,
    /** Edit as scan in the viewer (#513, #877): a PDF's page edited again in the scanner. Off: the viewer offers nothing. */
    val editFromViewer: Boolean = true,
    /** Outlines whose four corners land on different sheets of a pile are refused. Off: each corner's surest place, as before. */
    val sheetCheck: Boolean = true,
    /** A still photo whose page the first page finder misses or is unsure of is shown to a second one (#1055). Off: the first finder only, as before. */
    val secondFinder: Boolean = true,
    /** Markup's eraser offers "Continue lines and patterns" (#506), the patch fill. Off until judged on real pages. */
    val markupPatch: Boolean = false,
    /** The filter strip offers No Watermark (#1043). Off: hidden, except on a page that already uses it. */
    val noWatermark: Boolean = true,
    /** A picture shared from another app goes from Enhance straight to the document (#1042). Off: the page review screen first, as before. */
    val sharedToDocument: Boolean = true,
    /** Markup offers Watermark (#1043): see-through words across the page. Off: the tool is hidden; watermarks already made stay. */
    val markupWatermark: Boolean = true,
    /** Magic Pro ends with white paper and darker print (#1041). Off: Magic Pro as it was. */
    val magicProCrisp: Boolean = true,
    /** Magic Pro's finish sharpens text edges first (#1052). Off: the finish reads each pixel alone, as before. */
    val magicProSharp: Boolean = true,
    /** The portable Magic Pro greys the colour noise that shadowed paper gets from the paper division (#1054). Off: as before. */
    val magicProShadowGrey: Boolean = true,
    /** The page editor offers Page Title (#1043): a page's own title, on its tile and as the PDF's bookmark. Off: hidden; titles already set stay. */
    val pageTitle: Boolean = true,
    /** The page editor's tools in tabs Images / Markup / Page (#1043). Off: every tool in one row, as before. */
    val editorTabs: Boolean = true,
    /** The page editor offers Edit Text (#1043): a recognized line changed on the page itself. Off: hidden, and lines change only as text. */
    val editText: Boolean = true,
    /** The document grid: a second long press on the one selected page lifts it to drag to a new place (#1057). Off: long press only selects. */
    val gridMove: Boolean = true,
    /** The scanner's screens move from one to the next: in, back, page to page (#1061). Off: they swap at once, as before. */
    val screenMotion: Boolean = true,
) {
    /** The options as diagnostics fields: short lowercase words, booleans and numbers only. */
    fun diag(): Array<Pair<String, Any?>> = arrayOf(
        "keep" to keep, "remove_fingers" to removeFingers, "book_gutter" to bookGutter, "line_flatten" to lineFlatten,
        "capture_card" to captureCard, "model_camera_bounds" to modelCameraBounds, "use_imported_scan_pack" to useImportedScanPack,
        "edit_from_viewer" to editFromViewer, "sheet_check" to sheetCheck, "second_finder" to secondFinder, "markup_patch" to markupPatch,
        "no_watermark" to noWatermark,
        "shared_to_document" to sharedToDocument, "magic_pro_finish" to magicProCrisp,
        "magic_pro_sharp" to magicProSharp,
        "magic_pro_shadow_grey" to magicProShadowGrey,
        "page_title" to pageTitle,
        "editor_tabs" to editorTabs, "edit_text" to editText,
        "markup_watermark" to markupWatermark,
        "grid_move" to gridMove,
        "screen_motion" to screenMotion,
    )

    /** The options as JSON, for a kept scan. */
    fun json(): JSONObject = JSONObject().apply { for ((k, v) in diag()) put(k, v) }

    /** One line of text for the app's preferences. */
    fun encode(): String = listOf(
        "keep" to keep, "fingers" to removeFingers, "gutter" to bookGutter, "line_flatten" to lineFlatten,
        "capture_card" to captureCard, "model_camera_bounds" to modelCameraBounds, "use_imported_scan_pack" to useImportedScanPack,
        "edit_viewer" to editFromViewer, "sheet_check" to sheetCheck, "second_finder" to secondFinder, "markup_patch" to markupPatch,
        "no_watermark" to noWatermark,
        "shared_to_document" to sharedToDocument, "magic_pro_finish" to magicProCrisp,
        "magic_pro_sharp" to magicProSharp,
        "magic_pro_shadow_grey" to magicProShadowGrey,
        "page_title" to pageTitle,
        "editor_tabs" to editorTabs, "edit_text" to editText,
        "markup_watermark" to markupWatermark,
        "grid_move" to gridMove,
        "screen_motion" to screenMotion,
    ).joinToString(";") { (k, v) -> "$k=${if (v) "1" else "0"}" }

    companion object {
        /** The options in [text]; anything missing or not understood is the default. */
        fun decode(text: String?): ScanLab {
            val values = text.orEmpty().split(';').mapNotNull { part -> part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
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
                lineFlatten = on("line_flatten", default.lineFlatten),
                captureCard = on("capture_card", default.captureCard),
                modelCameraBounds = on("model_camera_bounds", default.modelCameraBounds),
                useImportedScanPack = on("use_imported_scan_pack", default.useImportedScanPack),
                editFromViewer = on("edit_viewer", default.editFromViewer),
                sheetCheck = on("sheet_check", default.sheetCheck),
                secondFinder = on("second_finder", default.secondFinder),
                markupPatch = on("markup_patch", default.markupPatch),
                noWatermark = on("no_watermark", default.noWatermark),
                markupWatermark = on("markup_watermark", default.markupWatermark),
                sharedToDocument = on("shared_to_document", default.sharedToDocument),
                magicProCrisp = on("magic_pro_finish", default.magicProCrisp),
                magicProSharp = on("magic_pro_sharp", default.magicProSharp),
                magicProShadowGrey = on("magic_pro_shadow_grey", default.magicProShadowGrey),
                pageTitle = on("page_title", default.pageTitle),
                editorTabs = on("editor_tabs", default.editorTabs),
                editText = on("edit_text", default.editText),
                gridMove = on("grid_move", default.gridMove),
                screenMotion = on("screen_motion", default.screenMotion),
            )
        }
    }
}
