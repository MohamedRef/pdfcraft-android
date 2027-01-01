package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.collectLatest

/**
 * The pages' text reading mode has read so far, and the list's place while more of it comes in.
 * A page is read before it is scrolled to when there is time for it. One that comes in while it is
 * on the screen changes height, and the page under it, which the reader is leaving, stays put.
 */
internal class ReaderTexts(private val count: Int, private val load: suspend (Int) -> List<ReadPart>) {
    private val read = mutableStateMapOf<Int, List<ReadPart>>()

    operator fun get(page: Int): List<ReadPart>? = read[page]

    /** Page [page]'s text, read now when it is not here yet; [list] keeps its place. */
    suspend fun need(page: Int, list: LazyListState): List<ReadPart> {
        read[page]?.let { return it }
        val parts = load(page)
        // another caller may have brought it meanwhile
        read[page]?.let { return it }
        val shown = list.layoutInfo.visibleItemsInfo
        if (shown.any { it.index == page }) {
            shown.firstOrNull { it.index > page && it.index in read }?.let { list.requestScrollToItem(it.index, -it.offset) }
        }
        read[page] = parts
        return parts
    }

    /** Read the pages on the screen, then the ones the reader comes to next either way, for as long as this runs. */
    suspend fun follow(list: LazyListState) {
        snapshotFlow {
            val shown = list.layoutInfo.visibleItemsInfo
            (shown.firstOrNull()?.index ?: list.firstVisibleItemIndex) to (shown.lastOrNull()?.index ?: list.firstVisibleItemIndex)
        }.collectLatest { (first, last) ->
            read.keys.filter { it < first - KEPT || it > last + KEPT }.forEach(read::remove)
            for (page in (first..last) + listOf(last + 1, first - 1, last + 2, first - 2)) if (page in 0 until count) need(page, list)
        }
    }

    /** The document changed: the pages around the screen are read again and put in place where they are not the same, the rest when they are needed. */
    suspend fun renew(list: LazyListState) {
        val shown = list.layoutInfo.visibleItemsInfo
        val first = (shown.firstOrNull()?.index ?: list.firstVisibleItemIndex) - 2
        val last = (shown.lastOrNull()?.index ?: list.firstVisibleItemIndex) + 2
        read.keys.filter { it !in first..last }.forEach(read::remove)
        for (page in read.keys.sorted()) {
            val parts = load(page)
            if (read[page] != null && read[page] != parts) read[page] = parts
        }
    }

    private companion object {
        /** Pages kept on each side of the screen: text only, the pictures live with what shows them. */
        const val KEPT = 40
    }
}

/** The pages under each other: [page] draws one that was read, [waiting] stands for one that was not. */
@Composable
internal fun ReaderList(
    list: LazyListState,
    texts: ReaderTexts,
    count: Int,
    modifier: Modifier,
    padding: PaddingValues,
    spacing: Arrangement.Vertical,
    waiting: @Composable LazyItemScope.() -> Unit,
    page: @Composable LazyItemScope.(Int, List<ReadPart>) -> Unit,
) {
    LaunchedEffect(list, texts) { texts.follow(list) }
    LazyColumn(modifier, list, padding, verticalArrangement = spacing, horizontalAlignment = Alignment.CenterHorizontally) {
        items(count) { i -> texts[i]?.let { page(i, it) } ?: waiting() }
    }
}

/** Where the voice is in a page's text: its paragraph, how far down it (0..1), and every paragraph to mark. */
internal data class ReaderSpot(val part: Int, val down: Float, val marked: Set<Int>)

/**
 * The paragraphs of [parts] that hold what is read aloud: [block] is the lines being read and
 * [word] the current word, as Read Aloud marks them on the page. Null when they are not here (a
 * paragraph that reading mode shows with the page before).
 */
internal fun readerSpot(parts: List<ReadPart>, block: List<Float>, word: List<Float>): ReaderSpot? {
    val lines = block.boxes().reduceOrNull(ReadBox::union) ?: return null
    fun area(b: ReadBox) = (b.width * b.height).coerceAtLeast(.01f)
    val shares = parts.mapIndexedNotNull { i, p -> if (p.figure) null else i to p.box.overlap(lines) }.filter { it.second > 0f }
    val most = shares.maxByOrNull { it.second }?.first ?: return null
    val marked = shares.filter { (i, share) -> share >= .5f * area(parts[i].box) }.map { it.first }.toSet() + most
    val at = word.boxes().firstOrNull()
    val part = at?.let { w -> marked.maxByOrNull { parts[it].box.overlap(w) }?.takeIf { parts[it].box.overlap(w) > 0f } } ?: if (at == null) marked.min() else most
    val box = parts[part].box
    val y = at?.let { (it.y + it.bottom) / 2 } ?: lines.y
    return ReaderSpot(part, ((y - box.y) / box.height.coerceAtLeast(.01f)).coerceIn(0f, 1f), marked)
}

internal fun List<Float>.boxes(): List<ReadBox> = chunked(4).filter { it.size == 4 }.map { (a, b, c, d) -> ReadBox(a, b, c, d) }

/**
 * How far to scroll so the line at [y] (its middle) being read shows between [top] and [bottom];
 * null to stay. A new paragraph always comes into view. Inside one, only a line that has just run
 * off the bottom does: a reader who scrolled away to look at something else is left there.
 */
internal fun followBy(y: Float, line: Float, top: Float, bottom: Float, newParagraph: Boolean): Float? {
    if (y - line / 2 >= top && y + line / 2 <= bottom) return null
    if (!newParagraph && (y < top || y > bottom + 2.5f * line)) return null
    return y - top - line
}
