package io.github.artcraftandroid.pdfcraft.ui.viewer

import io.github.artcraftandroid.pdfcraft.core.DocumentInfo

/** What the ticks need to know of a document's state: its pages and the steps Undo and Redo would take. */
internal data class PagesState(val generation: ULong, val pages: Int, val undo: String?, val redo: String?) {
    constructor(info: DocumentInfo) : this(info.generation, info.pages.size, info.undo, info.redo)
}

/** The engine's names of the steps that put pages at other places (crates/engine/src/edit/labels.rs). */
private val MOVES_PAGES = listOf("Delete page", "Move page", "Reverse pages", "Insert ", "Duplicate page", "Add a page")

/**
 * The [ticks] of the Pages grid (page indices) once [before] has become [after] (#1274). Pages put
 * in at [insertedAt] push the ticks after them along; a step that moves no page (turn, crop,
 * labels) leaves them, done or undone. After any other step the ticked pages can't be told, and
 * no tick is better than one on another page: the next Delete would take that page.
 */
internal fun ticksAfter(ticks: Set<Int>, before: PagesState, after: PagesState, insertedAt: Int?): Set<Int> {
    // the same steps over the same pages: nothing changed, or it was saved
    if (after.pages == before.pages && after.undo == before.undo && after.redo == before.redo) return ticks
    // a new step empties Redo, so a step there that Undo named before was just undone
    val undone = after.redo != null && after.redo == before.undo
    val added = after.pages - before.pages
    if (insertedAt != null && added > 0 && !undone) return ticks.mapTo(HashSet()) { if (it >= insertedAt) it + added else it }
    if (added != 0 || after.generation - before.generation != 1uL) return emptySet()
    val step = (if (undone) after.redo else after.undo) ?: return emptySet()
    return if (MOVES_PAGES.any { step.startsWith(it) }) emptySet() else ticks
}

/** The [ticks] after the pages were put in a new [order]: the old index of each page, by its new place. */
internal fun ticksInOrder(ticks: Set<Int>, order: List<Int>): Set<Int> =
    order.indices.filterTo(HashSet()) { order[it] in ticks }

/** The [ticks] after each of the [split] pages became two: both halves are ticked, and the others stay on their pages (#1290). */
internal fun ticksAfterSplit(ticks: Set<Int>, split: Set<Int>): Set<Int> = ticks.flatMapTo(LinkedHashSet()) { page ->
    val first = page + split.count { it < page }
    if (page in split) listOf(first, first + 1) else listOf(first)
}

/** How many [card]-wide pages, [gap] apart, fit across [width] with [side] at each end, and never fewer than [least]. */
internal fun pageColumns(width: Float, side: Float, gap: Float, card: Float, least: Int): Int =
    ((width - 2 * side + gap) / (card + gap)).toInt().coerceAtLeast(least)
