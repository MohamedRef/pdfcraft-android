package io.github.artcraftandroid.pdfcraft.engine

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.content.ContentUris
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.fileThumbnail
import io.github.artcraftandroid.pdfcraft.core.fileThumbnailLent
import java.io.File
import java.security.MessageDigest

/** Document IDs are unique within one provider. Overlapping trees share its IDs. */
internal class SeenDocuments {
    private val keys = HashSet<Pair<String?, String>>()

    fun add(authority: String?, documentId: String): Boolean = keys.add(authority to documentId)
}

/** Only Android external storage IDs have a known mapping to MediaStore volumes and paths. */
internal class BackupTree(private val authority: String, private val id: String) {
    private val storage = authority == "com.android.externalstorage.documents"
    private val volume = id.substringBefore(':', "").let {
        if (it == "primary") MediaStore.VOLUME_EXTERNAL_PRIMARY else it
    }
    private val relative = id.substringAfter(':', "").trim('/').takeIf { storage && it.isNotEmpty() }
    private val prefix = relative?.let { "${id.trimEnd('/')}/" }

    fun contains(provider: String?, documentId: String): Boolean =
        provider == authority && (documentId == id || (prefix != null && documentId.startsWith(prefix)))

    /** If the volume isn't reported, keep the existing conservative path filter. */
    fun relativeFor(volumeName: String?): String? =
        relative?.takeIf {
            volumeName.isNullOrBlank() || volumeName == MediaStore.VOLUME_EXTERNAL || volume.equals(volumeName, ignoreCase = true)
        }
}

/**
 * Whether [volume], as a storage document id or MediaStore names it, is an SD card or a USB
 * drive: theirs is the drive's own id, such as `1A2B-3C4D` (#1248).
 */
internal fun isExternalVolume(volume: String?): Boolean = volume != null && Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}|[0-9A-Fa-f-]{16,}").matches(volume)

/** Never advertise private app data, hidden directories or the configured backup tree. */
internal fun listedPdf(name: String, relative: String, backup: String?): Boolean {
    if (name.startsWith(".") || relative.split('/').any { it.startsWith(".") }) return false
    if (relative == "Android/data" || relative.startsWith("Android/data/") ||
        relative == "Android/obb" || relative.startsWith("Android/obb/")) return false
    return backup == null || (relative != backup && !relative.startsWith("$backup/"))
}

/** A PDF on the phone: where it is, its name, folder, size and when it was last changed. */
data class LocalPdf(val uri: Uri, val path: String?, val name: String, val folder: String, val size: Long, val modified: Long)

/** Explicitly picked folder trees plus visible indexed PDFs, newest first. */
object LocalFiles {
    /** At most this many entries are looked at in all, and folders this deep, so a huge tree can't stall the list. */
    private const val MAX_ENTRIES = 20_000
    private const val MAX_DEPTH = 8

    /** The folders the user has added (the lasting grants that are folders). */
    fun folders(context: Context): List<Uri> {
        // the backup folder (#145) is the app's own, not a folder of documents to list
        val backup = context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("backupTree", null)
        return runCatching { context.contentResolver.persistedUriPermissions }.getOrDefault(emptyList())
            .filter { it.isReadPermission && it.uri.toString() != backup && runCatching { DocumentsContract.isTreeUri(it.uri) }.getOrDefault(false) }
            .map { it.uri }
    }

    /** Folders the user added here, by address: Android keeps one grant for a folder, whatever it is used for (#1324). */
    private const val ADDED = "addedFolders"

    private fun prefs(context: Context) = context.getSharedPreferences("app", Context.MODE_PRIVATE)

    /** Whether the user added [tree] under On this device: backups or scan sync turned off leave its grant. */
    fun isAdded(context: Context, tree: Uri): Boolean = tree.toString() in prefs(context).getStringSet(ADDED, null).orEmpty()

    private fun setAdded(context: Context, tree: Uri, added: Boolean) {
        val now = prefs(context).getStringSet(ADDED, null).orEmpty()
        prefs(context).edit().putStringSet(ADDED, if (added) now + tree.toString() else now - tree.toString()).apply()
    }

