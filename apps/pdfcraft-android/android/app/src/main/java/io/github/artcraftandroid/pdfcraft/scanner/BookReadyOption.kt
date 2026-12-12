package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** Scanner testing's "Book mode: the app's own networks take the photo" (#1113) and its log line. */
internal object BookReadyOption {
    @JvmStatic
    fun on(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).bookReadyNet

    /**
     * The book scene's shutter fired by itself: `rule` is `networks` when the page-ready networks
     * decided and `stillness` when the stillness rule did (switched off, or the model file missing);
     * `chance` is the networks' smoothed chance, -1 when they gave none.
     */
    @JvmStatic
    fun fired(option: Boolean, networks: Boolean, chance: Float) =
        Diag.event(DiagArea.Scan, "book_shutter", "rule" to (if (networks) "networks" else "stillness"),
            "networks_option" to option, "chance" to (if (chance < 0f) -1f else Math.round(chance * 100f) / 100f))
}
