package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/**
 * The document grid's page order (#1057): moving one page by dragging it, and the Organize pages
 * orders. Plain lists, so the order is checked without a phone; [Store.reorder] saves it.
 */
internal object PageOrder {
    /** [order] with the item at [from] taken out and put back at [to]; out of range leaves it. */
    @JvmStatic
    fun <T> moved(order: List<T>, from: Int, to: Int): List<T> {
        if (from !in order.indices || to !in order.indices || from == to) return order.toList()
        val out = order.toMutableList()
        out.add(to, out.removeAt(from))
        return out
    }

    /**
     * [order] with the [picked] items reversed among their own places, the others staying put,
     * or the whole order reversed when fewer than two are picked (as the viewer's Reverse order).
     */
    @JvmStatic
    fun <T> reversed(order: List<T>, picked: Collection<T>): List<T> {
        val places = order.indices.filter { order[it] in picked }
        if (places.size < 2) return order.asReversed().toList()
        val out = order.toMutableList()
        val backwards = places.map { order[it] }.asReversed()
        places.forEachIndexed { k, place -> out[place] = backwards[k] }
        return out
    }

    /** Whether a second long press on the one selected page lifts it to be moved (ScanLab). */
    @JvmStatic
    fun dragOffered(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).gridMove

    /** Whether the grid makes every page whose tile is not its latest result again when it opens (#1123, ScanLab). */
    @JvmStatic
    fun remakeOffered(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).gridRemake

    /** A page was dragged from place [from] to [to] (0-based) of [pages]; [ms] the hold's length. */
    @JvmStatic
    fun logMoved(from: Int, to: Int, pages: Int, ms: Long) =
        Diag.event(DiagArea.Scan, "grid_page_moved", "from" to from, "to" to to, "pages" to pages, "ms" to ms)

    /** An Organize pages action on [count] selected pages of [pages]. */
    @JvmStatic
    fun logOrganized(action: String, count: Int, pages: Int) =
        Diag.event(DiagArea.Scan, "grid_pages_organized", "action" to action, "count" to count, "pages" to pages)
}
