package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.home.LibrarySort
import android.app.Application
import android.net.Uri
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.engine.isStorageFull
import io.github.artcraftandroid.pdfcraft.engine.userMessage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.artcraftandroid.pdfcraft.ui.viewer.recognizeText
import io.github.artcraftandroid.pdfcraft.ui.viewer.runQuickTool
import io.github.artcraftandroid.pdfcraft.ui.viewer.startCompare
import android.content.Intent
import io.github.artcraftandroid.pdfcraft.ui.viewer.ReadAloud
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerTool
import io.github.artcraftandroid.pdfcraft.engine.DocumentFiles
import io.github.artcraftandroid.pdfcraft.engine.RecentFile
import io.github.artcraftandroid.pdfcraft.ui.home.FileRow
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea

class HomeController internal constructor(private val vm: AppViewModel) {
    private val app: Application get() = vm.getApplication()

    // ---- Home, Files, Search -----------------------------------------------------------------

    var homeTab by mutableStateOf(io.github.artcraftandroid.pdfcraft.ui.home.HomeTab.Home)

    /** The tab to return to when leaving Scanner with system Back. */
    var scannerReturnTab by mutableStateOf(io.github.artcraftandroid.pdfcraft.ui.home.HomeTab.Home)
        private set

    fun showScanner() {
        if (homeTab != io.github.artcraftandroid.pdfcraft.ui.home.HomeTab.Scanner) scannerReturnTab = homeTab
        homeTab = io.github.artcraftandroid.pdfcraft.ui.home.HomeTab.Scanner
    }

    fun leaveScanner() {
        homeTab = scannerReturnTab.takeUnless { it == io.github.artcraftandroid.pdfcraft.ui.home.HomeTab.Scanner }
            ?: io.github.artcraftandroid.pdfcraft.ui.home.HomeTab.Home
    }

    var settingsOpen by mutableStateOf(false)

    /** The Settings page to open on (#447). */
    var settingsStartPage = io.github.artcraftandroid.pdfcraft.ui.home.SettingsPage.Root
        internal set

    /** Open Settings at [page]: Home's update card opens Updates (#193, #447). */
    fun openSettings(page: io.github.artcraftandroid.pdfcraft.ui.home.SettingsPage = io.github.artcraftandroid.pdfcraft.ui.home.SettingsPage.Root, show: Boolean = true) {
        settingsStartPage = page
        if (show) settingsOpen = true
    }

    /** The file whose "..." sheet is open, and whether it was opened from Recent. */
    var fileSheet by mutableStateOf<Pair<io.github.artcraftandroid.pdfcraft.ui.home.FileRow, Boolean>?>(null)
    var showLicences by mutableStateOf(false)

    /** Lists as a grid instead of rows (remembered). */
    private var gridViewState by mutableStateOf(vm.settings.appPrefs.getBoolean("gridView", false))
    var gridView: Boolean
        get() = gridViewState
        set(v) {
            gridViewState = v
            vm.settings.appPrefs.edit().putBoolean("gridView", v).apply()
        }

    /**
     * Home's cards folded to their title line (#615): the recent scans and the Continue card.
     * Null until the person folds or opens one; then the screen's height decides (folded on a
     * phone, so three recent files show without scrolling; open on a tablet).
     */
    private var foldScansState by mutableStateOf(foldPref("home.fold.scans"))
    private var foldContinueState by mutableStateOf(foldPref("home.fold.continue"))
    val foldScans: Boolean? get() = foldScansState
    val foldContinue: Boolean? get() = foldContinueState

    fun setFoldScans(folded: Boolean) { foldScansState = folded; vm.settings.appPrefs.edit().putBoolean("home.fold.scans", folded).apply() }
    fun setFoldContinue(folded: Boolean) { foldContinueState = folded; vm.settings.appPrefs.edit().putBoolean("home.fold.continue", folded).apply() }

    private fun foldPref(key: String): Boolean? = vm.settings.appPrefs.takeIf { it.contains(key) }?.getBoolean(key, false)

    /** The Library's order (#1407). */
    private var librarySortState by mutableStateOf(LibrarySort.entries.getOrElse(vm.settings.appPrefs.getInt("librarySort", 0)) { LibrarySort.Name })
    var librarySort: LibrarySort
        get() = librarySortState
        set(v) {
            librarySortState = v
            vm.settings.appPrefs.edit().putInt("librarySort", v.ordinal).apply()
        }

    /** Starred: 0 by date, 1 by name. */
    private var starSortState by mutableStateOf(vm.settings.appPrefs.getInt("starSort", 0))
    var starSort: Int
        get() = starSortState
        set(v) {
            starSortState = v
            vm.settings.appPrefs.edit().putInt("starSort", v).apply()
        }

