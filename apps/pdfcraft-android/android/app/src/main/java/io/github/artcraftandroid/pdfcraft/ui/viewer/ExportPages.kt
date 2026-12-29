package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.SheetDivider
import io.github.artcraftandroid.pdfcraft.ui.SheetTitle
import io.github.artcraftandroid.pdfcraft.ui.UnderlineTab
import io.github.artcraftandroid.pdfcraft.ui.home.CategoryChip
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlin.math.roundToInt

/** The kinds of file pages can be exported to: the tabs of Export pages. */
internal enum class ExportKind(val label: Int) {
    Pdf(R.string.export_tab_pdf),
    Image(R.string.tools_export_image),
    Document(R.string.tools_export_document),
}

/**
 * What pages can be exported as (#1308). [id] is what the app remembers; for a picture or a
 * document it is also the file's extension. Export PDF lists the same pictures and documents.
 */
internal enum class PageExport(val id: String, val kind: ExportKind, val label: Int) {
    OnePdf("pdf", ExportKind.Pdf, R.string.export_pdf_one),
    PdfPerPage("pdf-each", ExportKind.Pdf, R.string.export_pdf_each),
    Jpeg("jpg", ExportKind.Image, R.string.tools_format_jpeg),
    Png("png", ExportKind.Image, R.string.tools_format_png),
    Webp("webp", ExportKind.Image, R.string.export_format_webp),
    Tiff("tif", ExportKind.Image, R.string.export_format_tiff),
    Word("docx", ExportKind.Document, R.string.tools_format_word),
    Excel("xlsx", ExportKind.Document, R.string.tools_format_excel),
    PowerPoint("pptx", ExportKind.Document, R.string.tools_format_powerpoint),
    Rtf("rtf", ExportKind.Document, R.string.tools_format_rtf),
    Html("html", ExportKind.Document, R.string.export_format_html),
    Markdown("md", ExportKind.Document, R.string.export_format_markdown),
    PlainText("txt", ExportKind.Document, R.string.export_format_text),
    ;

    /** Whether the format has a quality to choose (the others lose nothing). */
    val lossy get() = this == Jpeg || this == Webp

    companion object {
        fun of(id: String?): PageExport = entries.firstOrNull { it.id == id } ?: OnePdf
        fun of(kind: ExportKind): List<PageExport> = entries.filter { it.kind == kind }
    }
}

/** The resolutions offered for pictures of pages. */
internal val EXPORT_DPI = listOf(72, 150, 300, 600)

/**
 * Export pages (#1308): the pages [picked] in Organize pages as a PDF (or one each), pictures, or
 * a document, saved or shared. It opens on the choice used last.
 */
@Composable
internal fun ExportPagesSheet(vm: AppViewModel, doc: OpenDocument, picked: List<Int>, onDismiss: () -> Unit) {
    val c = pdfColors
    var choice by remember { mutableStateOf(vm.tools.lastPageExport) }
    var dpi by remember { mutableStateOf(vm.tools.imageDpi) }
    var quality by remember { mutableStateOf(vm.tools.imageQuality) }
    val textBlocked = choice.kind == ExportKind.Document && doc.info.encrypted && !doc.info.allowsCopying
    fun export(share: Boolean) {
        onDismiss()
        if (choice.kind == ExportKind.Image) vm.tools.updateImageSettings(dpi, quality)
        vm.tools.exportPages(doc, picked, choice, share)
    }
    PdfSheet(onDismiss = onDismiss, dim = true) {
        SheetTitle(pluralStringResource(R.plurals.export_pages_title, picked.size, picked.size))
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(1.dp).background(c.divider))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                for (kind in ExportKind.entries) {
                    UnderlineTab(stringResource(kind.label), choice.kind == kind) { if (choice.kind != kind) choice = PageExport.of(kind).first() }
                }
            }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
            if (textBlocked) {
                Text(stringResource(R.string.tools_export_not_allowed), color = c.red, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            }
            for (option in PageExport.of(choice.kind)) Choice(choice == option, stringResource(option.label)) { choice = option }
            if (choice.kind == ExportKind.Image) {
                Text(stringResource(R.string.export_resolution), color = c.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (d in EXPORT_DPI) CategoryChip(stringResource(R.string.export_dpi, d), selected = dpi == d) { dpi = d }
                }
                if (choice.lossy) {
                    val label = stringResource(R.string.compress_quality, quality)
                    Text(label, color = c.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(start = 20.dp, top = 4.dp))
                    Slider(
                        value = quality.toFloat(), onValueChange = { quality = it.roundToInt() }, valueRange = 10f..100f,
                        colors = SliderDefaults.colors(thumbColor = c.toolAccent, activeTrackColor = c.toolAccent, inactiveTrackColor = c.divider),
                        modifier = Modifier.padding(horizontal = 24.dp).semantics { contentDescription = label },
                    )
                }
            }
        }
        SheetDivider(vertical = 4.dp)
        SheetButtons(
            // separate files go to a folder the person picks
            stringResource(if (choice == PageExport.PdfPerPage) R.string.pages_save_to_folder else R.string.common_save),
            enabled = picked.isNotEmpty() && !textBlocked, onPrimary = { export(share = false) },
            secondary = stringResource(R.string.common_share), onSecondary = { export(share = true) },
        )
    }
}
