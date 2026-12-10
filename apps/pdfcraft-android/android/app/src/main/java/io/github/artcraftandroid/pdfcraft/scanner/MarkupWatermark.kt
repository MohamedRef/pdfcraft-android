package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/**
 * Markup's watermark (#1043): words across the page, see-through and turned. Its defaults are the
 * engine's PDF watermark's (`pdfcraft_edit::Watermark::default`): grey 0.6, half opacity, 45°
 * counter-clockwise (bottom-left to top-right), and fitted to about half the page's diagonal. On a
 * scanned page it is drawn into the page like the other marks, so it lands in the saved PDF and
 * pictures alike.
 */
internal object MarkupWatermark {
    /** The engine's grey 0.6. */
    const val COLOUR = 0xff999999.toInt()
    /** The engine's opacity, 0.5. */
    const val OPACITY = 0.5f
    /** Degrees counter-clockwise on the page as shown, as the engine measures it. */
    const val DIAGONAL = 45f
    const val LEVEL = 0f
    /** The words' width as a share of the page's diagonal: small, fitted (the engine's "about half"), large. */
    @JvmField val WIDTHS = floatArrayOf(.3f, .5f, .75f)
    const val FIT = 1

    /** Whether Scanner testing's "Markup: offer Watermark" is on. */
    @JvmStatic fun offered(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).markupWatermark

    /** The nearest of [WIDTHS] to [width]. */
    @JvmStatic fun widthIndex(width: Float): Int = WIDTHS.indices.minByOrNull { kotlin.math.abs(WIDTHS[it] - width) } ?: FIT

    /**
     * The font size, in pixels, that makes the widest of [lines] [width] × the diagonal of a page
     * [w] × [h] pixels, given each line's width [measured] at a font size of 100.
     */
    @JvmStatic fun fontPixels(width: Float, w: Float, h: Float, measured: Float): Float {
        val diagonal = kotlin.math.hypot(w, h)
        return if (measured <= 0f) 1f else maxOf(1f, width * diagonal * 100f / measured)
    }

    /**
     * Degrees clockwise for Android's canvas: the watermark's [angle] (counter-clockwise on the
     * page as shown when it was made) turned by [pageTurn], the clockwise degrees the page has
     * turned since.
     */
    @JvmStatic fun canvasDegrees(angle: Float, pageTurn: Float): Float = pageTurn - angle

    /**
     * Whether a watermark turned [degrees] from the page as shown now is diagonal: a page turned a
     * quarter or half turn since adds a whole number of quarter turns, so only the remainder counts
     * (a level mark on a turned page reads 90 or 180 here and is still level).
     */
    @JvmStatic fun diagonal(degrees: Float): Boolean {
        val quarter = ((degrees % 90f) + 90f) % 90f
        return kotlin.math.abs(quarter - DIAGONAL) < 1f
    }

    /**
     * Whether (x, y) falls within [reach] of a box [bw] × [bh] centred on (cx, cy) and turned
     * [degrees] clockwise: what a tap on a turned watermark hits.
     */
    @JvmStatic fun hits(cx: Float, cy: Float, bw: Float, bh: Float, degrees: Float, x: Float, y: Float, reach: Float): Boolean {
        val r = Math.toRadians(-degrees.toDouble())
        val dx = x - cx
        val dy = y - cy
        val u = dx * kotlin.math.cos(r) - dy * kotlin.math.sin(r)
        val v = dx * kotlin.math.sin(r) + dy * kotlin.math.cos(r)
        return kotlin.math.abs(u) <= bw / 2 + reach && kotlin.math.abs(v) <= bh / 2 + reach
    }

    /** A watermark added or changed, without its words: how many characters, how wide, how see-through, how turned. */
    @JvmStatic fun logged(added: Boolean, characters: Int, width: Float, opacity: Float, angle: Float) {
        Diag.event(
            DiagArea.Scan,
            "markup_watermark",
            "change" to if (added) "added" else "edited",
            "chars" to characters,
            "width_pct" to Math.round(width * 100),
            "opacity_pct" to Math.round(opacity * 100),
            "angle" to Math.round(angle),
        )
    }

    /** A watermark removed from its dialog. */
    @JvmStatic fun removed() {
        Diag.event(DiagArea.Scan, "markup_watermark", "change" to "removed")
    }
}
