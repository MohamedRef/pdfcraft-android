package io.github.artcraftandroid.pdfcraft.ui.home

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.PdfDialog
import io.github.artcraftandroid.pdfcraft.ui.SelectBox
import io.github.artcraftandroid.pdfcraft.ui.SelectionAction
import io.github.artcraftandroid.pdfcraft.ui.SelectionActions
import io.github.artcraftandroid.pdfcraft.ui.SelectionTopBar
import io.github.artcraftandroid.pdfcraft.ui.Ticks
import io.github.artcraftandroid.pdfcraft.ui.allTicked
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import io.github.artcraftandroid.pdfcraft.ui.tickState
import io.github.artcraftandroid.pdfcraft.ui.tickedBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import io.github.artcraftandroid.pdfcraft.scanner.ScanActivity
import io.github.artcraftandroid.pdfcraft.scanner.ScanArchive
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ScannerTab(vm: AppViewModel) {
    BackHandler { vm.home.leaveScanner() }
    val context = LocalContext.current
    val c = pdfColors
    var entries by remember { mutableStateOf<List<ScanArchive.Entry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val thumbnailGate = remember { Semaphore(1) }
    var folderFilter by remember { mutableStateOf<ScanFolderFilter>(ScanFolderFilter.All) }
    var syncSheet by remember { mutableStateOf(false) }
    var placeOf by remember { mutableStateOf<ScanArchive.Entry?>(null) }
    val ticks = remember { Ticks<Long>() }
    var foldersOf by remember { mutableStateOf<List<Long>?>(null) }
    var deleting by remember { mutableStateOf<List<Long>?>(null) }
    fun refresh() {
        scope.launch {
            entries = withContext(Dispatchers.IO) { ScanArchive.entries(context.applicationContext) }
            loaded = true
        }
    }
    LaunchedEffect(Unit) {
        refresh()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh()
                // a scan made or changed since: its copy is written now (#1069)
                vm.scanShelf.syncNow("tab")
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    fun launchScanner(action: String, documentId: Long? = null) {
        val intent = Intent(context, ScanActivity::class.java).setAction(action)
        documentId?.let { intent.putExtra(ScanActivity.EXTRA_DOCUMENT_ID, it) }
        vm.intents.trySend(intent)
    }

    val title = @Composable {
        Text(stringResource(R.string.home_tab_scanner), color = c.text, fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(5.dp))
    }
    val actions = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            ScannerAction(LucideIcons.Camera, stringResource(R.string.tools_scan_document), c.toolAccent, true) { launchScanner(ScanActivity.ACTION_CAMERA) }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.fillMaxWidth()) {
                ScannerAction(LucideIcons.Images, stringResource(R.string.home_photos), c.surface, false, Modifier.weight(1f)) { launchScanner(ScanActivity.ACTION_PHOTOS) }
                ScannerAction(LucideIcons.FolderOpen, stringResource(R.string.scanner_import_files), c.surface, false, Modifier.weight(1f)) { launchScanner(ScanActivity.ACTION_FILES) }
            }
            ScannerAction(LucideIcons.Settings2, stringResource(R.string.scanner_settings), c.surface, false) { launchScanner(ScanActivity.ACTION_SETTINGS) }
            ScanSyncRow(vm) { syncSheet = true }
        }
    }
    val needle = query.trim()
    val shelf = vm.scanShelf
    val used = entries.map { shelf.folderOf(it.id) }.toSet()
    val filteredEntries = entries.filter { e ->
        (needle.isEmpty() || e.title.contains(needle, ignoreCase = true)) && when (val f = folderFilter) {
            ScanFolderFilter.All -> true
            ScanFolderFilter.None -> shelf.folderOf(e.id) == null
            is ScanFolderFilter.In -> shelf.folderOf(e.id) == f.id
        }
    }
    val shownIds = filteredEntries.map { it.id }
    // a search, a folder chip or a deletion leaves only what is still in sight ticked (#1271)
    LaunchedEffect(shownIds) { ticks.keepOnly(shownIds) }
    fun tap(entry: ScanArchive.Entry) {
        if (ticks.active) ticks.toggle(entry.id) else launchScanner(ScanActivity.ACTION_EDIT_DRAFT, entry.id)
    }
    val selectLabel = stringResource(R.string.selection_select)
    fun rowClicks(entry: ScanArchive.Entry): Modifier = Modifier
        .combinedClickable(onClick = { tap(entry) }, onLongClickLabel = selectLabel, onLongClick = { ticks.toggle(entry.id) })
        .tickState((entry.id in ticks).takeIf { ticks.active })
    val archiveHeader = @Composable {
        Column {
            Row(Modifier.fillMaxWidth().padding(top = 9.dp, bottom = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.scanner_archive_title), color = c.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (shownIds.isNotEmpty() && !ticks.active) Text(stringResource(R.string.pages_select_all), color = c.accent, fontSize = 13.sp, modifier = Modifier.clickable { ticks.toggleAll(shownIds) }.padding(8.dp))
                Text(stringResource(R.string.scanner_refresh), color = c.accent, fontSize = 13.sp, modifier = Modifier.clickable(onClick = ::refresh).padding(8.dp))
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.scanner_search_hint)) },
                leadingIcon = { Icon(LucideIcons.Search, null) },
            )
        }
    }
    val empty = @Composable {
        Text(stringResource(R.string.scanner_archive_empty), color = c.textSecondary, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp))
    }
    @Composable
    fun thumbnailOf(entry: ScanArchive.Entry): android.graphics.Bitmap? {
        val thumbnail by produceState<android.graphics.Bitmap?>(null, entry.id, entry.updatedMillis) {
            value = runCatching {
                thumbnailGate.withPermit { withContext(Dispatchers.IO) { ScanArchive.thumbnail(context.applicationContext, entry) } }
            }.getOrNull()
        }
        return thumbnail
    }
    @Composable
    fun lineOf(entry: ScanArchive.Entry): String {
        val updated = remember(entry.updatedMillis) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.updatedMillis))
        }
        val folder = shelf.folderOf(entry.id)?.let { id -> vm.study.libraryData.categories.firstOrNull { it.id == id } }
        val separator = stringResource(R.string.common_list_separator)
        val line = pluralStringResource(R.plurals.scanner_page_count, entry.pageCount, entry.pageCount) + separator + updated
        return if (folder != null) categoryName(folder) + separator + line else line
    }
    @Composable
    fun syncMark(entry: ScanArchive.Entry) {
        if (shelf.syncTree != null && shelf.data.syncs(entry.id) && entry.pageCount > 0) {
            val synced = shelf.data.place(entry.id).let { it.syncedName != null && it.syncedAt >= entry.updatedMillis }
            Icon(
                if (synced) LucideIcons.CloudCheck else LucideIcons.CloudUpload,
                stringResource(if (synced) R.string.scan_sync_state_synced else R.string.scan_sync_state_waiting),
                tint = c.textSecondary, modifier = Modifier.padding(start = 6.dp).size(16.dp),
            )
        }
    }

    @Composable
    fun optionsOf(entry: ScanArchive.Entry, size: androidx.compose.ui.unit.Dp, iconSize: androidx.compose.ui.unit.Dp) {
        if (ticks.active) Box(Modifier.size(size), contentAlignment = Alignment.Center) { SelectBox(entry.id in ticks) }
        else BarIcon(LucideIcons.EllipsisVertical, stringResource(R.string.scan_options), { placeOf = entry }, size = size, iconSize = iconSize)
    }

    Column(Modifier.fillMaxSize().background(c.home)) {
        Box(Modifier.weight(1f)) {
            if (io.github.artcraftandroid.pdfcraft.ui.useSidePanels()) {
                // Studio (#1095): the ways to scan in a column of their own, the saved scans as a grid of pages beside it
                // the column's width is the person's: its divider drags (#1095)
                val screen = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp
                val sideMax = screen - 80.dp - io.github.artcraftandroid.pdfcraft.ui.PaneDividerTouch - 380.dp
                val side = io.github.artcraftandroid.pdfcraft.ui.rememberPaneWidth("scanner_actions", 360.dp, 260.dp, sideMax)
                Row(Modifier.fillMaxSize().background(c.home).statusBarsPadding()) {
                    Column(Modifier.width(side.value).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 24.dp)) {
                        title()
                        Spacer(Modifier.height(12.dp))
                        actions()
                    }
                    io.github.artcraftandroid.pdfcraft.ui.PaneDivider(side, "scanner_actions", 360.dp, 260.dp, sideMax)
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(168.dp),
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }) { archiveHeader() }
                        if (entries.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { ScanFolderChips(vm, used, folderFilter) { folderFilter = it } }
                        if (loaded && filteredEntries.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { empty() }
                        items(filteredEntries, key = { "draft-${it.id}" }) { entry ->
                            val thumbnail = thumbnailOf(entry)
                            Column(
                                Modifier.clip(RoundedCornerShape(14.dp)).background(c.surface).background(tickedBackground(entry.id in ticks))
                                    .then(rowClicks(entry))
                                    .padding(10.dp),
                            ) {
                                Box(Modifier.fillMaxWidth().aspectRatio(0.77f).clip(RoundedCornerShape(6.dp)).background(c.surfaceRaised), contentAlignment = Alignment.Center) {
                                    if (thumbnail != null) {
                                        Image(thumbnail.asImageBitmap(), null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    } else {
                                        Icon(LucideIcons.FileText, null, tint = c.icon, modifier = Modifier.size(28.dp))
                                    }
                                }
                                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(entry.title.takeIf { it.isNotBlank() } ?: stringResource(R.string.scanner_untitled), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(lineOf(entry), color = c.textSecondary, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                    syncMark(entry)
                                    optionsOf(entry, 36.dp, 18.dp)
                                }
                            }
                        }
                    }
                }
            } else LazyColumn(
                modifier = Modifier.fillMaxSize().background(c.home).statusBarsPadding(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { title() }
                item { actions() }
                item { archiveHeader() }
                if (entries.isNotEmpty()) item { ScanFolderChips(vm, used, folderFilter) { folderFilter = it } }
                if (loaded && filteredEntries.isEmpty()) {
                    item { empty() }
                }
                items(filteredEntries, key = { "draft-${it.id}" }) { entry ->
                    val thumbnail = thumbnailOf(entry)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surface).background(tickedBackground(entry.id in ticks))
                            .then(rowClicks(entry))
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (thumbnail != null) {
                            Image(thumbnail.asImageBitmap(), null, modifier = Modifier.size(48.dp, 62.dp).clip(RoundedCornerShape(5.dp)))
                        } else {
                            Icon(LucideIcons.FileText, null, tint = c.icon, modifier = Modifier.size(23.dp))
                        }
                        Column(Modifier.weight(1f).padding(start = 13.dp)) {
                            Text(entry.title.takeIf { it.isNotBlank() } ?: stringResource(R.string.scanner_untitled), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(3.dp))
                            Text(lineOf(entry), color = c.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        syncMark(entry)
                        optionsOf(entry, 40.dp, 20.dp)
                    }
                }
            }
            // over the list rather than above it, so that the held scan stays under the finger (#1271)
            if (ticks.active) SelectionTopBar(
                stringResource(R.string.selection_count, ticks.keys.size), allTicked(ticks.keys, shownIds),
                onAll = { ticks.toggleAll(shownIds) }, onClear = ticks::clear, modifier = Modifier.background(c.home).statusBarsPadding(),
            )
        }
        if (ticks.active) {
            val untitled = stringResource(R.string.scanner_untitled)
            SelectionActions(listOf(
                SelectionAction(LucideIcons.Share2, stringResource(R.string.common_share)) {
                    shelf.shareScans(ticks.keys.toList(), entries.associate { e -> e.id to e.title.ifBlank { untitled } })
                    ticks.clear()
                },
                SelectionAction(LucideIcons.Folder, stringResource(R.string.selection_move_to_folder)) { foldersOf = ticks.keys.toList() },
                SelectionAction(LucideIcons.Trash2, stringResource(R.string.common_delete), destructive = true) { deleting = ticks.keys.toList() },
            ))
        }
    }
    if (syncSheet) ScanSyncSheet(vm) { syncSheet = false }
    placeOf?.let { e ->
        ScanPlaceSheet(vm, listOf(e.id), e.title.takeIf { it.isNotBlank() } ?: stringResource(R.string.scanner_untitled), onDelete = { placeOf = null; deleting = listOf(e.id) }) { placeOf = null }
    }
    foldersOf?.let { ids -> ScanPlaceSheet(vm, ids, stringResource(R.string.selection_count, ids.size)) { foldersOf = null; ticks.clear() } }
    deleting?.let { ids ->
        PdfDialog(
            onDismiss = { deleting = null },
            title = pluralStringResource(R.plurals.selection_delete_scans_title, ids.size, ids.size),
            confirm = stringResource(R.string.common_delete), destructive = true,
            onConfirm = { deleting = null; ticks.clear(); shelf.deleteScans(ids) { refresh() } },
        ) { Text(stringResource(R.string.selection_delete_scans_body), color = c.text, fontSize = 14.sp) }
    }
}

@Composable
private fun ScannerAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    background: androidx.compose.ui.graphics.Color,
    prominent: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val c = pdfColors
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(background).clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = if (prominent) 17.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (prominent) androidx.compose.ui.graphics.Color.White else c.icon, modifier = Modifier.size(21.dp))
        Text(title, color = if (prominent) androidx.compose.ui.graphics.Color.White else c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp))
    }
}
