package io.github.artcraftandroid.pdfcraft.ui.viewer

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Immutable page coordinates (points, origin at the top left) used only for reading. */
internal data class ReadBox(val x: Float, val y: Float, val end: Float, val bottom: Float) {
    val height get() = bottom - y
    val width get() = end - x
    fun union(b: ReadBox) = ReadBox(min(x, b.x), min(y, b.y), max(end, b.end), max(bottom, b.bottom))
    fun overlap(b: ReadBox) = (min(end, b.end) - max(x, b.x)).coerceAtLeast(0f) *
        (min(bottom, b.bottom) - max(y, b.y)).coerceAtLeast(0f)
    fun clip(w: Float, h: Float) = ReadBox(max(x, 0f), max(y, 0f), min(end, w), min(bottom, h))
        .takeIf { it.width > 0 && it.height > 0 && it.width.isFinite() && it.height.isFinite() }
}

internal data class ReadPart(
    val box: ReadBox,
    val text: String = "",
    val bold: Boolean = false,
    val italic: Boolean = false,
    val heading: Boolean = false,
    /** Set when this is a table; [text] is then all its cells' text. */
    val table: ReadTable? = null,
    /** Where on the page each character of [text] is from. */
    val glyphs: ReadGlyphs? = null,
    /** Where [text] is set heavier or slanted, when it is not so throughout. */
    val emphasis: List<ReadSpan> = emptyList(),
) {
    val figure get() = text.isEmpty()
}

internal data class ReadPage(val width: Float, val height: Float, val parts: List<ReadPart>)

/** One run of the page's text as the editor lists it: where it is, and its font's name. */
internal data class ReadStyle(val box: ReadBox, val font: String) {
    val bold get() = font.contains("Bold", true)
    val italic get() = font.contains("Italic", true) || font.contains("Oblique", true)
}

/** Bold or italic when most of the line is: a few emphasized words do not carry the rest with them. */
internal fun ReadPart.emphasized(styles: List<ReadStyle>): ReadPart {
    var covered = 0f
    var bold = 0f
    var italic = 0f
    for (s in styles) {
        val shared = s.box.overlap(box)
        if (shared <= 0f) continue
        covered += shared
        if (s.bold) bold += shared
        if (s.italic) italic += shared
    }
    if (covered < .35f * box.width * box.height) return copy(bold = false, italic = false)
    return copy(bold = bold > covered / 2, italic = italic > covered / 2)
}

/**
 * The line height most of the page's text is set in. Counted by characters, not lines: a page
 * with many short labels or table cells would otherwise turn its ordinary text into headings.
 */
internal fun bodyHeight(lines: List<ReadPart>): Float {
    val half = lines.sumOf { it.text.length } / 2f
    var seen = 0
    for (line in lines.sortedBy { it.box.height }) {
        seen += line.text.length
        if (seen >= half) return line.box.height
    }
    return 12f
}

/** Cap one figure at one megapixel and all figures on one page at two megapixels. */
internal fun readerFigureBudget(count: Int): Int = minOf(1_048_576, 2_097_152 / max(1, count))

private val digits = Regex("""\p{Nd}+""")
internal val listStart = Regex("""^(?:[•‣▪◦–—-]|\(?\p{Nd}+[.)]|[A-Za-z]\d+)\s""")
private val spaces = Regex("""[\p{Zs}\t\u000B\u000C]+""")

// PDF producers often use tabs, narrow non-breaking spaces and padding to place words.
// Normalize within a prose run only. Column boundaries are identified before this step.
internal fun readingText(text: String): String = text.replace(spaces, " ").trim()

internal fun readingRtl(text: String): Boolean {
    for (c in text) when (c.directionality) {
        CharDirectionality.LEFT_TO_RIGHT -> return false
        CharDirectionality.RIGHT_TO_LEFT, CharDirectionality.RIGHT_TO_LEFT_ARABIC -> return true
        else -> Unit
    }
    return false
}

