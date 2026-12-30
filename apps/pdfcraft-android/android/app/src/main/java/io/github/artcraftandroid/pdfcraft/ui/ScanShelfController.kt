package io.github.artcraftandroid.pdfcraft.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.engine.BackupFolder
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.engine.DocCategory
import io.github.artcraftandroid.pdfcraft.engine.DocumentFiles
import io.github.artcraftandroid.pdfcraft.engine.LocalFiles
import io.github.artcraftandroid.pdfcraft.engine.ScanDraft
import io.github.artcraftandroid.pdfcraft.engine.ScanShelfData
import io.github.artcraftandroid.pdfcraft.engine.ScanShelfStore
import io.github.artcraftandroid.pdfcraft.engine.ScanSync
import io.github.artcraftandroid.pdfcraft.plural
import io.github.artcraftandroid.pdfcraft.text
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import io.github.artcraftandroid.pdfcraft.scanner.ScanArchive

/**
 * Folders for scanned documents and their optional sync (#1069). A scan's folder is one of the
 * document categories (#560). Sync is off until the person picks a folder through the system
 * picker (any app with a document provider: Dropbox, OneDrive, Nextcloud...); each synced scan is
 * then kept there as `<folder name>/<title>.pdf`. Nothing there is ever deleted except the old copy
 * of a scan that was renamed or moved.
 */
class ScanShelfController internal constructor(private val vm: AppViewModel) {
    private val app: Application get() = vm.getApplication()
    private val store by lazy { ScanShelfStore(File(app.filesDir, "scan-shelf.json")) }
    private val mutex = Mutex()

    var data by mutableStateOf(ScanShelfData())
        private set
    /** The sync folder (a tree the person picked), or null when sync is off. */
    var syncTree by mutableStateOf(vm.settings.appPrefs.getString(TREE, null)?.let(Uri::parse))
        private set
    var syncing by mutableStateOf(false)
        private set
    val syncFolderRequests = Channel<Unit>(Channel.CONFLATED)

    init {
        vm.viewModelScope.launch { data = withContext(Dispatchers.IO) { store.load() } }
    }

    private fun edit(f: (ScanShelfData) -> ScanShelfData) {
        vm.viewModelScope.launch { data = withContext(Dispatchers.IO) { store.update(f) } }
    }

    /** The scan's folder, when it still exists. */
    fun folderOf(id: Long): String? = data.folderOf(id)?.takeIf { f -> vm.study.libraryData.categories.any { it.id == f } }

    fun setFolder(ids: Collection<Long>, folder: String?) {
        Diag.event(DiagArea.Scan, "scan_folder", "folder" to DocCategory.diagWord(folder), "scans" to ids.size)
        vm.viewModelScope.launch {
            data = withContext(Dispatchers.IO) { store.update { d -> ids.fold(d) { all, id -> all.withPlace(id) { it.copy(folder = folder) } } } }
            sync("folder")
        }
    }

