package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/** The blank strips at the left and right of a page, as shares of its width. */
data class SideTrim(val left: Float, val right: Float) {
    val kept: Float get() = 1f - left - right

    companion object {
        val None = SideTrim(0f, 0f)
    }
}

/** A drawn column with this much blank beside the text stays, so letters don't touch the screen's edge. */
private const val TRIM_AIR = 0.02f

/** How far (of 255) a point's brightness is from the paper's before it counts as something on the page. */
private const val TRIM_INK = 28

/**
 * The blank strips beside what a page shows, from its small picture ([rgba], [width] × [height]).
 * The paper is what most of the corners show, so a dark or tinted page works as a white one does;
 * a scan's shadow at an edge counts as content and stays. Null for an empty page.
 */
fun blankSides(rgba: ByteArray, width: Int, height: Int): SideTrim? {
    if (width < 8 || height < 8 || rgba.size < width * height * 4) return null
    fun light(x: Int, y: Int): Int {
        val o = (y * width + x) * 4
        return ((rgba[o].toInt() and 255) * 3 + (rgba[o + 1].toInt() and 255) * 6 + (rgba[o + 2].toInt() and 255)) / 10
    }
    val corners = listOf(light(2, 2), light(width - 3, 2), light(2, height - 3), light(width - 3, height - 3)).sorted()
    val paper = (corners[1] + corners[2]) / 2
    fun inked(x: Int): Boolean {
        for (y in 0 until height) if (abs(light(x, y) - paper) > TRIM_INK) return true
        return false
    }
    val first = (0 until width).firstOrNull { inked(it) } ?: return null
    val last = (width - 1 downTo first).first { inked(it) }
    return SideTrim(first.toFloat() / width, (width - 1 - last).toFloat() / width)
}

/**
 * What the continuous view leaves out at the sides of each page (#1388). A book's text sits in the
 * same place on its odd pages and on its even ones, so each page leaves out what is usual for its
 * kind ([odd], [even]), and less where something of its own ([measured]) stands further out: a
 * short last line never moves, and nothing found on a page is cut. Pages not looked at yet get the
 * usual. [textWidth] is the usual width left, in points: pages share its scale.
 */
class PageTrims private constructor(private val measured: Map<Int, SideTrim>, private val even: SideTrim, private val odd: SideTrim, val textWidth: Float) {
    fun of(page: Int): SideTrim {
        val usual = if (page % 2 == 0) even else odd
        val own = measured[page] ?: return usual
        return SideTrim(min(usual.left, own.left), min(usual.right, own.right))
    }

    /** With more pages looked at; the usual margins and the scale stay as they were. */
    fun with(more: Map<Int, SideTrim>): PageTrims = PageTrims(measured + more, even, odd, textWidth)

    companion object {
        /** From a sample of [pages] looked at ([found]: only pages with something on them), or null with none. */
        fun of(pages: List<PageSize>, found: Map<Int, SideTrim>): PageTrims? {
            if (found.isEmpty() || pages.isEmpty()) return null
            fun usual(rest: Int): SideTrim {
                val kind = found.filterKeys { it % 2 == rest }.values.ifEmpty { found.values }
                fun middle(of: List<Float>) = of.sorted().let { it[(it.size - 1) / 2] }
                return SideTrim(middle(kind.map { it.left }), middle(kind.map { it.right }))
            }
            val even = usual(0)
            val odd = usual(1)
            val width = found.keys.map { pages[it].width }.sorted().let { it[it.size / 2] }.coerceAtLeast(1f)
            return PageTrims(found, even, odd, width * max(even.kept, odd.kept).coerceAtLeast(0.3f))
        }

        /** [blank] less the air kept beside the text. */
        fun aired(blank: SideTrim) = SideTrim((blank.left - TRIM_AIR).coerceAtLeast(0f), (blank.right - TRIM_AIR).coerceAtLeast(0f))

        /** The pages looked at first: those around [page], and some through the document. */
        fun sample(count: Int, page: Int): List<Int> =
            ((page - 1..page + 2) + (1..8).map { count * it / 9 }).filter { it in 0 until count }.distinct()
    }
}

/** Keeps [doc]'s margins out of the way while its option is on and no tool that writes on the page is out (#1388). */
@Composable
internal fun TrimMargins(vm: AppViewModel, doc: OpenDocument, reading: Boolean) {
    val v = doc.viewer
    val on = v.trimChoice && reading
    LaunchedEffect(doc, on, doc.pageGenerations, v.pages) {
        if (!on) {
            v.showTrims(null)
            return@LaunchedEffect
        }
        val eng = vm.engine ?: return@LaunchedEffect
        val looked = HashSet<Int>()

        suspend fun look(pages: List<Int>): Map<Int, SideTrim> {
            val out = HashMap<Int, SideTrim>()
            for (p in pages) {
                if (!looked.add(p)) continue
                val size = v.pages.getOrNull(p) ?: continue
                try {
                    val blank = withContext(eng.thumbnails) {
                        val r = eng.session.renderPage(doc.id, p.toUInt(), TRIM_PICTURE_PX / size.width.coerceAtLeast(1f), null)
                        blankSides(r.rgba, r.width.toInt(), r.height.toInt())
                    } ?: continue
                    out[p] = PageTrims.aired(withComments(blank, size, doc, p))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // a page that can't be drawn is never cut
                    out[p] = SideTrim.None
                }
            }
            return out
        }

        val start = System.nanoTime()
        var trims = PageTrims.of(v.pages, look(PageTrims.sample(v.pages.size, v.currentPage))) ?: return@LaunchedEffect
        v.showTrims(trims)
        Diag.event(DiagArea.Viewer, "trim_margins", "doc" to doc.diagNumber, "pages" to looked.size, "ms" to (System.nanoTime() - start) / 1_000_000)
        snapshotFlow { v.visiblePages(extra = 2f) }.distinctUntilChanged().collect { near ->
            val more = look(near.toList())
            if (more.isNotEmpty()) {
                trims = trims.with(more)
                v.showTrims(trims)
            }
        }
    }
}

/** [blank] less where the page's comments stand: the app draws some of them itself. */
private fun withComments(blank: SideTrim, size: PageSize, doc: OpenDocument, page: Int): SideTrim {
    var left = blank.left
    var right = blank.right
    for (c in doc.comments) if (c.page.toInt() == page && c.rect.size == 4) {
        left = min(left, (c.rect[0] / size.width).coerceIn(0f, 1f))
        right = min(right, (1f - c.rect[2] / size.width).coerceIn(0f, 1f))
    }
    return SideTrim(left, right)
}

private const val TRIM_PICTURE_PX = 360f
