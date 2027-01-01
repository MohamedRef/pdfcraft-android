package io.github.artcraftandroid.pdfcraft.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.engine.HitKind
import io.github.artcraftandroid.pdfcraft.engine.LibraryData
import io.github.artcraftandroid.pdfcraft.engine.LibraryItem
import io.github.artcraftandroid.pdfcraft.engine.SearchHit
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.DisplayText
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.PdfDialog
import io.github.artcraftandroid.pdfcraft.ui.PdfField
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.PdfSwitch
import io.github.artcraftandroid.pdfcraft.ui.SelectBox
import io.github.artcraftandroid.pdfcraft.ui.SelectionAction
import io.github.artcraftandroid.pdfcraft.ui.SelectionActions
import io.github.artcraftandroid.pdfcraft.ui.SelectionTopBar
import io.github.artcraftandroid.pdfcraft.ui.SheetDivider
import io.github.artcraftandroid.pdfcraft.ui.SheetRow
import io.github.artcraftandroid.pdfcraft.ui.Ticks
import io.github.artcraftandroid.pdfcraft.ui.allTicked
import io.github.artcraftandroid.pdfcraft.ui.tickState
import io.github.artcraftandroid.pdfcraft.ui.tickedBackground
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import io.github.artcraftandroid.pdfcraft.ui.safeTopPadding
import kotlinx.coroutines.delay

/** The colour labels a library file can carry. */
val LABEL_COLORS = listOf(0xE53935, 0xFB8C00, 0xFDD835, 0x43A047, 0x1E88E5, 0x8E24AA, 0x757575)

/** What TalkBack calls each of [LABEL_COLORS], in the same order. */
private val LABEL_COLOR_NAMES = listOf(
    R.string.digest_red, R.string.digest_orange, R.string.digest_yellow, R.string.digest_green,
    R.string.digest_blue, R.string.digest_purple, R.string.digest_grey,
)

/** The orders the Library can show its files in (#1407). */
enum class LibrarySort(val label: Int) {
    Name(R.string.home_sort_by_name),
    Added(R.string.library_sort_added),
    Opened(R.string.library_sort_opened),
}

/**
 * [items] in the order [sort] names: the newest first for dates, and by name where they are equal.
 * [opened] is when each file was last open, for those Recent still knows; the others come after.
 */
internal fun sortedLibrary(items: List<LibraryItem>, sort: LibrarySort, opened: Map<String, Long>): List<LibraryItem> {
    val byName = items.sortedBy { it.name.lowercase() }
    return when (sort) {
        LibrarySort.Name -> byName
        LibrarySort.Added -> byName.sortedByDescending { it.added }
        LibrarySort.Opened -> byName.sortedByDescending { opened[it.uri] ?: 0L }
    }
}

/** A smart collection: files chosen by a rule rather than by hand. */
private sealed interface Smart {
    data object Unresolved : Smart
    data object ThisWeek : Smart
    data class Tagged(val tag: String) : Smart
    /** The files of one category (#560): the same grouping as Home's card. */
    data class Category(val id: String) : Smart
}