    /** Delete the scans [ids] from the phone (#1271), then [onDone]; the PDFs saved or synced from them stay. */
    fun deleteScans(ids: Collection<Long>, onDone: () -> Unit) {
        vm.viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { ScanArchive.delete(app, ids) }
            Diag.event(DiagArea.Scan, "scans_deleted", "asked" to ids.size, "deleted" to deleted)
            if (deleted == ids.size) vm.tell(plural(R.plurals.selection_scans_deleted, deleted, deleted))
            else vm.fail(text(R.string.selection_scans_not_deleted))
            onDone()
        }
    }

    /** Share the scans [ids], each as a PDF under its name in [titles]; those without pages are left out (#1271). */
    fun shareScans(ids: List<Long>, titles: Map<Long, String>) = vm.sharing.handOut {
        withContext(Dispatchers.IO) {
            val made = ArrayList<Pair<File, String>>()
            try {
                for (id in ids) {
                    val f = vm.tempFile("pdf")
                    made += f to DocumentFiles.safeName(titles.getValue(id) + ".pdf")
                    if (!f.outputStream().buffered().use { ScanArchive.writePdf(app, id, it) }) {
                        made.removeAt(made.lastIndex)
                        f.delete()
                    }
                }
                if (made.isEmpty()) error(text(R.string.msg_files_unreadable))
                vm.sharing.sendIntent(vm.files.shareableAll(made, owned = made.map { it.first }.toSet()))
            } finally {
                made.forEach { it.first.delete() }
            }
        }
    }

    fun setSync(id: Long, on: Boolean) {
        Diag.event(DiagArea.Scan, "scan_sync_file", "on" to on)
        vm.viewModelScope.launch {
            data = withContext(Dispatchers.IO) { store.update { d -> d.withPlace(id) { it.copy(sync = on) } } }
            if (on) sync("file")
        }
    }

    fun setSyncNew(on: Boolean) {
        Diag.event(DiagArea.Scan, "scan_sync_new", "on" to on)
        vm.viewModelScope.launch {
            data = withContext(Dispatchers.IO) { store.update { it.copy(syncNew = on) } }
            if (on) sync("new")
        }
    }

    fun chooseSyncFolder() { syncFolderRequests.trySend(Unit) }

    fun onSyncFolderPicked(tree: Uri?) {
        tree ?: return
        val resolver = app.contentResolver
        LocalFiles.keepIfListed(app, tree)
        val ok = runCatching { resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }.isSuccess
        if (!ok) { vm.fail(text(R.string.backup_folder_not_writable)); return }
        val previous = syncTree
        previous?.takeIf { it != tree }?.let(::releaseGrant)
        syncTree = tree
        vm.settings.appPrefs.edit().putString(TREE, tree.toString()).apply()
        // every synced scan is written again; the same folder picked again keeps which files are
        // our copies (forFolder). Stored before the sync plans, in one coroutine.
        vm.viewModelScope.launch {
            var same = false
            data = withContext(Dispatchers.IO) {
                store.update { d ->
                    same = (d.syncRoot ?: previous?.toString()) == tree.toString()
                    d.forFolder(tree.toString(), previous?.toString())
                }
            }
            Diag.event(DiagArea.Scan, "scan_sync_on", "provider" to (tree.authority ?: "?"), "same_folder" to same)
            sync("folder_picked")
        }
    }

    /** Sync off: the folder's grant is let go; the copies already there stay. */
    fun turnOffSync() {
        syncTree?.let(::releaseGrant)
        syncTree = null
        vm.settings.appPrefs.edit().remove(TREE).apply()
        Diag.event(DiagArea.Scan, "scan_sync_off")
    }

    private fun releaseGrant(tree: Uri) {
        // the grant stays when the same folder is also the backup folder or one listed under On this device
        if (tree == vm.backups.backupTree || LocalFiles.isAdded(app, tree)) return
        runCatching { app.contentResolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
    }

    fun syncFolderName(): String? = syncTree?.let { LocalFiles.folderName(app, it) }

    /** A folder's name on disk: the person's own name, a built-in one in the app's language. */
    private fun folderDiskName(cats: List<DocCategory>, id: String): String? {
        val cat = cats.firstOrNull { it.id == id } ?: return null
        return cat.name ?: text(
            when (cat.id) {
                DocCategory.STUDY -> R.string.category_study
                DocCategory.WORK -> R.string.category_work
                else -> R.string.category_personal
            },
        )
    }

    /** Write every synced scan that changed since its last copy. [why] is for the log. */
    fun syncNow(why: String) { vm.viewModelScope.launch { sync(why) } }

    /** Set by a sync asked for while one runs: the running one goes round again. */
    private val pending = java.util.concurrent.atomic.AtomicBoolean(false)

    private suspend fun sync(why: String) {
        syncTree ?: return
        pending.set(true)
        // a request made just as the running sync let go of the lock is run here, not lost
        while (pending.get()) {
            if (!mutex.tryLock()) return
            try {
                while (pending.getAndSet(false)) syncOnce(why)
            } finally {
                mutex.unlock()
            }
        }
    }

    private suspend fun syncOnce(why: String) {
        val tree = syncTree ?: return
        run {
            syncing = true
            val started = System.nanoTime()
            var written = 0; var removed = 0; var failed = 0; var bytes = 0L; var scans = 0
            try {
                withContext(Dispatchers.IO) {
                    val drafts = ScanArchive.entries(app).map { ScanDraft(it.id, it.title, it.updatedMillis, it.pageCount) }
                    scans = drafts.size
                    // read from the file: the screen's copy may not be loaded yet
                    val cats = vm.study.library.load().categories
                    val folder = BackupFolder(app.contentResolver, tree)
                    // the files already there, so a file the person put there is never written over
                    val listed = HashMap<String, Set<String>>()
                    val plan = ScanSync.plan(drafts, store.load(), { folderDiskName(cats, it) }) { dir ->
                        listed.getOrPut(dir) { folder.list(dir).keys.map { it.lowercase() }.toSet() }
                    }
                    if (plan.removals.isEmpty() && plan.copies.isEmpty()) return@withContext
                    for ((dir, name) in plan.removals) if (runCatching { folder.delete(dir, listOf(name)) }.isSuccess) removed++
                    val tmpDir = File(app.cacheDir, "scan-sync").apply { mkdirs() }
                    for (copy in plan.copies) {
                        val tmp = File(tmpDir, "${copy.id}.pdf")
                        val ok = runCatching {
                            val made = tmp.outputStream().buffered().use { ScanArchive.writePdf(app, copy.id, it) }
                            // its pages went since the plan: not written, so not recorded as synced
                            check(made) { "no pages" }
                            folder.put(copy.folder, copy.name, "application/pdf", tmp)
                            bytes += tmp.length()
                        }.onFailure { Diag.failure(DiagArea.Scan, "scan_sync_copy", it) }.isSuccess
                        tmp.delete()
                        if (ok) {
                            written++
                            data = store.update { d -> d.recorded(tree.toString(), copy) }
                        } else failed++
                    }
                }
            } catch (e: Exception) {
                failed++
                Diag.failure(DiagArea.Scan, "scan_sync", e)
            } finally {
                val now = System.currentTimeMillis()
                data = withContext(Dispatchers.IO) { store.update { it.copy(lastSync = now, lastFailed = failed) } }
                syncing = false
                Diag.event(
                    DiagArea.Scan, "scan_sync", "why" to why, "scans" to scans, "written" to written, "removed" to removed,
                    "failed" to failed, "bytes" to bytes, "ms" to (System.nanoTime() - started) / 1_000_000,
                )
            }
        }
    }

    private companion object {
        const val TREE = "scanSyncTree"
    }
}