    /**
     * [tree] is about to be used for backups or scan sync: when it is listed under On this device
     * already, remember that the user added it. A folder in use for the other of the two isn't.
     */
    fun keepIfListed(context: Context, tree: Uri) {
        if (prefs(context).getString("scanSyncTree", null) == tree.toString()) return
        if (tree in folders(context)) setAdded(context, tree, true)
    }

    /** Either explicit folder grants or Android’s optional all-files grant. */
    fun hasAccess(context: Context): Boolean = AllFilesAccess.granted() || folders(context).isNotEmpty()

    /** Keep [tree] (from the folder picker) for good: with writing when the provider allows it. */
    fun addFolder(context: Context, tree: Uri) {
        val resolver = context.contentResolver
        setAdded(context, tree, true)
        runCatching { resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            .recoverCatching { resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** Stop listing [tree] and give its grant back. */
    fun removeFolder(context: Context, tree: Uri) {
        val resolver = context.contentResolver
        setAdded(context, tree, false)
        runCatching { resolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            .recoverCatching { resolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** A folder's name as its provider gives it ("Download", "Documents"). */
    fun folderName(context: Context, tree: Uri): String = runCatching {
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: tree.lastPathSegment?.substringAfterLast(':')?.ifEmpty { null } ?: context.getString(R.string.files_folder_unnamed)

    fun scan(context: Context): List<LocalPdf> {
        val resolver = context.contentResolver
        val out = ArrayList<LocalPdf>()
        val seen = SeenDocuments()
        val broad = AllFilesAccess.granted()
        val backup = context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("backupTree", null)?.let {
            runCatching {
                val uri = Uri.parse(it)
                uri.authority?.let { provider -> BackupTree(provider, DocumentsContract.getTreeDocumentId(uri)) }
            }.getOrNull()
        }
        var looked = 0
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        for (tree in folders(context)) {
            val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: continue
            if (backup?.contains(tree.authority, rootId) == true) continue
            // breadth first: (folder id, its name, depth)
            val queue = ArrayDeque<Triple<String, String, Int>>()
            queue.add(Triple(rootId, folderName(context, tree), 0))
            while (queue.isNotEmpty() && looked < MAX_ENTRIES) {
                val (dirId, dirName, depth) = queue.removeFirst()
                val children = runCatching { DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId) }.getOrNull() ?: continue
                runCatching {
                    resolver.query(children, cols, null, null, null)?.use { c ->
                        while (c.moveToNext() && looked < MAX_ENTRIES) {
                            looked++
                            val id = c.getString(0) ?: continue
                            val name = c.getString(1) ?: continue
                            if (name.startsWith(".") || backup?.contains(tree.authority, id) == true) continue
                            val mime = c.getString(2)
                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                                if (depth + 1 <= MAX_DEPTH) queue.add(Triple(id, name, depth + 1))
                                continue
                            }
                            if (mime != "application/pdf" && !name.endsWith(".pdf", ignoreCase = true)) continue
                            // a folder added twice (or inside another) lists its files once
                            if (!seen.add(tree.authority, id)) continue
                            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                            val size = if (c.isNull(3)) 0L else c.getLong(3)
                            val modified = if (c.isNull(4)) 0L else c.getLong(4)
                            val path = if (broad && tree.authority == "com.android.externalstorage.documents") {
                                AllFilesAccess.candidates(context, uri, query = false).firstOrNull { AllFilesAccess.usable(File(it), size) }
                            } else null
                            out.add(LocalPdf(uri, path, name, dirName, size, modified))
                        }
                    }
                }
            }
        }
        val known = out.mapNotNullTo(HashSet()) { it.path }
        for (file in indexedFiles(context, broad, backup)) {
            if (file.path == null || known.add(file.path)) out.add(file)
        }
        out.sortByDescending { it.modified }
        return out
    }

    /** MediaStore enforces the current grant. Use paths for previews only with broad access. */
    private fun indexedFiles(context: Context, broad: Boolean, backup: BackupTree?): List<LocalPdf> {
        val out = ArrayList<LocalPdf>()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.RELATIVE_PATH,
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.VOLUME_NAME,
        )
        val selection = "${MediaStore.Files.FileColumns.MIME_TYPE} = ? OR ${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?"
        runCatching {
            context.contentResolver.query(collection, projection, selection, arrayOf("application/pdf", "%.pdf"), null)?.use { c ->
                while (c.position < MAX_ENTRIES - 1 && c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    val relative = c.getString(4).orEmpty().trim('/')
                    if (!listedPdf(name, relative, backup?.relativeFor(c.getString(6)))) continue
                    val size = c.getLong(2)
                    val path = if (broad) c.getString(5)?.takeIf { AllFilesAccess.usable(File(it), size) } else null
                    // a card or USB drive's folders are not the phone's own of the same name (#1248)
                    val volume = c.getString(6)
                    val folder = if (isExternalVolume(volume)) listOf(context.getString(R.string.files_location_external_storage), relative).filter { it.isNotEmpty() }.joinToString("/") else relative
                    out.add(LocalPdf(ContentUris.withAppendedId(collection, c.getLong(0)), path, name, folder, size, c.getLong(3) * 1000))
                }
            }
        }
        return out
    }
}

/**
 * Small pictures of documents' first pages for file lists, rendered by the engine and kept on
 * disk (keyed by the file and its last change), so a list scrolls without re-rendering. A file is
 * given by its path, or by its content address (a document in a chosen folder), which is copied
 * to a scratch file just long enough to draw it.
 */
class Thumbnails(private val context: Context) {
    private val dir = File(context.cacheDir, "thumbs").apply { mkdirs() }
    private val memory = object : android.util.LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Previews that failed while the app runs: not tried (or logged) again until the next start (#1077). */
    private val failedThisRun = java.util.Collections.synchronizedSet(HashSet<String>())

    /** The app's private store: working copies there are mapped by the engine at any size. */
    private val privateRoot: String = runCatching { context.filesDir.canonicalPath }.getOrDefault(context.filesDir.path)

    /**
     * File-list thumbnails draw two at a time: each one maps or reads a whole PDF, and a list
     * of large files must not start one native parse per visible cell (#93).
     */
    private val drawing: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(2)

    /** [of], on the thumbnail queue. */
    suspend fun load(path: String, maxSide: Int = 160): Bitmap? {
        val started = android.os.SystemClock.elapsedRealtime()
        val bitmap = kotlinx.coroutines.withContext(drawing) { of(path, maxSide) }
        // #93: a file card whose preview took 100 ms or more, waiting for a drawing slot included
        val ms = android.os.SystemClock.elapsedRealtime() - started
        if (ms >= 100) Diag.event(DiagArea.Home, "slow_thumbnail", "ms" to ms, "drawn" to (bitmap != null), "content" to path.startsWith("content:"), "side" to maxSide)
        return bitmap
    }

    /** The thumbnail of the PDF at [path] or content address (null when it can't be drawn: protected, damaged). Blocking. */
    fun of(path: String, maxSide: Int = 160): Bitmap? {
        if (path.startsWith("content:")) return ofContent(Uri.parse(path), maxSide)
        val f = File(path)
        if (!f.isFile) return failed(path, maxSide, "file", -1, "missing")
        val size = f.length()
        if (size > MAX_LOCAL) return failed(path, maxSide, "file", size, "too_large")
        val private = runCatching { f.canonicalPath.startsWith(privateRoot) }.getOrDefault(false)
        return cached(path, maxSide, if (private) "copy" else "file", size, f.lastModified(), key(path, f.lastModified(), size, maxSide)) {
            // The engine maps a working copy in the app's private store (no copy, so any size it
            // opens) and reads other files only up to its 100 MiB preview limit; a larger real
            // file (All files access, #491) is mapped from a read-only descriptor instead (#1077).
            if (private || size <= MAX_COPY) fileThumbnail(path, maxSide.toUInt()).toBitmap()
            else android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fileThumbnailLent(it.fd, maxSide.toUInt()).toBitmap() }
        }
    }

    private fun ofContent(uri: Uri, maxSide: Int): Bitmap? {
        val resolver = context.contentResolver
        val source = uri.toString()
        val (size, modified) = runCatching {
            val modifiedColumn = if (uri.authority == MediaStore.AUTHORITY) MediaStore.Files.FileColumns.DATE_MODIFIED
                else DocumentsContract.Document.COLUMN_LAST_MODIFIED
            resolver.query(uri, arrayOf(OpenableColumns.SIZE, modifiedColumn), null, null, null)?.use { c ->
                if (!c.moveToFirst()) null
                else (if (c.isNull(0)) 0L else c.getLong(0)) to (if (c.columnCount > 1 && !c.isNull(1)) c.getLong(1) else 0L)
            }
        }.getOrNull()
            // a file manager's one-visit grant has ended: the preview drawn while it lasted is
            // still the file's picture (#1077)
            ?: return lastDrawn(source, maxSide) ?: failed(source, maxSide, "provider", -1, "no_access")
        // a provider's regular file is drawn in place, at any size the viewer opens (#453)
        if (size in 1..MAX_LOCAL) {
            lentThumbnail(uri, maxSide, modified, size)?.let { return it.getOrNull() }
        }
        // a very large file isn't copied just for its first page
        if (size > MAX_COPY) return lastDrawn(source, maxSide) ?: failed(source, maxSide, "provider", size, "too_large")
        return cached(source, maxSide, "provider_copy", size, modified, key(source, modified, size, maxSide)) {
            val tmp = File.createTempFile("thumb", ".pdf", context.cacheDir)
            try {
                // a provider that reports no size is still held to the limit while copying (#116)
                // (a larger stream throws, and the partial copy is deleted below)
                resolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { SafBoundedCopy.copy(input, it, MAX_COPY, "PDF") } } ?: error("unreadable")
                fileThumbnail(tmp.absolutePath, maxSide.toUInt()).toBitmap()
            } finally {
                tmp.delete()
            }
        }
    }

    /**
     * [uri]'s thumbnail drawn from its provider's descriptor (#453), or null when the provider
     * lends no plain file (then it is copied as before). The result holds null when it can't be drawn.
     */
    private fun lentThumbnail(uri: Uri, maxSide: Int, modified: Long, size: Long): Result<Bitmap?>? {
        val asset = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r") }.getOrNull() ?: return null
        return asset.use {
            val stat = runCatching { android.system.Os.fstat(asset.parcelFileDescriptor.fileDescriptor) }.getOrNull()
            val regular = stat != null && android.system.OsConstants.S_ISREG(stat.st_mode)
            if (inPlaceRefusal(true, true, false, asset.startOffset, asset.declaredLength, stat?.st_size ?: -1, regular) != null) return null
            Result.success(cached(uri.toString(), maxSide, "provider", size, modified, key(uri.toString(), modified, size, maxSide)) { fileThumbnailLent(asset.parcelFileDescriptor.fd, maxSide.toUInt()).toBitmap() })
        }
    }

    /** The last preview drawn of [source] at [maxSide], whatever version of the file it showed. */
    private fun lastDrawn(source: String, maxSide: Int): Bitmap? {
        val key = lastKey(source, maxSide)
        memory.get(key)?.let { return it }
        return File(dir, "$key.png").takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.absolutePath) }?.also { memory.put(key, it) }
    }

    /** Logs a preview that could not be drawn, once per run (#1077); always null. */
    private fun failed(source: String, maxSide: Int, kind: String, size: Long, reason: String, error: Throwable? = null): Bitmap? {
        if (failedThisRun.add("$source|$maxSide|$reason")) {
            Diag.event(DiagArea.Home, "thumbnail_failed", "source" to kind, "bytes" to size, "side" to maxSide, "reason" to reason, "error_class" to error?.let(::DiagClass))
        }
        return null
    }

    private fun cached(source: String, maxSide: Int, kind: String, size: Long, modified: Long, key: String, draw: () -> Bitmap): Bitmap? {
        memory.get(key)?.let { return it }
        val file = File(dir, "$key.png")
        if (file.isFile) {
            BitmapFactory.decodeFile(file.absolutePath)?.let {
                // shown again: among the last to go when the previews are trimmed (#1249)
                file.setLastModified(System.currentTimeMillis())
                memory.put(key, it)
                return it
            }
        }
        if (key in failedThisRun) return null
        // A file the engine could not draw (protected, damaged) is not read and parsed again each
        // time its cell shows; the key changes with the file, so a fixed file is tried again (#93).
        // The mark lasts a day and one app version, so a passing failure or a renderer fix shows
        // the page again (#1077).
        val failedMark = File(dir, "$key.failed")
        val stamp = io.github.artcraftandroid.pdfcraft.BuildConfig.VERSION_CODE.toString()
        if (failedMark.isFile) {
            val fresh = System.currentTimeMillis() - failedMark.lastModified() < FAILED_FOR_MS
            if (fresh && runCatching { failedMark.readText() }.getOrNull() == stamp) return null
            failedMark.delete()
        }
        val drawn = runCatching(draw)
        val bmp = drawn.getOrNull()
        if (bmp == null) {
            val e = drawn.exceptionOrNull()
            failedThisRun.add(key)
            // only the engine's refusal of a file it could read is remembered; access errors
            // (a grant that ended, a busy provider) are tried again on the next start, and so is
            // a file changed in the last minutes, which may still have been being written (a
            // copy saved into Downloads, whose date and size the provider gives only to the second)
            val settled = modified <= 0 || System.currentTimeMillis() - modified > SETTLED_AFTER_MS
            if (e is io.github.artcraftandroid.pdfcraft.core.MobileException && settled) runCatching { failedMark.writeText(stamp) }
            failed(source, maxSide, kind, size, reasonOf(e), e)
            return null
        }
        runCatching { file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) } }
        runCatching { file.copyTo(File(dir, "${lastKey(source, maxSide)}.png"), overwrite = true) }
        memory.put(key, bmp)
        return bmp
    }

    internal companion object {
        /** The largest file a preview copies out of another app (the engine's preview limit). */
        const val MAX_COPY = 100L * 1024 * 1024
        /** The engine's input limit; the engine itself keeps 100 MiB for files it must copy. */
        const val MAX_LOCAL = 512L * 1024 * 1024
        /** How long a file the engine could not draw is left as a badge before it is tried again. */
        const val FAILED_FOR_MS = 24L * 60 * 60 * 1000
        /** A file changed more recently than this may still be being written: its failure isn't remembered. */
        const val SETTLED_AFTER_MS = 5L * 60 * 1000

        /** The key of [source]'s last drawn preview at [maxSide], shown when the file can't be read now. */
        fun lastKey(source: String, maxSide: Int): String = "last-" + key(source, 0, -1, maxSide)

        /**
         * Why a preview could not be drawn, as a word the diagnostics log keeps (it never holds
         * messages, which may name the file): the engine refused it, access was refused, or reading failed.
         */
        fun reasonOf(e: Throwable?): String = when (e) {
            null -> "unknown"
            is io.github.artcraftandroid.pdfcraft.core.MobileException -> "engine"
            is SecurityException -> "access_refused"
            is java.io.FileNotFoundException -> "not_found"
            is java.io.IOException -> "read_failed"
            is OutOfMemoryError -> "out_of_memory"
            else -> "other"
        }

        /**
         * The cache key of a preview: it changes when the file changes (modified time or size) or
         * a different size is asked for, so a stale or failed preview is never shown for a new file.
         */
        fun key(source: String, modified: Long, size: Long, maxSide: Int): String =
            MessageDigest.getInstance("SHA-1").digest("$source|$modified|$size|$maxSide".toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
