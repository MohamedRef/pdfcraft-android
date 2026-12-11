package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import io.github.artcraftandroid.pdfcraft.ui.pdfColors

/**
 * The Draw bar's pens (#1090 thread): each pen stands up from the bar with its tip up, a body in the app's neutrals with a thin outline like its line icons, a band in the ink colour, and a nib shaped like the line it draws
 * (ball, slit steel nib, broad square-cut italic nib, sharpened wood, bristles, chisel). Flat
 * colours, no shine (owner, 2026-12-11).
 *
 * Drawn on a 30 × 40 grid, tip at the top; the body runs past the bottom and is cut by the
 * button, so a pen can rise when it is selected.
 */
internal object PenArt {
    const val GRID_W = 30f
    const val GRID_H = 40f

    /** What a part is filled with. */
    enum class Fill { Body, Cone, Steel, Band, Wood, Section, Ink, Bristles }

    sealed interface Part
    data class Shape(val fill: Fill, val path: Path) : Part
    data class Line(val from: Offset, val to: Offset, val width: Float) : Part
    data class Dot(val center: Offset, val radius: Float) : Part

    private fun p(d: String): Path = PathParser().parsePathString(d).toPath()

    private val ballpoint by lazy {
        listOf(
            Shape(Fill.Body, p("M10.5 22h9v21h-9z")),
            Shape(Fill.Band, p("M10.5 22h9v4.2h-9z")),
            Shape(Fill.Cone, p("M10.5 22C10.4 16.6 12.2 12 13.6 9h2.8c1.4 3 3.2 7.6 3.1 13z")),
            Shape(Fill.Steel, p("M13.9 9l.4-2.6h1.4l.4 2.6z")),
            Dot(Offset(15f, 5.6f), 1.1f),
        )
    }
    private val fountain by lazy {
        listOf(
            Shape(Fill.Body, p("M9 21h12v22H9z")),
            Shape(Fill.Band, p("M9 21h12v4.2H9z")),
            Shape(Fill.Section, p("M10 17.5h10V21H10z")),
            Shape(Fill.Steel, p("M10.2 17.5C8.4 14 9.2 10.4 11.4 7.6C12.6 6 14 4.2 15 2.2c1 2 2.4 3.8 3.6 5.4c2.2 2.8 3 6.4 1.2 9.9z")),
            Line(Offset(15f, 3.6f), Offset(15f, 12f), 1.2f),
            Dot(Offset(15f, 12.6f), 1.05f),
        )
    }
    private val calligraphy by lazy {
        listOf(
            Shape(Fill.Body, p("M9.5 21h11v22h-11z")),
            Shape(Fill.Band, p("M9.5 21h11v4.2h-11z")),
            Shape(Fill.Section, p("M10.2 17.5h9.6V21h-9.6z")),
            Shape(Fill.Steel, p("M10.6 17.5C9.2 14 9.8 10.4 11.4 7.6c.6-1 .9-1.8.9-2.6L17.7 4.6c0 .8.3 1.6.9 2.6c1.6 2.8 2.2 6.4.8 9.9z")),
            Shape(Fill.Ink, p("M12.2 3.3 17.8 2.7 17.7 4.6 12.3 5z")),
            Line(Offset(15f, 5.6f), Offset(15f, 11.8f), 1.1f),
            Dot(Offset(15f, 12.6f), 1f),
        )
    }
    private val pencil by lazy {
        listOf(
            Shape(Fill.Body, p("M9.5 20h11v23h-11z")),
            Shape(Fill.Band, p("M9.5 30h11v4.2h-11z")),
            Shape(Fill.Steel, p("M9.5 25h11v5h-11z")),
            Shape(Fill.Wood, p("M9.5 20c1.8-.9 3.7-.9 5.5 0c1.8-.9 3.7-.9 5.5 0L15 4z")),
            Shape(Fill.Ink, p("M13 9.8 15 4l2 5.8c-1.3-.4-2.7-.4-4 0z")),
        )
    }
    private val brush by lazy {
        listOf(
            Shape(Fill.Body, p("M11.4 26h7.2l.9 17h-9z")),
            Shape(Fill.Band, p("M11.2 30h7.6v4.2h-7.6z")),
            Shape(Fill.Steel, p("M10.6 19h8.8v7h-8.8z")),
            Shape(Fill.Bristles, p("M10.6 19c-.8-5.6 1.2-10.6 4.4-16.4c3.2 5.8 5.2 10.8 4.4 16.4z")),
        )
    }
    private val highlighter by lazy {
        listOf(
            Shape(Fill.Body, p("M7.5 23h15v20h-15z")),
            Shape(Fill.Band, p("M7.5 23h15v6h-15z")),
            Shape(Fill.Cone, p("M7.5 23C7.8 19.4 9.6 17.2 10.5 15.5h9c.9 1.7 2.7 3.9 3 7.5z")),
            Shape(Fill.Ink, p("M11.6 15.5V8.4l6.8-3v10.1z")),
        )
    }