    /** The Files tab: 0 by date, 1 by name, kept across a restart (#1421). */
    private var filesSortState by mutableStateOf(vm.settings.appPrefs.getInt("filesSort", 0))
    var filesSort: Int
        get() = filesSortState
        set(v) {
            filesSortState = v
            vm.settings.appPrefs.edit().putInt("filesSort", v).apply()
        }

    /** Bumped when a preference shown on screen changes outside Compose state. */
    var prefsChanged by mutableStateOf(0)

    val thumbnails = io.github.artcraftandroid.pdfcraft.engine.Thumbnails(app)

    var localFiles by mutableStateOf<List<io.github.artcraftandroid.pdfcraft.engine.LocalPdf>>(emptyList())
        internal set
    var scanning by mutableStateOf(false)
        internal set
    var hasFileAccess by mutableStateOf(io.github.artcraftandroid.pdfcraft.engine.LocalFiles.hasAccess(app))
        internal set
    /** The phone's PDFs have been looked for since the app started, so one not in [localFiles] is gone. */
    internal var localListed = false
        private set
    private var lastScan = 0L
    private var scanNumber = 0
    private var listedWithBroadAccess = io.github.artcraftandroid.pdfcraft.engine.AllFilesAccess.granted()

    /** The app's version, as the About page shows it. */
    val appVersion: String = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "?"

    /** Look for the PDFs on the phone (at most every half minute unless [force]d). */
    fun scanLocal(force: Boolean = false) {
        hasFileAccess = io.github.artcraftandroid.pdfcraft.engine.LocalFiles.hasAccess(app)
        val now = System.currentTimeMillis()
        if (!force && now - lastScan in 0L until 30_000L) return
        lastScan = now
        val scan = ++scanNumber
        vm.viewModelScope.launch {
            scanning = true
            try {
                val files = withContext(Dispatchers.IO) { io.github.artcraftandroid.pdfcraft.engine.LocalFiles.scan(app) }
                if (scan == scanNumber) {
                    localFiles = files
                    localListed = true
                    vm.study.indexLibrary()
                }
            } finally {
                if (scan == scanNumber) scanning = false
            }
        }
    }

    /** Adding a folder to On this device: the activity opens the system's folder picker. */
    val accessRequests = Channel<Unit>(Channel.CONFLATED)

    fun requestFileAccess() {
        accessRequests.trySend(Unit)
    }

    /** Ctrl+O (#1387): the activity opens the system's file picker, as Open file does. */
    val openRequests = Channel<Unit>(Channel.CONFLATED)

    /** The folders On this device lists, with their names. */
    fun localFolders(): List<Pair<Uri, String>> {
        val app = app
        return io.github.artcraftandroid.pdfcraft.engine.LocalFiles.folders(app).map { it to io.github.artcraftandroid.pdfcraft.engine.LocalFiles.folderName(app, it) }
    }

    /** A folder chosen in the picker: list its PDFs from now on. */
    fun addLocalFolder(tree: Uri) {
        io.github.artcraftandroid.pdfcraft.engine.LocalFiles.addFolder(app, tree)
        hasFileAccess = io.github.artcraftandroid.pdfcraft.engine.LocalFiles.hasAccess(app)
        scanLocal(force = true)
    }

    /** Stop listing [tree]. */
    fun removeLocalFolder(tree: Uri) {
        io.github.artcraftandroid.pdfcraft.engine.LocalFiles.removeFolder(app, tree)
        hasFileAccess = io.github.artcraftandroid.pdfcraft.engine.LocalFiles.hasAccess(app)
        scanLocal(force = true)
    }

    /** Back from the access page (or the app resumed): look again. */
    fun onResumed() {
        val had = hasFileAccess
        hasFileAccess = io.github.artcraftandroid.pdfcraft.engine.LocalFiles.hasAccess(app)
        val broad = io.github.artcraftandroid.pdfcraft.engine.AllFilesAccess.granted()
        if (listedWithBroadAccess != broad || hasFileAccess != had) {
            listedWithBroadAccess = broad
            localFiles = emptyList()
            scanLocal(force = true)
        } else if (lastScan != 0L && vm.document == null) {
            scanLocal()
        }
        vm.refreshRecents()
        vm.study.refreshStudy()
        vm.study.refreshLibrary()
        vm.study.indexLibrary()
        vm.study.refreshDue()
        vm.study.focusTimer = io.github.artcraftandroid.pdfcraft.FocusTimerAlarm.load(app)
    }

