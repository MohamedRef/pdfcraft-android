package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** The testing option and log of the scanner's screen movements (#1061). */
object ScreenMoves {
    /** Whether screens move from one to the next (ScanLab); off, they swap at once as before. */
    @JvmStatic
    fun offered(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).screenMotion

    /** The names [ScreenMotion.between] gives back, for the log. */
    @JvmStatic
    fun name(motion: Int): String = when (motion) {
        ScreenMotion.FORWARD -> "forward"
        ScreenMotion.BACK -> "back"
        ScreenMotion.NEXT_PAGE -> "next_page"
        ScreenMotion.PREVIOUS_PAGE -> "previous_page"
        ScreenMotion.FADE -> "fade"
        else -> "none"
    }

    /**
     * A movement from screen [from] to [to] ended: [ms] from its start to its end (planned [plannedMs]),
     * [frames] the frames drawn meanwhile. Few frames for the time means the movement stuttered.
     */
    @JvmStatic
    fun logMoved(from: String, to: String, motion: Int, ms: Long, plannedMs: Long, frames: Int) =
        Diag.event(
            DiagArea.Scan, "screen_moved", "from" to from, "to" to to, "motion" to name(motion),
            "ms" to ms, "planned_ms" to plannedMs, "frames" to frames,
        )
}
