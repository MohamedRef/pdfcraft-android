package io.github.artcraftandroid.pdfcraft.scanner

import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea

/** Records the saved per-page renderer choices without including page content or identifiers. */
internal object ProScanOptionsDiagnostics {
    @JvmStatic fun saved(filter: Int, options: Int) {
        Diag.event(
            DiagArea.Scan,
            if (filter == 3) "pro_scan_options" else "page_filter_options",
            "filter" to filter,
            "flatten" to ProScanOptions.has(options, ProScanOptions.FLATTEN),
            "fill_margins" to ProScanOptions.has(options, ProScanOptions.FILL),
            "remove_fingers" to ProScanOptions.removeFingers(filter, options),
        )
    }
}
