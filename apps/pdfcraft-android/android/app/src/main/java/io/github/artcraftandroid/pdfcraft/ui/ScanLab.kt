package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.core.ScanFindOptions
import io.github.artcraftandroid.pdfcraft.core.ScanFinder
import io.github.artcraftandroid.pdfcraft.ui.scan.scanTrimJson
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * The scanner's testing options (#288), under Settings, About, Diagnostics. Each scanner feature
 * can be switched off or swapped for what it replaced, so a page that comes out wrong on a real
 * phone can be pinned on one of them, and the scans can be kept to be looked at afterwards.
 * The defaults are the scanner as it is meant to be used.
 */
internal data class ScanLab(
    /** Keep each scan's photos, corners, settings and results on the device (see [ScanTestStore]). */
    val keep: Boolean = false,
    /** Which detector finds the page (#290). */
    val finder: ScanFinder = ScanFinder.AUTO,
    /** Move the corners found onto the paper's edges on the full-size photo (#291). */
    val refine: Boolean = true,
    /**
     * The second look (#290): when the network finds nothing, or an unsure page with at most two of
     * its sides on edges of the photo, the line detector is asked too, and its page is taken with
     * three sides on edges over nothing, or all four over an unsure page. Off: the network alone,
     * as before. On the owner's photos the line detector found the page the network missed on 2 of
     * 3 (2026-11-20), and on a pile the top sheet on 2 of the 4 photos it was asked for, three of
     * its corners on a third (2026-11-19).
     */
    val secondLook: Boolean = true,
    /** Work the page's proportions out from its perspective (#293), not its side lengths alone. */
    val perspective: Boolean = true,
    /** Match the page to a standard paper size when it is within 3 % of one (#293). */
    val snapPaper: Boolean = true,
    /**
     * A scan's pages share one paper size (#759): a page within 10 % of the paper most of the
     * scan's other sure pages were matched to takes it. Off: each page is matched on its own, as before.
     */
    val paperShared: Boolean = true,
    /**
     * A page is matched to ID card only when its outline is sure (#759): found at the detector's
     * sure mark or set by the person. Off: any card-shaped page is a card, as before.
     */
    val cardSure: Boolean = true,
    /** A strength (0–100) for every look in place of each look's own; null for the look's own. */
    val strength: Int? = null,
    /** Turn each page the right way up when the orientation classifier is sure which way that is (#339). */
    val upright: Boolean = true,
    /** How much the Clean scan filter sharpens print, 0–100; 0 for none (#299). */
    val sharpen: Int = 30,
    /** Whether the Clean scan filter smooths the grain of a page that has a lot of it (#299). */
    val denoise: Boolean = true,
    /** Whether the Clean scan filter draws a grainy page's paper white from a lower level (a photo taken in dim light, #466). */
    val grainWhite: Boolean = true,
    /** Show each page as it will be saved on the scan screen (#301); off shows the camera's photo, as before. */
    val preview: Boolean = true,
    /** Crop with the magnifier, side handles and snapping to the paper's edge (#292); off is the old four-handle screen. */
    val cropTools: Boolean = true,
    /**
     * In a scan of several pages, a page the orientation classifier was not sure of takes the turn
     * of its two neighbours when both are sure and agree (#339). Off saves each page by its own answer.
     */
    val settleTurns: Boolean = true,
    /**
     * Flatten every page with the network and keep the flattened page only when its lines of text
     * come out at least 10 % straighter (#302's automatic mode), with "Flattened · Undo"; a page
     * whose Flatten page the person set is left to that choice (#466). On by default since the
     * guard was checked on the owner's photos (#475, docs/ANDROID_SCAN_FLATTEN.md). Off: a page is
     * flattened only when the scan screen's switch asks for it.
     */
    val flattenAuto: Boolean = true,
    /**
     * Trim a thin strip of background left along a flattened page's edges (2 % of a side at most)
     * and draw the page again without it (#302). Off keeps the flattened page as the network gives it.
     */
    val flattenTrim: Boolean = true,
    /**
     * The flattening guard keeps a flattened page (the network's in the automatic mode, or one
     * flattened from its lines of text) only when at least 8 lines of text were followed on both
     * pages (#302). Off: the guard as before, which could decide on 3 or 4 lines.
     */
    val flattenLineFloor: Boolean = true,
    /**
     * Clean scan takes each page for a kind of document (receipt, whiteboard, book page, …) and
     * uses that kind's strength, sharpening and paper colour (#299). Off uses the filter's own
     * strength and the sharpening above, as before.
     */
    val presets: Boolean = true,
    /**
     * A document type also changes Clean scan's tone curve (#299): a receipt's faint print is
     * darkened (extra gamma), a whiteboard gets its S-curve and stronger marker colour. Off: a
     * type sets only strength, sharpening and paper colour.
     */
    val kindTone: Boolean = true,
    /** Photographs found on the page are sharpened as gently as the look's own objects (#299). Off: only those objects. */
    val photoSharpen: Boolean = true,
    /** Show what a document type suggests, Flatten page or Grayscale, as a chip to tap (#299). */
    val suggestions: Boolean = true,
    /**
     * A dark band down one long side makes Clean scan call a page a book page only when the band
     * runs the whole length of the side, stays narrow and fades toward the middle, as a gutter's
     * shadow does (#427). Off is the first rule, where a patch of shade or a strip of dark
     * surround along one side was enough.
     */
    val strictGutter: Boolean = true,
    /**
     * Clean scan counts a part of the page as a photograph only where little paper shows or the
     * part is smooth, so barcodes, ink stamps and soft print are not photographs (#427). Off is
     * the first rule, which read a label's barcode as a photograph and so the label as a
     * document with photographs.
     */
    val strictPhoto: Boolean = true,
    /**
     * A page is a Book page only with more than one curved side: the gutter's band, the two
     * opposite sides both curved, or a curved side in book mode (#442). One curved side (a sheet
     * held in the hand) only suggests flattening. Off is the first rule: any curved side.
     */
    val strictBook: Boolean = true,
    /**
     * A strength set on the page with the scan screen's slider counts as set by hand: the document
     * type's strength no longer replaces it, and the sharpening above scales the type's own
     * sharpening (#424). Off: the type's strength and sharpening replace them, as before.
     */
    val pageStrength: Boolean = true,
    /**
     * A page whose outline was not found, and which was not cropped, is the whole photo with the
     * table around the paper in it: Clean scan does not work its kind out from that and makes it
     * a Document at the look's own strength until it is cropped (#444). Off: its kind is worked
     * out from the whole photo, as before.
     */
    val unfoundDocument: Boolean = true,
    /**
     * Every page of the scan is made in the background as it joins (#465), shown in the pages
     * strip as it will be saved, and shown at once when it is opened; Apply to all carries the
     * document type and Flatten page too, and Save keeps the turn and document type each page
     * showed. Off: only the page on screen is made, as before.
     */
    val backgroundPages: Boolean = true,
    /**
     * Every page is made at full size in the background once its preview is ready, and kept until
     * the scan ends, so Save PDF, Share and Save to gallery wait only for pages not made yet (#504).
     * Off: Save makes every page at full size when it is pressed, as before.
     */
    val fullPagesAhead: Boolean = true,
    /**
     * Pages made ahead of Save stored at every size from one making (#528), so a size picked on
     * the sheet finds them ready and the sheet's estimate is the pages' own. Off: made ahead at the
     * remembered size only, and another size makes every page again, as before.
     */
    val sizesAhead: Boolean = true,
    /**
     * The scan screen's Back (the arrow and Android's Back) asks before it throws away a scan
     * with pages, and Delete asks before it removes a page (#456). Off: both act at once, as before.
     */
    val askDiscard: Boolean = true,
    /**
     * The automatic look (#466): Clean scan applies what a page's document type suggests instead
     * of offering it (a receipt becomes Grayscale, with "Grayscale · Undo"), and it comes first in
     * the looks strip. Off: suggestions are chips to tap and the strip is in its old order.
     */
    val autoLook: Boolean = true,
    /**
     * Remove fingers at the page's edge (#466): after Clean scan at strength 40 or more, fingers
     * holding the page are found on the look's own output and papered over, with "Finger removed ·
     * Undo". Off: the page keeps them, as before.
     */
    val removeFingers: Boolean = true,
    /** In book mode, cut a spread along the gutter found in the photo (#303); off cuts every spread at its centre line. */
    val bookGutter: Boolean = true,
    /**
     * When a page is flattened and the network is not installed or its page was not straighter,
     * flatten it from its lines of text instead, and keep that only when it is straighter (#303,
     * part B). Off: such a page stays straightened by its corners, as before.
     */
    val lineFlatten: Boolean = true,
    /**
     * The page saved at full size takes its preview's flattening decision (the grid it was
     * flattened by, or straightened by its corners) instead of running the network, its check and
     * the lines of text again (#549). Off: decided again at full size, as before.
     */
    val flattenReuse: Boolean = true,
    /**
     * With [flattenReuse]: the flattening decision of every page made in the scan is kept, not only
     * those of the last four previews, and a memory trim leaves them (#549). On the owner's phone,
     * 2026-11-20, a new look on 12 pages flattened 8 of them again, 0.4 to 1 s each. Off: only the
     * last four previews' decisions, as before.
     */
    val flattenKeepAll: Boolean = true,
    /**
     * In the automatic mode, a page whose four sides were found straight and whose lines of text
     * are already straight is left straightened by its corners, without the flattening network,
     * its check or the lines of text (#549). Off: every such page goes through flattening, as before.
     */
    val skipFlat: Boolean = true,
    /**
     * The background queue makes two pages at once on its own two threads (#549), instead of one
     * at a time on the screen's preview thread. Off: one at a time, as before.
     */
    val parallelPages: Boolean = true,
    /**
     * Save PDF and Share make the pages not made ahead two at once (#549), as the background
     * queue makes its previews. Off: one page after another, as before.
     */
    val parallelSave: Boolean = true,
    /**
     * Auto detect on the crop screen says when it finds nothing, and does not make a search that
     * already found nothing on the photo again: the next press tries the line detector (#443).
     * Off: every press makes the same search and nothing is said when it finds nothing, as before.
     */
    val cropDetectNote: Boolean = true,
    /** Show the source resolution of a small crop while the photo can still be retaken. */
    val cropResolutionHint: Boolean = true,
    /** Each page keeps its own look and strength (#301); off, choosing a look changes every page, as before. */
    val lookPerPage: Boolean = true,
    /** The looks strip shows each look as a small picture of the page (#301); off, the looks are words, as before. */
    val lookStrip: Boolean = true,
    /** Whiteboard is Auto's light steps with an S-curve and stronger colour (#301); off, it is Auto color at 85, as before. */
    val whiteboardLook: Boolean = true,
    /** A preview no longer wanted is stopped at its next stage (#301); off, it runs to the end and is dropped, as before. */
    val previewStop: Boolean = true,
    /**
     * The camera's mode row (One page, Many pages, Book), its bar of icons (light, auto-capture,
     * grid, more), zoom, and the same places for Import, the shutter and the last page (#457).
     * Off: the camera's bars as before, where every photo is added until Done.
     */
    val cameraBar: Boolean = true,
    val fillCameraPreview: Boolean = true,
    val quickCameraReview: Boolean = true,
    /** Show a small rectified, filtered capture over the camera before sending it to the tray. */
    val captureCard: Boolean = true,
    val modelCameraBounds: Boolean = true,
    val useImportedScanPack: Boolean = true,
    val scanWorkspace: Boolean = true,
    /**
     * The live outline tries the still search's turned looks (±30, ±60, ±90), one per frame, while
     * it finds nothing, and keeps the turn that found the page (#295). Off: every frame is looked at
     * as it is, as before.
     */
    val liveTurned: Boolean = true,
    /**
     * Auto-capture eased (#296): the live outline counts as steady from a confidence of 0.5 instead
     * of 0.6, and More light starts under a mean luma of 40 instead of 55. On the owner's phone,
     * 2026-11-20, auto-capture took none of 11 photos: the advice was never Ready. Off: as before.
     */
    val autoEased: Boolean = true,
    /**
     * The scanner's screens one job each (#455): Adjust borders straight after a photo in One page
     * mode and after an import of one photo (#458). Off: today's single scan screen, where the
     * borders are reached only from Crop.
     */
    val steps: Boolean = true,
    /**
     * Recent scans (#461): a saved scan keeps its photos and page settings so it can be opened
     * again and saved again (the last 10, with the switch in Settings ▸ Scanner on). Off: the
     * photos are deleted once the PDF is written, as before.
     */
    val recentScans: Boolean = true,
    /**
     * A saved scan edited from the viewer (#513): the PDF names its kept scan, a tap on one of its
     * pages shows the page with Edit, which opens it in the scan's screens, and Done replaces the
     * changed pages in the same PDF. Off: the viewer offers nothing, as before.
     */
    val editFromViewer: Boolean = true,
    /**
     * Adjust borders pulls a held corner or side onto the paper's edges while it is dragged (#514):
     * caught from [pullCatchDp], let go past [pullReleaseDp], a corner onto two edges' meeting point,
     * a corner at the photo's border sliding along it, and a shape that can't be a page said so.
     * Off: the snap happens only when the finger lifts, as before.
     */
    val snapWhileDragging: Boolean = true,
    /** The pull's catch distance in dp (#514), a testing value. */
    val pullCatchDp: Int = io.github.artcraftandroid.pdfcraft.ui.scan.PULL_CATCH_DP,
    /** The pull's release distance in dp (#514), a testing value; never below the catch distance. */
    val pullReleaseDp: Int = io.github.artcraftandroid.pdfcraft.ui.scan.PULL_RELEASE_DP,
    /**
     * The gentle snap (#773): the pull catches from [pullCatchDp] (12 dp) and lets go at
     * [pullReleaseDp] (20 dp), and a lift snaps only a handle the pull had on an edge; one pulled
     * free, or never caught, stays where the finger put it. Off: as before, 20 and 32 dp, and every
     * lift snaps. The owner found the snap too strong, and turned Snap off on 6 of 10 pages.
     */
    val gentleSnap: Boolean = true,
    /**
     * Borders and looks for several pages in one pass (#515): the document screen's selection has
     * Borders and Look, Borders goes through the chosen pages with a counter and a swipe, Look
     * gives the chosen pages the look picked, and an import of several photos offers the pass.
     * Off: the selection has Rotate, Save to gallery and Delete, as before.
     */
    val batchBorders: Boolean = true,
    /**
     * The document screen offers to check the pages whose page wasn't found or was found with a
     * confidence under the detector's sure mark, and whose borders nobody has looked at (#758).
     * Off: only an import of several photos offers a check, as before.
     */
    val checkUnsure: Boolean = true,
    /**
     * Every tool in reach (#516): Markup on Enhance's bar (Delete on the page's top bar), Markup
     * opening on the tool last used, Select on the document screen's top bar, Extract text and
     * Print in its ⋮ before Save PDF, and the last scans on Home. Off: the bars and menus as before.
     */
    val toolsInReach: Boolean = true,
    /**
     * Markup on a scanned page (#495): Enhance's More has Markup (erase, pen, highlighter, text)
     * and Clear markup, and a page's marks are drawn after its look. Off: the entry is hidden and
     * no page is drawn with marks, as before.
     */
    val markup: Boolean = true,
    /**
     * Each page stored as what is on it asks, at the size chosen at Save (#505): grey when it has no
     * colour, the resolution it needs, Huffman tables made for it, 1 bit for text alone at Small and
     * Smallest. Off: every page as before (quality 92 at full size), whatever the size chosen.
     */
    val autoEncode: Boolean = true,
    /** A size for every save in place of the person's choice at Save (#505): "best", "balanced", "small", "smallest"; null asks. */
    val size: String? = null,
    /**
     * Colours in Markup as in the viewer (#503): a "More colors" sheet with the viewer's palettes,
     * a custom colour and the recent colours; an eyedropper that reads the page; and Erase's
     * "Color" fill. Off: each tool has its few swatches and Erase paints the paper, as in #495.
     */
    val markupColours: Boolean = true,
    /**
     * Erase's "Follow the edges" fill (#503), while it is being judged: the colours at the brush's
     * edge carried inward, so a shaded band or the desk beside the page is continued instead of
     * becoming paper. Off: the fill is not offered (strokes already made with it stay as they are).
     */
    val markupEdge: Boolean = true,
    /**
     * Markup's ink (#520): the pen and highlighter drawn on the screen as the engine will draw
     * them, with every sample the pen sends, the engine asked to draw the page only for the eraser's
     * paper and edge fills, Undo at once, a ring showing the eraser's size, "Remove marks" taking
     * back one's own strokes, and fingers moving the page when the viewer's "Pen only" is on.
     * Off: the pen as in #495 and #503, the page drawn by the engine after every stroke.
     */
    val markupInk: Boolean = true,
    /** Double-tap or pinch the preview to look closer, with a sharper page once zoomed in (#301); off, the preview doesn't zoom. */
    val previewZoom: Boolean = true,
    /**
     * Clean scan and Whiteboard keep the page's light estimate with its straightened preview page,
     * so a strength or paper change only redraws the tone (#446). The page looks the same either
     * way; off, the light is estimated again for every change, as before.
     */
    val lookReuse: Boolean = true,
    /**
     * With keeping scans on, run the research detectors on each kept page and report what they see
     * (#305 moiré, #306 fingers, glare and stains) in the log and the page file. Detection only:
     * no page changes, so this does not count as a changed option.
     */
    val inspect: Boolean = false,
    /**
     * The sheet check: four corners of the network that cannot be one sheet of paper (corners of
     * different sheets of a pile) are refused; each corner's next surest places are tried, then the
     * turned looks, and then nothing is found, in the photo and in the camera's live outline. Off:
     * each corner's surest place whatever shape the four make, as before. On the owner's photos of
     * a pile (2026-11-19) the three outlines that spanned several sheets were refused, and none of
     * the seven found right changed.
     */
    val sheetCheck: Boolean = true,
    /**
     * A page that is not made yet is shown at once in a first picture (#785): straightened by its
     * corners in its look from the photo's thumbnail, without flattening, the classifier's turn, the
     * document type or the finger search, until the page itself is made. The camera's pages button
     * shows the page as made too. Nothing saved changes. Off: the photo until the page is made, as before.
     */
    val firstPicture: Boolean = true,
    /**
     * The document screen opens on the scan's pages one under the other, each as wide as the screen,
     * with "Page n of m" and Organize pages for the grid (#786). Nothing saved changes. Off: the
     * grid alone, as before.
     */
    val continuousPages: Boolean = true,
    /**
     * The camera's bottom bar has Review pages, Undo and Done each as a button of its own (#780),
     * with Import: the count is of the pages in the scan, a photo is confirmed under the viewfinder
     * at once, and a button that cannot act says why. Needs the camera's modes and icon bar. Off:
     * the one thumbnail that was also Done, as before.
     */
    val cameraButtons: Boolean = true,
    /**
     * The review of pages whose borders need a check (#783), on top of the offer of #758: such a page
     * is marked on the document screen, the offer comes before the one after an import, Save PDF and
     * Share ask before they store one as it is, a reopened draft keeps what was known of each page,
     * a search that answers late leaves corners the person set, the pass says "n of m to check" and
     * Back asks about corners moved on the page shown. Off: the offer alone, as before.
     */
    val reviewBorders: Boolean = true,
    /**
     * Review pages on the camera opens the scan's pages one under the other on the newest page, with
     * one Back to camera button (and Android's Back) that returns to the camera as it was left
     * (#780). Needs the continuous pages. Off: the newest page in Enhance, where the way back is
     * More, then Add page, as at first.
     */
    val reviewReturn: Boolean = true,
    /**
     * The camera's capture checks (#781), none of them a threshold: the page a photo is of is the
     * one in view when it was asked for, not when its file is written (the outline kept with it and
     * auto-capture's wait for a new page follow from that); a page not known then is learned from
     * the first one seen after; an automatic photo that failed, or of a page that only looked
     * different for a moment, is not taken again by itself; and a focus that another one replaced
     * does not release the photo waiting for it. Off: all of these as before.
     */
    val captureGuards: Boolean = true,
    /**
     * Clean scan gives the photographs found on a page of print the Photo document type's strength
     * inside them (#784), so their shadows and highlights are kept while the print around them is
     * cleaned as before. Needs the document types. On drawn pages, 21 November 2026: the fine
     * detail of a photograph's shadows kept 0.51 of its depth instead of 0.00, of its highlights
     * 1.22 instead of 0.24. Off: one curve for the whole page, as before.
     */
    val photoTone: Boolean = true,
    /**
     * In the automatic mode the page straightened by its corners is measured before the flattening
     * network runs, and when that measure alone says the check could keep no flattened page (not
     * measured, already straight, or too few lines of text), the network, its check and the lines
     * of text are not run (#785). The page is the same either way. On the owner's phone,
     * 2026-11-21, the network's page was thrown away on 7 of 12 pages; 2 of those 7 are known
     * beforehand. Off: they run and their page is thrown away, as before.
     */
    val flattenForesee: Boolean = true,
    /**
     * When the page search's unturned look is not sure, its turned looks (±30, ±60, ±90) are made
     * in the order of how upright each would show the page, going by the outline the camera showed
     * at the shutter or else by the unturned look's own corners (#785). The same looks and the
     * same rules: a search with no sure look has the same answer, and one that ends on a sure look
     * ends sooner (in the owner's log of 2026-11-21 three searches took 5, 5 and 4 looks to a sure
     * one). Off: always the same order, as before.
     */
    val orderLooks: Boolean = true,
) {
    /** Nothing differs from the scanner as it is meant to be used (keeping scans and reporting what the detectors see change no page). */
    val asDesigned: Boolean get() = copy(keep = false, inspect = false) == ScanLab()

    /** The pull's catch distance in use (#773): the testing value with the gentle snap, else 20 dp as before. */
    val pullCatchInUse: Int get() = if (gentleSnap) pullCatchDp else io.github.artcraftandroid.pdfcraft.ui.scan.PULL_CATCH_DP_FIRM

    /** The pull's release distance in use (#773): the testing value with the gentle snap, else 32 dp as before. */
    val pullReleaseInUse: Int get() = if (gentleSnap) pullReleaseDp else io.github.artcraftandroid.pdfcraft.ui.scan.PULL_RELEASE_DP_FIRM

    fun findOptions() = ScanFindOptions(finder, refine, secondLook, sheetCheck, orderLooks)

    /** The strength a look with its own [level] is applied at. */
    fun strengthFor(level: Int): Int = (strength ?: level).coerceIn(0, 100)

    /** The options as diagnostics fields: short lowercase words, booleans and numbers only. */
    fun diag(): Array<Pair<String, Any?>> = arrayOf<Pair<String, Any?>>(
        "finder" to finderId(finder), "refine" to refine, "second_look" to secondLook, "side_proportions" to !perspective,
        "snap_paper" to snapPaper, "paper_shared" to paperShared, "card_sure" to cardSure, "strength_override" to (strength ?: -1), "upright" to upright, "sharpen" to sharpen,
        "denoise" to denoise, "grain_white" to grainWhite, "preview" to preview, "crop_tools" to cropTools, "crop_detect_note" to cropDetectNote, "crop_resolution_hint" to cropResolutionHint, "flatten_auto" to flattenAuto, "flatten_trim" to flattenTrim, "flatten_line_floor" to flattenLineFloor, "settle_turns" to settleTurns, "presets" to presets, "kind_tone" to kindTone, "photo_sharpen" to photoSharpen, "suggestions" to suggestions, "strict_gutter" to strictGutter, "strict_photo" to strictPhoto, "strict_book" to strictBook, "book_gutter" to bookGutter, "line_flatten" to lineFlatten, "flatten_reuse" to flattenReuse, "flatten_keep_all" to flattenKeepAll, "skip_flat" to skipFlat, "parallel_pages" to parallelPages, "parallel_save" to parallelSave,
        "page_strength" to pageStrength, "unfound_document" to unfoundDocument, "background_pages" to backgroundPages, "full_pages_ahead" to fullPagesAhead, "sizes_ahead" to sizesAhead, "ask_discard" to askDiscard, "auto_look" to autoLook, "remove_fingers" to removeFingers, "look_per_page" to lookPerPage, "look_strip" to lookStrip,
        "whiteboard_look" to whiteboardLook, "preview_stop" to previewStop, "preview_zoom" to previewZoom, "look_reuse" to lookReuse, "camera_bar" to cameraBar, "fill_camera_preview" to fillCameraPreview, "quick_camera_review" to quickCameraReview, "capture_card" to captureCard, "model_camera_bounds" to modelCameraBounds, "use_imported_scan_pack" to useImportedScanPack, "scan_workspace" to scanWorkspace, "live_turned" to liveTurned, "auto_eased" to autoEased, "steps" to steps, "recent_scans" to recentScans, "edit_from_viewer" to editFromViewer, "snap_while_dragging" to snapWhileDragging, "pull_catch_dp" to pullCatchInUse, "pull_release_dp" to pullReleaseInUse, "gentle_snap" to gentleSnap, "batch_borders" to batchBorders, "check_unsure" to checkUnsure, "tools_in_reach" to toolsInReach, "markup" to markup, "markup_colours" to markupColours, "markup_edge" to markupEdge, "markup_ink" to markupInk, "auto_encode" to autoEncode, "size_override" to (size ?: "none"), "keep" to keep, "inspect" to inspect,
        "sheet_check" to sheetCheck,
        "first_picture" to firstPicture,
        "continuous_pages" to continuousPages,
        "camera_buttons" to cameraButtons,
        "review_borders" to reviewBorders,
        "review_return" to reviewReturn,
        "capture_guards" to captureGuards,
        "photo_tone" to photoTone,
        "flatten_foresee" to flattenForesee,
        "order_looks" to orderLooks,
    )

    /** The options as JSON, for a kept scan's page file. */
    fun json(): JSONObject = JSONObject()
        .put("finder", finderId(finder)).put("refine", refine).put("second_look", secondLook).put("side_proportions", !perspective)
        .put("snap_paper", snapPaper).put("paper_shared", paperShared).put("card_sure", cardSure).put("strength_override", strength ?: JSONObject.NULL).put("upright", upright)
        .put("sharpen", sharpen).put("denoise", denoise).put("grain_white", grainWhite).put("preview", preview).put("crop_tools", cropTools).put("crop_detect_note", cropDetectNote).put("crop_resolution_hint", cropResolutionHint).put("flatten_auto", flattenAuto).put("flatten_trim", flattenTrim).put("flatten_line_floor", flattenLineFloor).put("settle_turns", settleTurns).put("presets", presets).put("kind_tone", kindTone).put("photo_sharpen", photoSharpen).put("suggestions", suggestions).put("strict_gutter", strictGutter).put("strict_photo", strictPhoto).put("strict_book", strictBook).put("book_gutter", bookGutter).put("line_flatten", lineFlatten).put("flatten_reuse", flattenReuse).put("flatten_keep_all", flattenKeepAll).put("skip_flat", skipFlat).put("parallel_pages", parallelPages).put("parallel_save", parallelSave)
        .put("page_strength", pageStrength).put("unfound_document", unfoundDocument).put("background_pages", backgroundPages).put("full_pages_ahead", fullPagesAhead).put("sizes_ahead", sizesAhead).put("ask_discard", askDiscard).put("auto_look", autoLook).put("remove_fingers", removeFingers).put("look_per_page", lookPerPage).put("look_strip", lookStrip)
        .put("whiteboard_look", whiteboardLook).put("preview_stop", previewStop).put("preview_zoom", previewZoom).put("look_reuse", lookReuse).put("camera_bar", cameraBar).put("fill_camera_preview", fillCameraPreview).put("quick_camera_review", quickCameraReview).put("capture_card", captureCard).put("model_camera_bounds", modelCameraBounds).put("use_imported_scan_pack", useImportedScanPack).put("scan_workspace", scanWorkspace).put("live_turned", liveTurned).put("auto_eased", autoEased).put("steps", steps).put("recent_scans", recentScans).put("edit_from_viewer", editFromViewer).put("snap_while_dragging", snapWhileDragging).put("pull_catch_dp", pullCatchInUse).put("pull_release_dp", pullReleaseInUse).put("gentle_snap", gentleSnap).put("batch_borders", batchBorders).put("check_unsure", checkUnsure).put("tools_in_reach", toolsInReach).put("markup", markup).put("markup_colours", markupColours).put("markup_edge", markupEdge).put("markup_ink", markupInk).put("auto_encode", autoEncode).put("size_override", size ?: JSONObject.NULL).put("inspect", inspect)
        .put("sheet_check", sheetCheck)
        .put("first_picture", firstPicture)
        .put("continuous_pages", continuousPages)
        .put("camera_buttons", cameraButtons)
        .put("review_borders", reviewBorders)
        .put("review_return", reviewReturn)
        .put("capture_guards", captureGuards)
        .put("photo_tone", photoTone)
        .put("flatten_foresee", flattenForesee)
        .put("order_looks", orderLooks)

    /** One line of text for the app's preferences. */
    fun encode(): String = listOf(
        "keep" to flag(keep), "finder" to finderId(finder), "refine" to flag(refine), "second_look" to flag(secondLook),
        "perspective" to flag(perspective), "snap" to flag(snapPaper), "paper_shared" to flag(paperShared), "card_sure" to flag(cardSure), "strength" to (strength?.toString() ?: ""),
        "upright" to flag(upright), "sharpen" to sharpen.toString(), "denoise" to flag(denoise), "grain_white" to flag(grainWhite), "preview" to flag(preview), "crop" to flag(cropTools), "detect_note" to flag(cropDetectNote), "crop_resolution_hint" to flag(cropResolutionHint), "flatten_auto_on" to flag(flattenAuto), "flatten_trim" to flag(flattenTrim), "line_floor" to flag(flattenLineFloor),
        "settle" to flag(settleTurns), "presets" to flag(presets), "kind_tone" to flag(kindTone), "photo_sharpen" to flag(photoSharpen), "suggest" to flag(suggestions), "strict_gutter" to flag(strictGutter), "strict_photo" to flag(strictPhoto), "strict_book" to flag(strictBook), "gutter" to flag(bookGutter), "line_flatten" to flag(lineFlatten), "flatten_reuse" to flag(flattenReuse), "flatten_keep_all" to flag(flattenKeepAll), "skip_flat" to flag(skipFlat), "parallel_pages" to flag(parallelPages), "parallel_save" to flag(parallelSave),
        "page_strength" to flag(pageStrength), "unfound_doc" to flag(unfoundDocument), "bg_pages" to flag(backgroundPages), "full_ahead" to flag(fullPagesAhead), "sizes_ahead" to flag(sizesAhead), "ask_discard" to flag(askDiscard), "auto_look" to flag(autoLook), "fingers" to flag(removeFingers), "look_page" to flag(lookPerPage), "look_strip" to flag(lookStrip),
        "board" to flag(whiteboardLook), "stop" to flag(previewStop), "zoom" to flag(previewZoom), "look_reuse" to flag(lookReuse), "camera_bar" to flag(cameraBar), "fill_camera_preview" to flag(fillCameraPreview), "quick_camera_review" to flag(quickCameraReview), "capture_card" to flag(captureCard), "model_camera_bounds" to flag(modelCameraBounds), "use_imported_scan_pack" to flag(useImportedScanPack), "scan_workspace" to flag(scanWorkspace), "live_turned" to flag(liveTurned), "auto_eased" to flag(autoEased), "steps" to flag(steps), "recent" to flag(recentScans), "edit_viewer" to flag(editFromViewer), "snap_drag" to flag(snapWhileDragging), "pull_catch" to pullCatchDp.toString(), "pull_release" to pullReleaseDp.toString(), "gentle_snap" to flag(gentleSnap), "batch" to flag(batchBorders), "check_unsure" to flag(checkUnsure), "reach" to flag(toolsInReach), "markup" to flag(markup), "markup_colours" to flag(markupColours), "markup_edge" to flag(markupEdge), "ink" to flag(markupInk), "auto_encode" to flag(autoEncode), "size" to (size ?: ""), "inspect" to flag(inspect),
        "sheet_check" to flag(sheetCheck),
        "first_picture" to flag(firstPicture),
        "continuous_pages" to flag(continuousPages),
        "camera_buttons" to flag(cameraButtons),
        "review_borders" to flag(reviewBorders),
        "review_return" to flag(reviewReturn),
        "capture_guards" to flag(captureGuards),
        "photo_tone" to flag(photoTone),
        "flatten_foresee" to flag(flattenForesee),
        "order_looks" to flag(orderLooks),
    ).joinToString(";") { (k, v) -> "$k=$v" }

    companion object {
        /** The fewest lines of text followed on both pages before the flattening guard may keep a flattened page (#302). */
        const val FLATTEN_MIN_LINES = 8

        /** The strengths offered: null is each look's own. */
        val STRENGTHS: List<Int?> = listOf(null, 20, 40, 60, 80, 100)

        /** How much sharpening is offered: none, the default, and two steps more. */
        val SHARPENING: List<Int> = listOf(0, 30, 60, 100)

        /** The size choices at Save (#505), as the engine names them, largest first. */
        val SIZES: List<String> = listOf("best", "balanced", "small", "smallest")

        private fun flag(on: Boolean) = if (on) "1" else "0"

        fun finderId(finder: ScanFinder): String = when (finder) {
            ScanFinder.AUTO -> "auto"
            ScanFinder.NETWORK -> "network"
            ScanFinder.LINES -> "lines"
            ScanFinder.OFF -> "off"
            ScanFinder.COLOUR_LINES -> "colour_lines"
            ScanFinder.PAGE_BORDER -> "page_border"
        }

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
                finder = ScanFinder.entries.firstOrNull { finderId(it) == values["finder"] } ?: default.finder,
                refine = on("refine", default.refine),
                secondLook = on("second_look", default.secondLook),
                perspective = on("perspective", default.perspective),
                snapPaper = on("snap", default.snapPaper),
                paperShared = on("paper_shared", default.paperShared),
                cardSure = on("card_sure", default.cardSure),
                strength = values["strength"]?.toIntOrNull()?.takeIf { it in 0..100 },
                upright = on("upright", default.upright),
                sharpen = values["sharpen"]?.toIntOrNull()?.takeIf { it in 0..100 } ?: default.sharpen,
                denoise = on("denoise", default.denoise),
                grainWhite = on("grain_white", default.grainWhite),
                preview = on("preview", default.preview),
                cropTools = on("crop", default.cropTools),
                cropDetectNote = on("detect_note", default.cropDetectNote),
                cropResolutionHint = on("crop_resolution_hint", default.cropResolutionHint),
                settleTurns = on("settle", default.settleTurns),
                // a new key (#466): "off" saved while it was off by default is not read
                flattenAuto = on("flatten_auto_on", default.flattenAuto),
                flattenTrim = on("flatten_trim", default.flattenTrim),
                flattenLineFloor = on("line_floor", default.flattenLineFloor),
                presets = on("presets", default.presets),
                kindTone = on("kind_tone", default.kindTone),
                photoSharpen = on("photo_sharpen", default.photoSharpen),
                suggestions = on("suggest", default.suggestions),
                strictGutter = on("strict_gutter", default.strictGutter),
                strictPhoto = on("strict_photo", default.strictPhoto),
                strictBook = on("strict_book", default.strictBook),
                bookGutter = on("gutter", default.bookGutter),
                lineFlatten = on("line_flatten", default.lineFlatten),
                flattenReuse = on("flatten_reuse", default.flattenReuse),
                flattenKeepAll = on("flatten_keep_all", default.flattenKeepAll),
                skipFlat = on("skip_flat", default.skipFlat),
                parallelPages = on("parallel_pages", default.parallelPages),
                parallelSave = on("parallel_save", default.parallelSave),
                pageStrength = on("page_strength", default.pageStrength),
                unfoundDocument = on("unfound_doc", default.unfoundDocument),
                backgroundPages = on("bg_pages", default.backgroundPages),
                fullPagesAhead = on("full_ahead", default.fullPagesAhead),
                sizesAhead = on("sizes_ahead", default.sizesAhead),
                askDiscard = on("ask_discard", default.askDiscard),
                autoLook = on("auto_look", default.autoLook),
                removeFingers = on("fingers", default.removeFingers),
                lookPerPage = on("look_page", default.lookPerPage),
                lookStrip = on("look_strip", default.lookStrip),
                whiteboardLook = on("board", default.whiteboardLook),
                previewStop = on("stop", default.previewStop),
                previewZoom = on("zoom", default.previewZoom),
                lookReuse = on("look_reuse", default.lookReuse),
                cameraBar = on("camera_bar", default.cameraBar),
                fillCameraPreview = on("fill_camera_preview", default.fillCameraPreview),
                quickCameraReview = on("quick_camera_review", default.quickCameraReview),
                captureCard = on("capture_card", default.captureCard),
                modelCameraBounds = on("model_camera_bounds", default.modelCameraBounds),
                useImportedScanPack = on("use_imported_scan_pack", default.useImportedScanPack),
                scanWorkspace = on("scan_workspace", default.scanWorkspace),
                liveTurned = on("live_turned", default.liveTurned),
                autoEased = on("auto_eased", default.autoEased),
                steps = on("steps", default.steps),
                recentScans = on("recent", default.recentScans),
                editFromViewer = on("edit_viewer", default.editFromViewer),
                snapWhileDragging = on("snap_drag", default.snapWhileDragging),
                // new keys (#773): the 20 and 32 dp saved while they were the defaults are not read
                pullCatchDp = values["pull_catch"]?.toIntOrNull()?.takeIf { it in 4..96 } ?: default.pullCatchDp,
                pullReleaseDp = values["pull_release"]?.toIntOrNull()?.takeIf { it in 4..160 } ?: default.pullReleaseDp,
                gentleSnap = on("gentle_snap", default.gentleSnap),
                batchBorders = on("batch", default.batchBorders),
                checkUnsure = on("check_unsure", default.checkUnsure),
                toolsInReach = on("reach", default.toolsInReach),
                markup = on("markup", default.markup),
                markupColours = on("markup_colours", default.markupColours),
                markupEdge = on("markup_edge", default.markupEdge),
                markupInk = on("ink", default.markupInk),
                autoEncode = on("auto_encode", default.autoEncode),
                size = values["size"]?.takeIf { it in SIZES },
                inspect = on("inspect", default.inspect),
                sheetCheck = on("sheet_check", default.sheetCheck),
                firstPicture = on("first_picture", default.firstPicture),
                continuousPages = on("continuous_pages", default.continuousPages),
                cameraButtons = on("camera_buttons", default.cameraButtons),
                reviewBorders = on("review_borders", default.reviewBorders),
                reviewReturn = on("review_return", default.reviewReturn),
                captureGuards = on("capture_guards", default.captureGuards),
                photoTone = on("photo_tone", default.photoTone),
                flattenForesee = on("flatten_foresee", default.flattenForesee),
                orderLooks = on("order_looks", default.orderLooks),
            )
        }
    }
}

