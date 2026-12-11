package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * The stroke weight PdfCraft draws Lucide's 24-unit icons with on phones: a little lighter than
 * Lucide's 2, for the thin outline look of a phone's tool bars.
 */
const val ICON_STROKE = 1.6f

/** A Lucide icon from its SVG path strings (see `LucideIconsTask` in app/build.gradle.kts). */
internal fun lucide(name: String, vararg paths: String): ImageVector {
    // Navigation follows layout direction; physical-direction tools (rotation, alignment, drawing) do not.
    val mirrorInRtl = name in setOf("arrow-left", "arrow-right", "chevron-left", "chevron-right")
    val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f, autoMirror = mirrorInRtl)
    for (d in paths) {
        b.addPath(
            pathData = PathParser().parsePathString(d).toNodes(),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = ICON_STROKE,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    return b.build()
}

/**
 * PdfCraft's own icons, drawn in Lucide's style (24-unit grid, strokes only) where Lucide has none
 * that fits, so that no two tools in the viewer's bars share an icon (#526).
 */
object PdfIcons {
    /** Squiggly underline: a letter with a wave under it, beside Underline's and Strikethrough's letters. */
    val SquigglyUnderline: ImageVector by lazy {
        lucide("squiggly-underline", "M6 3v6a6 6 0 0 0 12 0V3", "M3 20c1.5-2 3-2 4.5 0s3 2 4.5 0s3-2 4.5 0s3 2 4.5 0")
    }

    /** Draw's straight line: a slanted stroke (Fill & Sign's line mark is the level one, Lucide's minus). */
    val StraightLine: ImageVector by lazy { lucide("straight-line", "M5 19L19 5") }

    /** Measure's distance: a dimension line between two end marks (Draw's Ruler is Lucide's ruler). */
    val Distance: ImageVector by lazy { lucide("measure-distance", "M3 12h18", "M3 8v8", "M21 8v8") }

    /** Measure's perimeter: a pentagon's corners, its outline traced (Draw's connected lines are Lucide's spline). */
    val Perimeter: ImageVector by lazy {
        lucide(
            "measure-perimeter",
            "M9.12 5.08L12 3L14.88 5.08", "M18.12 7.42L21 9.5L20.04 13.02", "M18.96 16.98L18 20.5L14.16 20.5",
            "M9.84 20.5L6 20.5L5.04 16.98", "M3.96 13.02L3 9.5L5.88 7.42",
        )
    }

    /** Measure's area: a hatched pentagon (Draw's polygon is Lucide's plain pentagon). */
    val Area: ImageVector by lazy { lucide("measure-area", "M12 3L21 9.5L18 20.5H6L3 9.5Z", "M5 13l4-4", "M7.5 17.5l6-6", "M11 20l6.5-6.5") }

    // One icon per tool (2026-12-11): tools that shared another tool's icon get their own, drawn
    // in the same Lucide style.
    private const val PAGE = "M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"
    private const val PAGE_FOLD = "M14 2v6h6"

    /** Bates numbering: a page with a number sign (Edit PDF keeps the page and pen). */
    val BatesNumber: ImageVector by lazy { lucide("bates-number", PAGE, PAGE_FOLD, "M9 13h6", "M9 17h6", "M11 11l-1 8", "M14 11l-1 8") }

    /** Read handwriting: scan corners around a written word (Recognize keeps the scan of text lines). */
    val Handwriting: ImageVector by lazy {
        lucide(
            "read-handwriting",
            "M3 7V5a2 2 0 0 1 2-2h2", "M17 3h2a2 2 0 0 1 2 2v2", "M21 17v2a2 2 0 0 1-2 2h-2", "M7 21H5a2 2 0 0 1-2-2v-2",
            "M6.5 14.5c1.2-1 2-3.2 3.2-5c.8-1.2 1.6-.6 1.1.8c-.6 1.8-1.4 3.4-.8 4.2c.6.8 1.8-1.4 2.6-2.6c.6-.9 1.3-.6 1.1.4c-.2 1.1.1 2.2 1 2.2c.9 0 1.8-.9 2.6-1.8",
        )
    }

    /** Text in files: two pages with text lines. */
    val TextInFiles: ImageVector by lazy {
        lucide(
            "text-in-files",
            "M8 6V4a2 2 0 0 1 2-2h6l4 4v10a2 2 0 0 1-2 2h-2",
            "M4 10a2 2 0 0 1 2-2h6l4 4v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2z", "M7.5 14h5", "M7.5 17.5h5",
        )
    }

    /** More tools: three tiles and a plus (Organize keeps the four tiles). */
    val MoreTools: ImageVector by lazy {
        lucide(
            "more-tools",
            "M4 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z",
            "M15 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z",
            "M4 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z",
            "M17.5 14v7", "M14 17.5h7",
        )
    }

    /** Compress: a page pressed by two arrows (Backup keeps the zipped file). */
    val Compress: ImageVector by lazy {
        lucide("compress-pdf", PAGE, PAGE_FOLD, "M12 9.5v3.5", "m9.8 11 2.2 2.2 2.2-2.2", "M12 19.5V16", "m9.8 18 2.2-2.2 2.2 2.2")
    }

    /** Measure: a dimension line over a ruler (Draw's guides keep the slanted ruler). */
    val Measure: ImageVector by lazy {
        lucide(
            "measure-tool",
            "M3 5h18", "M3 3v4", "M21 3v4",
            "M4 11h16a1.5 1.5 0 0 1 1.5 1.5v6a1.5 1.5 0 0 1-1.5 1.5H4a1.5 1.5 0 0 1-1.5-1.5v-6A1.5 1.5 0 0 1 4 11z",
            "M7 11v3", "M11 11v4", "M15 11v3", "M19 11v4",
        )
    }

    /** Headers and footers (Marks): a page with a line at its top and its foot (Contents from tags keeps the H). */
    /** Protractor of the Draw bar: half circle on a base, with ticks and a needle (#1089). */
    val Protractor: ImageVector by lazy {
        lucide(
            "protractor",
            "M2 18h20", "M4 18a8 8 0 0 1 16 0",
            "M12 10v2", "m6.3 12.3 1.4 1.4", "m17.7 12.3-1.4 1.4", "m12 18 3.5-4.5",
        )
    }

    val PageMarks: ImageVector by lazy {
        lucide(
            "page-marks",
            "M6 2h12a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z",
            "M8 6h8", "M8 18h8", "M8 10.5h3", "M13 10.5h3", "M8 14h8",
        )
    }
}
