package io.github.artcraftandroid.pdfcraft.ui.home

import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.minimumInteractiveComponentSize
import io.github.artcraftandroid.pdfcraft.ui.safeTopPadding
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.annotation.StringRes
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.PdfBadge
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.SelectBox
import io.github.artcraftandroid.pdfcraft.ui.SelectionAction
import io.github.artcraftandroid.pdfcraft.ui.SelectionActions
import io.github.artcraftandroid.pdfcraft.ui.SelectionTopBar
import io.github.artcraftandroid.pdfcraft.ui.SheetDivider
import io.github.artcraftandroid.pdfcraft.ui.SheetRow
import io.github.artcraftandroid.pdfcraft.ui.allTicked
import io.github.artcraftandroid.pdfcraft.ui.tickState
import io.github.artcraftandroid.pdfcraft.ui.tickedBackground
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import io.github.artcraftandroid.pdfcraft.ui.viewer.ToolHues
import io.github.artcraftandroid.pdfcraft.ui.viewer.QuickTool
import io.github.artcraftandroid.pdfcraft.ui.viewer.startToolFromHome
import io.github.artcraftandroid.pdfcraft.ui.viewer.formatSize
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** The tabs along the bottom of the app. */
enum class HomeTab(@StringRes val label: Int) { Home(R.string.home_tab_home), Files(R.string.home_tab_files), Scanner(R.string.home_tab_scanner), Library(R.string.library_title), Tools(R.string.home_tab_tools), Search(R.string.home_tab_search) }

/** A file as the lists show it, wherever it comes from (recent, starred, on this device). */
data class FileRow(
    val key: String,
    val name: String,
    /** A local path to draw its thumbnail from, if there is one. */
    val thumbPath: String?,
    val location: String,
    val date: Long,
    val size: Long,
    val starred: Boolean,
    /** Only for changing a star. File actions always use key. */
    val starSources: Set<String> = emptySet(),
    val open: () -> Unit,
)

/** The app outside the viewer: the current tab's screen over the bottom bar. */
@Composable
fun HomeRoot(vm: AppViewModel, onBrowse: () -> Unit) {
    val c = pdfColors
    // Home and its tabs sit on the reference's home background: white, or black in dark mode
    val wide = io.github.artcraftandroid.pdfcraft.ui.isWideScreen()
    val selectTab: (HomeTab) -> Unit = { tab ->
        if (tab == HomeTab.Scanner) vm.home.showScanner() else vm.home.homeTab = tab
    }
    // each tab comes back as it was left: its list, its search, how far down it was (#1247)
    val tabState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val content = @Composable {
        // on a tablet the lists keep a readable width, centred (#613)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            // Studio's Scanner has two panes of its own and takes the whole width (#1095)
            val fullWidth = vm.home.homeTab == HomeTab.Scanner && io.github.artcraftandroid.pdfcraft.ui.useSidePanels()
            Box(Modifier.then(if (fullWidth) Modifier else Modifier.widthIn(max = io.github.artcraftandroid.pdfcraft.ui.ListMaxWidth)).fillMaxSize()) {
                tabState.SaveableStateProvider(vm.home.homeTab.name) {
                    when (vm.home.homeTab) {
                        HomeTab.Home -> HomeTabScreen(vm, onBrowse)
                        HomeTab.Files -> FilesTab(vm, onBrowse)
                        HomeTab.Scanner -> ScannerTab(vm)
                        HomeTab.Library -> LibraryTab(vm)
                        HomeTab.Tools -> ToolsTab(vm)
                        HomeTab.Search -> SearchTab(vm)
                    }
                }
            }
        }
    }
    val studio = io.github.artcraftandroid.pdfcraft.ui.useSidePanels()
    if (wide && studio && vm.home.homeTab == HomeTab.Home) {
        // Studio (#1095): the rail, the list, and the chosen file previewed beside it
        var previewKey by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
        val recent = vm.home.recentRows()
        val row = previewKey?.let { k -> (recent + vm.home.localRows()).firstOrNull { it.key == k } } ?: recent.firstOrNull()
        // the list's width is the person's: its divider drags (#1095)
        val screen = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp
        val listMax = screen - 80.dp - io.github.artcraftandroid.pdfcraft.ui.PaneDividerTouch - 360.dp
        val listWidth = io.github.artcraftandroid.pdfcraft.ui.rememberPaneWidth("home_list", 440.dp, 320.dp, listMax)
        Row(Modifier.fillMaxSize().background(c.home)) {
            SideRail(vm.home.homeTab, selectTab)
            Column(Modifier.width(listWidth.value).fillMaxHeight().navigationBarsPadding()) {
                Box(Modifier.weight(1f)) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalFilePreview provides FilePreview(row?.key) { previewKey = it.key }) {
                        tabState.SaveableStateProvider(HomeTab.Home.name) { HomeTabScreen(vm, onBrowse) }
                    }
                }
                OpenTabsLine(vm)
            }
            io.github.artcraftandroid.pdfcraft.ui.PaneDivider(listWidth, "home_list", 440.dp, 320.dp, listMax)
            HomePreviewPane(vm, row, onBrowse, Modifier.weight(1f))
        }
    } else if (wide) {
        // a side rail instead of the bottom bar on a wide screen (#613)
        Row(Modifier.fillMaxSize().background(c.home)) {
            SideRail(vm.home.homeTab, selectTab)
            Column(Modifier.weight(1f).fillMaxHeight().navigationBarsPadding()) {
                Box(Modifier.weight(1f)) { content() }
                OpenTabsLine(vm)
            }
        }
    } else {
        Column(Modifier.fillMaxSize().background(c.home)) {
            Box(Modifier.weight(1f)) { content() }
            OpenTabsLine(vm)
            BottomNav(vm.home.homeTab, selectTab)
        }
    }
}

