package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** The crop states a still can carry: one the user must review, and one taken from the front sheet. */
internal object OverlapCrop {
    const val REVIEW = Store.FULL + ",review"
    const val RECOVERED = ",recovered"

    @JvmStatic fun enabled(context: Context) =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).sheetCheck
}