/**
 * The library: virtual collections (nested, a file can be in several, nothing is moved or
 * copied), tags, colour labels and smart collections, and search across names and, once
 * indexing is on, the text, bookmarks and comments inside the documents.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryTab(vm: AppViewModel) {
    val c = pdfColors
    val data = vm.study.libraryData
    var current by remember { mutableStateOf<String?>(null) }
    var smart by remember { mutableStateOf<Smart?>(null) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SearchHit>?>(null) }
    var menu by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<Pair<String?, String>?>(null) }
    var collectionMenu by remember { mutableStateOf<String?>(null) }
    var itemSheet by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.study.refreshLibrary(); vm.study.indexLibrary() }
    LaunchedEffect(query, vm.study.indexingName) {
        if (query.trim().length < 2) { results = null; return@LaunchedEffect }
        delay(250)
        results = vm.study.searchLibrary(query, current?.let { id -> data.itemsIn(id).map { it.uri } })
    }
    if (current != null && data.collection(current!!) == null) current = null
    BackHandler(enabled = current != null || smart != null) {
        if (smart != null) smart = null else current = data.collection(current!!)?.parent
    }
    val files: List<LibraryItem> = when (val s = smart) {
        Smart.Unresolved -> data.items.filter { it.uri in vm.study.libraryUnresolved }
        Smart.ThisWeek -> {
            val since = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
            val opened = vm.recentList.filter { it.opened >= since }.map { it.uri }.toSet()
            data.items.filter { it.uri in opened || it.added >= since }
        }
        is Smart.Tagged -> data.items.filter { s.tag in it.tags }
        is Smart.Category -> data.items.filter { it.category == s.id }
        null -> if (current == null) data.items.filter { it.collections.isEmpty() } else data.items.filter { current in it.collections }
    }.let { shown -> sortedLibrary(shown, vm.home.librarySort, if (vm.home.librarySort == LibrarySort.Opened) vm.recentList.associate { it.uri to it.opened } else emptyMap()) }
    val ticks = remember { Ticks<String>() }
    var choosing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    // a search shows its hits instead of the files; another collection shows others (#1271)
    val shownUris = if (results == null) files.map { it.uri } else emptyList()
    LaunchedEffect(shownUris) { ticks.keepOnly(shownUris) }
    Column(Modifier.fillMaxSize().safeTopPadding()) {
        if (ticks.active) SelectionTopBar(
            pluralStringResource(R.plurals.home_files_selected, ticks.keys.size, ticks.keys.size), allTicked(ticks.keys, shownUris),
            onAll = { ticks.toggleAll(shownUris) }, onClear = ticks::clear,
        ) else Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (current != null || smart != null) {
                BarIcon(LucideIcons.ArrowLeft, stringResource(R.string.common_back), { if (smart != null) smart = null else current = data.collection(current!!)?.parent })
                Spacer(Modifier.width(4.dp))
            }
            val title = when (val s = smart) {
                Smart.Unresolved -> stringResource(R.string.library_smart_unresolved)
                Smart.ThisWeek -> stringResource(R.string.library_smart_week)
                is Smart.Tagged -> "#" + s.tag
                is Smart.Category -> data.category(s.id)?.let { categoryName(it) } ?: stringResource(R.string.library_title)
                null -> current?.let { data.collection(it)?.name } ?: stringResource(R.string.library_title)
            }
            Text(title, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (smart == null) Box {
                BarIcon(LucideIcons.Plus, stringResource(R.string.library_add), { menu = true })
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.surface) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.library_new_collection)) }, onClick = { menu = false; naming = null to "" })
                    DropdownMenuItem(text = { Text(stringResource(R.string.library_add_files)) }, onClick = { menu = false; vm.study.pickLibraryFiles(current) })
                }
            }
            if (shownUris.size > 1) Box {
                BarIcon(LucideIcons.ArrowDownWideNarrow, stringResource(R.string.library_sort), { sorting = true })
                DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }, containerColor = c.surface) {
                    for (s in LibrarySort.entries) {
                        val on = s == vm.home.librarySort
                        DropdownMenuItem(
                            text = { Text(stringResource(s.label)) }, onClick = { sorting = false; vm.home.librarySort = s },
                            trailingIcon = if (on) ({ Icon(LucideIcons.Check, null, tint = c.accent, modifier = Modifier.size(20.dp)) }) else null,
                            modifier = Modifier.semantics { selected = on },
                        )
                    }
                }
            }
            if (shownUris.isNotEmpty()) BarIcon(LucideIcons.ListChecks, stringResource(R.string.pages_select_all), { ticks.toggleAll(shownUris) })
        }
        PdfField(query, { query = it.take(100) }, stringResource(R.string.library_search_hint), Modifier.padding(horizontal = 16.dp))
        IndexingLine(vm)
        val shown = results
        LazyColumn(Modifier.weight(1f).padding(top = 8.dp)) {
            if (shown != null) {
                if (shown.isEmpty()) item {
                    EmptyState(LucideIcons.Search, stringResource(R.string.library_no_results), stringResource(if (vm.study.libraryIndexing) R.string.library_no_results_body else R.string.library_no_results_names_only))
                }
                items(shown, key = { "${it.uri}|${it.page}|${it.kind}|${it.start}|${it.snippet.hashCode()}" }) { hit -> HitRow(vm, hit, query) }
                return@LazyColumn
            }
            if (current == null && smart == null) {
                item { IndexSwitch(vm) }
                item {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // the categories in use first, beside the smart chips (#560)
                        for (cat in data.categories) if (data.items.any { it.category == cat.id }) SmartChip(categoryName(cat)) { smart = Smart.Category(cat.id) }
                        SmartChip(stringResource(R.string.library_smart_unresolved)) { smart = Smart.Unresolved }
                        SmartChip(stringResource(R.string.library_smart_week)) { smart = Smart.ThisWeek }
                        for (t in data.allTags()) SmartChip("#$t") { smart = Smart.Tagged(t) }
                    }
                }
            }
            if (smart == null) {
                items(data.children(current), key = { "c" + it.id }) { col ->
                    val count = data.itemsIn(col.id).size
                    Row(
                        Modifier.fillMaxWidth().combinedClickable(onClick = { current = col.id }, onLongClick = { collectionMenu = col.id })
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(LucideIcons.Folder, null, tint = c.icon, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(14.dp))
                        Text(col.name, color = c.text, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(count.toString(), color = c.textSecondary, fontSize = 13.sp)
                        BarIcon(LucideIcons.EllipsisVertical, stringResource(R.string.common_more_options), { collectionMenu = col.id }, size = 40.dp)
                    }
                }
            }
            items(files, key = { "f" + it.uri }) { item ->
                ItemRow(vm, item, ticked = (item.uri in ticks).takeIf { ticks.active }, onTick = { ticks.toggle(item.uri) }, onMenu = { itemSheet = item.uri })
            }
            if (files.isEmpty() && (smart != null || data.children(current).isEmpty())) item {
                if (data.items.isEmpty() && current == null && smart == null) {
                    EmptyState(LucideIcons.LibraryBig, stringResource(R.string.library_empty_title), stringResource(R.string.library_empty_body), stringResource(R.string.library_add_files)) { vm.study.pickLibraryFiles(null) }
                } else {
                    EmptyState(LucideIcons.LibraryBig, stringResource(R.string.library_collection_empty), stringResource(R.string.library_collection_empty_body))
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
        if (ticks.active) {
            val chosen = files.filter { it.uri in ticks }
            val unavailableText = stringResource(R.string.library_unavailable)
            SelectionActions(listOfNotNull(
                SelectionAction(LucideIcons.Share2, stringResource(R.string.common_share)) {
                    val reachable = chosen.filter { it.uri !in vm.study.libraryUnavailable }
                    if (reachable.isEmpty()) vm.tell(unavailableText)
                    else vm.home.shareFiles(reachable.map { FileRow(it.uri, it.name, null, "", 0, 0, false) {} })
                    ticks.clear()
                },
                if (data.collections.isEmpty()) null
                else SelectionAction(LucideIcons.Folder, stringResource(R.string.library_collections)) { choosing = true },
                SelectionAction(LucideIcons.CircleX, stringResource(R.string.library_remove), destructive = true) { removing = true },
            ))
        }
    }
    if (choosing) {
        val chosen = files.filter { it.uri in ticks }
        PdfSheet(onDismiss = { choosing = false; ticks.clear() }, dim = true, maxHeightFraction = 0.85f) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                Text(stringResource(R.string.library_collections), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(16.dp))
                CollectionChoices(data, { id -> chosen.isNotEmpty() && chosen.all { id in it.collections } }) { id, inIt -> vm.study.setInCollection(chosen.map { it.uri }, id, inIt) }
            }
        }
    }
    if (removing) PdfDialog(
        onDismiss = { removing = false },
        title = pluralStringResource(R.plurals.selection_remove_library_title, ticks.keys.size, ticks.keys.size),
        confirm = stringResource(R.string.library_remove), destructive = true,
        onConfirm = { removing = false; vm.study.removeFromLibrary(ticks.keys.toList()); ticks.clear() },
    ) { Text(stringResource(R.string.selection_remove_library_body), color = c.text, fontSize = 14.sp) }
    naming?.let { (id, initial) ->
        var name by remember(id) { mutableStateOf(initial) }
        PdfDialog(
            onDismiss = { naming = null },
            title = stringResource(if (id == null) R.string.library_new_collection else R.string.common_rename),
            confirm = stringResource(if (id == null) R.string.notebook_create else R.string.common_save),
            confirmEnabled = name.isNotBlank(),
            onConfirm = { naming = null; if (id == null) vm.study.addCollection(name, current) else vm.study.renameCollection(id, name) },
        ) { PdfField(name, { name = it.take(80) }, stringResource(R.string.notebook_name_hint)) }
    }
    collectionMenu?.let { id ->
        var confirmDelete by remember { mutableStateOf(false) }
        PdfSheet(onDismiss = { collectionMenu = null }, dim = true, scrolls = true) {
            SheetRow(LucideIcons.Pencil, stringResource(R.string.common_rename), { collectionMenu = null; naming = id to (data.collection(id)?.name ?: "") })
            SheetRow(LucideIcons.Trash2, stringResource(R.string.library_delete_collection), { confirmDelete = true }, tint = c.red)
            Spacer(Modifier.height(12.dp))
        }
        if (confirmDelete) PdfDialog(
            onDismiss = { confirmDelete = false }, title = stringResource(R.string.library_delete_collection),
            confirm = stringResource(R.string.common_delete), destructive = true,
            onConfirm = { confirmDelete = false; collectionMenu = null; vm.study.deleteCollection(id) },
        ) { Text(stringResource(R.string.library_delete_collection_body), color = c.text, fontSize = 14.sp) }
    }
    itemSheet?.let { uri -> data.item(uri)?.let { LibraryItemSheet(vm, it) { itemSheet = null } } ?: run { itemSheet = null } }
}

/** The file being indexed now, while one is. */
@Composable
internal fun IndexingLine(vm: AppViewModel) {
    val name = vm.study.indexingName ?: return
    Text(stringResource(R.string.library_indexing, name.removeSuffix(".pdf")), color = pdfColors.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun IndexSwitch(vm: AppViewModel) {
    val c = pdfColors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = vm.study.libraryIndexing, role = Role.Switch) { vm.study.updateLibraryIndexing(it) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.library_index_switch), color = c.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
            PdfSwitch(vm.study.libraryIndexing, null)
        }
        Text(stringResource(R.string.library_index_body), color = c.textSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun SmartChip(label: String, onClick: () -> Unit) {
    val c = pdfColors
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.heightIn(min = 36.dp).clip(shape).border(1.dp, c.textSecondary, shape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = c.label, fontSize = 14.sp, maxLines = 1) }
}

/** [ticked] is null while no file is being chosen; a long press starts it (#1271). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(vm: AppViewModel, item: LibraryItem, ticked: Boolean?, onTick: () -> Unit, onMenu: () -> Unit) {
    val c = pdfColors
    val unavailable = item.uri in vm.study.libraryUnavailable
    val unavailableText = stringResource(R.string.library_unavailable)
    Row(
        Modifier.fillMaxWidth().background(tickedBackground(ticked == true)).combinedClickable(
            onClick = { if (ticked != null) onTick() else if (unavailable) vm.tell(unavailableText) else vm.open(android.net.Uri.parse(item.uri)) },
            onLongClickLabel = stringResource(R.string.selection_select), onLongClick = onTick,
        ).tickState(ticked).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(item.color?.let { Color(0xFF000000 or it.toLong()) } ?: Color.Transparent))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) {
            if (unavailable) Icon(LucideIcons.FileText, null, tint = c.textSecondary, modifier = Modifier.size(24.dp))
            else FileThumb(vm, vm.study.libraryThumbs[item.uri], 36, 42)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name.removeSuffix(".pdf"), color = if (unavailable) c.textSecondary else c.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = buildList {
                if (unavailable) add(unavailableText)
                vm.study.libraryData.category(item.category)?.let { add(categoryName(it)) }
                addAll(item.tags.sorted().map { "#$it" })
            }.joinToString("  ")
            if (line.isNotEmpty()) Text(line, color = if (unavailable) c.red else c.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (ticked != null) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { SelectBox(ticked) }
        else BarIcon(LucideIcons.EllipsisVertical, stringResource(R.string.common_more_options), onMenu, size = 40.dp)
    }
}

@Composable
internal fun HitRow(vm: AppViewModel, hit: SearchHit, query: String) {
    val c = pdfColors
    val scan = io.github.artcraftandroid.pdfcraft.ui.scanIdOf(hit.uri) != null
    val where = if (scan) {
        if (hit.kind == HitKind.Name) stringResource(R.string.library_hit_scan) else stringResource(R.string.library_hit_scan_page, hit.page + 1)
    } else when (hit.kind) {
        HitKind.Name -> stringResource(R.string.library_hit_name)
        HitKind.Text -> stringResource(R.string.library_hit_page, hit.page + 1)
        HitKind.Comment -> stringResource(R.string.library_hit_comment, hit.page + 1)
        HitKind.Outline -> stringResource(R.string.library_hit_bookmark, hit.page + 1)
    }
    Column(Modifier.fillMaxWidth().clickable { vm.study.openHit(hit, query) }.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(hit.name.removeSuffix(".pdf"), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(where, color = c.accent, fontSize = 12.sp)
        }
        if (hit.kind != HitKind.Name) {
            // #816: symbol-font characters from the page would show as empty "no glyph" boxes
            val (s, start, end) = remember(hit) { DisplayText.cleanAround(hit.snippet, hit.start, hit.start + hit.length) }
            Text(buildAnnotatedString {
                append(s.substring(0, start))
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold, background = Color(0x66FFEB3B)))
                append(s.substring(start, end))
                pop()
                append(s.substring(end))
            }, color = c.textSecondary, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Every collection with a checkbox: whether the file or files are [inIt], and [onChange] to put them in or take them out. */
@Composable
private fun CollectionChoices(data: LibraryData, inIt: (String) -> Boolean, onChange: (String, Boolean) -> Unit) {
    for (col in data.collections.sortedBy { data.path(it.id).joinToString("/") { p -> p.name.lowercase() } }) {
        val on = inIt(col.id)
        Row(
            Modifier.fillMaxWidth().toggleable(value = on, role = Role.Checkbox) { onChange(col.id, it) }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.padding(12.dp))
            Text(data.path(col.id).joinToString(" / ") { it.name }, color = pdfColors.text, fontSize = 15.sp)
        }
    }
}