/**
 * Documents still open in tabs (#138): back to them, on a line of its own between the list and the
 * bottom bar (or the foot of the screen beside the rail), so it never covers a file (#615).
 */
@Composable
private fun OpenTabsLine(vm: AppViewModel) {
    // on a phone on its side Home has it in its app bar (#1385)
    if (vm.tabs.tabs.isNotEmpty() && !(vm.home.homeTab == HomeTab.Home && io.github.artcraftandroid.pdfcraft.ui.isShortScreen())) {
        io.github.artcraftandroid.pdfcraft.ui.viewer.OpenTabsBar(vm, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp))
    }
}

private fun HomeTab.icon(): ImageVector = when (this) {
    HomeTab.Home -> LucideIcons.House
    HomeTab.Files -> LucideIcons.Folder
    HomeTab.Scanner -> LucideIcons.ScanText
    HomeTab.Library -> LucideIcons.LibraryBig
    HomeTab.Tools -> LucideIcons.LayoutGrid
    HomeTab.Search -> LucideIcons.Search
}

/**
 * The tabs down the side on a wide screen (#613): the same tabs as the bottom bar, 80 dp wide. On a
 * phone on its side they sit closer, so the last one is in view, and the rail scrolls if it must (#1335).
 */
@Composable
private fun SideRail(selected: HomeTab, onSelect: (HomeTab) -> Unit) {
    val c = pdfColors
    val short = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480
    Column(
        Modifier.fillMaxHeight().width(80.dp).background(c.home).safeTopPadding().navigationBarsPadding()
            .drawBehind {
                // the line is on the list's side: the left one in a right-to-left language
                val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) 0f else size.width
                drawLine(c.divider, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            }
            .verticalScroll(rememberScrollState()).padding(top = if (short) 4.dp else 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (short) 0.dp else 4.dp),
    ) {
        for (t in HomeTab.entries) {
            val tint = if (t == selected) c.toolAccent else c.icon
            val label = stringResource(t.label)
            Column(
                Modifier.width(80.dp).heightIn(min = if (short) 52.dp else 64.dp).selectable(selected = t == selected, role = Role.Tab) { onSelect(t) }.semantics { contentDescription = label },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // the chosen tab's icon sits on a soft pill (#1095)
                Box(
                    Modifier.size(56.dp, 32.dp).clip(RoundedCornerShape(16.dp)).background(if (t == selected) c.toolAccent.copy(alpha = 0.12f) else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) { Icon(t.icon(), null, tint = tint, modifier = Modifier.size(22.dp)) }
                Spacer(Modifier.height(if (short) 0.dp else 4.dp))
                Text(label, color = tint, fontSize = tabLabelSize(11), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * A tab label's size. Six tabs share the width, so their labels follow the font setting only up to
 * 1.3 times; larger ones run into each other. TalkBack reads the full name.
 */
@Composable
private fun tabLabelSize(sp: Int): androidx.compose.ui.unit.TextUnit {
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    return (sp * scale.coerceAtMost(1.3f) / scale).sp
}

/** The bottom bar: the app's main tabs, with the chosen one in the accent colour. */
@Composable
private fun BottomNav(selected: HomeTab, onSelect: (HomeTab) -> Unit) {
    val c = pdfColors
    Column(Modifier.fillMaxWidth().background(c.home).drawBehind { drawLine(c.divider, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }) {
        Row(Modifier.fillMaxWidth().height(61.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            for (t in HomeTab.entries) {
                val icon = when (t) {
                    HomeTab.Home -> LucideIcons.House
                    HomeTab.Files -> LucideIcons.Folder
                    HomeTab.Scanner -> LucideIcons.ScanText
                    HomeTab.Library -> LucideIcons.LibraryBig
                    HomeTab.Tools -> LucideIcons.LayoutGrid
                    HomeTab.Search -> LucideIcons.Search
                }
                val tint = if (t == selected) c.toolAccent else c.icon
                val label = stringResource(t.label)
                Column(
                    Modifier.weight(1f).heightIn(min = 61.dp).selectable(selected = t == selected, role = Role.Tab) { onSelect(t) }.semantics { contentDescription = label },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.height(5.dp))
                    Text(label, color = tint, fontSize = tabLabelSize(11), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

/** Home: the app's name and Settings, a welcome, the tools carousel, then Recent, Starred and On device. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun HomeTabScreen(vm: AppViewModel, onBrowse: () -> Unit) {
    val c = pdfColors
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    var fabMenu by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(tab) { if (tab == 2) vm.home.scanLocal(); vm.home.clearSelected() }
    val rows = when (tab) {
        0 -> vm.home.recentRows()
        1 -> vm.home.starredRows()
        else -> vm.home.localRows().take(10)
    }
    // a phone on its side: smaller tools and no heading over them, so its few lines go to the files (#1385)
    val short = io.github.artcraftandroid.pdfcraft.ui.isShortScreen()
    val selecting = vm.home.selectedFiles.isNotEmpty()
    val settingsLabel = stringResource(R.string.home_settings)
    // named for what it does (#539)
    val toolsLabel = stringResource(R.string.home_new_or_open)
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeTopPadding()) {
            if (selecting) SelectionBar(vm, rows) else
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ic_launcher_tile), null, modifier = Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.app_name), color = c.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (short && vm.tabs.tabs.isNotEmpty()) io.github.artcraftandroid.pdfcraft.ui.viewer.OpenTabsBar(vm, Modifier.weight(1.4f).padding(end = 8.dp))
                Box(
                    Modifier.minimumInteractiveComponentSize().size(40.dp).clip(CircleShape).background(c.surfaceRaised).clickable { vm.home.openSettings() }.semantics { contentDescription = settingsLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(LucideIcons.Settings, null, tint = c.icon, modifier = Modifier.size(22.dp)) // a gear: PdfCraft has no accounts (#194)
                    // an update is waiting (#193)
                    if (UpdaterState.candidate != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp).size(9.dp).background(c.red, CircleShape))
                }
            }
            val context = androidx.compose.ui.platform.LocalContext.current
            LaunchedEffect(Unit) { UpdaterState.autoCheck(context) }
            var listWidth by remember { mutableStateOf(0) }
            val columns = io.github.artcraftandroid.pdfcraft.ui.gridColumns(with(androidx.compose.ui.platform.LocalDensity.current) { listWidth.toDp().value.toInt() })
            // the + button stands beside the list there, not over the rows' menus
            LazyColumn(Modifier.weight(1f).padding(end = if (short) 80.dp else 0.dp).onSizeChanged { listWidth = it.width }) {
                item {
                    UpdaterState.candidate?.let { update ->
                        Row(
                            Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp).fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp)).background(c.surfaceRaised)
                                .clickable(role = Role.Button) { vm.home.openSettings(SettingsPage.Updates) }.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(LucideIcons.Sparkles, null, tint = c.accent, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.updater_home_ready, "${update.version} (${update.apkVersionCode})"), color = c.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text(stringResource(R.string.updater_home_view), color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    // "Welcome back" gave way to the files once there are some (#615): only a first visit is welcomed
                    // (nor before Recent is read: until then it isn't known to be empty, #1249)
                    val firstVisit = vm.recentsLoaded && vm.recentList.isEmpty()
                    if (firstVisit) {
                        Text(stringResource(R.string.home_welcome), color = c.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 16.dp))
                        // a first visit: one primary action (#202)
                        Box(
                            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 20.dp).fillMaxWidth().height(48.dp)
                                .clip(RoundedCornerShape(24.dp)).background(c.accent).clickable(role = Role.Button, onClick = onBrowse),
                            contentAlignment = Alignment.Center,
                        ) { Text(stringResource(R.string.home_open_pdf), color = c.onAccent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                    }
                    if (!short) Text(stringResource(if (firstVisit) R.string.home_or_start_with_tool else R.string.home_start_with_tool), color = c.text, fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = if (firstVisit) 0.dp else 8.dp, bottom = 8.dp))
                    ToolsCarousel(vm, onBrowse)
                    if (vm.study.studyAnyRows || vm.study.dueCounts.values.sum() > 0 || vm.study.studySuggestion != null) ContinueStudying(vm)
                    Spacer(Modifier.height(if (short) 4.dp else 16.dp))
                }
                // Recent, Starred and On device stay under the app bar while the list scrolls,
                // rather than sliding under it half cut (#1077)
                stickyHeader(key = "home_lists") {
                    Column(Modifier.fillMaxWidth().background(c.home)) {
                        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf(R.string.home_list_recent, R.string.home_list_starred, R.string.home_list_on_device).forEachIndexed { i, label ->
                                Column(Modifier.selectable(selected = tab == i, role = Role.Tab) { tab = i }.padding(horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(stringResource(label), color = if (tab == i) c.text else c.textSecondary, fontSize = 15.sp, fontWeight = if (tab == i) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.padding(vertical = 10.dp))
                                    Box(Modifier.width(48.dp).height(2.dp).background(if (tab == i) c.text else Color.Transparent))
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            Box {
                                BarIcon(LucideIcons.EllipsisVertical, stringResource(R.string.common_more_options), { menu = true })
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.surface) {
                                    SelectAllItem(vm, rows) { menu = false }
                                    DropdownMenuItem(text = { Text(stringResource(if (vm.home.gridView) R.string.home_list_view else R.string.home_grid_view)) }, onClick = { menu = false; vm.home.gridView = !vm.home.gridView })
                                    if (tab == 0 && vm.recentList.isNotEmpty()) DropdownMenuItem(text = { Text(stringResource(R.string.home_clear_recent)) }, onClick = { menu = false; confirmClear = true })
                                    if (tab == 1) {
                                        DropdownMenuItem(text = { Text(stringResource(R.string.home_sort_by_name)) }, onClick = { menu = false; vm.home.starSort = 1 })
                                        DropdownMenuItem(text = { Text(stringResource(R.string.home_sort_by_date)) }, onClick = { menu = false; vm.home.starSort = 0 })
                                    }
                                }
                            }
                        }
                        SheetDivider(inset = 0.dp)
                    }
                }
                if (rows.isEmpty() && tab != 2 && !vm.recentsLoaded) {
                    // Recent and Starred are still being read
                } else if (rows.isEmpty()) {
                    item {
                        when (tab) {
                            // Open a PDF is the button at the top
                            0 -> EmptyState(LucideIcons.Clock, stringResource(R.string.home_no_recent_title), stringResource(R.string.home_no_recent_body), stringResource(R.string.home_try_sample)) { vm.openSample() }
                            1 -> EmptyState(LucideIcons.Star, stringResource(R.string.home_no_starred_title), stringResource(R.string.home_no_starred_body))
                            else -> if (!vm.home.hasFileAccess) EmptyState(LucideIcons.Smartphone, stringResource(R.string.home_device_files_title), stringResource(R.string.home_device_files_body), stringResource(R.string.home_add_folder)) { vm.home.requestFileAccess() }
                            else EmptyState(LucideIcons.Smartphone, stringResource(R.string.home_no_pdfs_title), stringResource(R.string.home_no_pdfs_body), stringResource(R.string.home_add_folder)) { vm.home.requestFileAccess() }
                        }
                    }
                } else if (vm.home.gridView) {
                    // two cells on a phone, more on a wider list (#613)
                    items(rows.chunked(columns)) { line ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            line.forEach { r -> FileGridCell(vm, r, Modifier.weight(1f), recent = tab == 0) }
                            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                } else {
                    items(rows, key = { it.key }) { r -> FileListRow(vm, r, recent = tab == 0, showFolder = tab == 2) }
                }
                if (tab == 2 && rows.isEmpty() && !vm.home.scanning) item { DeviceAccessOption(vm) }
                if (tab == 2 && vm.home.localFiles.size > 10) {
                    item {
                        Text(stringResource(R.string.home_other_files), color = c.accent, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth().clickable { vm.home.homeTab = HomeTab.Files }.padding(16.dp))
                    }
                }
                item { Spacer(Modifier.height(if (short) 16.dp else 88.dp)) }
            }
            FileSelectionActions(vm, recent = tab == 0)
        }
        // while files are ticked, what can be done with them takes its place
        if (!selecting) FloatingActionButton(
            onClick = { fabMenu = true },
            containerColor = c.button,
            contentColor = Color.White,
            shape = CircleShape,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).semantics { contentDescription = toolsLabel },
        ) { Icon(LucideIcons.Plus, null, modifier = Modifier.size(26.dp)) }
    }
    if (fabMenu) {
        PdfSheet(onDismiss = { fabMenu = false }, dim = true, scrolls = true) {
            SheetRow(LucideIcons.FolderOpen, stringResource(R.string.home_open_file), { fabMenu = false; onBrowse() })
            SheetRow(LucideIcons.FolderOpen, stringResource(R.string.toolbar_label_recent_scans), { fabMenu = false; vm.openScanLibrary() })
            SheetRow(LucideIcons.Camera, stringResource(R.string.home_new_scan), { fabMenu = false; vm.startScan() })
            // straight to the photo picker, for pages already photographed (#617)
            SheetRow(LucideIcons.Images, stringResource(R.string.scan_from_photos), { fabMenu = false; vm.startScan(photos = true) })
            SheetRow(LucideIcons.NotebookPen, stringResource(R.string.notebook_new), { fabMenu = false; vm.study.newNotebookOpen = true })
            SheetDivider()
            SheetRow(io.github.artcraftandroid.pdfcraft.ui.PdfIcons.EditPdf, stringResource(R.string.common_tool_edit_pdf), { fabMenu = false; vm.startToolFromHome(QuickTool.Edit) })
            SheetRow(LucideIcons.FilePlus2, stringResource(R.string.common_tool_create_pdf), { fabMenu = false; vm.tools.openCreate() })
            SheetRow(LucideIcons.Combine, stringResource(R.string.common_tool_combine), { fabMenu = false; vm.pickFiles(io.github.artcraftandroid.pdfcraft.ui.FilePickKind.Combine) })
            Spacer(Modifier.height(12.dp))
        }
    }
    if (confirmClear) {
        io.github.artcraftandroid.pdfcraft.ui.PdfDialog(
            onDismiss = { confirmClear = false }, title = stringResource(R.string.home_clear_recent_title),
            confirm = stringResource(R.string.common_clear), onConfirm = { confirmClear = false; vm.home.clearRecents() }, destructive = true,
        ) { Text(stringResource(R.string.home_clear_recent_body), color = c.text, fontSize = 14.sp) }
    }
}

/**
 * Whether Home's cards start folded to their title line (#615): on a phone, so that three recent
 * files show without scrolling whatever cards are above them; open on a tablet. The person's own
 * fold or unfold is remembered and wins.
 */
@Composable
internal fun homeCardsFoldedByDefault(): Boolean = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp < 600

/** The chevron at the end of a Home card's title line: folds the card, or opens it (#615). */
@Composable
internal fun FoldChevron(folded: Boolean, title: String, onToggle: () -> Unit) {
    val c = pdfColors
    val label = stringResource(if (folded) R.string.home_card_unfold else R.string.home_card_fold, title)
    Box(
        Modifier.minimumInteractiveComponentSize().size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onToggle).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(if (folded) LucideIcons.ChevronDown else LucideIcons.ChevronUp, null, tint = c.icon, modifier = Modifier.size(20.dp)) }
}

/** A tool that starts by choosing a PDF. */
/** The row of tools under "Start with a tool": Scan, Open file, then tools from the one list (#539). */
@Composable
private fun ToolsCarousel(vm: AppViewModel, onBrowse: () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(if (io.github.artcraftandroid.pdfcraft.ui.isShortScreen()) 8.dp else 16.dp)) {
        val tools = QuickTool.HOME_START
        CarouselTile(tools.first().icon, stringResource(tools.first().title), tools.first().hue) { vm.startToolFromHome(tools.first()) }
        CarouselTile(LucideIcons.FolderOpen, stringResource(R.string.home_open_file), ToolHues.crop, onBrowse)
        for (t in tools.drop(1)) CarouselTile(t.icon, stringResource(t.title), t.hue) { vm.startToolFromHome(t) }
    }
}

@Composable
private fun CarouselTile(icon: ImageVector, label: String, hue: Color, onClick: () -> Unit) {
    val c = pdfColors
    if (io.github.artcraftandroid.pdfcraft.ui.isShortScreen()) {
        Row(
            Modifier.heightIn(min = 48.dp).clip(CircleShape).background(tint(hue, c.dark)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = hue, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, color = c.text, fontSize = 13.sp, maxLines = 1)
        }
        return
    }
    // 64 dp tiles 16 dp apart, the tool's hue faint behind its icon, an 11 sp name under it
    Column(Modifier.width(64.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp).semantics { contentDescription = label }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(5.dp)).background(tint(hue, c.dark)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = hue, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(8.dp))
        io.github.artcraftandroid.pdfcraft.ui.WordWrapLabel(label, c.text, size = 11.sp, lineHeight = 14.sp)
    }
}

fun tint(hue: Color, dark: Boolean): Color =
    if (dark) Color(hue.red * 0.22f + 0.07f, hue.green * 0.22f + 0.07f, hue.blue * 0.22f + 0.09f) else Color(hue.red * 0.12f + 0.88f, hue.green * 0.12f + 0.88f, hue.blue * 0.12f + 0.88f)

/** An empty list's picture, title, line and optional action. */
@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, action: String? = null, onAction: (() -> Unit)? = null) {
    val c = pdfColors
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        EmptyArt(icon)
        Spacer(Modifier.height(12.dp))
        Text(title, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, color = c.textSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            Text(action, color = c.accent, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(onClick = onAction).padding(8.dp))
        }
    }
}

/** "Just now", the time if today, "Yesterday", else a medium date. */
fun whenLabel(t: Long): String {
    val now = System.currentTimeMillis()
    if (now - t < 60_000) return text(R.string.home_just_now)
    val cal = Calendar.getInstance().apply { timeInMillis = t }
    val today = Calendar.getInstance()
    val sameDay = cal.get(Calendar.YEAR) == today.get(Calendar.YEAR) && cal.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
    if (sameDay) return DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(t))
    today.add(Calendar.DAY_OF_YEAR, -1)
    if (cal.get(Calendar.YEAR) == today.get(Calendar.YEAR) && cal.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)) return text(R.string.common_yesterday)
    return DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(t))
}

/** A document's first page, or the PDF badge while it draws (or when it can't). */
@Composable
fun FileThumb(vm: AppViewModel, path: String?, width: Int, height: Int) {
    // drawn at the cell's real pixel size, so it is never scaled up and blurred (#1077)
    val side = thumbSide(maxOf(width, height) * androidx.compose.ui.platform.LocalDensity.current.density)
    var img by remember(path, side) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(path, side) {
        if (path != null) img = vm.home.thumbnails.load(path, side)?.asImageBitmap()
    }
    val c = pdfColors
    Box(Modifier.size(width.dp, height.dp).clip(RoundedCornerShape(4.dp)).background(if (img != null) Color.White else c.surfaceRaised).border(1.dp, c.divider, RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
        val i = img
        // a wide page (slides, tables) is shown whole rather than cut to its middle and enlarged
        if (i != null) Image(i, null, modifier = Modifier.size(width.dp, height.dp), contentScale = if (i.width > i.height) ContentScale.Fit else ContentScale.Crop) else PdfBadge((width * 0.55f).toInt())
    }
}

/**
 * The longest side, in pixels, a file thumbnail is drawn at for a cell whose longest side is
 * [cellPx] pixels: half again as large, so a page cropped to the cell's shape still covers it,
 * in steps of 64 so cells of about the same size share one cached picture (#1077).
 */
internal fun thumbSide(cellPx: Float): Int = (((cellPx * 1.5f).toInt() + 63) / 64 * 64).coerceIn(160, 768)

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun FileListRow(vm: AppViewModel, r: FileRow, recent: Boolean = false, showFolder: Boolean = false) {
    val c = pdfColors
    val selecting = vm.home.selectedFiles.isNotEmpty()
    val ticked = r.key in vm.home.selectedFiles
    val preview = LocalFilePreview.current
    // a long press ticks the file (several can then be shared, combined or deleted together)
    Row(
        Modifier.fillMaxWidth()
            .background(tickedBackground(ticked || preview?.key == r.key))
            .combinedClickable(onClick = { if (selecting) vm.home.toggleSelected(r) else preview.tap(r) }, onLongClickLabel = stringResource(R.string.selection_select), onLongClick = { vm.home.toggleSelected(r) })
            .tickState(ticked.takeIf { selecting })
            .padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { FileThumb(vm, r.thumbPath, 36, 42) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.name.removeSuffix(".pdf").removeSuffix(".PDF"), color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (r.starred) {
                    Spacer(Modifier.width(6.dp))
                    Icon(LucideIcons.Star, stringResource(R.string.home_starred_description), tint = Color(0xFFF5B800), modifier = Modifier.size(14.dp))
                }
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val folder = r.location.takeIf { showFolder && it.isNotBlank() && !it.startsWith("/") }
                Icon(if (folder == null) LucideIcons.Smartphone else LucideIcons.Folder,
                    stringResource(R.string.home_stored_on, r.location), tint = c.textTertiary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(listOfNotNull(folder ?: "PDF", whenLabel(r.date), r.size.takeIf { it > 0 }?.let { formatSize(it) }).joinToString("  •  "),
                    color = c.textTertiary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (selecting) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { SelectBox(ticked) }
        } else {
            BarIcon(LucideIcons.EllipsisVertical, stringResource(R.string.home_more_options_for, r.name), { vm.home.fileSheet = r to recent })
        }
    }
}

/**
 * The bar while files are ticked, in place of a list's own (Home, On this device, Search #1247):
 * how many, and Select all of [shown], the files the list shows (#1271). Back unticks them.
 */
@Composable
internal fun SelectionBar(vm: AppViewModel, shown: List<FileRow>) {
    val n = vm.home.selectedFiles.size
    SelectionTopBar(
        pluralStringResource(R.plurals.home_files_selected, n, n),
        allTicked = allTicked(vm.home.selectedFiles.keys, shown.map { it.key }),
        onAll = { vm.home.toggleAll(shown) }, onClear = { vm.home.clearSelected() },
    )
}

/** What can be done with the ticked files, under their list; [recent] also offers to take them off Recent. */
@Composable
internal fun FileSelectionActions(vm: AppViewModel, recent: Boolean) {
    val rows = vm.home.selectedFiles.values.toList()
    if (rows.isEmpty()) return
    var confirmDelete by remember { mutableStateOf(false) }
    fun act(f: () -> Unit): () -> Unit = { f(); vm.home.clearSelected() }
    val starred = rows.all { it.starred }
    SelectionActions(listOfNotNull(
        SelectionAction(LucideIcons.Share2, stringResource(R.string.common_share), onClick = act { vm.home.shareFiles(rows) }),
        SelectionAction(LucideIcons.Combine, stringResource(R.string.common_tool_combine), enabled = rows.size >= 2, onClick = act { vm.home.combineSelected(rows) }),
        SelectionAction(LucideIcons.Star, stringResource(if (starred) R.string.home_unstar else R.string.home_star), onClick = act { vm.settings.setStarred(rows, !starred) }),
        if (recent) SelectionAction(LucideIcons.CircleX, stringResource(R.string.home_remove_from_recent), onClick = act { vm.home.removeRecents(rows) }) else null,
        SelectionAction(LucideIcons.Trash2, stringResource(R.string.common_delete), destructive = true) { confirmDelete = true },
    ))
    if (confirmDelete) {
        io.github.artcraftandroid.pdfcraft.ui.PdfDialog(
            onDismiss = { confirmDelete = false },
            title = pluralStringResource(R.plurals.home_delete_files_title, rows.size, rows.size),
            confirm = stringResource(R.string.common_delete), destructive = true,
            onConfirm = { confirmDelete = false; vm.home.deleteFiles(rows); vm.home.clearSelected() },
        ) { Text(stringResource(R.string.home_delete_files_body), color = pdfColors.text, fontSize = 14.sp) }
    }
}

/** Select all [rows] of a list, in its menu (#1271). */
@Composable
internal fun SelectAllItem(vm: AppViewModel, rows: List<FileRow>, onDone: () -> Unit) {
    if (rows.isNotEmpty()) DropdownMenuItem(text = { Text(stringResource(R.string.pages_select_all)) }, onClick = { onDone(); vm.home.toggleAll(rows) })
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun FileGridCell(vm: AppViewModel, r: FileRow, modifier: Modifier, recent: Boolean) {
    val c = pdfColors
    val preview = LocalFilePreview.current
    val selecting = vm.home.selectedFiles.isNotEmpty()
    val ticked = r.key in vm.home.selectedFiles
    Column(
        modifier.clip(RoundedCornerShape(8.dp)).background(tickedBackground(ticked || preview?.key == r.key))
            .combinedClickable(onClick = { if (selecting) vm.home.toggleSelected(r) else preview.tap(r) }, onLongClickLabel = stringResource(R.string.selection_select), onLongClick = { vm.home.toggleSelected(r) })
            .tickState(ticked.takeIf { selecting }).padding(vertical = 8.dp),
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 160.dp), contentAlignment = Alignment.Center) { FileThumb(vm, r.thumbPath, 120, 156) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(r.name.removeSuffix(".pdf"), color = c.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(whenLabel(r.date), color = c.textSecondary, fontSize = 12.sp)
            }
            if (selecting) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { SelectBox(ticked) }
            else BarIcon(LucideIcons.EllipsisVertical, stringResource(R.string.home_more_options_for, r.name), { vm.home.fileSheet = r to recent }, size = 40.dp)
        }
    }
}

/**
 * A file's "..." sheet: its tools, then Share, Print, Open with, Star, Rename, Duplicate, Save a
 * copy, Remove from recent (Recent) and Delete.
 */
@Composable
fun FileSheet(vm: AppViewModel, r: FileRow, recent: Boolean, onDismiss: () -> Unit) {
    val c = pdfColors
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    fun act(f: () -> Unit) {
        onDismiss()
        f()
    }
    PdfSheet(onDismiss = onDismiss, maxHeightFraction = 0.85f) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FileThumb(vm, r.thumbPath, 32, 42)
            Spacer(Modifier.width(14.dp))
            Text(r.name.removeSuffix(".pdf"), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        SheetDivider()
        Column(Modifier.verticalScroll(rememberScrollState())) {
            // its category, one tap from ⋮ (#560)
            CategoryChooser(vm, r.key, r.name, if (vm.home.homeTab == HomeTab.Home) "home_row" else "files")
            SheetDivider()
            SheetRow(io.github.artcraftandroid.pdfcraft.ui.PdfIcons.EditPdf, stringResource(R.string.common_tool_edit_pdf), { act { vm.home.openFor(r, QuickTool.Edit) } })
            SheetRow(LucideIcons.Volume2, stringResource(R.string.common_tool_read_aloud), { act { vm.home.openFor(r, QuickTool.ReadAloud) } })
            SheetRow(io.github.artcraftandroid.pdfcraft.ui.PdfIcons.Export, stringResource(R.string.home_export_as), { act { vm.home.openFor(r, QuickTool.Export) } })
            SheetRow(io.github.artcraftandroid.pdfcraft.ui.PdfIcons.Compress, stringResource(R.string.common_tool_compress), { act { vm.home.openFor(r, QuickTool.Compress) } })
            SheetRow(LucideIcons.FileLock2, stringResource(R.string.common_tool_set_password), { act { vm.home.openFor(r, QuickTool.Protect) } })
            SheetDivider()
            SheetRow(LucideIcons.Share2, stringResource(R.string.common_share), { act { vm.home.shareFile(r) } })
            SheetRow(LucideIcons.Printer, stringResource(R.string.home_print), { act { vm.home.printFile(r) } })
            SheetRow(LucideIcons.ExternalLink, stringResource(R.string.home_open_with), { act { vm.home.openWith(r) } })
            SheetRow(LucideIcons.Star, stringResource(if (r.starred) R.string.home_unstar else R.string.home_star), { act { vm.settings.setStarred(r, !r.starred) } })
            if (vm.study.libraryData.item(r.key) == null) SheetRow(LucideIcons.LibraryBig, stringResource(R.string.library_add_to), { act { vm.study.addToLibrary(r.key, r.name) } })
            SheetRow(LucideIcons.Pencil, stringResource(R.string.common_rename), { renaming = true })
            SheetRow(LucideIcons.CopyPlus, stringResource(R.string.home_duplicate), { act { vm.home.duplicateFile(r) } })
            SheetRow(LucideIcons.FileDown, stringResource(R.string.common_save_copy), { act { vm.home.saveFileCopy(r) } })
            if (recent) SheetRow(LucideIcons.X, stringResource(R.string.home_remove_from_recent), { act { vm.home.removeRecent(r.key) } })
            SheetRow(LucideIcons.Trash2, stringResource(R.string.common_delete), { deleting = true }, tint = c.red)
            Spacer(Modifier.height(8.dp))
        }
    }
    if (renaming) {
        var name by remember { mutableStateOf(r.name.removeSuffix(".pdf")) }
        io.github.artcraftandroid.pdfcraft.ui.PdfDialog(
            onDismiss = { renaming = false }, title = stringResource(R.string.common_rename),
            confirm = stringResource(R.string.common_done), onConfirm = { renaming = false; onDismiss(); vm.home.renameFile(r, name) }, confirmEnabled = name.isNotBlank() && !name.startsWith("."),
        ) { io.github.artcraftandroid.pdfcraft.ui.PdfField(name, { name = it }, stringResource(R.string.home_enter_name)) }
    }
    if (deleting) {
        io.github.artcraftandroid.pdfcraft.ui.PdfDialog(
            onDismiss = { deleting = false }, title = stringResource(R.string.home_delete_file_title),
            confirm = stringResource(R.string.common_delete), onConfirm = { deleting = false; onDismiss(); vm.home.deleteFile(r) }, destructive = true,
        ) { Text(stringResource(R.string.home_delete_file_body, r.name), color = c.text, fontSize = 14.sp) }
    }
}


/**
 * The documents read last, each with its page and how much of it was read (#560): chips for All
 * and each category in use; Study is "Continue studying" with this week's Study time, its bars and
 * the flashcards due, the others "Continue reading". Holding a row sets its category.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ContinueStudying(vm: AppViewModel) {
    val c = pdfColors
    LaunchedEffect(Unit) { vm.study.refreshStudy() }
    var categoryFor by remember { mutableStateOf<io.github.artcraftandroid.pdfcraft.engine.DocStudy?>(null) }
    val chip = vm.study.studyChip
    val studies = io.github.artcraftandroid.pdfcraft.engine.StudyCard.studies(chip)
    // folded to its title line on a phone until opened (#615); one document, then More
    val folded = vm.home.foldContinue ?: homeCardsFoldedByDefault()
    var allRows by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(8.dp)).background(c.surfaceRaised).padding(top = if (folded) 2.dp else 4.dp, bottom = if (folded) 2.dp else 12.dp)) {
        val title = stringResource(if (studies) R.string.study_continue else R.string.study_continue_reading)
        Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (studies) {
                val week = vm.study.studyWeek.sum() / 60_000
                Text(stringResource(R.string.study_week_minutes, week / 60, week % 60), color = c.textSecondary, fontSize = 12.sp)
            }
            FoldChevron(folded, title) { vm.home.setFoldContinue(!folded) }
        }
        if (folded) return@Column
        if (vm.study.studyChips.isNotEmpty()) {
            // All, then each category in use; they scroll, none is squeezed (#538's rule)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CategoryChip(stringResource(R.string.study_card_all), chip == null) { vm.study.chooseStudyChip(null) }
                for (id in vm.study.studyChips) {
                    val cat = vm.study.libraryData.category(id) ?: continue
                    CategoryChip(categoryName(cat), chip == id) { vm.study.chooseStudyChip(id) }
                }
            }
        }
        Column(Modifier.padding(horizontal = 12.dp)) {
            if (studies && vm.study.studyWeek.isNotEmpty()) {
                // this week's days, oldest first, as small bars
                val max = (vm.study.studyWeek.maxOrNull() ?: 0L).coerceAtLeast(1L)
                Row(Modifier.fillMaxWidth().height(24.dp).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                    for (d in vm.study.studyWeek) Box(Modifier.weight(1f).height((2 + 16 * d / max).toInt().dp).background(c.accent.copy(alpha = if (d > 0) 0.8f else 0.2f), RoundedCornerShape(2.dp)))
                }
            }
            val due = vm.study.dueCounts.values.sum()
            if (studies && due > 0) Text(
                pluralStringResource(R.plurals.cards_due_review, due, due), color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { vm.study.startReview(null, "") }.padding(vertical = 8.dp),
            )
            vm.study.studySuggestion?.let { s ->
                // a quiet offer, once per document: never a dialog, never decided for the person
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.study_suggest, s.name.removeSuffix(".pdf")), color = c.textSecondary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.study_suggest_dismiss), color = c.textSecondary, fontSize = 13.sp, modifier = Modifier.clickable(role = Role.Button) { vm.study.answerSuggestion("dismissed") }.padding(horizontal = 8.dp, vertical = 10.dp))
                    Text(stringResource(R.string.study_suggest_add), color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(role = Role.Button) { vm.study.answerSuggestion("accepted") }.padding(horizontal = 8.dp, vertical = 10.dp))
                }
            }
            val chooseLabel = stringResource(R.string.category_choose)
            val rows = vm.study.studyRecent
            for (d in if (allRows) rows else rows.take(1)) {
                val label = stringResource(R.string.study_resume_row, d.name.removeSuffix(".pdf"), d.lastPage + 1, (d.progress * 100).toInt())
                Column(
                    Modifier.fillMaxWidth()
                        .combinedClickable(role = Role.Button, onLongClickLabel = chooseLabel, onLongClick = { categoryFor = d }) { vm.open(android.net.Uri.parse(d.uri)) }
                        .semantics { contentDescription = label }.padding(vertical = 8.dp),
                ) {
                    Text(d.name.removeSuffix(".pdf"), color = c.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val docDue = if (studies) vm.study.dueCounts[d.uri] ?: 0 else 0
                    val category = if (chip == null) vm.study.studyCategories[d.uri]?.let { vm.study.libraryData.category(it) } else null
                    Text(
                        listOfNotNull(
                            stringResource(R.string.study_page_progress, d.lastPage + 1, (d.progress * 100).toInt(), d.activeMs / 60_000),
                            docDue.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.cards_due, it, it) },
                            category?.let { categoryName(it) },
                        ).joinToString(stringResource(R.string.common_list_separator)),
                        color = c.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).background(c.divider, RoundedCornerShape(2.dp))) {
                        Box(Modifier.fillMaxWidth(d.progress).height(3.dp).background(c.accent, RoundedCornerShape(2.dp)))
                    }
                }
            }
            if (rows.size > 1) Text(
                if (allRows) stringResource(R.string.study_card_fewer) else stringResource(R.string.study_card_more, rows.size - 1),
                color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { allRows = !allRows }.padding(vertical = 8.dp),
            )
        }
    }
    categoryFor?.let { d -> CategorySheet(vm, d.uri, d.name, "card_row") { categoryFor = null } }
}

/** An optional route to the existing system setting. Folder grants remain the primary action. */
@Composable
internal fun DeviceAccessOption(vm: AppViewModel) {
    val access = io.github.artcraftandroid.pdfcraft.engine.AllFilesAccess
    if (!access.offered || vm.settings.allFilesAccess) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val c = pdfColors
    Column(Modifier.fillMaxWidth().clickable { access.openSettings(context) }.padding(horizontal = 28.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.reader_files), color = c.accent, fontWeight = FontWeight.Medium, fontSize = 15.sp)
        Text(stringResource(R.string.reader_access), color = c.textSecondary, fontSize = 13.sp)
    }
}
