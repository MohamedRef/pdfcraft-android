package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.PageInfo
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.ui.PdfField
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.SheetTitle
import io.github.artcraftandroid.pdfcraft.ui.home.CategoryChip
import io.github.artcraftandroid.pdfcraft.ui.parsePageRange
import io.github.artcraftandroid.pdfcraft.ui.pdfColors

/** Whether the page is shown wider than tall, so that it can be split into two portrait halves. */
internal val PageInfo.isLandscape: Boolean get() = width > height

/** The quick choices over the page grid while organizing (#1290). */
internal enum class QuickPick { ToEnd, FromStart, Landscape, Range, Odd, Even }

/** Picking several pages at once in Pages (#1290). Plain functions, so they are checked without a phone. Pages are 0-based. */
internal object PageSelect {
    /**
     * The ticks while a finger slides from page [from], now at page [to]: every page between them
     * besides the ones ticked [before] the slide, so sliding back lets pages go again.
     */
    fun slide(before: Set<Int>, from: Int, to: Int): Set<Int> = before + (minOf(from, to)..maxOf(from, to))

    /**
     * The pages [pick] stands for in a document whose pages are [landscape] or not, counting from
     * page [from] (the last one touched). Empty when it has none; [QuickPick.Range] is typed.
     */
    fun pages(pick: QuickPick, landscape: List<Boolean>, from: Int?): Set<Int> {
        val all = landscape.indices
        return when (pick) {
            // from the last page to the end, and from the first to itself, is that page alone
            QuickPick.ToEnd -> if (from != null && from in 0 until all.last) (from..all.last).toSet() else emptySet()
            QuickPick.FromStart -> if (from != null && from in 1..all.last) (0..from).toSet() else emptySet()
            QuickPick.Landscape -> all.filterTo(LinkedHashSet()) { landscape[it] }
            QuickPick.Odd -> all.filterTo(LinkedHashSet()) { it % 2 == 0 }
            QuickPick.Even -> all.filterTo(LinkedHashSet()) { it % 2 == 1 }
            QuickPick.Range -> emptySet()
        }
    }

    /** A slide ended: [from] and [to] (0-based), how many pages it left ticked, its length, and whether the grid scrolled by itself. */
    fun logSlid(from: Int, to: Int, ticked: Int, ms: Long, scrolled: Boolean) =
        Diag.event(DiagArea.Pages, "pages_slid", "from" to from, "to" to to, "ticked" to ticked, "ms" to ms, "scrolled" to scrolled)

    /** A quick choice was tapped: turned [on], or off by a second tap. */
    fun logPicked(pick: QuickPick, on: Boolean, ticked: Int) =
        Diag.event(DiagArea.Pages, "pages_quick_pick", "pick" to pick.name, "on" to on, "ticked" to ticked)
}

/** The row of quick choices: [chosen] is lit, and [from] (0-based) is the page the first two count from. */
@Composable
internal fun QuickPickRow(landscape: List<Boolean>, from: Int?, chosen: QuickPick?, onPick: (QuickPick) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (pick in QuickPick.entries) {
            // a choice without pages isn't offered: the first two on the last and first page, Landscape without any
            if (pick != QuickPick.Range && PageSelect.pages(pick, landscape, from).isEmpty()) continue
            val label = when (pick) {
                QuickPick.ToEnd -> stringResource(R.string.pages_quick_to_end, (from ?: 0) + 1)
                QuickPick.FromStart -> stringResource(R.string.pages_quick_from_start, (from ?: 0) + 1)
                QuickPick.Landscape -> stringResource(R.string.pages_quick_landscape)
                QuickPick.Range -> stringResource(R.string.pages_quick_range)
                QuickPick.Odd -> stringResource(R.string.pages_quick_odd)
                QuickPick.Even -> stringResource(R.string.pages_quick_even)
            }
            CategoryChip(label, selected = pick == chosen) { onPick(pick) }
        }
    }
}

/** Range…: pages written as "1-3, 6, 9-". [onSelect] gets them 0-based. */
@Composable
internal fun PageRangeSheet(count: Int, onDismiss: () -> Unit, onSelect: (Set<Int>) -> Unit) {
    val c = pdfColors
    var typed by remember { mutableStateOf("") }
    val pages = parsePageRange(typed, count)
    val focus = remember { FocusRequester() }
    PdfSheet(onDismiss = onDismiss, dim = true, scrolls = true) {
        LaunchedEffect(Unit) { focus.requestFocus() }
        SheetTitle(stringResource(R.string.pages_range_title))
        PdfField(
            typed, { typed = it.take(200) }, stringResource(R.string.pages_range_example),
            modifier = Modifier.padding(horizontal = 16.dp), error = typed.isNotBlank() && pages == null, focus = focus,
        )
        Text(
            if (pages == null) stringResource(R.string.pages_range_help) else pluralStringResource(R.plurals.pages_range_count, pages.size, pages.size, count),
            color = c.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 8.dp),
        )
        SheetButtons(stringResource(R.string.pages_select_action), enabled = pages != null, onPrimary = { pages?.let { list -> onSelect(list.mapTo(LinkedHashSet()) { it - 1 }) } })
    }
}
