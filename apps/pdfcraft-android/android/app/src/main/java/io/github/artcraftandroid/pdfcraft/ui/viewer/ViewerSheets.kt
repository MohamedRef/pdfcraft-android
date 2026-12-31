package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.selection.toggleable
import io.github.artcraftandroid.pdfcraft.ui.undoLabel
import io.github.artcraftandroid.pdfcraft.ui.redoLabel
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.AttachmentInfo
import io.github.artcraftandroid.pdfcraft.core.CommentInfo
import io.github.artcraftandroid.pdfcraft.core.OutlineEntry
import io.github.artcraftandroid.pdfcraft.plural
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.PdfSwitch
import io.github.artcraftandroid.pdfcraft.ui.SheetBackHeader
import io.github.artcraftandroid.pdfcraft.ui.GroupDivider
import io.github.artcraftandroid.pdfcraft.ui.SheetDivider
import io.github.artcraftandroid.pdfcraft.ui.SheetRow
import io.github.artcraftandroid.pdfcraft.ui.SheetTitle
import io.github.artcraftandroid.pdfcraft.ui.PdfDialog
import io.github.artcraftandroid.pdfcraft.ui.SelectBox
import io.github.artcraftandroid.pdfcraft.ui.SelectionAction
import io.github.artcraftandroid.pdfcraft.ui.SelectionActions
import io.github.artcraftandroid.pdfcraft.ui.SelectionTopBar
import io.github.artcraftandroid.pdfcraft.ui.Ticks
import io.github.artcraftandroid.pdfcraft.ui.allTicked
import io.github.artcraftandroid.pdfcraft.ui.tickState
import io.github.artcraftandroid.pdfcraft.ui.tickedBackground
import io.github.artcraftandroid.pdfcraft.engine.UserBookmark
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import java.text.DateFormat
import java.util.Date

/**
 * More: a header (name, "PDF · modified", Print, Star) over the viewer's commands in the
 * reference's order. Drill-in rows (with a chevron) open their own sheet.
 */