/** How a scan was thrown away (#456): whether the person was asked first, and how many pages it had. */
internal data class ScanDiscard(val asked: Boolean, val pages: Int)

/** What the search for a page's edges came back with (#290, #291): kept with a scan kept for testing. */
data class ScanFinding(
    val source: String,
    val confidence: Double,
    val angle: Int,
    val passes: Int,
    val refinedSides: Int,
    val curvedSides: Int,
    /** Two opposite sides (top and bottom, or left and right) were both found curved (#442). */
    val curvedOpposite: Boolean = false,
    /** The search that was made, so the crop screen does not make it again when it found nothing (#443). */
    val asked: ScanFindOptions? = null,
    /** What the second look did (#290): `not_asked`, `kept` or `taken`. */
    val secondLook: String = "not_asked",
    /** The network's page's sides on edges of the photo when the second look weighed it (#290), else 0. */
    val networkSides: Int = 0,
    /** The line detector's page's sides on edges of the photo when it was asked (#290), else 0. */
    val linesSides: Int = 0,
    /** Which places of the network's corner maps the page is made of (the sheet check): `none`, `first` or `other`. */
    val cornerPick: String = "none",
    /** How many of the network's looks had their four surest corners refused: no one sheet has that shape. */
    val shapesRefused: Int = 0,
    /** How far the network's page is from a rectangular sheet seen by a camera, in degrees; 0 when not measured. */
    val skew: Double = 0.0,
    /** What the order of the network's turned looks went by (#785): `fixed`, `outline` or `first_look`. */
    val lookOrder: String = "fixed",
)