/** The text of a line end [a] and of the line after it, [b]. */
internal fun connect(a: String, b: String): String {
    if (a.endsWith('\u00ad') || ((a.endsWith('-') || a.endsWith('\u2010')) && a.getOrNull(a.lastIndex - 1)?.isLowerCase() == true &&
            b.firstOrNull()?.isLowerCase() == true &&
            // "sim-to-" + "real" keeps its own hyphens
            '-' !in a.dropLast(1).substringAfterLast(' '))) return a.dropLast(1) + b
    fun compact(c: Char) = c in '\u3400'..'\u9fff' || c in '\u3040'..'\u30ff'
    // "15–" + "40", "Non-" + "Commercial" and "WarpDoc/" + "DocReal" are one word; "yes /" + "no" is not
    val tied = a.last() in "-\u2010\u2013/" && a.getOrNull(a.lastIndex - 1)?.isLetterOrDigit() == true && b.first().isLetterOrDigit()
    return if (tied || (compact(a.last()) && compact(b.first()))) a + b else "$a $b"
}

/** This text with [next], what comes after it in the same paragraph. */
internal fun ReadPart.joined(next: ReadPart): ReadPart {
    val whole = connect(text, next.text)
    val head = whole.length - next.text.length
    fun ReadPart.spans() = emphasis.ifEmpty { if (bold || italic) listOf(ReadSpan(0, text.length, bold, italic)) else emptyList() }
    val mixed = emphasis.isNotEmpty() || next.emphasis.isNotEmpty() || bold != next.bold || italic != next.italic
    return copy(
        text = whole,
        glyphs = glyphs?.let { g -> next.glyphs?.let { g.joined(it, whole.length) } },
        bold = bold && !mixed, italic = italic && !mixed,
        emphasis = if (!mixed) emptyList() else
            spans().map { it.copy(end = minOf(it.end, head)) } + next.spans().map { it.copy(start = it.start + head, end = it.end + head) },
    )
}

/**
 * Whether [line] ended where it did only because [next]'s first word had no room left in the column,
 * whose lines are [column]: it is then the same paragraph, however much of either is bold. A title
 * ends short of the edge.
 */
private fun wraps(line: ReadPart, next: ReadPart, column: List<ReadPart>): Boolean {
    if (line.text.last() in ".!?؟…。！：:؛") return false
    val lines = column.filter { !it.figure && it.table == null }
    val room = if (readingRtl(line.text)) line.box.x - lines.minOf { it.box.x } else lines.maxOf { it.box.end } - line.box.end
    val word = next.text.substringBefore(' ').length + 1
    return room < 1.1f * word * next.box.width / next.text.length
}

/** Do not suppress a line on its wording alone: it must recur on the same edge of a neighbour. */
internal fun ReadPage.margin(p: ReadPart): String? {
    if (p.figure || p.table != null || p.heading || p.text.length > 120) return null
    val edge = when {
        p.box.bottom <= height * .10f -> "top"
        p.box.y >= height * .90f -> "bottom"
        else -> return null
    }
    val words = p.text.lowercase().replace(spaces, " ").trim()
    // Numbered section titles often sit on exactly the same baseline as a running header.
    // Generalise counters only for page labels or a bare number.
    val counter = digits.matches(words) || listOf("page ", "صفحة ", "الصفحة ", "página ").any { words.startsWith(it) }
    return edge + if (counter) words.replace(digits, "#") else words
}

/**
 * Look for a persistent gutter near the centre. Full-width material separates independent
 * groups of columns. Only reorder a band if the columns actually overlap vertically.
 */
private fun columns(page: ReadPage, content: List<ReadPart>): List<List<ReadPart>> {
    val lines = content.sortedBy { it.box.y }
    if (lines.size < 4) return listOf(lines)
    val gutter = (6..14).map { page.width * it / 20f }.maxBy { mid ->
        val a = lines.count { it.box.end <= mid }
        val b = lines.count { it.box.x >= mid }
        2 * min(a, b) - (lines.size - a - b)
    }
    val pad = page.width * .012f
    val groups = mutableListOf<List<ReadPart>>()
    val band = mutableListOf<ReadPart>()
    fun flush() {
        if (band.isEmpty()) return
        val (left, right) = band.partition { it.box.end <= gutter }
        if (left.isNotEmpty() && right.isNotEmpty() &&
            left.first().box.y < right.maxOf { it.box.bottom } && right.first().box.y < left.maxOf { it.box.bottom }) {
            val rtl = band.count { readingRtl(it.text) } > band.count { !it.figure } / 2
            groups.add(if (rtl) right else left)
            groups.add(if (rtl) left else right)
        } else groups.add(band.toList())
        band.clear()
    }
    for (line in lines) {
        if (line.box.end <= gutter - pad || line.box.x >= gutter + pad) band.add(line)
        else {
            flush()
            groups.add(listOf(line))
        }
    }
    flush()
    // No actual column split: allow ordinary full-width lines to wrap into paragraphs.
    return if (groups.flatten() == lines) listOf(lines) else groups
}

