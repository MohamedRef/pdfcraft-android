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
     * `chance` is the networks' smoothed chance, -1 when they gave none; `sample_ms` is how long
     * the sample that fired took on the book shutter's own thread.
     */
    @JvmStatic
    fun fired(option: Boolean, networks: Boolean, chance: Float, sampleMs: Long) =
        Diag.event(DiagArea.Scan, "book_shutter", "rule" to (if (networks) "networks" else "stillness"),
            "networks_option" to option, "chance" to (if (chance < 0f) -1f else Math.round(chance * 100f) / 100f),
            "sample_ms" to sampleMs)

    /**
     * The page-ready networks' file is there but they gave no answer (#1117): the stillness rule
     * takes the photos for the rest of this session. Logged once a session.
     */
    @JvmStatic
    fun failed() = Diag.event(DiagArea.Scan, "book_networks_failed", "rule" to "stillness")
}