/** A page as Save made it, for a kept scan's page file. */
internal data class ScanTestResult(
    val width: Long,
    val height: Long,
    val format: String,
    val dpi: Double,
    val paper: String,
    val aspect: String,
    val focalMismatch: Boolean,
    val flattened: Boolean,
    val bendPct: Double,
    /** The quarter turns clockwise the page was given to stand upright (#339). */
    val quarterTurns: Int = 0,
    /** What the orientation classifier made of the page, or null when it was not asked. */
    val orientation: ScanTestOrientation? = null,
    /** The page's grain in grey levels, as the Clean scan filter measured it (#299); null for the other filters. */
    val noise: Double? = null,
    /** How the flattened and the straightened page compared, when flattening was checked (#302). */
    val flattenCheck: io.github.artcraftandroid.pdfcraft.core.ScanFlattenCheck? = null,
    /** The strips of background trimmed from a flattened page (#302), or null when none was looked for. */
    val trim: io.github.artcraftandroid.pdfcraft.core.ScanTrim? = null,
    /** What flattening from the lines of text did, when it ran (#303, part B). */
    val lineFlatten: io.github.artcraftandroid.pdfcraft.core.ScanLineFlatten? = null,
    /** How much the page's paper varies after its light is divided out, as the Clean scan filter measured it (#466); null for the other filters. */
    val paperSpread: Double? = null,
    /** The level from which the page's paper was drawn white (#466): the strength's own, or lower on a grainy page; null for the other filters. */
    val whitePoint: Double? = null,
    /** The flattening was the preview's decision, taken over instead of made again (#549). */
    val flattenReused: Boolean = false,
    /** The page was found flat already and not flattened (#549). */
    val flattenSkippedFlat: Boolean = false,
    /** The share of the page whose photographs took their own tone curve (#784); null when that was not asked for or the filter is not Clean scan. */
    val photoToneShare: Double? = null,
    /** Groups of blocks read as photographs and left out of it because the finger step had filled them (#784); null as above. */
    val photoToneFingers: Int? = null,
    /** No flattened page could have been kept, known before the network ran, so it did not (#785). */
    val flattenForeseen: Boolean = false,
)

