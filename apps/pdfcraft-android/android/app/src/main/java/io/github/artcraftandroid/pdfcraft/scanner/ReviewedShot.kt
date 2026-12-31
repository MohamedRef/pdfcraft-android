package io.github.artcraftandroid.pdfcraft.scanner

import android.os.Bundle
import java.io.File

/**
 * The camera photo under review, with the crop it was offered with. Only the review window knew it,
 * so it was gone when Android closed the app meanwhile (#1369): it is saved with the screen, and
 * named in the batch's record.
 */
internal data class ReviewedShot(val photo: File, val crop: String) {
    fun save(state: Bundle) {
        state.putString(PHOTO, photo.path)
        state.putString(CROP, crop)
    }

    /** The photo as a page of the batch; its book shape is not chosen yet, so an import finds it. */
    fun page() = CameraBatch.Page(photo, crop, "")

    companion object {
        private const val PHOTO = "reviewPhoto"
        private const val CROP = "reviewCrop"

        /** The photo that was under review when [state] was saved, or null when none was or it is gone. */
        @JvmStatic
        fun from(state: Bundle): ReviewedShot? =
            state.getString(PHOTO)?.let(::File)?.takeIf { it.isFile }?.let { ReviewedShot(it, state.getString(CROP, "")) }
    }
}
