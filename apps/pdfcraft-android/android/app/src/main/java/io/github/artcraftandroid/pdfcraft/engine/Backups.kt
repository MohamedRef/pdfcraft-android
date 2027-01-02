package io.github.artcraftandroid.pdfcraft.engine

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One saved version of a document in the backup folder. */
data class BackupVersion(val name: String, val time: Long, val pdf: String, val xfdf: String?, val size: Long)

/**
 * How backups are named and pruned: `<name> 2026-11-11 17.40.12.pdf` (and `.xfdf` beside it, the
 * comments alone) in a folder named after the document. Pure naming rules; no I/O.
 */
object BackupNames {
    private const val STAMP = "yyyy-MM-dd HH.mm.ss"
    /** Where the library, flashcards and notebooks JSON goes, beside the documents' folders. */
    const val APP_DATA_FOLDER = "PdfCraft app data"
    const val APP_DATA_FILE = "app-data.json"
    private val pattern = Regex("""^(.*) (\d{4}-\d{2}-\d{2} \d{2}\.\d{2}\.\d{2})\.(pdf|xfdf)$""")

    /** The folder and file base for [displayName]: no extension, nothing a file system refuses. */
    fun base(displayName: String): String =
        displayName.replace(Regex("(?i)\\.pdf$"), "").replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimStart('.').take(80).ifEmpty { "Document" }.let { if (it == APP_DATA_FOLDER) "${it}_" else it }

    fun stamp(time: Long): String = SimpleDateFormat(STAMP, Locale.US).format(Date(time))

    fun pdfName(base: String, time: Long) = "$base ${stamp(time)}.pdf"
    fun xfdfName(base: String, time: Long) = "$base ${stamp(time)}.xfdf"

    /** The time a backup file name carries, if it is one of [base]'s. */
    fun timeOf(base: String, fileName: String): Long? {
        val m = pattern.matchEntire(fileName) ?: return null
        if (m.groupValues[1] != base) return null
        return runCatching { SimpleDateFormat(STAMP, Locale.US).parse(m.groupValues[2])?.time }.getOrNull()
    }

    /** [base]'s versions among [files] (name to size), newest first. */
    fun versions(base: String, files: Map<String, Long>): List<BackupVersion> {
        val byTime = HashMap<Long, Pair<String?, String?>>()
        for (name in files.keys) {
            val t = timeOf(base, name) ?: continue
            val (pdf, xfdf) = byTime[t] ?: (null to null)
            byTime[t] = if (name.endsWith(".pdf")) name to xfdf else pdf to name
        }
        return byTime.mapNotNull { (t, p) -> p.first?.let { BackupVersion(it, t, it, p.second, files[it] ?: 0) } }.sortedByDescending { it.time }
    }

    /** The files to delete so only the [keep] newest versions of [base] stay (their XFDF with them). */
    fun toPrune(base: String, files: Map<String, Long>, keep: Int): List<String> {
        val all = versions(base, files)
        val kept = all.take(keep.coerceAtLeast(1)).map { it.time }.toSet()
        // orphaned XFDF files (their PDF gone) go too
        return files.keys.filter { n -> timeOf(base, n)?.let { it !in kept } == true }.sorted()
    }

    /** Whether [file] in [folder] is one the app's backups made, not something else the user keeps there. */
    fun isBackup(folder: String, file: String): Boolean =
        if (folder == APP_DATA_FOLDER) file == APP_DATA_FILE
        // storage that ignores case keeps "notes" in a folder made as "Notes"
        else pattern.matchEntire(file)?.groupValues?.get(1).equals(folder, ignoreCase = true)
}

/**
 * Which document each backup folder belongs to (#1283): two documents called Notes.pdf keep their
 * versions apart, the second in "Notes (2)", and a renamed document keeps its own. [read] and
 * [write] keep the list as JSON, a folder's name to the document's address.
 */
class BackupOwners(private val read: () -> String?, private val write: (String) -> Unit) {
    private fun owners(): LinkedHashMap<String, String> {
        val o = runCatching { org.json.JSONObject(read().orEmpty()) }.getOrNull() ?: return LinkedHashMap()
        return o.keys().asSequence().associateWithTo(LinkedHashMap()) { o.getString(it) }
    }

    private fun save(owners: Map<String, String>) = write(org.json.JSONObject(owners).toString())

    /**
     * The folder of the document at [key] (null: it has no address), whose name gives [base]. A
     * folder nobody has yet, as every one made before this list was kept, goes to the first
     * document that asks, as does one whose document [gone] says can't be reached any more (a file
     * shared again by another app has a new address each time). With [claim] false nothing changes.
     */
    @Synchronized
    fun folderFor(key: String?, base: String, claim: Boolean = true, gone: (String) -> Boolean = { false }): String {
        if (key == null) return base
        val owners = owners()
        owners.entries.firstOrNull { it.value == key }?.let { return it.key }
        // on a phone's storage "notes" and "Notes" are one folder
        fun owner(folder: String) = owners.entries.firstOrNull { it.key.equals(folder, ignoreCase = true) }
        val folder = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base ($it)" }
            .first { name -> owner(name)?.let { gone(it.value) } ?: true }
        if (claim) {
            owner(folder)?.let { owners.remove(it.key) }
            owners[folder] = key
            save(owners)
        }
        return folder
    }

