package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea

/**
 * Moving pages in Pages by holding and dragging them (#1099): one page, or every selected page
 * when the held one is selected. Plain functions, so the places are checked without a phone.
 *
 * A *slot* is a gap between pages: slot 0 is before the first page, slot n after the last.
 */
internal object PageDrag {
    /**
     * Where the finger at [finger] would drop, given the page cards on screen ([cards], by page
     * index, in the grid's own coordinates): the card nearest the finger, and which side of it.
     * Null when no card is on screen.
     */
    fun dropAt(cards: Map<Int, Rect>, finger: Offset): DropMark? {
        if (cards.isEmpty()) return null
        // the row under the finger (or the nearest one), then the nearest card in it
        val nearestRow = cards.values.minBy { rowDistance(it, finger.y) }
        val row = cards.filter { (_, r) -> r.top == nearestRow.top }
        val (index, card) = row.entries.minBy { (_, r) -> columnDistance(r, finger.x) }
        return DropMark(index, after = finger.x >= card.center.x)
    }

    private fun rowDistance(r: Rect, y: Float): Float = when {
        y < r.top -> r.top - y
        y > r.bottom -> y - r.bottom
        else -> 0f
    }

    private fun columnDistance(r: Rect, x: Float): Float = when {
        x < r.left -> r.left - x
        x > r.right -> x - r.right
        else -> 0f
    }

    /**
     * The engine's `page_move` `to` (1-based) that puts [pages] (0-based, any order) at [slot] of
     * [count] pages, or null when they are there already. `page_move` counts `to` among the pages
     * left once the moved ones are taken out (organize::move_pages), so the moved pages before
     * the slot don't count.
     */
    fun moveTo(pages: Collection<Int>, slot: Int, count: Int): Int? {
        val moving = pages.filter { it in 0 until count }.toSortedSet()
        if (moving.isEmpty() || slot !in 0..count) return null
        val at = slot - moving.count { it < slot }
        if (moved((0 until count).toList(), moving, at) == (0 until count).toList()) return null
        return at + 1
    }

    /** [order] with the items at [picked] places taken out, kept in order, and put back at [at] among the rest. */
    fun <T> moved(order: List<T>, picked: Collection<Int>, at: Int): List<T> {
        val moving = picked.filter { it in order.indices }.toSortedSet()
        val rest = order.filterIndexed { i, _ -> i !in moving }.toMutableList()
        rest.addAll(at.coerceIn(0, rest.size), moving.map { order[it] })
        return rest
    }

    /** How far the grid scrolls this frame with the finger at [y] in a grid [height] tall: up near the top, down near the bottom. */
    fun edgeStep(y: Float, height: Float, edge: Float, fastest: Float): Float = when {
        edge <= 0f || height <= 0f -> 0f
        y < edge -> -fastest * ((edge - y) / edge).coerceIn(0f, 1f)
        y > height - edge -> fastest * ((y - (height - edge)) / edge).coerceIn(0f, 1f)
        else -> 0f
    }

    /**
     * Pages were lifted and let go: [pages] (0-based) over [slot] of [count] (-1 none); [ms] the
     * drag's length, [scrolled] whether the grid scrolled by itself, [moved] whether they moved.
     */
    fun logMoved(pages: List<Int>, slot: Int, count: Int, ms: Long, scrolled: Boolean, moved: Boolean) =
        Diag.event(DiagArea.Pages, "pages_dragged", "pages" to pages.size, "first" to pages.firstOrNull(), "slot" to slot, "count" to count, "ms" to ms, "scrolled" to scrolled, "moved" to moved)
}

/** The drop marker: beside page [index], on its trailing side when [after]. */
internal data class DropMark(val index: Int, val after: Boolean) {
    /** The gap between pages it stands for. */
    val slot: Int get() = if (after) index + 1 else index
}