/**
 * Whether two lines that [columns] put in different groups are still one paragraph. A table or a
 * row of labels lower on the page gives it a gutter, and then a full-width line and the shorter
 * one under it land in separate groups. They belong together when they start at the same edge
 * and nothing stands beside either, which is never so for the lines of real columns.
 */
private fun sameColumn(a: ReadPart, b: ReadPart, content: List<ReadPart>): Boolean {
    val slack = .5f * b.box.height
    val aligned = if (readingRtl(b.text)) abs(a.box.end - b.box.end) <= slack else abs(a.box.x - b.box.x) <= slack
    return aligned && content.none { o ->
        o !== a && o !== b && listOf(a, b).any { min(it.box.bottom, o.box.bottom) - max(it.box.y, o.box.y) > .3f * it.box.height }
    }
}

/** What stands in the margins of this page, page [page], to compare with its neighbours: each line, and with its page number taken off. */
internal fun ReadPage.marginKeys(part: ReadPart, page: Int): List<String> = margin(part)?.let { listOfNotNull(it, SpokenPages.numbered(it, page)) }.orEmpty()

/**
 * The page's text as paragraphs. With [flow] the lines in its margins that [before] or [after] has
 * too are left out, also when they hold the page's number; [beyond] is the pages two away, by number,
 * as a book's left and right pages have different headers. [page] is this page's number.
 */
internal fun ReadPage.paragraphs(before: ReadPage?, after: ReadPage?, flow: Boolean, page: Int = 0, beyond: Map<Int, ReadPage> = emptyMap()): List<ReadPart> {
    val nearby = beyond + listOfNotNull(before?.let { page - 1 to it }, after?.let { page + 1 to it })
    val repeat = if (flow) nearby.flatMap { (n, neighbour) -> neighbour.parts.flatMap { neighbour.marginKeys(it, n) } }.toSet() else emptySet()
    val visible = parts.filterNot { part -> repeat.isNotEmpty() && marginKeys(part, page).any { it in repeat } }.ifEmpty { parts }
    val out = mutableListOf<ReadPart>()
    var last: ReadPart? = null
    for (group in columns(this, visible)) {
        for ((i, line) in group.withIndex()) {
            val p = last
            val gap = if (p == null) 0f else line.box.y - p.box.bottom
            val join = p != null && !p.figure && !line.figure && p.table == null && line.table == null && !p.heading && !line.heading &&
                (p.bold == line.bold && p.italic == line.italic || wraps(p, line, group)) && !listStart.containsMatchIn(line.text) &&
                gap in (-.35f * line.box.height)..(.95f * line.box.height) &&
                abs(p.box.height - line.box.height) < .35f * line.box.height &&
                line.box.end > p.box.x && line.box.x < p.box.end &&
                (i > 0 || sameColumn(p, line, visible))
            if (join) {
                val prev = out.last()
                out[out.lastIndex] = prev.joined(line).copy(box = prev.box.union(line.box))
            } else out.add(line)
            last = line
        }
    }
    return out
}

/** A one-paragraph middle page cannot be both consumed by its predecessor and own its successor. */
private fun continues(a: List<ReadPart>, b: List<ReadPart>, firstPage: Boolean): Boolean {
    if ((!firstPage && a.size == 1) || a.isEmpty() || b.isEmpty()) return false
    val last = a.last()
    val first = b.first()
    return !last.figure && !first.figure && last.table == null && first.table == null && !last.heading && !first.heading &&
        last.bold == first.bold && last.italic == first.italic &&
        !listStart.containsMatchIn(first.text) && !listStart.containsMatchIn(last.text) &&
        last.text.last() !in ".!?؟…。！：:؛" && !first.text.first().isUpperCase()
}

internal fun bridgePages(page: Int, previous: List<ReadPart>, current: List<ReadPart>, next: List<ReadPart>): List<ReadPart> {
    val start = if (continues(previous, current, page == 1)) 1 else 0
    val result = current.drop(start).toMutableList()
    if (continues(current, next, page == 0)) {
        val tail = result.last()
        result[result.lastIndex] = tail.joined(next.first())
    }
    return result
}