/**
 * How a saved page's turn was decided (#339): the person's own turn ([manual], null when there is
 * none), the automatic-turn setting, the turn the page was saved with ([total], 0–3 clockwise),
 * whether that turn came from its neighbours, and a short word for where it came from.
 */
internal data class ScanTestTurn(val manual: Int?, val auto: Boolean, val total: Int, val followed: Boolean, val source: String)

/**
 * The kind of document Clean scan took a saved page for (#299), its settings and what the page
 * measured as: the native `ScanPageKind`, for a kept scan's page file.
 */
internal data class ScanTestKind(
    val preset: String,
    val chosen: Boolean,
    val strength: Int,
    val sharpen: Int,
    val keepPaper: Boolean,
    val suggestFlatten: Boolean,
    val suggestGreyscale: Boolean,
    val ratio: Double,
    val inkShare: Double,
    val colourInkShare: Double,
    val photoShare: Double,
    /** -1 when the page has no ink. */
    val strokeMm: Double,
    /** Share of near-white pixels before the light is evened: not glare, white paper reaches it (#427). */
    val brightShare: Double,
    /** The gutter rule in force found a gutter's dark band. */
    val gutterBand: Boolean,
    val wholePhoto: Boolean,
    /** What the first gutter rule (#299) says, whichever rule is in force (#427). */
    val gutterLoose: Boolean = false,
    /** Share of the darker long side's length along which its strip is dark, 0–1 (#427). */
    val gutterCover: Double = 0.0,
    /** What the first photo rule (#299) reads as photograph, whichever rule is in force (#427); -1 when not known. */
    val photoLoose: Double = -1.0,
    /** What the first book page rule (#299: any curved side) says, whichever rule is in force (#442). */
    val bookLoose: Boolean = false,
    /** Two opposite sides were found curved (#442). */
    val curvedOpposite: Boolean = false,
    /** The page came from book mode (#442). */
    val bookMode: Boolean = false,
    /** The kind's change to the tone curve (#299): added gamma, the S-curve, the colour factor. */
    val extraGamma: Double = 0.0,
    val sCurve: Boolean = false,
    val colourFactor: Double = 1.0,
)