/** A library file's collections, tags and colour label. */
@Composable
private fun LibraryItemSheet(vm: AppViewModel, item: LibraryItem, onDismiss: () -> Unit) {
    val c = pdfColors
    val data = vm.study.libraryData
    var tags by remember(item.uri) { mutableStateOf(item.tags.sorted().joinToString(", ")) }
    PdfSheet(onDismiss = { vm.study.setItemTags(item.uri, tags.split(',', '،').toSet()); onDismiss() }, dim = true, maxHeightFraction = 0.85f) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(item.name.removeSuffix(".pdf"), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(16.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            CategoryChooser(vm, item.uri, item.name, "library", Modifier.padding(bottom = 8.dp))
            Text(stringResource(R.string.library_label), color = c.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val none = stringResource(R.string.library_no_label)
                Box(
                    Modifier.size(36.dp).clip(CircleShape).border(2.dp, if (item.color == null) c.accent else c.divider, CircleShape)
                        .selectable(selected = item.color == null, role = Role.RadioButton) { vm.study.setItemColor(item.uri, null) }.semantics { contentDescription = none },
                    contentAlignment = Alignment.Center,
                ) { Icon(LucideIcons.X, null, tint = c.icon, modifier = Modifier.size(16.dp)) }
                LABEL_COLORS.forEachIndexed { i, col ->
                    val name = stringResource(LABEL_COLOR_NAMES[i])
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(Color(0xFF000000 or col.toLong()))
                            .border(3.dp, if (item.color == col) c.text else Color.Transparent, CircleShape)
                            .selectable(selected = item.color == col, role = Role.RadioButton) { vm.study.setItemColor(item.uri, col) }
                            .semantics { contentDescription = name },
                    )
                }
            }
            Text(stringResource(R.string.library_tags), color = c.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 6.dp))
            PdfField(tags, { tags = it.take(300) }, stringResource(R.string.library_tags_hint), Modifier.padding(horizontal = 16.dp))
            if (data.collections.isNotEmpty()) {
                Text(stringResource(R.string.library_collections), color = c.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                CollectionChoices(data, { it in item.collections }) { id, inIt -> vm.study.setItemCollections(item.uri, if (inIt) item.collections + id else item.collections - id) }
            }
            SheetDivider()
            SheetRow(LucideIcons.X, stringResource(R.string.library_remove), { vm.study.removeFromLibrary(item.uri); onDismiss() }, tint = c.red)
        }
    }
}