    /**
     * What [uri]'s thumbnail is drawn from, as the viewer opens it: the file itself, the app's
     * working copy, the real file under All files access (#491), or the document. The real file
     * keeps a preview once a file manager's one-visit grant has ended (#1077).
     */
    internal fun thumbPathFor(uri: String): String? {
        val u = Uri.parse(uri)
        return when (u.scheme) {
            "file" -> u.path
            else -> vm.files.existingCopy(u)?.absolutePath ?: runCatching { vm.files.directFile(u) }.getOrNull()?.path ?: uri
        }
    }

    /** Each recent file's thumbnail source and location, found with the list off the main thread (#94). */
    internal var recentPlaces by mutableStateOf<Map<String, Pair<String?, String>>>(emptyMap())

    /** Recent's entries PdfCraft can no longer open (#712), found with the list off the main thread. */
    internal var recentUnreachable by mutableStateOf<Set<String>>(emptySet())

    fun recentRows(): List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow> = eachFileOnce(vm.recentList.map { r ->
        val (thumb, location) = recentPlaces[r.uri] ?: (null to text(R.string.files_location_this_device))
        io.github.artcraftandroid.pdfcraft.ui.home.FileRow(r.uri, r.name, thumb, location, r.opened, r.size, r.starred) { vm.open(Uri.parse(r.uri)) }
    }, recentUnreachable)

    fun starredRows(): List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow> = recentRows().filter { it.starred }.let { l ->
        if (starSort == 1) l.sortedBy { it.name.lowercase() } else l.sortedByDescending { it.date }
    }

    /** The phone's PDFs as rows. Several screens ask on every redraw, so they are made again only when the files or Recent change. */
    fun localRows(): List<FileRow> = madeLocalRows

    private val madeLocalRows by derivedStateOf {
        val stars = DeviceStars(vm.recentList, recentPlaces)
        if (stars.needsNames) for (file in localFiles) stars.count(file.uri.toString(), file.name, file.size)
        localFiles.map { f ->
            val key = f.uri.toString()
            val via = stars.sources(key, f.path, f.name, f.size)
            FileRow(key, f.name, f.path ?: key, f.folder, f.modified, f.size, via.isNotEmpty(), via) { vm.open(f.uri) }
        }
    }

    /** Files whose names contain [query]: the phone's and Recent's, each file once. */
    fun searchFiles(query: String): List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow> =
        filesMatching(localRows() + recentRows(), query, recentUnreachable)

    /** The Search tab's files for [query] in the order [sort] names, worked out off the main thread: every letter typed asks again. */
    internal suspend fun searchRows(query: String, sort: Int): List<FileRow> = withContext(Dispatchers.Default) {
        val started = System.nanoTime()
        sortedMatches(searchFiles(query), query, sort).also {
            val ms = (System.nanoTime() - started) / 1_000_000
            // one for every letter: only the slow ones are worth a line
            if (ms >= 50) Diag.event(DiagArea.Home, "name_search", "ms" to ms, "files" to localFiles.size, "hits" to it.size, "query_chars" to query.length)
        }
    }

    /** Every file of the phone and Recent, each once. */
    internal fun allFiles(): List<FileRow> = searchFiles("")

    internal fun locationOf(uri: String): String = runCatching { vm.files.displayLocation(Uri.parse(uri)) }.getOrDefault(text(R.string.files_location_this_device))

    fun clearRecents() {
        vm.viewModelScope.launch {
            // starred files stay: the stars live with them
            takeOffRecent { vm.recents.list().filter { !it.starred }.map { it.uri } }
        }
    }

    fun removeRecent(key: String) {
        vm.viewModelScope.launch { takeOffRecent { listOf(key) } }
    }

    /**
     * Take the entries [which] names off Recent, but for files with changes only PdfCraft has: the
     * entry is the way back to them, so it stays, and a message says so (#1321).
     */
    private suspend fun takeOffRecent(which: () -> List<String>) {
        val owed = withContext(Dispatchers.IO) {
            val (stay, go) = which().partition { key -> runCatching { vm.files.hasPendingWriteBack(Uri.parse(key)) }.getOrDefault(true) }
            vm.recents.remove(go.toSet())
            stay
        }
        if (owed.isNotEmpty()) {
            Diag.event(DiagArea.Home, "recent_kept_changes", "files" to owed.size)
            val message = io.github.artcraftandroid.pdfcraft.plural(R.plurals.msg_recent_kept_changes, owed.size, owed.size)
            if (owed.size == 1) vm.tell(message, text(R.string.common_open)) { vm.open(Uri.parse(owed.single())) } else vm.tell(message)
        }
        vm.refreshRecents()
    }

    private val waitingTool = PendingTool<io.github.artcraftandroid.pdfcraft.ui.viewer.QuickTool>()