    /** The document at [from] was renamed and is at [to] now: its versions go with it. */
    @Synchronized
    fun move(from: String, to: String) {
        val owners = owners()
        val folder = owners.entries.firstOrNull { it.value == from }?.key ?: return
        // what was kept for a file [to] replaced stays in its folder, for whoever asks next
        owners.entries.removeAll { it.value == to }
        owners[folder] = to
        save(owners)
    }
}

/** The backup folder: a tree the user picked through the system's folder picker. */
class BackupFolder(private val resolver: ContentResolver, private val tree: Uri) {
    private val rootId = DocumentsContract.getTreeDocumentId(tree)

    private fun children(parentId: String): List<Triple<String, String, Long>> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE)
        return resolver.query(uri, cols, null, null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(Triple(c.getString(0), c.getString(1) ?: "", if (c.isNull(2)) 0L else c.getLong(2))) }
        } ?: emptyList()
    }

    /** Folder [name] in the tree; the empty name is the picked folder itself (#1069). */
    private fun dir(name: String, create: Boolean): String? {
        if (name.isEmpty()) return rootId
        named(children(rootId), name)?.let { return it.first }
        if (!create) return null
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val made = DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name) ?: return null
        return DocumentsContract.getDocumentId(made)
    }

    /** Write [file] as [name] into folder [folder] (made when missing). */
    fun write(folder: String, name: String, mime: String, file: File) {
        val dirId = dir(folder, create = true) ?: error("cannot create the backup folder")
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, dirId)
        // a file of that name from an earlier attempt is replaced
        children(dirId).filter { it.second == name }.forEach { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, it.first)) }
        val target = DocumentsContract.createDocument(resolver, parent, mime, name) ?: error("cannot create $name")
        try {
            resolver.openOutputStream(target, "wt")?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("cannot write $name")
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, target) }
            throw e
        }
    }

    /**
     * Write [file] as [name] into [folder] (made when missing), over the same file when it is
     * there (#1069 sync): a cloud app sees one file changed, not one removed and a new one made.
     */
    fun put(folder: String, name: String, mime: String, file: File) {
        val dirId = dir(folder, create = true) ?: error("cannot create the folder")
        val existing = named(children(dirId), name)
        if (existing == null) { write(folder, name, mime, file); return }
        val target = DocumentsContract.buildDocumentUriUsingTree(tree, existing.first)
        resolver.openOutputStream(target, "wt")?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("cannot write $name")
        // a scan renamed only in case ("Receipt" to "receipt"): the same file takes the new name
        if (existing.second != name) runCatching { DocumentsContract.renameDocument(resolver, target, name) }
    }

    /**
     * The entry called [name]; on storage that ignores case (a phone's own storage), the one whose
     * name differs only in case when none matches exactly, so a name the sync plan counts as the
     * same file (it compares in lower case) is never made a second time as "name (1)".
     */
    private fun named(entries: List<Triple<String, String, Long>>, name: String): Triple<String, String, Long>? =
        entries.firstOrNull { it.second == name } ?: entries.filter { it.second.equals(name, ignoreCase = true) }.singleOrNull()

    /** The files in [folder] (name to size). */
    fun list(folder: String): Map<String, Long> {
        val dirId = dir(folder, create = false) ?: return emptyMap()
        return children(dirId).associate { it.second to it.third }
    }

    fun delete(folder: String, names: Collection<String>) {
        val dirId = dir(folder, create = false) ?: return
        val wanted = names.toSet()
        children(dirId).filter { it.second in wanted }.forEach { runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, it.first)) } }
    }

    /**
     * Delete every backup in the tree: only files the app's own naming made, then the folders left
     * empty. Anything else the user keeps there stays. Returns how many files went and how many
     * could not be deleted; throws when the picked folder itself can't be listed.
     */
    fun deleteBackups(): Pair<Int, Int> {
        var deleted = 0
        var failed = 0
        fun remove(id: String) = runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id)) }.getOrDefault(false)
        for ((dirId, folder, _) in listed(rootId, foldersOnly = true)) {
            val files = runCatching { listed(dirId) }.getOrElse { failed++; continue }
            val ours = files.filter { BackupNames.isBackup(folder, it.second) }
            if (ours.isEmpty()) continue
            for (f in ours) if (remove(f.first)) deleted++ else failed++
            // deleting a folder takes what is in it: only one that a full listing shows empty
            if (runCatching { listed(dirId).isEmpty() }.getOrDefault(false)) remove(dirId)
        }
        return deleted to failed
    }

    /** As [children], but a list that is missing or still loading (a cloud folder) is an error, never "empty". */
    private fun listed(parentId: String, foldersOnly: Boolean = false): List<Triple<String, String, Long>> {
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        return resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId), cols, null, null, null)?.use { c ->
            if (c.extras?.getBoolean(DocumentsContract.EXTRA_LOADING) == true) error("the folder is still loading")
            buildList {
                while (c.moveToNext()) if (!foldersOnly || c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) add(Triple(c.getString(0), c.getString(1) ?: "", 0L))
            }
        } ?: error("cannot list the folder")
    }

    /** Copy [name] from [folder] into [out]. */
    fun read(folder: String, name: String, out: File) {
        val dirId = dir(folder, create = false) ?: error("no backup folder")
        val id = children(dirId).firstOrNull { it.second == name }?.first ?: error("no backup $name")
        resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { input -> out.outputStream().use { input.copyTo(it) } } ?: error("cannot read $name")
    }
}
