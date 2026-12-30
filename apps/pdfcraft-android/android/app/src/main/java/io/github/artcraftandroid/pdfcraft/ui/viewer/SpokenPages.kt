package io.github.artcraftandroid.pdfcraft.ui.viewer

import io.github.artcraftandroid.pdfcraft.core.ReadingBlock

/**
 * What Read Aloud says of a page and across two pages, apart from the voice so it can be tested:
 * running headers and page numbers are left out, and a sentence that goes on over the page is
 * said in one go.
 */
internal object SpokenPages {
    /** How many paragraphs from each end of a page can be its header or its footer. */
    private const val EDGE = 3

    /** The paragraphs of [blocks] whose place on the page is needed: the first and last few short ones. */
    fun edges(blocks: List<ReadingBlock>): List<Int> =
        blocks.indices.filter { (it < EDGE || it >= blocks.size - EDGE) && blocks[it].text.length <= 120 }

    /**
     * [blocks] without the running header, the footer and the page number. [margins] is what stands
     * in this page's margins, by paragraph ([ReadPage.margin]); [nearby] is what stands in the
     * margins of the pages around it. As in reading mode, a line goes only when it comes back on a
     * page nearby. A page with nothing else keeps its line, unless that is only its number.
     */
    fun body(blocks: List<ReadingBlock>, margins: Map<Int, String>, nearby: Set<String>): List<ReadingBlock> {
        val kept = blocks.filterIndexed { i, _ -> margins[i].let { it == null || it !in nearby } }
        return kept.ifEmpty { blocks.filterIndexed { i, _ -> margins[i]?.contains('#') != true } }
    }

    /** One text to say over two pages: [text], where the second page's part begins, and how much of that page it holds. */
    data class Joined(val text: String, val turn: Int, val taken: Int)

    /**
     * [last], a page's last paragraph, said together with the rest of its sentence at the start of
     * [first], the next page's first paragraph; null when the sentence ends with the page.
     */
    fun join(last: String, first: String): Joined? {
        // a few words at the foot of a page are a title or a label, not a paragraph that goes on
        if (last.length < 30 || first.isEmpty() || first[0].isUpperCase()) return null
        if (last.last() in ENDS || last.last() in CLOSERS && last.trimEnd { it in CLOSERS }.lastOrNull().let { it == null || it in ENDS }) return null
        if (listStart.containsMatchIn(first)) return null
        val taken = sentenceEnd(first)
        val divided = last.last() in "-\u2010\u00ad" && last[last.length - 2].isLowerCase() && first[0].isLowerCase()
        val head = when {
            divided -> last.dropLast(1)
            solid(last.last()) && solid(first[0]) -> last
            else -> "$last "
        }
        return Joined(head + first.substring(0, taken), head.length, taken)
    }

    /** Where the first sentence of [text] ends, with its closing marks and the spaces after it. */
    private fun sentenceEnd(text: String): Int {
        for (i in text.indices) {
            if (text[i] !in ENDS) continue
            var end = i + 1
            while (end < text.length && (text[end] in ENDS || text[end] in CLOSERS)) end++
            // "3.5" and "e.g." inside a word do not end the sentence; Chinese puts no space after it
            if (end < text.length && !text[end].isWhitespace() && text[i] !in "。！？") continue
            while (end < text.length && text[end].isWhitespace()) end++
            return end
        }
        return text.length
    }

    private const val ENDS = ".!?؟…。！？：:؛۔"
    private const val CLOSERS = "\"')]}»”’）」』"

    private fun solid(c: Char) = c in '\u3040'..'\u30FF' || c in '\u3400'..'\u4DBF' || c in '\u4E00'..'\u9FFF' || c in '\uF900'..'\uFAFF'
}