    /** What to do with the next PDF opened from a tool tile (Home, Tools). */
    internal var pendingTool: io.github.artcraftandroid.pdfcraft.ui.viewer.QuickTool?
        get() = waitingTool.tool
        set(tool) { if (tool == null) waitingTool.clear() else waitingTool.choose(tool) }

    /** The file at [uri] is about to open: a tool waiting for a file is this one's, or goes (#1248). */
    internal fun toolOpening(uri: Uri, fromOtherApp: Boolean) = waitingTool.opening(uri.toString(), fromOtherApp)

    /** The file at [from] is already open at [to] (#1320). */
    internal fun toolFileIs(from: Uri, to: Uri) = waitingTool.fileIs(from.toString(), to.toString())

    /** A tool that starts by choosing a PDF: pick one, open it, then start the tool. */
    fun toolForFile(tool: io.github.artcraftandroid.pdfcraft.ui.viewer.QuickTool) {
        pendingTool = tool
        vm.pickFiles(FilePickKind.Open)
    }

    /** Open [row] and start [tool] on it. */
    fun openFor(row: io.github.artcraftandroid.pdfcraft.ui.home.FileRow, tool: io.github.artcraftandroid.pdfcraft.ui.viewer.QuickTool) {
        pendingTool = tool
        row.open()
    }

    /** A document just opened: start the tool it was opened for, if any. */
    internal fun startPendingTool(doc: OpenDocument) {
        val t = waitingTool.take(doc.source?.toString()) ?: return
        // the same as the viewer's toolbar and More tools do (#539)
        vm.runQuickTool(doc, t)
    }

    /**
     * A file row's local file, for sharing and the like: the file itself, or a temporary copy in
     * the cache (swept with the others) of what opening the row would show (#1245), never a kept
     * working copy (#453). Throws in the person's words when it can't be read or copied.
     */
    private suspend fun localFileOf(row: io.github.artcraftandroid.pdfcraft.ui.home.FileRow): File = withContext(Dispatchers.IO) {
        val u = Uri.parse(row.key)
        if (u.scheme == "file") {
            return@withContext File(u.path.orEmpty()).also { if (!it.isFile) throw java.io.IOException(text(R.string.common_file_unreadable)) }
        }
        val copy = vm.tempFile("pdf")
        try {
            vm.files.copyToRead(u, copy)
        } catch (e: Exception) {
            Diag.failure(DiagArea.Home, "row_file", e)
            throw if (e.isStorageFull()) e else java.io.IOException(text(R.string.common_file_unreadable), e)
        }
        copy
    }

    /** Whether [row]'s file from [localFileOf] is a temporary copy to remove after use. */
    private fun temporary(row: io.github.artcraftandroid.pdfcraft.ui.home.FileRow): Boolean = Uri.parse(row.key).scheme != "file"

    /** Copies of [rows] that other apps may read. */
    private suspend fun handedOut(rows: List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow>): List<Uri> {
        val copies = mutableSetOf<File>()
        try {
            val local = rows.map { row -> localFileOf(row).also { if (temporary(row)) copies += it } to DocumentFiles.safeName(row.name) }
            return withContext(Dispatchers.IO) { vm.files.shareableAll(local, owned = copies) }
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { copies.forEach { it.delete() } }
        }
    }

    /**
     * Files ticked in the file lists (a long press starts it), keyed by where they are, in the
     * order they were ticked: Share and Combine take them in that order (#1247).
     */
    var selectedFiles by mutableStateOf<Map<String, io.github.artcraftandroid.pdfcraft.ui.home.FileRow>>(emptyMap())
        private set

    fun toggleSelected(row: io.github.artcraftandroid.pdfcraft.ui.home.FileRow) {
        selectedFiles = if (row.key in selectedFiles) selectedFiles - row.key else selectedFiles + (row.key to row)
    }

    /** Tick every one of [rows], the files the list shows, or untick them all when they are all ticked (#1271). */
    fun toggleAll(rows: List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow>) {
        selectedFiles = if (allTicked(selectedFiles.keys, rows.map { it.key })) emptyMap() else rows.associateBy { it.key }
    }

    fun clearSelected() {
        selectedFiles = emptyMap()
    }

    /** Several PDFs to the share sheet at once. */
    fun shareFiles(rows: List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow>) {
        vm.sharing.handOut {
            if (rows.isEmpty()) error(text(R.string.msg_files_unreadable))
            vm.sharing.sendIntent(handedOut(rows))
        }
    }

    /** Combine the ticked files, in the order given; the Combine screen says when there are too many. */
    fun combineSelected(rows: List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow>) {
        vm.combineFiles.clear()
        rows.forEach { vm.combineFiles.add(PickedFile(Uri.parse(it.key), it.name, it.size)) }
        vm.tools.toolScreen = ToolScreen.Combine(null)
    }

