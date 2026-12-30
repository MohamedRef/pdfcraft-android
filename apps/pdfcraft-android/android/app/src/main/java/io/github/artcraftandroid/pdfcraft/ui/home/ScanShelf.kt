package io.github.artcraftandroid.pdfcraft.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.SheetRow
import io.github.artcraftandroid.pdfcraft.ui.SwitchRow
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import java.text.DateFormat
import java.util.Date

/** The folder chips' choice: every scan, those in no folder, or one folder (#1069). */
internal sealed interface ScanFolderFilter {
    data object All : ScanFolderFilter
    data object None : ScanFolderFilter
    data class In(val id: String) : ScanFolderFilter
}

/**
 * The scanner's folder chips (#1069): All, each folder that holds scans, and Not in a folder when
 * some scans are in one and some not. The pencil edits the folders (the #560 categories).
 */
@Composable
internal fun ScanFolderChips(vm: AppViewModel, used: Set<String?>, filter: ScanFolderFilter, onFilter: (ScanFolderFilter) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        CategoryChip(stringResource(R.string.home_category_all), filter == ScanFolderFilter.All) { onFilter(ScanFolderFilter.All) }
        for (cat in vm.study.libraryData.categories) if (cat.id in used) {
            val on = filter == ScanFolderFilter.In(cat.id)
            CategoryChip(categoryName(cat), on) { onFilter(if (on) ScanFolderFilter.All else ScanFolderFilter.In(cat.id)) }
        }
        if (null in used && used.size > 1) {
            val on = filter == ScanFolderFilter.None
            CategoryChip(stringResource(R.string.scan_folder_none), on) { onFilter(if (on) ScanFolderFilter.All else ScanFolderFilter.None) }
        }
        BarIcon(LucideIcons.Pencil, stringResource(R.string.scan_folders_edit), { editing = true }, size = 40.dp, iconSize = 20.dp)
    }
    if (editing) ManageCategories(vm, stringResource(R.string.scan_folders_edit)) { editing = false }
}

/** The Sync row under the scanner's actions: off, or where to and when last. */
@Composable
internal fun ScanSyncRow(vm: AppViewModel, onClick: () -> Unit) {
    val c = pdfColors
    val shelf = vm.scanShelf
    val tree = shelf.syncTree
    val folder = remember(tree) { shelf.syncFolderName() }
    val detail = when {
        tree == null -> stringResource(R.string.scan_sync_off)
        shelf.syncing -> stringResource(R.string.scan_sync_syncing)
        shelf.data.lastFailed > 0 -> stringResource(R.string.scan_sync_failed, shelf.data.lastFailed)
        else -> stringResource(
            R.string.scan_sync_summary, folder ?: "",
            if (shelf.data.lastSync == 0L) stringResource(R.string.scan_sync_never)
            else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(shelf.data.lastSync)),
        )
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surface).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (tree != null && shelf.data.lastFailed == 0) LucideIcons.CloudCheck else LucideIcons.CloudUpload, null, tint = if (tree != null && shelf.data.lastFailed > 0) c.red else c.icon, modifier = Modifier.size(21.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(stringResource(R.string.scan_sync_title), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = if (tree != null && shelf.data.lastFailed > 0) c.red else c.textSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(LucideIcons.ChevronRight, null, tint = c.icon, modifier = Modifier.size(18.dp))
    }
}

/** Sync scans: on or off (off by default), the folder, new scans, and Sync now. */
@Composable
internal fun ScanSyncSheet(vm: AppViewModel, onDismiss: () -> Unit) {
    val c = pdfColors
    val shelf = vm.scanShelf
    val on = shelf.syncTree != null
    PdfSheet(onDismiss = onDismiss, dim = true, scrolls = true) {
        Text(stringResource(R.string.scan_sync_title), color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp))
        Text(stringResource(R.string.scan_sync_body), color = c.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
        SwitchRow(stringResource(R.string.scan_sync_title), on) { if (it) shelf.chooseSyncFolder() else shelf.turnOffSync() }
        if (on) {
            val folder = remember(shelf.syncTree) { shelf.syncFolderName() }
            SheetLine(LucideIcons.FolderOpen, stringResource(R.string.scan_sync_change_folder), folder) { shelf.chooseSyncFolder() }
            SwitchRow(stringResource(R.string.scan_sync_new), shelf.data.syncNew) { shelf.setSyncNew(it) }
            SheetLine(LucideIcons.CloudUpload, stringResource(R.string.scan_sync_now), if (shelf.syncing) stringResource(R.string.scan_sync_syncing) else null, enabled = !shelf.syncing) { shelf.syncNow("button") }
            Text(stringResource(R.string.scan_sync_kept_note), color = c.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        }
        Spacer(Modifier.size(16.dp))
    }
}

/** The folder of the scans [ids] and whether they are synced; one scan's sheet also has [onDelete]. */
@Composable
internal fun ScanPlaceSheet(vm: AppViewModel, ids: List<Long>, title: String, onDelete: (() -> Unit)? = null, onDismiss: () -> Unit) {
    val c = pdfColors
    val shelf = vm.scanShelf
    var editing by remember { mutableStateOf(false) }
    PdfSheet(onDismiss = onDismiss, dim = true, scrolls = true) {
        Text(title, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp))
        Text(stringResource(R.string.scan_folder_label), color = c.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(start = 24.dp, top = 8.dp))
        // several scans have a folder here when they are all in it
        val current = ids.map { shelf.folderOf(it) }.distinct().singleOrNull()
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            for (cat in vm.study.libraryData.categories) {
                val on = cat.id == current
                CategoryChip(categoryName(cat), on) { shelf.setFolder(ids, if (on) null else cat.id) }
            }
            BarIcon(LucideIcons.Pencil, stringResource(R.string.scan_folders_edit), { editing = true }, size = 40.dp, iconSize = 20.dp)
        }
        Text(stringResource(R.string.scan_folders_shared), color = c.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 24.dp))
        Spacer(Modifier.size(8.dp))
        if (shelf.syncTree != null) {
            if (ids.size == 1) SwitchRow(stringResource(R.string.scan_sync_file), shelf.data.syncs(ids.first())) { shelf.setSync(ids.first(), it) }
        } else {
            Text(stringResource(R.string.scan_sync_turn_on_first), color = c.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        }
        if (onDelete != null) SheetRow(LucideIcons.Trash2, stringResource(R.string.common_delete), onDelete, tint = c.red)
        Spacer(Modifier.size(16.dp))
    }
    if (editing) ManageCategories(vm, stringResource(R.string.scan_folders_edit)) { editing = false }
}

@Composable
private fun SheetLine(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, detail: String?, enabled: Boolean = true, onClick: () -> Unit) {
    val c = pdfColors
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (enabled) c.icon else c.textSecondary, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(label, color = if (enabled) c.text else c.textSecondary, fontSize = 16.sp)
            detail?.let { Text(it, color = c.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}
