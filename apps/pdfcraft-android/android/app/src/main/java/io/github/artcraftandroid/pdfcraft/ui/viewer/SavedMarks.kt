package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.engine.SavedMark
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.NewStamp
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfDialog
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.SelectBox
import io.github.artcraftandroid.pdfcraft.ui.SelectionAction
import io.github.artcraftandroid.pdfcraft.ui.SelectionActions
import io.github.artcraftandroid.pdfcraft.ui.SelectionTopBar
import io.github.artcraftandroid.pdfcraft.ui.SheetRow
import io.github.artcraftandroid.pdfcraft.ui.Ticks
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import io.github.artcraftandroid.pdfcraft.ui.tickState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val TileSize = 84.dp

/** The Comment tool's stamps: the reader's own and saved drawings (#1424), then the standard ones; picking one closes it. */
@Composable
internal fun StampPicker(vm: AppViewModel, doc: OpenDocument, onDismiss: () -> Unit) {
    val ctl = doc.controller
    val c = pdfColors
    MarksSheet(vm, doc, stringResource(R.string.toolbar_stamp_choose), onDismiss, ctl.savedMark, { ctl.savedMark = it; onDismiss() }, bar = BottomBarHeight) {
        Text(
            stringResource(R.string.saved_marks_standard), color = c.textSecondary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp),
        )
        for (stamp in STANDARD_STAMPS) {
            val selected = ctl.savedMark == null && ctl.stamp == stamp
            Text(
                stampLabel(stamp),
                color = if (selected) c.toolAccent else c.text,
                fontSize = 16.sp,
                fontWeight = if (selected) FontWeight.SemiBold else null,
                modifier = Modifier.fillMaxWidth()
                    .selectable(selected = selected, role = Role.RadioButton) {
                        ctl.savedMark = null
                        ctl.stamp = stamp
                        onDismiss()
                    }
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
    }
}

/** The lasso's list of saved drawings and stamps: [onPick] places one where the page was tapped. */
@Composable
internal fun SavedMarksSheet(vm: AppViewModel, doc: OpenDocument, onDismiss: () -> Unit, onPick: (SavedMark) -> Unit) =
    MarksSheet(vm, doc, stringResource(R.string.saved_marks_title), onDismiss, null, onPick, bar = DrawToolbarHeight, canAdd = false)

@Composable
private fun MarksSheet(
    vm: AppViewModel, doc: OpenDocument, title: String, onDismiss: () -> Unit, chosen: SavedMark?, onPick: (SavedMark) -> Unit,
    bar: androidx.compose.ui.unit.Dp, canAdd: Boolean = true, more: @Composable () -> Unit = {},
) {
    val c = pdfColors
    val marks = vm.savedMarks.marks
    val ticks = remember { Ticks<Long>() }
    LaunchedEffect(marks) { ticks.keepOnly(marks.map { it.id }) }
    PdfSheet(onDismiss = onDismiss, modifier = Modifier.padding(bottom = bar + 1.dp).navigationBarsPadding(), bottomBand = false) {
        if (ticks.active) {
            SelectionTopBar(pluralStringResource(R.plurals.saved_marks_count, ticks.keys.size, ticks.keys.size), ticks.keys.size == marks.size, { ticks.toggleAll(marks.map { it.id }) }, ticks::clear)
        } else {
            Text(title, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 20.dp, top = 3.dp, bottom = 10.dp))
        }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (canAdd && !ticks.active) AddTile { vm.savedMarks.pickStamp(doc); onDismiss() }
                // numbered as listed, drawings and stamps apart
                val drawings = marks.filter { it.drawing }
                val stamps = marks.filter { !it.drawing }
                for (mark in marks) androidx.compose.runtime.key(mark.id) {
                    val name = if (mark.drawing) stringResource(R.string.saved_marks_drawing, drawings.indexOf(mark) + 1) else stringResource(R.string.saved_marks_stamp, stamps.indexOf(mark) + 1)
                    MarkTile(mark, name, chosen == mark, if (ticks.active) mark.id in ticks else null, { if (ticks.active) ticks.toggle(mark.id) else onPick(mark) }) { ticks.toggle(mark.id) }
                }
            }
            if (marks.isEmpty()) Text(stringResource(R.string.saved_marks_empty), color = c.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp))
            if (!ticks.active) more()
            Spacer(Modifier.height(12.dp))
        }
        if (ticks.active) SelectionActions(listOf(
            SelectionAction(LucideIcons.Trash2, stringResource(R.string.common_delete), destructive = true) {
                vm.savedMarks.delete(doc, marks.filter { it.id in ticks })
                ticks.clear()
            },
        ))
    }
}

/** A saved mark on white, as on paper. [ticked] is null while none are being chosen. */
@Composable
private fun MarkTile(mark: SavedMark, name: String, chosen: Boolean, ticked: Boolean?, onClick: () -> Unit, onHold: () -> Unit) {
    val c = pdfColors
    val picture by produceState<ImageBitmap?>(null, mark) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(mark.picture.absolutePath)?.asImageBitmap() }
    }
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.size(TileSize).clip(shape).background(Color.White)
            .border(if (chosen) 2.dp else 1.dp, if (chosen) c.toolAccent else c.divider, shape)
            .combinedClickable(role = Role.Button, onLongClickLabel = stringResource(R.string.saved_marks_select), onLongClick = onHold, onClick = onClick)
            .tickState(ticked ?: if (chosen) true else null)
            .semantics { contentDescription = name },
    ) {
        picture?.let { Image(it, null, Modifier.fillMaxSize().padding(6.dp), contentScale = ContentScale.Fit) }
        if (ticked != null) SelectBox(ticked, Modifier.align(Alignment.TopEnd).padding(4.dp))
    }
}

@Composable
private fun AddTile(onClick: () -> Unit) {
    val c = pdfColors
    val shape = RoundedCornerShape(8.dp)
    Column(
        Modifier.size(TileSize).clip(shape).border(1.dp, c.divider, shape).clickable(role = Role.Button, onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(LucideIcons.ImagePlus, null, tint = c.icon, modifier = Modifier.size(24.dp))
        Text(
            stringResource(R.string.saved_marks_add), color = c.text, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** The picture chosen for a stamp, with or without the paper around its ink, before it is kept. */
@Composable
internal fun NewStampDialog(vm: AppViewModel, stamp: NewStamp) {
    var withoutPaper by remember(stamp) { mutableStateOf(false) }
    PdfDialog(
        onDismiss = { vm.savedMarks.newStamp = null }, title = stringResource(R.string.saved_marks_new_stamp),
        confirm = stringResource(R.string.marks_add), onConfirm = { vm.savedMarks.keepStamp(stamp, withoutPaper) },
    ) {
        val shown = remember(stamp, withoutPaper) { (if (withoutPaper) stamp.cutOut ?: stamp.picture else stamp.picture).asImageBitmap() }
        Image(
            shown, stringResource(R.string.saved_marks_new_stamp), contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().height(150.dp).background(Color.White, RoundedCornerShape(4.dp)).padding(8.dp),
        )
        if (stamp.cutOut != null) SheetRow(null, stringResource(R.string.saved_marks_clear_paper), { withoutPaper = !withoutPaper }, switched = withoutPaper)
    }
}