    fun removeRecents(rows: List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow>) {
        vm.viewModelScope.launch { takeOffRecent { rows.map { it.key } } }
    }

    fun shareFile(row: io.github.artcraftandroid.pdfcraft.ui.home.FileRow) = shareFiles(listOf(row))

    fun printFile(row: io.github.artcraftandroid.pdfcraft.ui.home.FileRow) {
        vm.viewModelScope.launch {
            val f = runCatching { localFileOf(row) }.getOrElse { return@launch vm.fail(it.userMessage) }
            var handed: File? = null
            try {
                val unlocked = try {
                    unlockedForPrint(f, row.name)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Diag.failure(DiagArea.Home, "print_file", e)
                    return@launch vm.fail(e.userMessage)
                }
                handed = when (unlocked) {
                    PrintCopy.Refused -> return@launch
                    PrintCopy.AsItIs -> f
                    is PrintCopy.Unlocked -> unlocked.file
                }
                // a temporary copy (of a file from another app, or without its password) goes when the print job is done
                vm.prints.trySend(PrintJob(handed, row.name, deleteWhenDone = handed !== f || temporary(row)))
            } finally {
                if (handed !== f && temporary(row)) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { f.delete() }
            }
        }
    }

    private sealed class PrintCopy {
        object AsItIs : PrintCopy()
        /** No password was given, or the file doesn't allow printing (which was said). */
        object Refused : PrintCopy()
        class Unlocked(val file: File) : PrintCopy()
    }

