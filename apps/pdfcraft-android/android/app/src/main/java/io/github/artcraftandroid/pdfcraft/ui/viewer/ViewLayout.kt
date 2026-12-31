package io.github.artcraftandroid.pdfcraft.ui.viewer

import io.github.artcraftandroid.pdfcraft.ui.OpenLayout

/** Automatic two pages: when the window is landscape and at least this wide (dp), as a tablet held sideways is. */
const val AUTO_SPREAD_MIN_WIDTH_DP = 840

/**
 * The pages shown side by side in a window [widthDp] × [heightDp]: [chosen] where it fits, or
 * with [auto], two pages in a wide landscape window and one otherwise (#152). [pageWidthDp] is
 * what the panels beside the page leave of the window: automatic pages go by that (#1384).
 */
fun shownSpread(chosen: Spread, auto: Boolean, widthDp: Int, heightDp: Int, pageWidthDp: Int = widthDp): Spread = when {
    auto -> if (pageWidthDp >= AUTO_SPREAD_MIN_WIDTH_DP && widthDp > heightDp) Spread.TwoUp else Spread.Single
    spreadFits(widthDp) -> chosen
    else -> Spread.Single
}

/**
 * How a document's pages are laid out: the page mode and the spread, or automatic two pages, and
 * whether the continuous view fits every page to the width ([fitEach]: null decides from the
 * pages, #524), and whether they follow each other right to left ([rightToLeft]: null goes by the
 * file, #1219), and whether the blank strips at the sides are left out ([trim], #1388). Remembered for each document (#152), as text such as "Continuous:TwoUp" or
 * "Continuous:Single:FitEach" or "SinglePage:TwoUp:RightToLeft".
 */
data class ViewLayout(val mode: PageMode, val spread: Spread, val autoSpread: Boolean = false, val fitEach: Boolean? = null, val rightToLeft: Boolean? = null, val trim: Boolean = false) {
    fun encode(): String = "${mode.name}:${if (autoSpread) AUTO else spread.name}" + when (fitEach) {
        null -> ""
        true -> ":$FIT_EACH"
        false -> ":$ONE_SCALE"
    } + when (rightToLeft) {
        null -> ""
        true -> ":$RIGHT_TO_LEFT"
        false -> ":$LEFT_TO_RIGHT"
    } + if (trim) ":$TRIM" else ""

    /**
     * The initial view this layout writes into the file, so other readers open it the same way;
     * null when PDF has no such layout (pages in a row, or automatic two pages). PDF has no
     * fit-each-page-to-the-width either: that stays remembered in the app only.
     */
    fun openLayout(): OpenLayout? {
        if (autoSpread) return null
        return when (mode) {
            PageMode.Horizontal -> null
            PageMode.Continuous -> when (spread) {
                Spread.Single -> OpenLayout.Continuous
                Spread.TwoUp -> OpenLayout.TwoUpContinuous
                Spread.TwoUpCover -> OpenLayout.TwoUpContinuousCover
            }
            PageMode.SinglePage -> when (spread) {
                Spread.Single -> OpenLayout.Single
                Spread.TwoUp -> OpenLayout.TwoUp
                Spread.TwoUpCover -> OpenLayout.TwoUpCover
            }
        }
    }

    companion object {
        private const val AUTO = "Auto"
        private const val FIT_EACH = "FitEach"
        private const val ONE_SCALE = "OneScale"
        private const val RIGHT_TO_LEFT = "RightToLeft"
        private const val LEFT_TO_RIGHT = "LeftToRight"
        private const val TRIM = "TrimMargins"

        /** A remembered layout, or null when there is none or it can't be read. */
        fun decode(s: String?): ViewLayout? {
            val parts = s?.split(':')?.takeIf { it.size in 2..5 } ?: return null
            val mode = PageMode.entries.firstOrNull { it.name == parts[0] } ?: return null
            // layouts remembered before #524 have no third part: decided from the pages; before #1219
            // none for the direction: decided from the file
            var fit: Boolean? = null
            var rtl: Boolean? = null
            var trim = false
            for (part in parts.drop(2)) when (part) {
                FIT_EACH -> fit = true
                ONE_SCALE -> fit = false
                RIGHT_TO_LEFT -> rtl = true
                LEFT_TO_RIGHT -> rtl = false
                TRIM -> trim = true
                else -> return null
            }
            if (parts[1] == AUTO) return ViewLayout(mode, Spread.Single, autoSpread = true, fitEach = fit, rightToLeft = rtl, trim = trim)
            val spread = Spread.entries.firstOrNull { it.name == parts[1] } ?: return null
            return ViewLayout(mode, spread, fitEach = fit, rightToLeft = rtl, trim = trim)
        }

        /** The layout a file's initial view asks for, or null when it leaves it to the reader. */
        fun of(open: OpenLayout): ViewLayout? = when (open) {
            OpenLayout.Default -> null
            OpenLayout.Single -> ViewLayout(PageMode.SinglePage, Spread.Single)
            OpenLayout.Continuous -> ViewLayout(PageMode.Continuous, Spread.Single)
            OpenLayout.TwoUp -> ViewLayout(PageMode.SinglePage, Spread.TwoUp)
            OpenLayout.TwoUpContinuous -> ViewLayout(PageMode.Continuous, Spread.TwoUp)
            OpenLayout.TwoUpCover -> ViewLayout(PageMode.SinglePage, Spread.TwoUpCover)
            OpenLayout.TwoUpContinuousCover -> ViewLayout(PageMode.Continuous, Spread.TwoUpCover)
        }
    }
}
