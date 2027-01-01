package io.github.artcraftandroid.pdfcraft.ui.viewer

import io.github.artcraftandroid.pdfcraft.core.TextRange

/**
 * Which glyph of which page each character of a reader's text came from (#1404). It ties the text
 * reading mode sets anew to what the page has there: a selection becomes the page's own text, and
 * the page's links, highlights and search hits find their words.
 */
internal class ReadGlyphs private constructor(private val at: LongArray) {
    val size get() = at.size

    operator fun get(i: Int) = GlyphSpot((at[i] ushr 32).toUInt(), at[i].toUInt())

    /** The pages its text is from: two when a paragraph goes on over the page. */
    val pages: Set<Int> by lazy { at.mapTo(LinkedHashSet()) { (it ushr 32).toInt() } }

    /**
     * For the text these glyphs' text and [next]'s were put together as, [length] characters long:
     * with a space between them, or without the hyphen the first ended in.
     */
    fun joined(next: ReadGlyphs, length: Int): ReadGlyphs {
        val head = (length - next.size).coerceAtLeast(0)
        return ReadGlyphs(LongArray(length) { i -> if (i < head) at.getOrElse(i) { next.at.firstOrNull() ?: 0L } else next.at[i - head] })
    }

    /** The glyphs of characters [start] until [end], as runs of each page. */
    fun runs(start: Int, end: Int): List<TextRange> = glyphRuns((start.coerceAtLeast(0) until end.coerceAtMost(size)).map { at[it] })

    /** The characters that came from the glyphs of [page] in [spans], as ranges of the text. */
    fun characters(page: Int, spans: List<UIntRange>): List<IntRange> {
        if (spans.isEmpty() || page !in pages) return emptyList()
        val out = mutableListOf<IntRange>()
        for (i in at.indices) {
            val spot = this[i]
            if (spot.page.toInt() != page || spans.none { spot.glyph in it }) continue
            val last = out.lastOrNull()
            if (last != null && last.last == i - 1) out[out.lastIndex] = last.first..i else out.add(i..i)
        }
        return out
    }

    override fun equals(other: Any?) = other is ReadGlyphs && at.contentEquals(other.at)
    override fun hashCode() = at.contentHashCode()

    companion object {
        /** [text] as [readingText] gives it, with the glyph of [page] each character that is left came from. */
        fun line(text: String, glyphs: List<UInt>, page: Int): Pair<String, ReadGlyphs?> {
            val clean = readingText(text)
            if (glyphs.size != text.length) return clean to null
            val kept = ArrayList<Int>(clean.length)
            var i = text.indices.firstOrNull { !space(text[it]) } ?: text.length
            while (i < text.length && kept.size < clean.length) {
                kept.add(i)
                if (space(text[i])) while (i < text.length && space(text[i])) i++ else i++
            }
            if (kept.size != clean.length) return clean to null
            return clean to ReadGlyphs(LongArray(kept.size) { k -> key(page, glyphs[kept[k]]) })
        }

        private fun space(c: Char) = c == '\t' || c == '\u000B' || c == '\u000C' || c.category == CharCategory.SPACE_SEPARATOR

        fun key(page: Int, glyph: UInt): Long = (page.toLong() shl 32) or glyph.toLong()

        /** [keys] as runs of glyphs that follow each other. One left out, such as a hyphen that was not read, does not end a run. */
        fun glyphRuns(keys: List<Long>): List<TextRange> {
            val out = mutableListOf<TextRange>()
            for (k in keys.toSortedSet()) {
                val page = (k ushr 32).toUInt()
                val glyph = k.toUInt()
                val last = out.lastOrNull()
                if (last != null && last.page == page && glyph <= last.end + 1u) out[out.lastIndex] = last.copy(end = glyph + 1u)
                else out.add(TextRange(page, glyph, glyph + 1u))
            }
            return out
        }
    }
}

/** Characters [start] until [end] of a paragraph that are bold or italic when the rest of it is not. */
internal data class ReadSpan(val start: Int, val end: Int, val bold: Boolean, val italic: Boolean)

/** Which piece of reading mode's text: part [part] of page [page]'s text, and in a table the [cell] counted as it is read. */
internal data class BlockKey(val page: Int, val part: Int, val cell: Int = 0) : Comparable<BlockKey> {
    override fun compareTo(other: BlockKey) = compareValuesBy(this, other, { it.page }, { it.part }, { it.cell })
}

/** A piece of text that stands on its own: a paragraph, or one cell of a table. */
internal data class ReadBlock(val key: BlockKey, val text: String, val glyphs: ReadGlyphs?, val row: Int = -1)

/** The pieces of text in [parts], page [page]'s text, in the order they are read. */
internal fun readBlocks(page: Int, parts: List<ReadPart>): List<ReadBlock> = parts.flatMapIndexed { i, part ->
    val table = part.table
    when {
        table != null -> table.order.mapIndexedNotNull { k, c -> if (c.text.isEmpty()) null else ReadBlock(BlockKey(page, i, k), c.text, c.glyphs, c.row) }
        part.figure -> emptyList()
        else -> listOf(ReadBlock(BlockKey(page, i), part.text, part.glyphs))
    }
}

/** A place between two characters of reading mode's text. */
internal data class ReadSpot(val key: BlockKey, val offset: Int) : Comparable<ReadSpot> {
    override fun compareTo(other: ReadSpot) = compareValuesBy(this, other, { it.key }, { it.offset })
}

/** What is selected in reading mode, [from] before [to]. */
internal data class ReadSelection(val from: ReadSpot, val to: ReadSpot) {
    /** The characters selected of the piece [key], [length] long; null when none are. */
    fun of(key: BlockKey, length: Int): IntRange? {
        if (key < from.key || key > to.key) return null
        val start = if (key == from.key) from.offset else 0
        val end = if (key == to.key) to.offset else length
        return if (end > start) start until end else null
    }

    /** The text selected, a line for each paragraph and for each row of a table, and the page's glyphs it came from. */
    fun text(blocks: List<ReadBlock>): Pair<String, List<TextRange>> {
        val text = StringBuilder()
        val glyphs = mutableListOf<Long>()
        var before: ReadBlock? = null
        for (b in blocks.sortedBy { it.key }) {
            val own = of(b.key, b.text.length) ?: continue
            val last = before
            if (last != null) text.append(if (b.row >= 0 && last.row == b.row && last.key.part == b.key.part && last.key.page == b.key.page) '\t' else '\n')
            text.append(b.text, own.first, own.last + 1)
            b.glyphs?.let { g -> for (i in own) if (i < g.size) g[i].let { glyphs.add(ReadGlyphs.key(it.page.toInt(), it.glyph)) } }
            before = b
        }
        return text.toString() to ReadGlyphs.glyphRuns(glyphs)
    }

    companion object {
        fun between(a: ReadSpot, b: ReadSpot) = ReadSelection(minOf(a, b), maxOf(a, b))
    }
}