    /** What to print for [file] (#1284): Android's printing can't open one with a password, so that one is asked for it and copied without. */
    private suspend fun unlockedForPrint(file: File, name: String): PrintCopy {
        val eng = vm.engine ?: return PrintCopy.AsItIs
        val info = vm.withPassword(name) { password ->
            withContext(kotlinx.coroutines.NonCancellable) { eng.command { open(file.absolutePath, password) } }
        } ?: return PrintCopy.Refused
        try {
            if (!info.allowsPrinting) {
                vm.fail(text(R.string.msg_print_disabled))
                return PrintCopy.Refused
            }
            if (!info.encrypted) return PrintCopy.AsItIs
            val out = File(app.cacheDir, "print-${System.nanoTime()}.pdf")
            try {
                eng.tool("doc_unprotect", mapOf("doc" to info.id.toLong()))
                eng.tool("doc_save", mapOf("doc" to info.id.toLong(), "path" to out.absolutePath, "full" to true))
            } catch (e: Exception) {
                out.delete()
                throw e
            }
            return PrintCopy.Unlocked(out)
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) {
                runCatching { eng.tool("doc_close", mapOf("doc" to info.id.toLong(), "discard_changes" to true)) }
            }
        }
    }

    fun openWith(row: io.github.artcraftandroid.pdfcraft.ui.home.FileRow) {
        vm.sharing.handOut {
            Intent(Intent.ACTION_VIEW).setDataAndType(handedOut(listOf(row)).first(), "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun renameFile(row: io.github.artcraftandroid.pdfcraft.ui.home.FileRow, newName: String) {
        vm.viewModelScope.launch {
            runCatching {
                if (!vm.tabs.parkForRename(row.key)) error(text(R.string.rename_open_save_first))
                val now = renameSource(Uri.parse(row.key), row.name, newName)
                vm.tabs.renamed(row.key, now.toString(), DocumentFiles.safeName(newName.trim()))
            }.onFailure { vm.fail(it.userMessage) }
            vm.refreshRecents()
            scanLocal(force = true)
        }
    }

    /**
     * Rename the file at [uri], now named [oldName], to [newName] (".pdf" added when missing), and
     * return where it is now (#912). Home's file sheet and the viewer both rename through this:
     * the Recent entry keeps its page, spot, zoom, layout and star, and the bookmarks, the
     * library item (collections, tags, category), the flashcards, the reading time, the lecture
     * recordings and the rest kept for the file go with it. A document open in the viewer
     * is closed before and opened again after ([AppViewModel.renameOpen]). Throws with the
     * person's words when the file can't be renamed.
     */
    internal suspend fun renameSource(uri: Uri, oldName: String, newName: String): Uri {
        val name = DocumentFiles.safeName(newName.trim())
        if (name == oldName) return uri
        val key = uri.toString()
        val moved = withContext(Dispatchers.IO) {
            val target: Uri = when {
                uri.scheme == "file" -> {
                    val f = File(requireNotNull(uri.path))
                    val target = File(f.parentFile, name)
                    // a different case of the same name is the same file on most phones' storage, but
                    // not on case-sensitive storage, where it would be overwritten (#958)
                    require(canRenameOnto(f, target)) { text(R.string.msg_rename_exists, name) }
                    require(f.renameTo(target)) { text(R.string.msg_rename_failed) }
                    Uri.fromFile(target)
                }
                // Downloads and other shared-storage entries: they keep their address when renamed
                uri.authority == android.provider.MediaStore.AUTHORITY -> {
                    val values = android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name) }
                    val changed = try {
                        app.contentResolver.update(uri, values, null, null)
                    } catch (e: SecurityException) {
                        throw IllegalStateException(text(R.string.msg_rename_not_allowed), e)
                    } catch (e: IllegalStateException) {
                        // MediaProvider refuses a name another file in that folder has
                        throw IllegalStateException(text(R.string.msg_rename_exists, name), e)
                    }
                    require(changed > 0) { text(R.string.msg_rename_not_here) }
                    uri
                }
                else -> {
                    val renamed = try {
                        android.provider.DocumentsContract.renameDocument(app.contentResolver, uri, name)
                    } catch (e: SecurityException) {
                        throw IllegalStateException(text(R.string.msg_rename_not_allowed), e)
                    } catch (e: UnsupportedOperationException) {
                        throw IllegalStateException(text(R.string.msg_rename_not_here), e)
                    }
                    renamed ?: error(text(R.string.msg_rename_not_here))
                }
            }
            val now = target.toString()
            val old = vm.recents.list().firstOrNull { it.uri == key }
            if (now == key) {
                vm.recents.update(key) { it.copy(name = name) }
            } else {
                // the provider lends the new address as it lent the old: keep it past a restart too (#1248)
                vm.files.keepAccess(target)
                vm.recents.remove(setOf(key))
                val size = vm.files.size(target) ?: old?.size ?: 0L
                vm.recents.touch(old?.copy(uri = now, name = name, opened = System.currentTimeMillis(), size = size)
                    ?: RecentFile(now, name, System.currentTimeMillis(), 0, size))
                vm.settings.bookmarkStore.move(key, now)
            }
            vm.study.library.moveItem(key, now, oldName, name)
            // the file has its new name by now: one of these that can't be written is logged, and the
            // rename is still done
            val follow = listOf<Pair<String, () -> Unit>>(
                // changes still owed to the file, and strokes no save has yet: only PdfCraft has them (#1321)
                "owed_changes" to { if (vm.files.fileRenamed(uri, target, name)) Diag.event(DiagArea.App, "file_renamed_owed_changes") },
                "ink_journal" to { io.github.artcraftandroid.pdfcraft.ui.viewer.moveInkJournal(File(app.noBackupFilesDir, "ink_journal"), key, now) },
                "cards" to { vm.study.flashcards.moveDeck(key, now, name) },
                "study_time" to { vm.study.studyStats.move(key, now, oldName, name) },
                "notebook" to { vm.notebooks.move(key, now) },
                "backups" to { vm.backups.documentMoved(key, now) },
                "lectures" to { vm.noteTaking.lecturesMoved(key, now) },
                "keep_awake" to { vm.documentAwakePreferences.move(key, now) },
                "read_aloud" to { io.github.artcraftandroid.pdfcraft.ui.viewer.ReadAloud.movePosition(app, key, now) },
            )
            for ((what, move) in follow) runCatching(move).onFailure { Diag.failure(DiagArea.App, "file_renamed_$what", it) }
            target
        }
        Diag.event(DiagArea.App, "file_renamed", "scheme" to uri.scheme, "provider" to vm.files.providerKind(uri), "address_changed" to (moved != uri))
        vm.study.refreshLibrary()
        vm.study.refreshDue()
        return moved
    }

    fun duplicateFile(row: io.github.artcraftandroid.pdfcraft.ui.home.FileRow) {
        vm.viewModelScope.launch {
            val name = "${row.name.replace(Regex("\\.pdf$", RegexOption.IGNORE_CASE), "")} copy.pdf"
            runCatching {
                val f = localFileOf(row)
                withContext(Dispatchers.IO) {
                    try { vm.files.saveToDownloads(f, name) } finally { if (temporary(row)) f.delete() }
                }
            }.onSuccess { uri ->
                vm.tell(text(R.string.msg_duplicated, name), text(R.string.common_open)) { vm.open(uri) }
                scanLocal(force = true)
            }.onFailure {
                Diag.failure(DiagArea.Home, "duplicate", it)
                vm.fail(it.userMessage)
            }
        }
    }

    fun saveFileCopy(row: io.github.artcraftandroid.pdfcraft.ui.home.FileRow) {
        vm.sharing.startCopyRequest(SharingController.CopyRequest.Row(row), row.name)
    }

    /** The place chosen for a file row's Save a copy. */
    internal fun copyRowTo(row: io.github.artcraftandroid.pdfcraft.ui.home.FileRow, target: Uri) {
        vm.viewModelScope.launch {
            var writing = false
            runCatching {
                val f = localFileOf(row)
                withContext(Dispatchers.IO) {
                    writing = true
                    try { vm.files.writeBack(f, target) } finally { if (temporary(row)) f.delete() }
                }
            }.onSuccess { vm.tell(text(R.string.msg_saved_copy)) }.onFailure {
                Diag.failure(DiagArea.Home, "save_copy", it)
                // the picker made the file before anything was written to it; a half-written one goes too (#1325)
                if (target.toString() != row.key) withContext(Dispatchers.IO) { if (writing) vm.files.deleteFailedCopy(target) else vm.files.deleteIfEmpty(target) }
                vm.fail(it.userMessage)
            }
        }
    }

    fun deleteFile(row: io.github.artcraftandroid.pdfcraft.ui.home.FileRow) = deleteFiles(listOf(row))

    /** Delete [rows], then look at the phone once and say once how it went (#1246). */
    fun deleteFiles(rows: List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow>) {
        if (rows.isEmpty()) return
        vm.viewModelScope.launch {
            val failed = mutableListOf<Throwable>()
            for (row in rows) {
                val uri = Uri.parse(row.key)
                withContext(Dispatchers.IO) {
                    runCatching {
                        deleteSource(uri)
                        vm.recents.remove(setOf(row.key))
                    }
                }.onSuccess {
                    vm.tabs.fileDeleted(row.key)
                    // what PdfCraft still kept of it, changes owed to it included
                    withContext(Dispatchers.IO) { runCatching { vm.files.discardOneVisitCopy(uri, force = true) } }
                }.onFailure { failed += it }
            }
            val deleted = rows.size - failed.size
            Diag.event(DiagArea.Home, "files_deleted", "asked" to rows.size, "deleted" to deleted)
            when {
                failed.isEmpty() && rows.size == 1 -> vm.tell(text(R.string.msg_file_deleted, rows.first().name))
                failed.isEmpty() -> vm.tell(io.github.artcraftandroid.pdfcraft.plural(R.plurals.msg_files_deleted, deleted, deleted))
                rows.size == 1 -> vm.fail(failed.first().userMessage)
                else -> vm.fail(io.github.artcraftandroid.pdfcraft.plural(R.plurals.msg_files_not_deleted, failed.size, failed.size) + "\n" + failed.first().userMessage)
            }
            vm.refreshRecents()
            scanLocal(force = true)
        }
    }

    /**
     * Delete the file at [uri], or throw in the person's words. A file a chat or mail app sent is
     * only PdfCraft's own copy, so that is what goes (#1245). One its provider won't delete is
     * deleted where it is when the person granted All files access, as it is opened and saved (#491).
     */
    private fun deleteSource(uri: Uri) {
        if (uri.scheme == "file") {
            require(File(requireNotNull(uri.path)).delete()) { text(R.string.msg_delete_failed) }
            return
        }
        if (vm.files.isOneVisitCopy(uri)) {
            vm.files.discardOneVisitCopy(uri, force = true)
            return
        }
        val asked = runCatching {
            if (uri.authority == android.provider.MediaStore.AUTHORITY) app.contentResolver.delete(uri, null, null) > 0
            else android.provider.DocumentsContract.deleteDocument(app.contentResolver, uri)
        }
        if (asked.getOrNull() == true) return
        val real = runCatching { vm.files.directFile(uri) }.getOrNull()
        if (real != null && real.delete()) {
            // the phone's file list drops it now, not at its next look
            android.media.MediaScannerConnection.scanFile(app, arrayOf(real.path), null, null)
            return
        }
        val e = asked.exceptionOrNull()
        val refused = e is SecurityException || e is UnsupportedOperationException
        throw IllegalStateException(text(if (refused) R.string.msg_delete_not_allowed else R.string.msg_delete_failed), e)
    }

    /** Photos: pick pictures and make them into a PDF (Create PDF from the photo picker). */
    val photoPicks = Channel<Unit>(Channel.CONFLATED)

    fun pickPhotosToPdf() {
        photoPicks.trySend(Unit)
    }

    fun onPhotosPicked(uris: List<Uri>) {
        if (uris.isNotEmpty()) vm.onFilesPicked(FilePickKind.Create, uris)
    }
}

