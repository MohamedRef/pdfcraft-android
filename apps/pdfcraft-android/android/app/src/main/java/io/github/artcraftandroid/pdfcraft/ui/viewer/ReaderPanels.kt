package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.GroupDivider
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.SheetRow
import io.github.artcraftandroid.pdfcraft.ui.SheetTitle
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlin.math.roundToInt

@Composable
internal fun ReaderPanels(vm: AppViewModel, doc: OpenDocument, page: Int, entries: List<io.github.artcraftandroid.pdfcraft.core.OutlineEntry>?, down: () -> Float, jump: (Int, Float?) -> Unit) {
    val r = doc.reader
    val panel = r.panel ?: return
    PdfSheet(onDismiss = { r.panel = null }, maxHeightFraction = .72f, dim = true) {
        if (panel == ReaderPanel.Contents) {
            SheetTitle(stringResource(R.string.reader_contents))
            if (!entries.isNullOrEmpty()) {
                ContentsList(doc, entries, place = { page to down() }) { index, y, _ -> jump(index, y) }
            } else {
                LazyColumn(state = rememberLazyListState(maxOf(0, page - 1))) {
                    items(doc.pageCount) { i ->
                        SheetRow(null, stringResource(R.string.viewer_page_of, i + 1, doc.pageCount), { jump(i, null) }, checked = i == page)
                    }
                }
            }
        } else {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SheetTitle(stringResource(R.string.reader_type))
                ReadStep(stringResource(R.string.reader_size), r.size.roundToInt().toString(), r.size, 10f, 40f, 1f) { r.size = it }
                ReadStep(stringResource(R.string.edit_line_spacing), "%d%%".format((r.spacing * 100).roundToInt()), r.spacing, 1.15f, 2.15f, .1f) { r.spacing = it }
                ReadStep(stringResource(R.string.reader_tracking), "%.1f".format(r.tracking), r.tracking, 0f, 2f, .2f) { r.tracking = it }
                SheetRow(LucideIcons.Type, stringResource(R.string.tools_reset), r::reset)
                GroupDivider()
                SheetRow(LucideIcons.Grid3x3, stringResource(R.string.reader_tables_grid), { r.tableCards = false }, checked = !r.tableCards)
                SheetRow(LucideIcons.Rows3, stringResource(R.string.reader_tables_cards), { r.tableCards = true }, checked = r.tableCards)
                GroupDivider()
                SheetRow(LucideIcons.BookOpen, stringResource(R.string.reader_flow), {
                    r.panel = null
                    r.flow = !r.flow
                    r.offset = 0
                }, checked = r.flow)
                SheetRow(LucideIcons.BookOpenText, stringResource(R.string.reader_original), {
                    r.panel = null
                    vm.settings.closeReadingMode(doc)
                })
            }
        }
    }
}

@Composable
private fun ReadStep(label: String, display: String, value: Float, low: Float, high: Float, step: Float, change: (Float) -> Unit) {
    val c = pdfColors
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = c.text, fontSize = 15.sp)
        BarIcon(LucideIcons.Minus, stringResource(R.string.reader_less, label), { change((value - step).coerceAtLeast(low)) }, enabled = value > low)
        Text(display, Modifier.widthIn(min = 52.dp), textAlign = TextAlign.Center, color = c.accent, fontSize = 15.sp)
        BarIcon(LucideIcons.Plus, stringResource(R.string.reader_more, label), { change((value + step).coerceAtMost(high)) }, enabled = value < high)
    }
}
