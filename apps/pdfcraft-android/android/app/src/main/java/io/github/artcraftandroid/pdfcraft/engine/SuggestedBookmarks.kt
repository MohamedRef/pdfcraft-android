package io.github.artcraftandroid.pdfcraft.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * One heading of `bookmark_suggest`, flattened for review: [depth] 0 is a top-level bookmark.
 * [left] and [top] are the place on the page the bookmark opens at, when the engine found one.
 */
internal data class SuggestedHeading(
    val title: String,
    val page: Int?,
    val depth: Int,
    val left: Double? = null,
    val top: Double? = null,
)

/** The headings of a `bookmark_suggest` result in document order, each with its nesting depth. */
internal fun suggestedHeadings(result: JSONObject): List<SuggestedHeading> {
    val out = ArrayList<SuggestedHeading>()
    fun walk(list: JSONArray?, depth: Int) {
        if (list == null) return
        for (i in 0 until list.length()) {
            val node = list.optJSONObject(i) ?: continue
            val page = if (node.isNull("page")) null else node.optInt("page", 0).takeIf { it >= 1 }
            val values = node.optJSONObject("view")?.takeIf { it.optString("type") == "XYZ" }?.optJSONArray("values")
            fun value(at: Int): Double? = if (values == null || values.isNull(at)) null else values.optDouble(at).takeIf { it.isFinite() }
            out += SuggestedHeading(node.optString("title"), page, depth, value(0), value(1))
            walk(node.optJSONArray("children"), depth + 1)
        }
    }
    walk(result.optJSONArray("bookmarks"), 0)
    return out
}

/**
 * The [chosen] headings, in document order, as `bookmark_import`'s nested `bookmarks`: each goes
 * under the nearest chosen heading before it that is less deep, so leaving a chapter out lifts its
 * sections up a level rather than dropping them.
 */
internal fun suggestedBookmarkTree(chosen: List<SuggestedHeading>): List<Map<String, Any?>> {
    class Node(val heading: SuggestedHeading) { val children = ArrayList<Node>() }
    val roots = ArrayList<Node>()
    val open = ArrayList<Node>()
    for (h in chosen) {
        while (open.isNotEmpty() && open.last().heading.depth >= h.depth) open.removeAt(open.lastIndex)
        val node = Node(h)
        (open.lastOrNull()?.children ?: roots) += node
        open += node
    }
    fun json(n: Node): Map<String, Any?> = buildMap {
        put("title", n.heading.title)
        put("page", n.heading.page)
        put("open", true)
        if (n.heading.left != null || n.heading.top != null) {
            put("view", mapOf("type" to "XYZ", "values" to listOf(n.heading.left, n.heading.top, null)))
        }
        if (n.children.isNotEmpty()) put("children", n.children.map(::json))
    }
    return roots.map(::json)
}

/** How many heading levels [headings] has: 1 when all are top-level, 0 when there are none. */
internal fun headingLevels(headings: List<SuggestedHeading>): Int = (headings.maxOfOrNull { it.depth } ?: -1) + 1

/**
 * The rows of [headings] at levels 1 to [levels] (#933), for the Levels menu: level 1 only, levels
 * 1–2, and so on. The same nesting rule then keeps each kept heading under its kept parent.
 */
internal fun headingsUpToLevel(headings: List<SuggestedHeading>, levels: Int): Set<Int> =
    headings.indices.filterTo(HashSet()) { headings[it].depth < levels }

/**
 * The depths heading [index] can be moved to (#947): the top level down to one below the heading
 * before it, so the list always reads as a tree. The first heading can only be top-level.
 */
internal fun headingDepthChoices(headings: List<SuggestedHeading>, index: Int): IntRange =
    if (index <= 0 || index !in headings.indices) 0..0 else 0..(headings[index - 1].depth + 1)

/**
 * [headings] with heading [index] moved to [depth] (#947), and the headings under it moved by as
 * much, so what was under it stays under it. Nothing goes above the top level.
 */
internal fun withHeadingDepth(headings: List<SuggestedHeading>, index: Int, depth: Int): List<SuggestedHeading> {
    if (index !in headings.indices) return headings
    val old = headings[index].depth
    val to = depth.coerceIn(headingDepthChoices(headings, index))
    if (to == old) return headings
    val delta = to - old
    val out = headings.toMutableList()
    out[index] = headings[index].copy(depth = to)
    var k = index + 1
    while (k < headings.size && headings[k].depth > old) {
        out[k] = headings[k].copy(depth = (headings[k].depth + delta).coerceAtLeast(0))
        k++
    }
    return out
}