/**
 * A document opened in another app may have only a temporary address. Match a
 * star by URI or shared path first. Use a name and known size only for a single
 * unresolved Recent entry and a single device row. Never open files to compare
 * them or use this guess to merge, rename or delete documents.
 */
internal class DeviceStars(recent: List<RecentFile>, places: Map<String, Pair<String?, String>>) {
    private val exact = HashSet<String>()
    private val paths = HashMap<String, MutableSet<String>>()
    private val fallback = HashMap<Pair<String, Long>, String>()
    private val counts = HashMap<Pair<String, Long>, Int>()
    private val seen = HashSet<String>()

    init {
        val named = recent.groupingBy { it.name to it.size }.eachCount()
        for (entry in recent) {
            if (!entry.starred) continue
            exact.add(entry.uri)
            val path = places[entry.uri]?.first
            if (path != null && path.startsWith("/storage/")) {
                paths.getOrPut(path) { mutableSetOf() }.add(entry.uri)
            } else if (entry.size > 0 && entry.uri.startsWith("content://") && named[entry.name to entry.size] == 1) {
                fallback[entry.name to entry.size] = entry.uri
            }
        }
    }

    val needsNames: Boolean get() = fallback.isNotEmpty()

    fun count(uri: String, name: String, size: Long) {
        if (uri in exact) seen.add(uri)
        val key = name to size
        if (key in fallback) counts[key] = (counts[key] ?: 0) + 1
    }