    fun parts(style: InkStyle): List<Part> = when (style) {
        InkStyle.Ballpoint -> ballpoint
        InkStyle.Fountain -> fountain
        InkStyle.Calligraphy -> calligraphy
        InkStyle.Pencil -> pencil
        InkStyle.Brush -> brush
        InkStyle.Highlighter -> highlighter
    }

    /** A part's flat colour (the owner wants no shine; the bounds are kept for a later shading). */
    @Suppress("UNUSED_PARAMETER")
    fun barrel(c: Color, left: Float, right: Float, k: Float = 0f): Brush = androidx.compose.ui.graphics.SolidColor(c)
}

/** Draws [style]'s pen with [ink], [scale] pixels to a grid unit (the box's width by default), [lift] grid units down. */
internal fun DrawScope.drawStandingPen(style: InkStyle, ink: Color, dark: Boolean, lift: Float = 0f, scale: Float = size.width / PenArt.GRID_W) {
    val s = scale
    // The app's own neutrals, with a thin outline like its line icons; calmer in dark mode.
    val grey = if (dark) Color(0xFF3C3C3C) else Color(0xFFECECEC)
    val cone = if (dark) Color(0xFF4A4A4A) else Color(0xFFF7F7F7)
    val steel = if (dark) Color(0xFF9EA3AA) else Color(0xFFD5D9DF)
    val section = if (dark) Color(0xFF1D1D1D) else Color(0xFF5E5E5E)
    val outline = if (dark) Color(0xFF7C7C7C) else Color(0xFF222222)
    val wood = Color(0xFFEFCFA2)
    val solidInk = ink.copy(alpha = 1f)
    withTransform({
        translate(0f, lift * s)
        scale(s, s, Offset.Zero)
    }) {
        for (part in PenArt.parts(style)) when (part) {
            is PenArt.Shape -> {
                val b = part.path.getBounds()
                val brush: Brush = when (part.fill) {
                    PenArt.Fill.Body -> PenArt.barrel(grey, b.left, b.right)
                    PenArt.Fill.Cone -> PenArt.barrel(cone, b.left, b.right)
                    PenArt.Fill.Steel -> PenArt.barrel(steel, b.left, b.right, 0.2f)
                    PenArt.Fill.Band -> PenArt.barrel(solidInk, b.left, b.right, 0.25f)
                    PenArt.Fill.Wood -> PenArt.barrel(wood, b.left, b.right, 0.18f)
                    PenArt.Fill.Section -> androidx.compose.ui.graphics.SolidColor(section)
                    PenArt.Fill.Ink -> androidx.compose.ui.graphics.SolidColor(solidInk)
                    PenArt.Fill.Bristles -> Brush.verticalGradient(
                        0f to solidInk,
                        1f to lerp(solidInk, Color.White, 0.55f).copy(alpha = 0.9f),
                        startY = b.top,
                        endY = b.bottom,
                    )
                }
                drawPath(part.path, brush)
                drawPath(part.path, outline, style = Stroke(width = 1.1f, join = StrokeJoin.Round))
            }
            is PenArt.Line -> drawLine(solidInk, part.from, part.to, part.width, cap = StrokeCap.Round)
            is PenArt.Dot -> drawCircle(solidInk, part.radius, part.center)
        }
    }
}

/**
 * A Draw bar pen: [style]'s pen standing in its button, in [ink]. The selected pen ([raised])
 * stands higher than the rest, the way a pen is lifted from a tray.
 */
@Composable
internal fun StandingPen(ink: Color, style: InkStyle, raised: Boolean, modifier: Modifier = Modifier) {
    val dark = pdfColors.dark
    Canvas(modifier.clipToBounds()) {
        drawStandingPen(style, ink, dark, lift = if (raised) 0.5f else 6f)
    }
}
