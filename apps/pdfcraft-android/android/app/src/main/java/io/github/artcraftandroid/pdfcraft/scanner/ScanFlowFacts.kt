package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.content.Intent
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** Where the scanner goes after Enhance, and one-tap Save to Gallery (#1042). */
internal object ScanFlowFacts {
    /** Whether the scan came from another app's Share (one picture or several). */
    @JvmStatic
    fun sharedIn(action: String?): Boolean = Intent.ACTION_SEND == action || Intent.ACTION_SEND_MULTIPLE == action

    /** Only fresh photo imports. Inserting into a PDF, retakes and camera scenes keep their flow. */
    @JvmStatic
    fun quickPhotos(action: String?, fresh: Boolean, inserting: Boolean, enabled: Boolean): Boolean =
        enabled && fresh && !inserting && (sharedIn(action) || action == ScanActivity.ACTION_PHOTOS)

    /**
     * #1207: with [everywhere] on, every plain import shows the live import screen (pictures,
     * count, Cancel), not only Photos and Share: Import files, the camera's Import, and Add pages
     * or Insert page into a document ([adding]). [fresh] is no camera scene and no retake.
     * Inserting into a PDF from the viewer keeps its flow. Off: [quickPhotos], as before.
     */
    @JvmStatic
    fun quickImport(action: String?, fresh: Boolean, adding: Boolean, inserting: Boolean, enabled: Boolean, everywhere: Boolean): Boolean =
        if (everywhere) enabled && fresh && !inserting
        else quickPhotos(action, fresh && !adding, inserting, enabled)

    /** Scanner testing's "Every import shows its pages as they are read, with Cancel" (on by default). */
    @JvmStatic
    fun importScreenEverywhere(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).importScreenAll

    @JvmStatic
    fun importScreen(route: String, pages: Int) = Diag.event(DiagArea.Scan, "import_screen", "route" to route, "files" to pages)

    private const val CHECK_FRAME = ",check_frame"

    // Even a full-frame fallback may have a five-pixel trim. Ask the person to check it
    // without changing any coordinates or bypassing the chosen filter. Accepting Crop
    // re-encodes the eight coordinates and clears just this hint.
    @JvmStatic
    fun flagFrame(crop: String): String {
        if (crop.count { it == ',' } != 7) return crop
        val points = Images.corners(crop)
        val frame = Images.corners(Store.FULL)
        return if (points.indices.all { kotlin.math.abs(points[it] - frame[it]) < 0.01f }) crop + CHECK_FRAME else crop
    }

    @JvmStatic
    fun needsReview(crop: String?): Boolean = crop == OverlapCrop.REVIEW || crop?.endsWith(CHECK_FRAME) == true

    @JvmStatic
    fun enhanceFirst(quick: Boolean, pages: Int, crop: String?): Boolean =
        quick && pages == 1 && !crop.isNullOrBlank() && crop != Store.FULL && !needsReview(crop)

    @JvmStatic
    fun photoResult(count: Int, enhance: Boolean) = Diag.event(
        DiagArea.Scan, "photo_import_ready", "pages" to count,
        "next" to if (count > 1) "grid" else if (enhance) "enhance" else "crop",
    )

    /** Whether Enhance's tick opens the document rather than the page review screen. */
    @JvmStatic
    fun straightToDocument(shared: Boolean, optionOn: Boolean): Boolean = shared && optionOn

    /** Scanner testing's "Shared pictures: open the document right after Enhance" (on by default). */
    @JvmStatic
    fun optionOn(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).sharedToDocument

    @JvmStatic
    fun afterEnhance(toDocument: Boolean, shared: Boolean) =
        Diag.event(DiagArea.Scan, "scan_after_enhance", "next" to if (toDocument) "document" else "review", "shared" to shared)

    @JvmStatic
    fun galleryAll(pages: Int, saved: Int) = Diag.event(DiagArea.Scan, "scan_gallery_all", "pages" to pages, "saved" to saved)
}