    fun sources(uri: String, path: String?, name: String, size: Long): Set<String> {
        val samePath = paths[path].orEmpty()
        if (uri in exact) return samePath + uri
        if (samePath.isNotEmpty()) return samePath
        if (fallback.isEmpty()) return emptySet()
        val key = name to size
        val source = fallback[key] ?: return emptySet()
        return if (counts[key] == 1 && source !in seen) setOf(source) else emptySet()
    }
}

/**
 * [rows] without the ones PdfCraft can no longer open ([unreachable]) when a row it can open has
 * the same name (#712): Recent keeps an entry per address, and a file the picker gave a new
 * address (or whose old access was lost, #705) would be listed twice. Alone, such a row stays,
 * so opening it can say what happened.
 */
internal fun eachFileOnce(rows: List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow>, unreachable: Set<String>): List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow> {
    if (unreachable.isEmpty()) return rows
    val listed = rows.filter { it.key !in unreachable }.mapTo(HashSet()) { it.name }
    return rows.filter { it.key !in unreachable || it.name !in listed }
}

/** The files found for [query] in the Search tab's order [sort]: 1 and 2 by name, 3 and 4 by date, else the most relevant first. */
internal fun sortedMatches(found: List<FileRow>, query: String, sort: Int): List<FileRow> = when (sort) {
    1 -> found.sortedBy { it.name.lowercase() }
    2 -> found.sortedByDescending { it.name.lowercase() }
    3 -> found.sortedBy { it.date }
    4 -> found.sortedByDescending { it.date }
    else -> {
        // names starting with the search first, then the newest
        val start = query.trim().lowercase()
        found.sortedWith(compareBy<FileRow> { !it.name.lowercase().startsWith(start) }.thenByDescending { it.date })
    }
}

/**
 * The [rows] (the device's files, then Recent's) whose names contain [query], each file once: the
 * same address or resolved file is listed once, and [eachFileOnce] applies (#712).
 */
internal fun filesMatching(rows: List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow>, query: String, unreachable: Set<String>): List<io.github.artcraftandroid.pdfcraft.ui.home.FileRow> {
    val q = io.github.artcraftandroid.pdfcraft.engine.SearchFold.query(query)
    val matching = eachFileOnce(rows.filter { io.github.artcraftandroid.pdfcraft.engine.SearchFold.contains(it.name, q) }, unreachable).distinctBy { it.key }
    // The system Downloads picker may know a primary Download entry only by a MediaStore
    // number (#712). Keep that fallback narrow: cloud documents and other folders can be
    // unrelated files with exactly the same name and length.
    val downloads = matching.filter {
        it.key.startsWith("content://com.android.externalstorage.documents/") &&
            it.key.substringAfterLast("/document/").startsWith("primary%3ADownload%2F", ignoreCase = true)
    }.groupBy { it.name to it.size }
    return matching.distinctBy { row ->
        val alias = if (row.key.startsWith("content://com.android.providers.downloads.documents/document/msf%3A") &&
            row.thumbPath == null) downloads[row.name to row.size]?.singleOrNull() else null
        val file = alias ?: row
        file.thumbPath?.takeIf { it.startsWith("/storage/") } ?: file.key
    }
}

/**
 * True when [source] may be renamed to [target]: nothing is there yet, or [target] is [source]
 * itself under another case of its name (case-insensitive storage). On case-sensitive storage
 * `a.pdf` and `A.pdf` can be two files, and renaming onto the other one would replace it (#958).
 */
internal fun canRenameOnto(source: File, target: File): Boolean =
    !target.exists() || runCatching { java.nio.file.Files.isSameFile(source.toPath(), target.toPath()) }.getOrDefault(false)