/** The orientation classifier's answer for a page (#339): the turn it would give, and how sure it was. */
internal data class ScanTestOrientation(val quarterTurns: Int, val confidence: Double, val agreement: Double, val tiles: Int, val sure: Boolean)

/**
 * The last preview the scan screen showed of a page before it was saved (#301): whether one was
 * shown at all, whether its straightened page was reused, how long it took and its size. A page
 * saved without one (the option off, or saved before the preview came) has [shown] false.
 * [lightReused] says Clean scan or Whiteboard found the page's light estimate kept from an earlier
 * look, and [lookParts] holds the look's parts that ran, in milliseconds (#446).
 */
internal data class ScanTestPreview(
    val shown: Boolean,
    val reused: Boolean,
    val ms: Long,
    val width: Int,
    val height: Int,
    val look: String?,
    val lightReused: Boolean = false,
    val lookParts: Map<String, Long> = emptyMap(),
)

/** The name, without an extension, of page [index] (from 0) of a kept scan. */
internal fun scanTestName(index: Int): String = String.format(Locale.US, "page-%02d", index + 1)

private fun shares(values: FloatArray): JSONArray = JSONArray().also { out ->
    // five decimals of a share is a twentieth of a pixel on a 50-megapixel photo
    for (v in values) out.put(if (v.isFinite()) Math.round(v * 100000.0) / 100000.0 else 0.0)
}

