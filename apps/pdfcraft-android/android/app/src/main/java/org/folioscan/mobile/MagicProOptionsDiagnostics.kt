package org.folioscan.mobile

import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea

/** Records the saved per-page renderer choices without including page content or identifiers. */
internal object MagicProOptionsDiagnostics {
    @JvmStatic fun saved(options: Int) {
        Diag.event(
            DiagArea.Scan,
            "magic_pro_options",
            "flatten" to MagicProOptions.has(options, MagicProOptions.FLATTEN),
            "fill_margins" to MagicProOptions.has(options, MagicProOptions.FILL),
            "remove_fingers" to MagicProOptions.has(options, MagicProOptions.FINGERS),
        )
    }
}
