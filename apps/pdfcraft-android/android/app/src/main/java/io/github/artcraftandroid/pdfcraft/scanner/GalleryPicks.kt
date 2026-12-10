package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** The testing option and log of where Photos picks pictures from (#1073). */
object GalleryPicks {
    const val PHOTO_PICKER = "photo_picker"
    const val GALLERY_APP = "action_pick"
    const val FILES = "documents"

    /** Whether Photos opens the photo picker or a gallery app (ScanLab); off, the file manager as before. */
    @JvmStatic
    fun offered(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).galleryPicker

    /** A pick of pictures was opened in [picker] (one of the names above) for [request]. */
    @JvmStatic
    fun logOpened(picker: String, request: Int) =
        Diag.event(DiagArea.Scan, "import_picker", "picker" to picker, "request" to request)
}