/**
 * A kept page's facts as JSON. The first five keys are the scan test set's own (#288): `corners`
 * are the page's corners as the person left them, as 8 shares of the upright photo, which become
 * ground truth once someone has checked them and set `checked` to true (#425; `scan-eval` leaves
 * the page out until then). The rest says how the app got there: what it found
 * by itself, the look and options in force, and the page it made ([output] is its file's name).
 */
internal fun scanTestPageJson(
    app: String,
    saved: Boolean,
    corners: FloatArray,
    found: FloatArray?,
    finding: ScanFinding?,
    look: String?,
    strength: Int?,
    flatten: Boolean,
    lab: ScanLab,
    output: String?,
    result: ScanTestResult?,
    preview: ScanTestPreview? = null,
    crop: io.github.artcraftandroid.pdfcraft.ui.scan.ScanCropStats? = null,
    /** How the photo was taken (#294): which camera and with what; null when not known. */
    capture: JSONObject? = null,
    models: JSONObject? = null,
    turn: ScanTestTurn? = null,
    kind: ScanTestKind? = null,
    /** Which half of a book spread the page is, and how the spread was cut (#303); null for a page of its own. */
    book: io.github.artcraftandroid.pdfcraft.ui.scan.ScanBookHalf? = null,
    /** The person's Flatten page choice for the page (#302); null when there is none. */
    flattenChosen: Boolean? = null,
    /** The page's own look and strength as the scan screen left them (#301); null for a page discarded or from before it. */
    pageLook: JSONObject? = null,
    /** What the research detectors saw on the page (#305, #306); null when they were not asked. */
    inspection: JSONObject? = null,
    /** The strength the page was really made at and where it came from (#424); null when not known. */
    applied: ScanAppliedStrength? = null,
    /** Where the page's kind of document came from (#444): "off", "chosen", "no_outline" or "measured"; null when not known. */
    kindSource: String? = null,
    /** Whether the page was made in the background before it was first shown (#465); null with that option off. */
    madeBeforeShown: Boolean? = null,
    /** Whether Save kept the turn and document type the page showed (#465); null with that option off. */
    shownKept: JSONObject? = null,
    /** How a discarded scan was given up (#456): `asked` and `pages`; null for a saved page. */
    discard: ScanDiscard? = null,
    /** What the automatic look decided for the page (#466); null when not known. */
    autoDecisions: JSONObject? = null,
    /** The page's place in the scan's order when it was saved or discarded, from 1 (#460); null when not known. */
    position: Int? = null,
    /** Whether the page was saved to the gallery's PdfCraft album before the scan ended (#470). */
    gallerySaved: Boolean = false,
    /** Whether the page's full-size result was made before Save was pressed (#504); null with the option off. */
    madeFullBeforeSave: Boolean? = null,
    /** Whether the scan was opened again from Recent scans (#461). */
    fromRecent: Boolean = false,
    /** How many marks of each kind the person made on the page and the share the eraser painted (#495); null for none. */
    marks: JSONObject? = null,
    /** How the page was stored at the size chosen (#505): encoding, pixels, resolution, quality, bytes and why; null for a camera file kept as it was. */
    encoding: JSONObject? = null,
    /** Where a scan opened from the viewer came from (#513): "kept" or "picture"; null when it was not opened from the viewer. */
    viewerSource: String? = null,
    /** Whether the page was still unsure when it was kept (#758): no page found, or under the sure mark, and nobody looked; null when not known. */
    unsure: Boolean? = null,
    /** The scan's own paper the page was asked to take (#759), as the log names it ("none" for none); null when not known. */
    paperHint: String? = null,
    /** Whether the page could be matched to ID card (#759); null when not known. */
    cardPaper: Boolean? = null,
    /** The page's first picture (#785): whether one was made, how long it took and from what; null when none was asked. */
    firstPicture: JSONObject? = null,
    /** The document screen's view when the page was kept and what the continuous view showed of it (#786); null with the option off. */
    documentView: JSONObject? = null,
    /** What was known of the page's borders when it was kept (#783), as [io.github.artcraftandroid.pdfcraft.ui.scan.ScanReviewState.id]; null when not known. */
    review: String? = null,
    scannerPackSelection: JSONObject? = null,
): String {
    val page = JSONObject()
        .put("corners", shares(corners)).put("kind", "other").put("paper", "unknown").put("curved", false).put("notes", "")
        // #425: the corners are ground truth only once someone has looked at them and set this to true
        .put("checked", false)
        .put("app", app).put("outcome", if (saved) "saved" else "discarded")
        .put("found", found?.let(::shares) ?: JSONObject.NULL)
        .put(
            "finding",
            finding?.let {
                JSONObject().put("source", it.source).put("confidence", Math.round(it.confidence * 1000.0) / 1000.0).put("angle", it.angle)
                    .put("passes", it.passes).put("refined_sides", it.refinedSides).put("curved_sides", it.curvedSides)
                    .put("curved_opposite", it.curvedOpposite)
                    // #290: the second look
                    .put("second_look", it.secondLook).put("network_sides", it.networkSides).put("lines_sides", it.linesSides)
                    // the sheet check: which corners were taken, and the looks refused for their shape
                    .put("corner_pick", it.cornerPick).put("shapes_refused", it.shapesRefused).put("skew", Math.round(it.skew * 10.0) / 10.0)
                    .put("look_order", it.lookOrder)
            } ?: JSONObject.NULL,
        )
        .put("look", look ?: JSONObject.NULL).put("strength", strength ?: JSONObject.NULL).put("flatten", flatten)
        // the person's own Flatten page choice for this page (#302): true, false or null for none
        .put("flatten_chosen", flattenChosen ?: JSONObject.NULL)
        .put("options", lab.json())
        // #444: "no_outline" means the kind was not worked out because the page is the whole photo
        .put("document_type_source", kindSource ?: JSONObject.NULL)
        // #465: made in the background before it was first opened, and what Save kept from what it showed
        .put("made_before_shown", madeBeforeShown ?: JSONObject.NULL)
        .put("shown_kept", shownKept ?: JSONObject.NULL)
        // #466: the automatic look's decisions, as on the auto_decisions log line
        .put("auto_decisions", autoDecisions ?: JSONObject.NULL)
        .put(
            "document_type",
            kind?.let {
                fun r(v: Double, places: Double = 1000.0) = if (v.isFinite()) Math.round(v * places) / places else 0.0
                JSONObject().put("preset", it.preset).put("chosen", it.chosen).put("strength", it.strength).put("sharpen", it.sharpen)
                    .put("keep_paper", it.keepPaper).put("suggest_flatten", it.suggestFlatten).put("suggest_greyscale", it.suggestGreyscale)
                    .put("ratio", r(it.ratio)).put("ink_share", r(it.inkShare)).put("colour_ink_share", r(it.colourInkShare))
                    .put("photo_share", r(it.photoShare)).put("stroke_mm", r(it.strokeMm)).put("bright_share", r(it.brightShare))
                    .put("gutter_band", it.gutterBand).put("gutter_loose", it.gutterLoose).put("gutter_cover", r(it.gutterCover)).put("photo_loose", r(it.photoLoose)).put("whole_photo", it.wholePhoto)
                    .put("book_loose", it.bookLoose).put("curved_opposite", it.curvedOpposite).put("book_mode", it.bookMode)
                    .put("extra_gamma", r(it.extraGamma)).put("s_curve", it.sCurve).put("colour_factor", r(it.colourFactor))
            } ?: JSONObject.NULL,
        )
        .put(
            "turns",
            turn?.let {
                JSONObject().put("manual", it.manual ?: JSONObject.NULL).put("auto", it.auto).put("total", it.total)
                    .put("followed", it.followed).put("source", it.source)
            } ?: JSONObject.NULL,
        )
        .put(
            "preview",
            preview?.let {
                JSONObject().put("shown", it.shown).put("reused", it.reused).put("ms", it.ms).put("width", it.width).put("height", it.height)
                    .put("look", it.look ?: JSONObject.NULL)
                    // the look's light estimate kept from an earlier look, and the parts that ran (#446)
                    .put("light_reused", it.lightReused)
                    .put("look_parts_ms", JSONObject().also { parts -> it.lookParts.forEach { (stage, ms) -> parts.put(stage, ms) } })
            } ?: JSONObject.NULL,
        )
        .put("crop", crop?.json() ?: JSONObject.NULL)
        // #515: the page was shown in Borders or in a pass over several pages, and whether in a pass
        .put("borders_checked", crop != null && crop.visits > 0).put("batch", (crop?.batchVisits ?: 0) > 0)
        // #758: still unsure when kept (no page found, or under the detector's sure mark, and nobody looked)
        .put("unsure", unsure ?: JSONObject.NULL)
        // #759: the scan's own paper the page was asked to take, and whether it could be an ID card
        .put("paper_hint", paperHint ?: JSONObject.NULL).put("card_paper", cardPaper ?: JSONObject.NULL)
        .put("capture", capture ?: JSONObject.NULL)
        .put("models", models ?: JSONObject.NULL)
        .put("book", book?.json() ?: JSONObject.NULL)
        .put("page_look", pageLook ?: JSONObject.NULL)
        .put("inspect", inspection ?: JSONObject.NULL)
        // #456: whether the person was asked before the scan was thrown away, and how many pages it had
        .put("discard", discard?.let { JSONObject().put("asked", it.asked).put("pages", it.pages) } ?: JSONObject.NULL)
        // #460: pages can be moved on the document screen, so the order is written, not taken from the file name
        .put("position", position ?: JSONObject.NULL)
        .put("gallery_saved", gallerySaved)
        // #504: the page was made at full size ahead of Save
        .put("made_full_before_save", madeFullBeforeSave ?: JSONObject.NULL)
        // #528: stored from a page made ahead, not made again at Save
        .put("stored_from_made", madeFullBeforeSave == true)
        // #461: the scan was opened again from Recent scans
        .put("from_recent", fromRecent)
        // #495: the marks made by hand, counted (their content is never written)
        .put("marks", marks ?: JSONObject.NULL)
        // #505: how the page was stored
        .put("encoding", encoding ?: JSONObject.NULL)
        // #513: the scan was opened from its PDF in the viewer, and from what
        .put("edited_from_viewer", viewerSource != null)
        .put("source", viewerSource ?: JSONObject.NULL)
        .put("strength_applied", applied?.let { JSONObject().put("strength", it.strength).put("source", it.source).put("fixed", it.fixed) } ?: JSONObject.NULL)
        // #785: the first picture shown while the page was made; never the page that was saved
        .put("first_picture", firstPicture ?: JSONObject.NULL)
        // #786: the document screen's view, and what this page showed in the continuous one
        .put("document_view", documentView ?: JSONObject.NULL)
        // #783: what was known of the page's borders when it was kept
        .put("review", review ?: JSONObject.NULL)
    page.put(
        "result",
        result?.let {
            JSONObject().put("file", output ?: JSONObject.NULL).put("width", it.width).put("height", it.height).put("format", it.format)
                .put("dpi", if (it.dpi.isFinite()) it.dpi else 0.0).put("paper", it.paper).put("aspect", it.aspect)
                .put("focal_mismatch", it.focalMismatch).put("flattened", it.flattened).put("bend_pct", if (it.bendPct.isFinite()) Math.round(it.bendPct * 1000.0) / 1000.0 else 0.0)
                .put("quarter_turns", it.quarterTurns)
                .put("noise", it.noise?.takeIf { n -> n.isFinite() }?.let { n -> Math.round(n * 100.0) / 100.0 } ?: JSONObject.NULL)
                .put("paper_spread", it.paperSpread?.takeIf { n -> n.isFinite() }?.let { n -> Math.round(n * 10000.0) / 10000.0 } ?: JSONObject.NULL)
                .put("white_point", it.whitePoint?.takeIf { n -> n.isFinite() }?.let { n -> Math.round(n * 1000.0) / 1000.0 } ?: JSONObject.NULL)
                .put("photo_tone_share", it.photoToneShare?.takeIf { n -> n.isFinite() }?.let { n -> Math.round(n * 10000.0) / 10000.0 } ?: JSONObject.NULL)
                .put("photo_tone_fingers", it.photoToneFingers ?: JSONObject.NULL)
                .put("flatten_check", it.flattenCheck?.let(::scanFlattenCheckJson) ?: JSONObject.NULL)
                .put("flatten_trim", it.trim?.let(::scanTrimJson) ?: JSONObject.NULL)
                .put("line_flatten", it.lineFlatten?.let(::scanLineFlattenJson) ?: JSONObject.NULL)
                .put("flatten_reused", it.flattenReused)
                .put("flatten_skipped_flat", it.flattenSkippedFlat)
                .put("flatten_foreseen", it.flattenForeseen)
                .put(
                    "orientation",
                    it.orientation?.let { o ->
                        JSONObject().put("quarter_turns", o.quarterTurns).put("confidence", if (o.confidence.isFinite()) Math.round(o.confidence * 1000.0) / 1000.0 else 0.0)
                            .put("agreement", if (o.agreement.isFinite()) Math.round(o.agreement * 1000.0) / 1000.0 else 0.0).put("tiles", o.tiles).put("sure", o.sure)
                    } ?: JSONObject.NULL,
                )
        } ?: JSONObject.NULL,
    )
    scannerPackSelection?.let { page.put("scanner_pack_selection", it) }
    return page.toString(1)
}

/** A flattening check (#302) for a kept scan's page file. */
internal fun scanFlattenCheckJson(c: io.github.artcraftandroid.pdfcraft.core.ScanFlattenCheck): JSONObject {
    fun px(v: Float?): Any = v?.takeIf { it.isFinite() }?.let { Math.round(it * 100.0) / 100.0 } ?: JSONObject.NULL
    return JSONObject().put("kept", c.kept).put("why", c.why)
        .put("straightened_px", px(c.straightenedPx)).put("flattened_px", px(c.flattenedPx))
        .put("straightened_lines", c.straightenedLines.toLong()).put("flattened_lines", c.flattenedLines.toLong())
}