@Composable
fun MoreSheet(vm: AppViewModel, doc: OpenDocument) {
    val c = pdfColors
    val ctl = doc.controller
    fun close() {
        ctl.sheet = ViewerSheet.None
    }
    val bookmarked = vm.settings.bookmarks.isBookmarked(doc, doc.viewer.currentPage)
    val starred = vm.settings.isStarred(doc)
    // like the reference, the sheet opens part way and rises to full height once its list scrolls
    val scroll = rememberScrollState()
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(scroll.value > 0) { if (scroll.value > 0) expanded = true }
    val fraction by androidx.compose.animation.core.animateFloatAsState(if (expanded) 1f else 0.69f, label = "sheet")
    val density = androidx.compose.ui.platform.LocalDensity.current
    val top = with(density) {
        maxOf(
            androidx.compose.foundation.layout.WindowInsets.statusBars.getTop(density),
            androidx.compose.foundation.layout.WindowInsets.displayCutout.getTop(density),
        ).toDp()
    } + TopBarHeight
    // an in-place document (#453) has no working file until it is saved: its original's date
    val modified by androidx.compose.runtime.produceState(doc.file.lastModified(), doc.info.generation) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            doc.file.lastModified().takeIf { it > 0 } ?: doc.source?.let { vm.files.lastModified(it) } ?: 0L
        }
    }
    PdfSheet(onDismiss = ::close, maxHeightFraction = fraction, topReserve = top) {
        // a tap on the name and date turns the name into a field right here (#912)
        var renaming by remember(doc) { mutableStateOf(false) }
        if (renaming) InlineRename(vm, doc, onClose = { renaming = false }, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 14.dp))
        else Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                    .clickable(onClickLabel = stringResource(R.string.rename_open_action), role = androidx.compose.ui.semantics.Role.Button) {
                        if (vm.renameBlocked(doc) == null) renaming = true else { close(); ctl.renaming = true }
                    },
            ) {
                Text(doc.title, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(LucideIcons.Smartphone, stringResource(R.string.sheet_stored_on_device), tint = c.icon, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "PDF • ${modifiedLabel(modified, stringResource(R.string.common_yesterday))}" + if (!doc.writable) " • " + stringResource(R.string.sheet_read_only) else "",
                        color = c.text, fontSize = 13.sp,
                    )
                }
            }
            // Share up here at every width, where the owner looks for it (#916); on a narrow window the
            // top bar gives its place to Contents (#647)
            BarIcon(LucideIcons.Share2, stringResource(R.string.common_share), { ctl.sheet = ViewerSheet.Share }, size = 40.dp)
            // the shortcut to Print, the same as its row below (#526)
            BarIcon(LucideIcons.Printer, stringResource(R.string.sheet_print), { close(); vm.docTools.openPrintOptions(doc) }, size = 40.dp)
            BarIcon(LucideIcons.Star, stringResource(if (starred) R.string.sheet_remove_star else R.string.sheet_add_star), { vm.settings.toggleStar(doc) },
                tint = if (starred) Color(0xFFF5B800) else c.icon, size = 40.dp)
        }
        SheetDivider()
        // ⋮ is about this file: view, find your way, keep it. Tools that change the content
        // (Edit, Compress, Combine, Set password, Read aloud, Create PDF, the scan tools) are in
        // More tools only (#195).
        Column(Modifier.verticalScroll(scroll).padding(top = 5.dp)) {
            MoreHeading(stringResource(R.string.sheet_group_view))
            SheetRow(LucideIcons.Info, stringResource(R.string.file_details_title), { ctl.fileDetailsBack = ViewerSheet.More; ctl.sheet = ViewerSheet.FileDetails }, chevron = true)
            SheetRow(LucideIcons.Glasses, stringResource(R.string.sheet_view_settings), { ctl.sheet = ViewerSheet.ViewSettings }, chevron = true)
            SheetRow(LucideIcons.Coffee, stringResource(R.string.document_keep_awake), { vm.setDocumentAwake(doc, !doc.keepAwake) }, switched = doc.keepAwake)
            if (doc.viewer.mode == PageMode.Continuous && !vm.settings.readingMode) {
                SheetRow(LucideIcons.ScrollText, stringResource(R.string.auto_scroll), { close(); vm.settings.startAutoScroll(doc) })
            }
            SheetRow(LucideIcons.Presentation, stringResource(R.string.sheet_present), { close(); vm.sharing.startPresenting(doc) })
            GroupDivider()
            // View changes how the document is seen; finding your way, Pages and another
            // document are Navigate's, the study tools have their own group (#526)
            MoreHeading(stringResource(R.string.sheet_group_navigate))
            SheetRow(LucideIcons.Bookmark, stringResource(R.string.sheet_bookmarks_contents), { openContents(doc, "menu") }, chevron = true)
            SheetRow(
                if (bookmarked) LucideIcons.BookmarkMinus else LucideIcons.BookmarkPlus,
                stringResource(if (bookmarked) R.string.sheet_remove_bookmark else R.string.sheet_add_bookmark),
                { close(); vm.settings.toggleBookmark(doc) },
            )
            SheetRow(LucideIcons.LayoutGrid, stringResource(R.string.sheet_pages), {
                close()
                // Draft ink keeps page numbers; add it before pages can move or go away.
                doc.commitTool?.invoke()
                ctl.pagesOpen = true
            }, chevron = true)
            SheetRow(LucideIcons.MessagesSquare, stringResource(R.string.sheet_comment_list), { ctl.sheet = ViewerSheet.Comments }, chevron = true)
            if (doc.info.attachments > 0u) SheetRow(LucideIcons.Paperclip, stringResource(R.string.sheet_attachments), { ctl.sheet = ViewerSheet.Attachments }, chevron = true)
            SheetRow(LucideIcons.ShieldCheck, stringResource(R.string.sign_signatures), { ctl.sheet = ViewerSheet.Signatures }, chevron = true)
            if (doc.info.layers > 0u) SheetRow(LucideIcons.Layers, stringResource(R.string.sheet_layers), { ctl.sheet = ViewerSheet.Layers }, chevron = true)
            // tabs (#138): keep this document open and open another beside it
            SheetRow(LucideIcons.FolderOpen, stringResource(R.string.tabs_open_file), { close(); vm.tabs.openFile("menu") })
            SheetRow(LucideIcons.SquarePlus, stringResource(R.string.tabs_open_another), { close(); vm.tabs.openAnother() })
            GroupDivider()
            MoreHeading(stringResource(R.string.sheet_group_study))
            SheetRow(LucideIcons.Timer, stringResource(R.string.focus_timer), { ctl.sheet = ViewerSheet.FocusTimer })
            SheetRow(LucideIcons.Bandage, stringResource(R.string.study_title), { ctl.sheet = ViewerSheet.Study }, chevron = true)
            if (doc.source != null) SheetRow(LucideIcons.Mic, stringResource(if (vm.noteTaking.lectureRecording != null) R.string.lecture_recording else R.string.lecture_title), { ctl.sheet = ViewerSheet.Lectures }, chevron = true)
            doc.source?.let { src ->
                val due = vm.study.dueCounts[src.toString()] ?: 0
                SheetRow(LucideIcons.SwatchBook, if (due > 0) stringResource(R.string.cards_row_due, due) else stringResource(R.string.cards_title), { close(); vm.study.startReview(src.toString(), doc.info.name) })
            }
            if (doc.info.undo != null || doc.info.redo != null) {
                GroupDivider()
                doc.info.undoLabel?.let { SheetRow(LucideIcons.Undo2, stringResource(R.string.sheet_undo_action, it), { close(); vm.undo(doc) }) }
                doc.info.redoLabel?.let { SheetRow(LucideIcons.Redo2, stringResource(R.string.sheet_redo_action, it), { close(); vm.redo(doc) }) }
            }
            GroupDivider()
            MoreHeading(stringResource(R.string.sheet_group_file))
            // the document's category, one tap here (#560)
            doc.source?.let { src -> io.github.artcraftandroid.pdfcraft.ui.home.CategoryChooser(vm, src.toString(), doc.info.name, "viewer_sheet") }
            // Share is in the heading, beside Print and Star, at every width (#916)
            SaveRows(
                saveState(doc), onSave = { close(); vm.saveNow(doc, trigger = "save_menu") }, onSaveCopy = { close(); vm.sharing.saveCopyAs(doc) },
                onSaveDownloads = if (doc.onlyInApp) ({ close(); vm.sharing.saveToDownloads(doc) }) else null,
            )
            // a copy as it is now, without leaving this document (#738)
            SheetRow(LucideIcons.FileDown, stringResource(R.string.common_export_copy), { close(); vm.sharing.exportCopy(doc) })
            if (vm.backups.backupTree != null) SheetRow(LucideIcons.History, stringResource(R.string.backup_history), { ctl.sheet = ViewerSheet.Backups }, chevron = true)
            SheetRow(LucideIcons.GitCompare, stringResource(R.string.compare_with_older), { close(); vm.startCompare(doc) })
            SheetRow(io.github.artcraftandroid.pdfcraft.ui.PdfIcons.Export, stringResource(R.string.sheet_export_as), { close(); vm.sharing.openExport(doc) })
            SheetRow(LucideIcons.BrushCleaning, stringResource(R.string.hidden_title), { ctl.sheet = ViewerSheet.HiddenInfo }, chevron = true)
            SheetRow(LucideIcons.BadgeCheck, stringResource(R.string.std_title), { close(); vm.docTools.openStandards(doc) })
            SheetRow(io.github.artcraftandroid.pdfcraft.ui.PdfIcons.PageMarks, stringResource(R.string.marks_title), { close(); vm.docTools.openPageMarks(doc) }, enabled = canEditDocument(doc))
            SheetRow(LucideIcons.SquaresUnite, stringResource(R.string.flatten_title), { close(); vm.docTools.flattenPrompt = doc }, enabled = canEditDocument(doc))
            // one Print: its options, with printing without comments as a switch there (#185, #526)
            SheetRow(LucideIcons.Printer, stringResource(R.string.sheet_print), { close(); vm.docTools.openPrintOptions(doc) }, chevron = true)
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * ⋮ → File's save rows (#190): Save while the document has changes its file doesn't have yet,
 * the same as tapping Unsaved changes on the top bar, then Save a copy. A file PdfCraft can't
 * write (Kept in PdfCraft) gets no Save: Save a copy is how its changes leave the app.
 */
@Composable
internal fun SaveRows(state: SaveState?, onSave: () -> Unit, onSaveCopy: () -> Unit, onSaveDownloads: (() -> Unit)? = null) {
    // a chat or mail app's file (#881): Save to Downloads first, the way it reaches the phone's files
    onSaveDownloads?.let { SheetRow(LucideIcons.FileDown, stringResource(R.string.common_save_downloads), it) }
    if (state == SaveState.Unsaved) SheetRow(LucideIcons.Save, stringResource(R.string.common_save), onSave)
    SheetRow(LucideIcons.SaveAll, stringResource(R.string.common_save_copy), onSaveCopy)
}

/** When the file was modified: the time today, [yesterday] ("Yesterday"), else the date. */
internal fun modifiedLabel(t: Long, yesterday: String, now: Long = System.currentTimeMillis()): String {
    fun day(ms: Long) = java.util.Calendar.getInstance().apply { timeInMillis = ms }.let { it.get(java.util.Calendar.YEAR) * 400 + it.get(java.util.Calendar.DAY_OF_YEAR) }
    val d = Date(t)
    val today = day(now)
    val dayBefore = day(now - 24L * 3600 * 1000)
    return when (day(t)) {
        today -> DateFormat.getTimeInstance(DateFormat.SHORT).format(d)
        dayBefore -> yesterday
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(d)
    }
}

/** View settings: Continuous, Single page, Reading Mode, then the Night Mode switch. */
@Composable
fun ViewSettingsSheet(vm: AppViewModel, doc: OpenDocument) {
    val ctl = doc.controller
    PdfSheet(onDismiss = { ctl.sheet = ViewerSheet.None }, scrolls = true) {
        SheetBackHeader(stringResource(R.string.sheet_view_settings), onBack = { ctl.sheet = ViewerSheet.More })
        SheetRow(LucideIcons.GalleryVerticalEnd, stringResource(R.string.sheet_continuous), {
            vm.settings.setPageMode(doc, PageMode.Continuous)
            ctl.sheet = ViewerSheet.None
        }, checked = doc.viewer.mode == PageMode.Continuous && !vm.settings.readingMode)
        SheetRow(LucideIcons.File, stringResource(R.string.sheet_single_page), {
            vm.settings.setPageMode(doc, PageMode.SinglePage)
            ctl.sheet = ViewerSheet.None
        }, checked = doc.viewer.mode == PageMode.SinglePage && !vm.settings.readingMode)
        // pages in a row, scrolled sideways (#152)
        SheetRow(LucideIcons.Columns3, stringResource(R.string.sheet_horizontal), {
            vm.settings.setPageMode(doc, PageMode.Horizontal)
            ctl.sheet = ViewerSheet.None
        }, checked = doc.viewer.mode == PageMode.Horizontal && !vm.settings.readingMode)
        // each page scaled on its own to fill the width, for scans and pages of mixed sizes (#524)
        if (doc.viewer.mode == PageMode.Continuous && !vm.settings.readingMode) {
            SheetRow(LucideIcons.MoveHorizontal, stringResource(R.string.sheet_fit_each_page), { vm.settings.setFitEach(doc, !doc.viewer.fitEach) }, switched = doc.viewer.fitEach)
        }
        // larger text on a phone: the blank strips beside it are left out (#1388)
        if (doc.viewer.mode == PageMode.Continuous && doc.viewer.spread == Spread.Single && !vm.settings.readingMode) {
            SheetRow(LucideIcons.SquareDashed, stringResource(R.string.sheet_trim_margins), { vm.settings.setTrimMargins(doc, !doc.viewer.trimChoice) }, switched = doc.viewer.trimChoice)
        }
        // two pages side by side: only where the window has room for them (#152)
        if (spreadFits(androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp)) {
            GroupDivider()
            SheetRow(LucideIcons.Columns2, stringResource(R.string.sheet_two_pages), {
                vm.settings.setSpread(if (vm.settings.spreadPref == Spread.TwoUp && !vm.settings.spreadAuto) Spread.Single else Spread.TwoUp)
                ctl.sheet = ViewerSheet.None
            }, checked = vm.settings.spreadPref == Spread.TwoUp && !vm.settings.spreadAuto && !vm.settings.readingMode)
            SheetRow(LucideIcons.BookOpen, stringResource(R.string.sheet_two_pages_cover), {
                vm.settings.setSpread(if (vm.settings.spreadPref == Spread.TwoUpCover && !vm.settings.spreadAuto) Spread.Single else Spread.TwoUpCover)
                ctl.sheet = ViewerSheet.None
            }, checked = vm.settings.spreadPref == Spread.TwoUpCover && !vm.settings.spreadAuto && !vm.settings.readingMode)
        }
        // two pages whenever the window is wide and landscape, one otherwise
        SheetRow(LucideIcons.Columns2, stringResource(R.string.sheet_two_pages_auto), { vm.settings.chooseSpreadAuto(!vm.settings.spreadAuto) }, switched = vm.settings.spreadAuto)
        // an Arabic book: the next page is on the left (#1219); one page a row reads down either way
        if (!vm.settings.readingMode && (doc.viewer.mode != PageMode.Continuous || doc.viewer.spread != Spread.Single)) {
            SheetRow(LucideIcons.ArrowLeftRight, stringResource(R.string.sheet_right_to_left), { vm.settings.setRightToLeft(doc, !doc.viewer.rightToLeft) }, switched = doc.viewer.rightToLeft)
        }
        SheetRow(LucideIcons.Volume2, stringResource(R.string.volume_keys), { vm.settings.updateVolumeKeys(!vm.settings.volumeKeys) }, switched = vm.settings.volumeKeys)
        // other readers open the file the same way (its initial view)
        if (canEditDocument(doc) && !vm.settings.readingMode && vm.settings.layoutHasInitialView(doc)) {
            SheetRow(LucideIcons.Save, stringResource(R.string.sheet_layout_initial_view), { ctl.sheet = ViewerSheet.None; vm.settings.saveLayoutAsInitialView(doc) })
        }
        SheetRow(LucideIcons.BookOpenText, stringResource(R.string.sheet_reading_mode), {
            ctl.sheet = ViewerSheet.None
            vm.settings.openReadingMode(doc)
        }, checked = vm.settings.readingMode && !doc.reader.flow)
        SheetRow(LucideIcons.BookOpen, stringResource(R.string.reader_flow), {
            ctl.sheet = ViewerSheet.None
            vm.settings.openReadingMode(doc, flow = true)
        }, checked = vm.settings.readingMode && doc.reader.flow)
        GroupDivider()
        SheetRow(LucideIcons.Moon, stringResource(R.string.sheet_night_mode), { vm.settings.setNightMode(doc, !ctl.nightMode); ctl.sheet = ViewerSheet.None }, switched = ctl.nightMode)
        ReadingColorsPicker(ctl.readingColors, enabled = !doc.info.preparing) { vm.settings.setReadingColors(doc, it) }
        GroupDivider()
        // a clean look at the page under the annotations; the file doesn't change (#155)
        SheetRow(LucideIcons.EyeOff, stringResource(R.string.sheet_hide_annotations), { vm.settings.setCommentsHidden(doc, !doc.info.commentsHidden) }, enabled = !doc.info.preparing, switched = doc.info.commentsHidden)
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * Reading colours: off, then text and background pairs drawn as "Aa" swatches. Unlike Night
 * mode, photos keep their colours (#184).
 */
@Composable
private fun ReadingColorsPicker(current: ReadingColors, enabled: Boolean, onPick: (ReadingColors) -> Unit) {
    val c = pdfColors
    Text(stringResource(R.string.sheet_reading_colors), color = c.text, fontSize = 16.sp, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 8.dp))
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ReadingColors.entries.forEach { rc ->
            val label = stringResource(
                when (rc) {
                    ReadingColors.Off -> R.string.sheet_reading_colors_off
                    ReadingColors.WarmFilter -> R.string.sheet_reading_colors_warm
                    ReadingColors.Sepia -> R.string.sheet_reading_colors_sepia
                    ReadingColors.SoftDark -> R.string.sheet_reading_colors_soft_dark
                    ReadingColors.BlackOnWhite -> R.string.sheet_reading_colors_black_on_white
                    ReadingColors.WhiteOnBlack -> R.string.sheet_reading_colors_white_on_black
                    ReadingColors.YellowOnBlack -> R.string.sheet_reading_colors_yellow_on_black
                    ReadingColors.GreenOnBlack -> R.string.sheet_reading_colors_green_on_black
                },
            )
            val selected = rc == current
            Column(
                Modifier.width(64.dp)
                    .clickable(enabled = enabled, role = Role.RadioButton) { onPick(rc) }
                    .semantics(mergeDescendants = true) { contentDescription = label; this.selected = selected }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(44.dp)
                        .border(if (selected) 3.dp else 1.dp, if (selected) c.accent else c.divider, CircleShape)
                        .padding(4.dp)
                        .background(Color(rc.background), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (rc == ReadingColors.Off) Icon(LucideIcons.X, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
                    else Text(stringResource(R.string.sheet_reading_colors_sample), color = Color(rc.text), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(label, color = if (selected) c.accent else c.textSecondary, fontSize = 12.sp, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/**
 * Bookmarks & Table of Contents: the outline as a tree that opens in place, and the reader's own
 * bookmarks (#647). The tab last used comes back; the back arrow closes the sheet when the
 * reading page opened it, and goes to More when More did.
 */
@Composable
fun BookmarksSheet(vm: AppViewModel, doc: OpenDocument) {
    val ctl = doc.controller
    val outline = outlineOf(vm, doc)
    val hasOutline = doc.info.hasOutline
    val tab = ctl.contentsTab?.takeIf { it != ContentsTab.Pages } ?: if (hasOutline) ContentsTab.Contents else ContentsTab.Bookmarks
    val go: (Int, Float?, String?) -> Unit = { page, top, title ->
        ctl.rememberJump(doc.viewer)
        // the heading's words flash once they are found on the page (#948)
        vm.goToHeading(doc, page, title, top)
        ctl.sheet = ViewerSheet.None
    }
    PdfSheet(onDismiss = { ctl.sheet = ViewerSheet.None }, maxHeightFraction = 0.69f, fill = true) {
        SheetBackHeader(
            stringResource(R.string.sheet_bookmarks_contents), onBack = { ctl.sheet = ctl.bookmarksBack },
            trailing = if (tab != ContentsTab.Contents) null else ({ ContentsManageMenu(vm, doc) }),
        )
        ContentsTabs(listOf(ContentsTab.Contents, ContentsTab.Bookmarks), tab, onChoose = { ctl.contentsTab = it })
        SheetDivider(inset = 0.dp)
        if (tab == ContentsTab.Contents) {
            ContentsTabBody(vm, doc, outline, Modifier.weight(1f), go)
        } else {
            BookmarksTabBody(vm, doc, Modifier.weight(1f)) { go(it, null, null) }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** The icon that names [t] in the side panel's tabs and on its folded strip (#659). */
internal fun contentsTabIcon(t: ContentsTab) = when (t) {
    ContentsTab.Contents -> LucideIcons.List
    ContentsTab.Bookmarks -> LucideIcons.Bookmark
    ContentsTab.Pages -> LucideIcons.LayoutGrid
}

/** The tabs over the contents: the chosen one in the text colour with the accent's line under it. */
@Composable
internal fun ContentsTabs(tabs: List<ContentsTab>, chosen: ContentsTab, icons: Boolean = false, onChoose: (ContentsTab) -> Unit) {
    val c = pdfColors
    Row(Modifier.fillMaxWidth().padding(horizontal = if (icons) 4.dp else 16.dp)) {
        for (t in tabs) {
            val label = stringResource(
                when (t) {
                    ContentsTab.Contents -> R.string.sheet_tab_contents
                    ContentsTab.Bookmarks -> R.string.sheet_tab_bookmarks
                    ContentsTab.Pages -> R.string.pages_title
                },
            )
            Column(
                Modifier.weight(1f).clickable(role = Role.Tab) { onChoose(t) }
                    .semantics { selected = chosen == t; if (icons) contentDescription = label }
                    .heightIn(min = 48.dp).padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom,
            ) {
                // the narrow side panel names its tabs by icon, so three fit in any language; the sheet has room for the words
                if (icons) {
                    Icon(contentsTabIcon(t), null, tint = if (chosen == t) c.accent else c.icon, modifier = Modifier.size(22.dp))
                } else {
                    Text(
                        label, color = if (chosen == t) c.text else c.textSecondary, fontSize = 15.sp,
                        fontWeight = if (chosen == t) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(2.dp).background(if (chosen == t) c.accent else Color.Transparent))
            }
        }
    }
}

/** Whether the document's contents can be changed, and whether they can be made from its headings. */
private fun contentsLocked(doc: OpenDocument): Pair<Boolean, Boolean> {
    val locked = !doc.writable || doc.info.signed || doc.info.readOnlyReason != null
    return locked to (locked || !doc.info.allowsCopying || !doc.info.allowsAssembly)
}

/** The contents' tools, out of the reader's way in the header's overflow menu (#204). */
@Composable
internal fun ContentsManageMenu(vm: AppViewModel, doc: OpenDocument) {
    val c = pdfColors
    val ctl = doc.controller
    val (locked, headingsLocked) = contentsLocked(doc)
    var manage by remember { mutableStateOf(false) }
    Box {
        BarIcon(LucideIcons.EllipsisVertical, stringResource(R.string.sheet_contents_manage), { manage = true })
        androidx.compose.material3.DropdownMenu(expanded = manage, onDismissRequest = { manage = false }, containerColor = c.menu) {
            @Composable
            fun item(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) =
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(label, color = if (enabled) c.text else c.textTertiary) },
                    leadingIcon = { Icon(icon, null, tint = if (enabled) c.icon else c.textTertiary) },
                    enabled = enabled,
                    onClick = { manage = false; onClick() },
                )
            item(LucideIcons.SquarePen, stringResource(R.string.contents_edit_title), !locked) { ctl.sheet = ViewerSheet.EditContents }
            item(LucideIcons.ListTree, stringResource(R.string.sheet_contents_from_headings), !headingsLocked) { ctl.sheet = ViewerSheet.TextStyles }
            if (doc.info.tagged) item(LucideIcons.Heading, stringResource(R.string.contents_from_tags), !locked) { vm.docTools.editBookmark(doc, "bookmark_from_structure", null) }
            item(LucideIcons.Copy, stringResource(R.string.sheet_contents_copy_from_pdf), !locked) { vm.tools.pickEmbeddedBookmarksCopy(doc) }
            if (doc.info.hasOutline) item(LucideIcons.FileBox, stringResource(R.string.sheet_contents_backup), true) { vm.tools.exportEmbeddedBookmarks(doc) }
            item(LucideIcons.FileInput, stringResource(R.string.sheet_contents_restore), !locked) { vm.tools.pickEmbeddedBookmarksImport(doc) }
            if (locked) Text(
                stringResource(R.string.sheet_contents_locked), color = c.textSecondary, fontSize = 13.sp,
                modifier = Modifier.widthIn(max = 280.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

/** The Contents tab: the outline once it is read, or what to do when the file has none. */
@Composable
internal fun ContentsTabBody(vm: AppViewModel, doc: OpenDocument, outline: List<OutlineEntry>?, modifier: Modifier = Modifier, onOpen: (Int, Float?, String?) -> Unit) {
    val c = pdfColors
    val ctl = doc.controller
    val headingsLocked = contentsLocked(doc).second
    when {
        outline == null -> Text("…", color = c.textSecondary, modifier = Modifier.padding(20.dp))
        outline.isEmpty() -> Column(Modifier.padding(20.dp)) {
            Text(stringResource(R.string.sheet_no_contents), color = c.textSecondary, fontSize = 15.sp)
            // with no contents yet, building them is the one useful thing to offer here
            if (!headingsLocked) Text(
                stringResource(R.string.sheet_contents_from_headings), color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 12.dp).clickable(role = Role.Button) { ctl.sheet = ViewerSheet.TextStyles }.padding(vertical = 8.dp),
            )
        }
        else -> ContentsList(doc, outline, modifier, onOpen = onOpen)
    }
}

/** The Bookmarks tab: this page's bookmark, one tap to add or remove, then the reader's bookmarks. */
@Composable
internal fun BookmarksTabBody(vm: AppViewModel, doc: OpenDocument, modifier: Modifier = Modifier, onOpen: (Int) -> Unit) {
    val c = pdfColors
    val list = vm.settings.bookmarks.list(doc)
    var renaming by remember { mutableStateOf<Int?>(null) }
    val here = vm.settings.bookmarks.isBookmarked(doc, doc.viewer.currentPage)
    val ticks = remember(doc) { Ticks<UserBookmark>() }
    LaunchedEffect(list) { ticks.keepOnly(list) }
    // the page in view, bookmarked or not, from where the list is (#647)
    if (ticks.active) SelectionTopBar(
        stringResource(R.string.selection_count, ticks.keys.size), allTicked(ticks.keys, list),
        onAll = { ticks.toggleAll(list) }, onClear = ticks::clear,
    ) else Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { vm.settings.toggleBookmark(doc) }.padding(start = 20.dp, end = 16.dp).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (here) LucideIcons.BookmarkMinus else LucideIcons.BookmarkPlus, null, tint = c.accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(16.dp))
        Text(stringResource(if (here) R.string.sheet_remove_bookmark else R.string.sheet_add_bookmark), color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
    SheetDivider(inset = 0.dp)
    if (list.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(LucideIcons.Bookmark, null, tint = c.textSecondary, modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.sheet_bookmarks_empty), color = c.text, fontSize = 15.sp, textAlign = TextAlign.Center)
        }
    } else {
        LazyColumn(modifier) {
            items(list.size) { i ->
                val b = list[i]
                UserBookmarkRow(
                    name = b.name,
                    page = b.page,
                    renaming = renaming == i,
                    onOpen = { onOpen(b.page) },
                    onRename = { renaming = i },
                    onRenamed = { name ->
                        renaming = null
                        if (name.isBlank()) vm.fail(text(R.string.sheet_bookmark_name_invalid)) else vm.settings.bookmarks.rename(doc, b, name.trim())
                    },
                    onDelete = { vm.settings.bookmarks.remove(doc, b); vm.tell(text(R.string.sheet_bookmark_removed, b.name)) },
                    onDeleteAll = { vm.settings.confirmDeleteAllBookmarks = doc },
                    ticked = (b in ticks).takeIf { ticks.active },
                    onTick = { ticks.toggle(b) },
                )
            }
        }
        if (ticks.active) {
            var confirming by remember { mutableStateOf(false) }
            val n = ticks.keys.size
            SelectionActions(listOf(SelectionAction(LucideIcons.Trash2, stringResource(R.string.common_delete), destructive = true) { confirming = true }))
            if (confirming) PdfDialog(
                onDismiss = { confirming = false }, title = pluralStringResource(R.plurals.selection_delete_bookmarks_title, n, n),
                confirm = stringResource(R.string.common_delete), destructive = true,
                onConfirm = { confirming = false; vm.settings.bookmarks.remove(doc, ticks.keys); ticks.clear() },
            )
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun UserBookmarkRow(name: String, page: Int, renaming: Boolean, onOpen: () -> Unit, onRename: () -> Unit, onRenamed: (String) -> Unit, onDelete: () -> Unit, onDeleteAll: () -> Unit, ticked: Boolean?, onTick: () -> Unit) {
    val c = pdfColors
    var menu by remember { mutableStateOf(false) }
    var text by remember(renaming) { mutableStateOf(name) }
    // a long press ticks it, as in the app's other lists (#1271); ⋮ has Rename, Delete and Delete all
    Row(
        Modifier.fillMaxWidth().background(tickedBackground(ticked == true))
            .combinedClickable(enabled = !renaming, onClick = { if (ticked != null) onTick() else onOpen() }, onLongClickLabel = stringResource(R.string.selection_select), onLongClick = onTick)
            .tickState(ticked)
            .padding(start = 20.dp, end = 4.dp).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(LucideIcons.Bookmark, null, tint = c.icon, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(16.dp))
        if (renaming) {
            androidx.compose.material3.OutlinedTextField(
                value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { onRenamed(text) }),
            )
        } else {
            Column(Modifier.weight(1f)) {
                Text(name, color = c.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.sheet_page, page + 1), color = c.textSecondary, fontSize = 13.sp)
            }
        }
        if (ticked != null) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { SelectBox(ticked) }
        else Box {
            BarIcon(LucideIcons.EllipsisVertical, stringResource(R.string.common_more_options), { menu = true }, size = 44.dp)
            androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.menu) {
                androidx.compose.material3.DropdownMenuItem(text = { Text(stringResource(R.string.common_rename), color = c.text) }, onClick = { menu = false; onRename() })
                androidx.compose.material3.DropdownMenuItem(text = { Text(stringResource(R.string.common_delete), color = c.text) }, onClick = { menu = false; onDelete() })
                androidx.compose.material3.DropdownMenuItem(text = { Text(stringResource(R.string.sheet_delete_all), color = c.text) }, onClick = { menu = false; onDeleteAll() })
            }
        }
    }
}

fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> plural(R.plurals.sheet_size_bytes, bytes.toInt(), bytes)
    bytes < 1024 * 1024 -> text(R.string.sheet_size_kb, bytes / 1024.0)
    else -> text(R.string.sheet_size_mb, bytes / 1024.0 / 1024.0)
}

/** `D:20261011143000+02'00'` (or plain text) as a short local date. */
fun pdfDateLabel(s: String?): String? {
    if (s == null) return null
    val t = pdfDateMillis(s) ?: return s.takeIf { it.isNotBlank() }
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t))
}

/**
 * The moment a PDF date names (`D:20261011171900Z`, `D:20261011171900-06'00'`, the engine's
 * `2026-10-11 17:19`, or a certificate's `2031.10.19 13:59:58 UTC`).
 */
fun pdfDateMillis(s: String?): Long? {
    if (s == null) return null
    val m = Regex("""(\d{4})[-/.]?(\d{2})?[-/.]?(\d{2})?[ T]?(\d{2})?:?(\d{2})?:?(\d{2})? ?(Z|UTC|[+-]\d{2}'?\d{2}'?)?""").find(s) ?: return null
    val g = m.groupValues
    // with a time zone the moment is exact and shows in the phone's local time; without one, as written
    val tz = g[7]
    val zone = when {
        tz.isEmpty() -> java.util.TimeZone.getDefault()
        tz == "Z" || tz == "UTC" -> java.util.TimeZone.getTimeZone("UTC")
        else -> java.util.TimeZone.getTimeZone("GMT" + tz.substring(0, 3) + ":" + tz.filter { it.isDigit() }.drop(2).padEnd(2, '0').take(2))
    }
    val cal = java.util.Calendar.getInstance(zone)
    cal.clear()
    cal.set(g[1].toInt(), (g[2].ifEmpty { "1" }.toInt() - 1), g[3].ifEmpty { "1" }.toInt(), g[4].ifEmpty { "0" }.toInt(), g[5].ifEmpty { "0" }.toInt(), g[6].ifEmpty { "0" }.toInt())
    return cal.timeInMillis
}

/** A tool tile of More tools: a tinted 56 dp rounded square with the tool's icon, its name under it. */
@Composable
private fun ToolTile(icon: ImageVector, label: String, tint: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = pdfColors
    Column(
        modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp).semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)).background(tileBackground(tint, c.dark)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(11.dp))
        io.github.artcraftandroid.pdfcraft.ui.WordWrapLabel(label, c.text, size = 11.sp, lineHeight = 14.sp, modifier = Modifier.padding(horizontal = 2.dp), maxLines = 3)
    }
}

internal fun tileBackground(tint: Color, dark: Boolean): Color =
    if (dark) Color(tint.red * 0.22f + 0.07f, tint.green * 0.22f + 0.07f, tint.blue * 0.22f + 0.09f) else Color(tint.red * 0.12f + 0.88f, tint.green * 0.12f + 0.88f, tint.blue * 0.12f + 0.88f)

/** The tool colours of More tools and the Tools tab (each tool its own hue). */
/** Tool colours: every tile of Home's tool row has its own (owner, 2026-12-11). */
object ToolHues {
    val combine = Color(0xFF4FB8E8)
    val compress = Color(0xFFF2B33B)
    val protect = Color(0xFF7D8CA3)
    val organize = Color(0xFF9FD848)
    val crop = Color(0xFF6E9BF2)
    val ocr = Color(0xFF5BCB6B)
    val create = Color(0xFFF2615C)
    val text = Color(0xFFF2A93B)
    val scan = Color(0xFF3CC8C2)
    val read = Color(0xFFF28B4B)
    val edit = Color(0xFFEC5BA6)
    val export = Color(0xFFC46BE0)
    val sign = Color(0xFF9B7CF2)
    val comment = Color(0xFFF2A93B)
    val redact = Color(0xFFF2615C)
}

/** More tools: the tools that aren't on the bar, as a grid of tiles, and Customize toolbar. */
@Composable
fun MoreToolsSheet(vm: AppViewModel, doc: OpenDocument) {
    val ctl = doc.controller
    var customizing by remember { mutableStateOf(false) }
    PdfSheet(onDismiss = { if (customizing) customizing = false else ctl.sheet = ViewerSheet.None }, scrolls = !customizing) {
        if (customizing) {
            CustomizeToolbar(vm) { customizing = false }
            return@PdfSheet
        }
        SheetTitle(stringResource(R.string.common_tool_more_tools))
        val placement = vm.settings.quickToolbar
        val dockEnabled = androidx.compose.ui.platform.LocalConfiguration.current.let { placement.dockEnabled(it.smallestScreenWidthDp, io.github.artcraftandroid.pdfcraft.ui.shortScreen(it.screenWidthDp, it.screenHeightDp)) }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = dockEnabled, role = Role.Switch, onValueChange = placement::updateDockEnabled).padding(horizontal = 18.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.toolbar_vertical_mode), color = pdfColors.text, modifier = Modifier.weight(1f))
            PdfSwitch(dockEnabled, null)
        }
        val slots = toolbarSlots(androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp)
        val prefs = vm.settings.quickToolbar
        val tools = prefs.bar.drop(slots) + prefs.grid
        // six to a row in 85 dp columns, as the reference lays them out; four at a large font setting,
        // where a sixth of a phone holds only part of a name
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 5.dp)) {
            val across = if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f && maxWidth < 480.dp) 4 else 6
            val cell = minOf(if (across == 4) 120.dp else 85.dp, (maxWidth - 2.dp) / across)
            Column(Modifier.padding(start = 1.dp)) {
                tools.chunked(across).forEach { row ->
                    Row(verticalAlignment = Alignment.Top) {
                        row.forEach { t ->
                            ToolTile(t.icon, stringResource(t.title), t.hue, Modifier.width(cell)) {
                                ctl.sheet = ViewerSheet.None
                                vm.runQuickTool(doc, t)
                            }
                        }
                    }
                    Spacer(Modifier.height(17.dp))
                }
            }
        }
        // Customize toolbar: an outlined pill across the sheet
        Box(
            Modifier.padding(horizontal = 36.dp).fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                .border(2.dp, pdfColors.divider, RoundedCornerShape(24.dp))
                .clickable(role = Role.Button) { customizing = true },
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.sheet_customize_toolbar), color = pdfColors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** A group's name in the ⋮ sheet (View, Navigate, File). */
@Composable
private fun MoreHeading(text: String) {
    Text(text, color = pdfColors.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp))
}
