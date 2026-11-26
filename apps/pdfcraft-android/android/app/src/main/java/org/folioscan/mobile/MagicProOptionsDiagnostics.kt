package org.folioscan.mobile

import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea

/** Records the saved per-page renderer choices without including page content or identifiers. */
internal object MagicProOptionsDiagnostics {
    @JvmStatic fun saved(filter: Int, options: Int) {
        Diag.event(
            DiagArea.Scan,
            if (filter == 3) "magic_pro_options" else "page_filter_options",
            "filter" to filter,
            "flatten" to MagicProOptions.has(options, MagicProOptions.FLATTEN),
            "fill_margins" to MagicProOptions.has(options, MagicProOptions.FILL),
            "remove_fingers" to MagicProOptions.removeFingers(filter, options),
        )
    }
}
