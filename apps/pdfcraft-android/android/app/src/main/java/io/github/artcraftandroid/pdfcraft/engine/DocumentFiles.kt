package io.github.artcraftandroid.pdfcraft.engine

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import io.github.artcraftandroid.pdfcraft.R
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Where the app keeps the files it works on. A document opened from another app (a `content://`
 * URI) is opened in place from its provider's descriptor when it can be (#453, [lend]); otherwise
 * it is copied into the app's files first ([workingCopy]). Saves go to a working file in the
 * app's files and are written back to that URI when the app may write there.
 */
class DocumentFiles(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver

    /** Working copies of opened documents, one folder per source. */
    private val workDir = File(context.filesDir, "Documents").apply { mkdirs() }

    /** Files handed to other apps (share, print), through the FileProvider. */
    private val shareDir = File(context.cacheDir, "share").apply { mkdirs() }

    /** Files the app creates itself (combine, create, scans) before the user saves them somewhere. */
    val createdDir = File(context.filesDir, "Created").apply { mkdirs() }

    /**
     * Where each opened document's real file is in shared storage, by [sha] of its address (#491):
     * remembered at open, so that with All files access a document another app lent for one
     * visit is still saved to, and reopened from, its file after that app's grant is gone.
     */
    private val realPaths by lazy { context.getSharedPreferences("real_paths", Context.MODE_PRIVATE) }

    /**
     * The real file of [uri] that PdfCraft reads and writes directly, as PDF readers with "All
     * files access" do (#491): only while the person has granted it, and only a file whose size
     * matches what the provider reports (when it still answers).
     */
    fun directFile(uri: Uri): File? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || !AllFilesAccess.granted()) return null
        val key = sha(uri.toString())
        val size = size(uri)
        realPaths.getString(key, null)?.let(::File)?.takeIf { AllFilesAccess.usable(it, size) }?.let { return it.canonicalFile }
        val found = AllFilesAccess.realFile(context, uri, size)?.canonicalFile ?: return null
        runCatching { realPaths.edit().putString(key, found.path).apply() }
        return found
    }

    /** Remember the path [uri]'s address names, while no access is needed to tell it (#491). */
    private fun rememberPath(uri: Uri) {
        val key = sha(uri.toString())
        if (realPaths.contains(key)) return
        val path = AllFilesAccess.candidates(context, uri, query = true).firstOrNull() ?: return
        runCatching { realPaths.edit().putString(key, path).apply() }
    }

    /** [uri]'s descriptor in [mode]: its real file with All files access ([directFile]), else its provider's. */
    private fun openPfd(uri: Uri, mode: String): ParcelFileDescriptor? {
        directFile(uri)?.let { f -> runCatching { ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode)) }.getOrNull()?.let { return it } }
        return resolver.openFileDescriptor(uri, mode)
    }

    /** [uri] for reading, as [openPfd] chooses: a whole real file, or the provider's asset. */
    private fun openAsset(uri: Uri): AssetFileDescriptor? {
        directFile(uri)?.let { f ->
            runCatching { ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()
                ?.let { return AssetFileDescriptor(it, 0, AssetFileDescriptor.UNKNOWN_LENGTH) }
        }
        return resolver.openAssetFileDescriptor(uri, "r")
    }

    /** The working copy of [uri]: copied in (again) unless it is a file the app already owns. */
    fun workingCopy(uri: Uri): File {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val f = File(requireNotNull(uri.path) { context.getString(R.string.files_error_no_path) })
            if (io.github.artcraftandroid.pdfcraft.pathWithin(f.canonicalPath, context.filesDir.canonicalPath)) return f
        }
        val name = OpenTiming.measure("provider_metadata") { displayName(uri) }
        val dir = File(workDir, sha(uri.toString())).apply { mkdirs() }
        // A failed provider write may have truncated the original; prefer the recovery copy.
        if (PendingWorkingCopy.isPending(dir)) {
            return existingCopy(uri) ?: throw IOException(
                "A PDF write-back failed, but its local recovery copy is missing. Refusing to replace it from the possibly damaged original."
            )
        }
        val target = File(dir, name)
        // An unchanged source reuses the copy made last time instead of copying it in again (#210).
        val source = OpenTiming.measure("provider_stamp") { sourceStamp(uri) }
        val reused = OpenTiming.measure("working_copy_reuse_check") {
            canReuseCopy(CopyStamp.read(dir), source, target, PendingWorkingCopy.isPending(dir))
        }
        if (reused) {
            OpenTiming.measure("working_copy_reused") { dir.setLastModified(System.currentTimeMillis()) }
            return target
        }
        // the stamp describes the copy being replaced: never let it outlive a failed copy
        CopyStamp.clear(dir)
        val tmp = File(dir, ".$name.part")
        try {
            val copied = try {
                OpenTiming.measure("provider_descriptor_copy") {
                    openAsset(uri)?.use { asset ->
                        val size = asset.parcelFileDescriptor.statSize
                        val length = if (asset.declaredLength >= 0) asset.declaredLength else size - asset.startOffset
                        asset.createInputStream().use { input ->
                            tmp.outputStream().use { output ->
                                if (size > 0 && length > 0 && asset.startOffset >= 0 && asset.startOffset <= size && length <= size - asset.startOffset) {
                                    PdfSnapshotCopy.copyRange(input.channel, output.channel, asset.startOffset, length)
                                } else {
                                    // Pipes, remote and unknown-size assets retain bounded streaming.
                                    input.copyTo(output, PdfSnapshotCopy.BUFFER_BYTES)
                                }
                            }
                        }
                        true
                    } ?: false
                }
            } catch (e: Exception) {
                // A vendor/provider can claim a seekable asset but expose a pipe or a
                // channel that rejects positional reads. Only recoverable descriptor errors
                // fall back to a fresh, truncating provider stream. Security denial escapes.
                if (PdfSnapshotCopy.retryWithProviderStream(e)) false else throw e
            }
            if (!copied) OpenTiming.measure("provider_stream_fallback") {
                resolver.openInputStream(uri).use { input ->
                    requireNotNull(input) { context.getString(R.string.common_file_unreadable) }
                    // Starting afresh truncates a partial descriptor transfer before retrying.
                    tmp.outputStream().use { input.copyTo(it, PdfSnapshotCopy.BUFFER_BYTES) }
                }
            }
            publishWorkingCopy(tmp, target)
        } finally {
            tmp.delete()
        }
        // the copy keeps the source's date, which the More sheet shows as when it was modified
        lastModified(uri)?.let { target.setLastModified(it) }
        // Remember what the source looked like, so the next open can reuse this copy. Only when
        // the provider reports both values and the copy has exactly the size it reported.
        if (source != null && source.usable && target.length() == source.size) {
            runCatching { CopyStamp.write(dir, CopyStamp(source, target.length(), target.lastModified())) }
        }
        // a copy under an older name (the source was renamed) would otherwise be found instead
        dir.listFiles()?.forEach { if (it.isFile && !it.name.startsWith(".") && it.name != target.name) it.delete() }
        dir.setLastModified(System.currentTimeMillis())
        return target
    }

    /**
     * Open [uri] in place (#453): its provider's descriptor, when the engine can map it, and the
     * working file saves will go to (made at the first save, not now). Otherwise the reason it is
     * copied in instead ([InPlaceReason]); [workingCopy] then makes the copy. Security and
     * not-found errors are thrown as [workingCopy] throws them.
     */
    fun lend(uri: Uri, enabled: Boolean): Pair<LentSource?, String?> {
        val dir = File(workDir, sha(uri.toString()))
        val content = uri.scheme == ContentResolver.SCHEME_CONTENT
        // asked only when it matters: a content document with the setting on
        val lasting = !enabled || !content || run {
            val persisted = runCatching { resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission } }.getOrDefault(false)
            val realPath = runCatching { directFile(uri)?.path }.getOrNull()
            // a chat or mail app sent it (marked as it arrived), or its copy was made before: a copy, always (#656)
            val marked = File(dir, ONE_VISIT_MARK).exists()
            // a file PdfCraft itself put in Downloads (#881) stays its own: no grant can be taken back
            val own = !marked && ownDownload(uri)
            val reachable = !marked && (own || lastingAccess(persisted, realPath))
            Diag.event(
                DiagArea.Open, "one_visit_check", "persisted" to persisted, "marked" to marked,
                "path" to when {
                    realPath == null -> "none"
                    ownedByAnotherApp(realPath) -> "app_folder"
                    else -> "shared"
                },
                "lasting" to reachable,
                "own_download" to own,
            )
            reachable
        }
        val early = inPlaceRefusal(enabled, content, PendingWorkingCopy.isPending(dir), 0, -1, 1, true, lasting)
        if (early != null) return null to early
        val asset = openAsset(uri) ?: return null to InPlaceReason.NO_DESCRIPTOR
        var handed = false
        try {
            val stat = runCatching { android.system.Os.fstat(asset.parcelFileDescriptor.fileDescriptor) }.getOrNull()
            val regular = stat != null && android.system.OsConstants.S_ISREG(stat.st_mode)
            val refusal = inPlaceRefusal(true, true, false, asset.startOffset, asset.declaredLength, stat?.st_size ?: -1, regular)
            if (refusal != null || stat == null) return null to (refusal ?: InPlaceReason.NOT_REGULAR_FILE)
            val name = OpenTiming.measure("provider_metadata") { displayName(uri) }
            handed = true
            return LentSource(asset.parcelFileDescriptor, stat.st_size, stat.st_dev, stat.st_ino, File(dir, name)) to null
        } finally {
            if (!handed) runCatching { asset.close() }
        }
    }

    /**
     * Append the revision an incremental save added to [file] (its bytes past [providerLength])
     * to the original at [uri], which an open document maps (#453): the original's first
     * [providerLength] bytes are never written, so the mapping keeps reading what it read. Before
     * writing, the original must still be [providerLength] bytes long and end as [file] does at
     * that length; then the result is read back as [writeBack] does. Returns false, having
     * written nothing, when the provider offers no read-write descriptor or the original changed.
     * A failure after writing started cuts the original back to [providerLength] and throws.
     */
    fun appendWriteBack(file: File, uri: Uri, providerLength: Long): Boolean {
        val pfd = try {
            openPfd(uri, "rw")
        } catch (e: java.io.FileNotFoundException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: UnsupportedOperationException) {
            null
        } catch (e: SecurityException) {
            null
        } ?: return false
        pfd.use {
            val stat = runCatching { android.system.Os.fstat(pfd.fileDescriptor) }.getOrNull() ?: return false
            if (!android.system.OsConstants.S_ISREG(stat.st_mode) || stat.st_size != providerLength) return false
            java.io.RandomAccessFile(file, "r").use { local ->
                if (local.length() < providerLength) return false
                // the saved file starts with the original's bytes, sampled at its start, its end
                // and evenly between: neither was rewritten since (a rewrite is written at close)
                val reader = java.io.FileInputStream(pfd.fileDescriptor).channel
                for (at in appendCheckOffsets(providerLength, WRITE_BACK_TAIL_BYTES.toLong())) {
                    val n = minOf(WRITE_BACK_TAIL_BYTES.toLong(), providerLength - at).toInt()
                    val mine = ByteArray(n).also { local.seek(at); local.readFully(it) }
                    val theirs = java.nio.ByteBuffer.allocate(n)
                    var pos = at
                    while (theirs.hasRemaining()) {
                        val r = reader.read(theirs, pos)
                        if (r < 0) break
                        pos += r
                    }
                    if (!theirs.array().contentEquals(mine)) return false
                }
                val out = java.io.FileOutputStream(pfd.fileDescriptor).channel
                try {
                    val input = local.channel
                    val end = local.length()
                    var written = providerLength
                    out.position(providerLength)
                    while (written < end) written += input.transferTo(written, end - written, out)
                    out.force(true)
                } catch (e: Exception) {
                    // never below the mapped length: the bytes before providerLength are untouched
                    runCatching { out.truncate(providerLength); out.force(true) }
                    throw e
                }
            }
        }
        val tail = tailOf(file)
        if (!writeBackMatches(file.length(), tail, readBack(uri, tail.size))) {
            throw IOException(context.getString(R.string.files_error_write_unverified))
        }
        return true
    }

    /**
     * [uri] as opening it would read it, for Share, Print, Combine and the like (#1245). A file a
     * chat or mail app sent, or one with changes its original lacks, is PdfCraft's own copy; any
     * other is its real file or its provider's, and PdfCraft's copy when that can't be read.
     */
    fun openToRead(uri: Uri): java.io.InputStream {
        val own = if (uri.scheme == ContentResolver.SCHEME_CONTENT) existingCopy(uri) else null
        if (own != null && (isOneVisitCopy(uri) || hasPendingWriteBack(uri))) return own.inputStream()
        return try {
            readOriginal(uri)
        } catch (e: SecurityException) {
            own?.inputStream() ?: throw e
        } catch (e: java.io.FileNotFoundException) {
            own?.inputStream() ?: throw e
        }
    }

    private fun readOriginal(uri: Uri): java.io.InputStream =
        directFile(uri)?.inputStream() ?: resolver.openInputStream(uri) ?: throw java.io.FileNotFoundException(context.getString(R.string.common_file_unreadable))

    /** Copy [uri], as [openToRead] reads it, into the temporary [target]; a failed copy leaves nothing. */
    fun copyToRead(uri: Uri, target: File) {
        try {
            openToRead(uri).use { input -> target.outputStream().use { input.copyTo(it, PdfSnapshotCopy.BUFFER_BYTES) } }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    /** Delete [uri], a file the system picker made for a copy that failed, if it is still empty. */
    fun deleteIfEmpty(uri: Uri): Boolean =
        runCatching { size(uri) == 0L && DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)

    /**
     * Delete [uri], where writing a copy failed, when it is empty or holds only a part of the
     * copy (#1325). A whole PDF stays: the person may have picked a file of their own that the
     * copy never reached. So does one that can't be read, since nothing says it is broken.
     */
    fun deleteFailedCopy(uri: Uri): Boolean {
        if (deleteIfEmpty(uri)) return true
        if (readsAsWholePdf(uri) != false) return false
        return runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)
    }

    /**
     * Copy the original at [uri] into [target] (made only when a tool needs the in-place
     * document's file before its first save, #453), published by rename as working copies are.
     */
    fun materialize(uri: Uri, target: File) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.part")
        try {
            readOriginal(uri).use { input ->
                tmp.outputStream().use { input.copyTo(it, PdfSnapshotCopy.BUFFER_BYTES) }
            }
            publishWorkingCopy(tmp, target)
        } finally {
            tmp.delete()
        }
    }

    /** The size of the original at [uri] as its descriptor says now, or null. */
    fun descriptorSize(uri: Uri): Long? = runCatching {
        openPfd(uri, "r")?.use { android.system.Os.fstat(it.fileDescriptor).st_size }
    }.getOrNull()

    /**
     * Remove [uri]'s working folder after its in-place document closed (#453), unless a write-back
     * is still owed (its marker keeps the recovery copy). Returns the bytes freed.
     */
    fun deleteWorkingFiles(uri: Uri): Long {
        val dir = File(workDir, sha(uri.toString()))
        if (!dir.exists() || PendingWorkingCopy.isPending(dir)) return 0
        val bytes = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        dir.deleteRecursively()
        return bytes
    }

    /**
     * With documents opened in place (#453), no copy is kept for later: remove every working
     * folder except those owing a write-back, those of [keep] (the open document and the other
     * tabs) and one written in the last few minutes (a document being opened right now). This
     * also clears the copies earlier versions kept (#214). The copy of a file lent for one visit
     * ([markOneVisit]) stays while its document is in [recent], so Recent can reopen it (#476).
     * Returns how many folders and bytes went.
     */
    fun removeKeptCopies(keep: Collection<String>, recent: Collection<String> = emptyList()): Pair<Int, Long> {
        val wanted = keep.mapTo(HashSet()) { sha(it) }
        val inRecent = recent.mapTo(HashSet()) { sha(it) }
        val settled = System.currentTimeMillis() - 10 * 60 * 1000L
        var count = 0
        var bytes = 0L
        workDir.listFiles()?.forEach { dir ->
            if (!dir.isDirectory || PendingWorkingCopy.isPending(dir) || dir.name in wanted || dir.lastModified() >= settled) return@forEach
            if (keepsOneVisitCopy(dir.name in inRecent, File(dir, ONE_VISIT_MARK).exists())) return@forEach
            val size = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
            if (dir.deleteRecursively()) {
                count++
                bytes += size
            }
        }
        return count to bytes
    }

    /** The source's size and modification date, when its provider reports both. */
    private fun sourceStamp(uri: Uri): SourceStamp? {
        val size = size(uri) ?: return null
        val modified = lastModified(uri) ?: return null
        return SourceStamp(size, modified).takeIf { it.usable }
    }

    /** Whether [dir] holds a copy the next open may reuse (see [canReuseCopy]). */
    private fun reusable(dir: File): Boolean = CopyStamp.read(dir) != null && !PendingWorkingCopy.isPending(dir)

    /**
     * Keep reusable copies within [reuseBudget], most recently used first; [open]'s stays.
     * Copies that are not reusable are left to the rules that already govern them.
     */
    private fun enforceReuseBudget(open: String?, tabs: Set<String> = emptySet()) {
        // a copy written in the last few minutes may belong to a document being opened right now
        val settled = System.currentTimeMillis() - 10 * 60 * 1000L
        // documents open in other tabs (#138) are live working copies, never budget candidates
        val dirs = workDir.listFiles()?.filter { it.isDirectory && it.name !in tabs && reusable(it) && it.lastModified() < settled }.orEmpty()
        if (dirs.isEmpty()) return
        val sizes = dirs.map { d -> KeptCopy(d.name, d.listFiles()?.sumOf { it.length() } ?: 0L, d.lastModified()) }
        val keep = copiesToKeep(sizes, reuseBudget(workDir.usableSpace), open?.let { sha(it) })
        for (d in dirs) if (d.name !in keep) d.deleteRecursively()
    }

    /** When [uri] was last modified (ms), when its provider says: a document's or a media file's date. */
    fun lastModified(uri: Uri): Long? {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return uri.path?.let { File(it).lastModified() }?.takeIf { it > 0 }
        fun column(name: String): Long? = runCatching {
            resolver.query(uri, arrayOf(name), null, null, null)?.use { c -> if (c.moveToFirst()) c.namedLong(name) else null }
        }.getOrNull()
        return column(DocumentsContract.Document.COLUMN_LAST_MODIFIED)?.takeIf { it > 0 }
            ?: column(MediaStore.MediaColumns.DATE_MODIFIED)?.takeIf { it > 0 }?.times(1000)
    }

    /**
     * Throw away the working copy of [uri], its document closed, when the app keeps access to
     * [uri]: it is copied in again the next time it opens. A file another app lent for one visit
     * keeps its copy, which is what Recent opens once Android takes that access back.
     */
    fun dropCopyIfReachable(uri: Uri) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return
        val dir = File(workDir, sha(uri.toString()))
        if (PendingWorkingCopy.isPending(dir)) return
        if (resolver.persistedUriPermissions.none { it.uri == uri && it.isReadPermission }) return
        // A reusable copy stays for the next open (#210), within the space budget.
        // (pruneCopies keeps them within the space budget)
        if (reusable(dir)) return
        dir.deleteRecursively()
    }

    /**
     * Remove the working copies no longer needed: those of documents that left [recent], and of
     * those in it whose original the app can read again. The [open] document's copy stays, and so
     * does one written in the last few minutes (a document being opened right now), and those of
     * documents open in other [tabs] (#138).
     */
    fun pruneCopies(recent: Collection<String>, open: String?, tabs: Collection<String> = emptyList()) {
        val readable = resolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(HashSet()) { it.uri.toString() }
        val wanted = recent.filter { it !in readable }.mapTo(HashSet()) { sha(it) }
        // reusable copies of documents still in Recent may stay, within the budget below (#210)
        val inRecent = recent.mapTo(HashSet()) { sha(it) }
        open?.let { wanted += sha(it) }
        val tabCopies = tabs.mapTo(HashSet()) { sha(it) }
        wanted += tabCopies
        val settled = System.currentTimeMillis() - 10 * 60 * 1000L
        workDir.listFiles()?.forEach { dir ->
            if (PendingWorkingCopy.isPending(dir) || dir.name in wanted || dir.lastModified() >= settled) return@forEach
            if (dir.name in inRecent && reusable(dir)) return@forEach
            dir.deleteRecursively()
        }
        enforceReuseBudget(open, tabCopies)
    }

    /** Explicit Discard from the unsaved-changes prompt. Never call from automatic cleanup. */
    /**
     * Discard [uri]'s working copy, unless a failed write-back may have damaged the original: then
     * the edited copy may be the only intact one, so it is kept (and offered again on the next
     * open). Returns whether it was discarded.
     */
    fun discardWorkingCopy(uri: Uri): Boolean {
        val dir = File(workDir, sha(uri.toString()))
        if (PendingWorkingCopy.isPending(dir) && !originalLooksIntact(uri)) return false
        PendingWorkingCopy.discard(dir)
        return true
    }

    /** Whether [uri] still starts like a PDF and, when its end can be read, ends like one. */
    private fun originalLooksIntact(uri: Uri): Boolean = readsAsWholePdf(uri) ?: false

    /** Whether [uri] starts and ends like a PDF; null when it can't be read. */
    private fun readsAsWholePdf(uri: Uri): Boolean? = runCatching {
        openAsset(uri)?.use { afd ->
            val length = afd.length
            java.io.FileInputStream(afd.fileDescriptor).use { input ->
                input.channel.position(afd.startOffset)
                // InputStream.readNBytes needs API 33; the app supports API 29.
                fun readUpTo(count: Int): ByteArray {
                    val buf = ByteArray(count)
                    var n = 0
                    while (n < count) {
                        val r = input.read(buf, n, count - n)
                        if (r < 0) break
                        n += r
                    }
                    return buf.copyOf(n)
                }
                val head = readUpTo(1024)
                val tail = if (length > 0 && input.channel.size() > 0) {
                    input.channel.position(afd.startOffset + (length - 2048).coerceAtLeast(0))
                    readUpTo(minOf(2048L, length).toInt())
                } else null
                pdfLooksIntact(head, tail)
            }
        }
    }.getOrNull()

    /**
     * A file saved through the system Downloads picker can come back under a MediaStore
     * URI. Only reuse a tab we can still read through its own grant. Keep both descriptors
     * open while comparing them. Two providers can use the same name, size or row number.
     * Called on the IO dispatcher.
     */
    internal fun downloadTabFor(uri: Uri, tabs: List<String>): Uri? {
        if (uri.toString() in tabs || existingCopy(uri) != null || isOneVisitCopy(uri)) return null
        val candidates = resolver.persistedUriPermissions.asSequence()
            .filter { it.isReadPermission && it.uri.toString() in tabs }
            .map { it.uri }
            .filter { isDownloadsDocument(it) && !isOneVisitCopy(it) }
            .take(9).toList()
        return matchingDownloadTab(uri, candidates, { resolver.openAssetFileDescriptor(it, "r") }) {
            it.downloadIdentity()
        }
    }

    /** Mark [uri]'s working copy as the copy of a file lent for one visit, kept while it is in Recent (#476). */
    fun markOneVisit(uri: Uri) {
        runCatching { File(workDir, sha(uri.toString())).apply { mkdirs() }.let { File(it, ONE_VISIT_MARK).createNewFile() } }
    }

    /**
     * Delete the copy of a file a chat or mail app sent ([markOneVisit]) as it closes (#881).
     * With [force] (the original could never be written) a pending write-back doesn't keep it:
     * nothing was ever owed to that app's file. Otherwise it goes as [discardWorkingCopy] says.
     * Returns the bytes removed, or -1 when the copy was kept.
     */
    fun discardOneVisitCopy(uri: Uri, force: Boolean): Long {
        val dir = File(workDir, sha(uri.toString()))
        if (!dir.exists()) return 0L
        val bytes = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        if (force) PendingWorkingCopy.discard(dir) else if (!discardWorkingCopy(uri)) return -1L
        return bytes
    }

    /**
     * Whether [uri] is a file a chat or mail app sent, kept only as PdfCraft's own copy
     * ([markOneVisit]): it is not in the phone's files until it is saved to Downloads (#881).
     */
    fun isOneVisitCopy(uri: Uri): Boolean =
        uri.scheme == ContentResolver.SCHEME_CONTENT && File(File(workDir, sha(uri.toString())), ONE_VISIT_MARK).exists()

    /**
     * Whether [uri] is a MediaStore entry PdfCraft created itself (Save to Downloads, scans,
     * tools): the app reads and writes its own entries without any grant, for as long as it is
     * installed, so such a file opens in place like any lasting one (#881).
     */
    fun ownDownload(uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority != MediaStore.AUTHORITY) return false
        val owner = runCatching {
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        return owner == context.packageName
    }

    /**
     * The working copy made earlier for [uri], if there is one: the copy a pending write-back
     * recorded, else the most recently written one, chosen the same way every time (#101).
     */
    fun existingCopy(uri: Uri): File? = PendingWorkingCopy.recoveryCopy(File(workDir, sha(uri.toString())))

    /**
     * Of [uris], the documents PdfCraft can no longer open (#712): no lasting access, no copy
     * kept, no real file to read, and their provider refuses them. Opening one says the access
     * was lost, so Recent and Search need not list it beside its file's current address.
     */
    fun unreachable(uris: Collection<String>): Set<String> {
        val readable = resolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(HashSet()) { it.uri.toString() }
        return uris.filterTo(LinkedHashSet()) { s ->
            val uri = Uri.parse(s)
            uri.scheme == ContentResolver.SCHEME_CONTENT && s !in readable && existingCopy(uri) == null &&
                runCatching { directFile(uri) }.getOrNull() == null &&
                runCatching { resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { it.moveToFirst() } }.getOrNull() != true
        }
    }

    /** The file name another app gives [uri], ending in `.pdf`. */
    fun displayName(uri: Uri): String {
        val name = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.namedString(OpenableColumns.DISPLAY_NAME) else null
            }
        }.getOrNull() ?: realPaths.getString(sha(uri.toString()), null)?.substringAfterLast('/')
            ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Document.pdf"
        return safeName(name)
    }

    /** The file name another app gives [uri], as it is (any extension). */
    fun displayNameRaw(uri: Uri): String {
        val name = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.namedString(OpenableColumns.DISPLAY_NAME) else null }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "File"
        return name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().ifEmpty { "File" }
    }

    /** The size of [uri] in bytes, when its provider says. */
    fun size(uri: Uri): Long? {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return uri.path?.let { File(it).length() }
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst()) c.namedLong(OpenableColumns.SIZE) else null }
        }.getOrNull()
    }

    /** Whether the app may write to [uri] (a document the user picked with write access). */
    fun canWrite(uri: Uri): Boolean = writeAccess(uri) in WriteAccess.WRITABLE

    /**
     * Whether, and why, the app may write to [uri] (#491): the diagnostics log names the reason a
     * document opened read-only, and the read-only prompt says what to do about it.
     */
    fun writeAccess(uri: Uri): String {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            return if (uri.path?.let { File(it).canWrite() } == true) WriteAccess.FILE_WRITABLE else WriteAccess.FILE_NOT_WRITABLE
        }
        // with All files access its real file is written directly, whatever the lending app allowed
        if (directFile(uri)?.canWrite() == true) return WriteAccess.ALL_FILES
        runCatching { rememberPath(uri) }
        // a provider that says its document can't be written refuses whatever access the picker
        // granted (Android's media documents, which the picker's Recent shows: "Media is read-only")
        if (DocumentsContract.isDocumentUri(context, uri) && documentFlags(uri)?.let { it and DocumentsContract.Document.FLAG_SUPPORTS_WRITE == 0 } == true) return WriteAccess.PROVIDER_READ_ONLY
        if (resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }) return WriteAccess.WRITE_GRANT
        return try {
            resolver.openFileDescriptor(uri, "wa")?.close()
            WriteAccess.WRITE_PROBE
        } catch (e: SecurityException) {
            // the app that opened it lent it for reading only (a file manager's Open with)
            WriteAccess.READ_GRANT_ONLY
        } catch (e: Exception) {
            WriteAccess.PROBE_FAILED
        }
    }

    /** Which app holds [uri], as a short word for the diagnostics log (never the file's name). */
    fun providerKind(uri: Uri): String {
        val auth = uri.authority.orEmpty()
        return when {
            uri.scheme == ContentResolver.SCHEME_FILE -> "file"
            auth == "com.android.externalstorage.documents" -> "storage"
            auth == "com.android.providers.downloads.documents" -> "downloads"
            auth == "com.android.providers.media.documents" || auth == "media" -> "media"
            auth.endsWith(".fileprovider") || auth.endsWith(".FileProvider") || auth.contains("fileprovider", ignoreCase = true) -> "app_file_provider"
            else -> "other"
        }
    }

    /** A document's flags (DocumentsContract.Document.FLAG_*), when its provider says. */
    private fun documentFlags(uri: Uri): Int? = runCatching {
        resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { c -> if (c.moveToFirst()) c.namedInt(DocumentsContract.Document.COLUMN_FLAGS) else null }
    }.getOrNull()

    /** Whether the app's local working PDF still has an uncommitted provider write. */
    fun hasPendingWriteBack(uri: Uri): Boolean =
        PendingWorkingCopy.isPending(File(workDir, sha(uri.toString())))

    /**
     * Persist a marker before the working copy [copy] changes or a content provider is asked to
     * truncate its source: from then on, a reopen keeps [copy] instead of copying the original
     * in again over it (#103). [copy] is recorded so recovery opens that exact file (#101).
     */
    internal fun markPendingWriteBack(uri: Uri, copy: File? = null, original: OriginalPrint? = null) {
        val dir = File(workDir, sha(uri.toString()))
        // what the original held goes with it, so a later visit still sees another app's changes (#1319)
        if (dir.isDirectory || dir.mkdirs()) runCatching { if (original != null) OriginalPrint.write(dir, original) else OriginalPrint.clear(dir) }
        PendingWorkingCopy.mark(dir, copy?.takeIf { it.parentFile?.canonicalFile == dir.canonicalFile }?.name)
    }

    /** Clear only after a successful provider write or explicit completed Save a copy. */
    fun clearPendingWriteBack(uri: Uri) {
        PendingWorkingCopy.clear(File(workDir, sha(uri.toString())))
    }

    /** What the original at [uri] holds now, to tell later whether another app changed it (#1319); null when unknown. */
    internal fun originalPrint(uri: Uri): OriginalPrint? = runCatching {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            return@runCatching java.io.FileInputStream(requireNotNull(uri.path)).use { OriginalPrint.of(it.channel) }
        }
        openAsset(uri)?.use { afd ->
            java.io.FileInputStream(afd.fileDescriptor).use { input ->
                val length = if (afd.declaredLength >= 0) afd.declaredLength else input.channel.size() - afd.startOffset
                OriginalPrint.of(input.channel, afd.startOffset, length)
            }
        }
    }.getOrNull()

    /** What the original at [uri] held when the changes now owed to it were made, if that is known. */
    internal fun owedOriginalPrint(uri: Uri): OriginalPrint? = OriginalPrint.read(File(workDir, sha(uri.toString())))

    /** Throws [ChangedElsewhereException] when the original at [uri] no longer holds what [expected] says. */
    internal fun requireUnchanged(uri: Uri, expected: OriginalPrint?) {
        if (expected != null && originalChanged(expected, originalPrint(uri))) {
            throw ChangedElsewhereException(context.getString(R.string.msg_changed_elsewhere))
        }
    }

    /**
     * Run [write], which writes PdfCraft's changes to the original at [uri], unless another app
     * changed it since [expected] was taken (#1319): then [ChangedElsewhereException] is thrown and
     * nothing written. The recovery marker goes once the write succeeded. Returns what the original
     * holds now. The kept print goes before the write starts, so an original this very write left
     * damaged is never taken for another app's.
     */
    internal fun writeOriginal(uri: Uri, expected: OriginalPrint?, write: () -> Unit): OriginalPrint? {
        requireUnchanged(uri, expected)
        OriginalPrint.clear(File(workDir, sha(uri.toString())))
        write()
        clearPendingWriteBack(uri)
        return originalPrint(uri)
    }

    /**
     * The file at [from] was renamed to [name] and is at [to] now: changes still owed to it go
     * along (#1321). Returns whether there were any.
     */
    internal fun fileRenamed(from: Uri, to: Uri, name: String): Boolean =
        PendingWorkingCopy.fileRenamed(File(workDir, sha(from.toString())), File(workDir, sha(to.toString())), safeName(name))

    /**
     * Which of [tabs] is the file at [uri] under another address (#1320), or null. The picker, a
     * listed folder, the media list and a file manager each name one file differently. It is the
     * same file only when both addresses lead to one path in shared storage and hold the same bytes
     * now. A file a chat or mail app sent is always a copy of its own. Called on the IO dispatcher.
     */
    internal fun sameFileAmong(uri: Uri, tabs: List<String>): Uri? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.toString() in tabs || isOneVisitCopy(uri) || hasPendingWriteBack(uri)) return null
        val others = tabs.map(Uri::parse).filter { it.scheme == ContentResolver.SCHEME_CONTENT && !isOneVisitCopy(it) }
        if (others.isEmpty()) return null
        val path = sharedPath(uri) ?: return null
        val same = others.filter { sharedPath(it) == path }.ifEmpty { return null }
        val print = originalPrint(uri) ?: return null
        return same.firstOrNull { originalPrint(it) == print }
    }

    /** The path in shared storage [uri] leads to, when its address or its provider tells. */
    private fun sharedPath(uri: Uri): String? = runCatching {
        AllFilesAccess.candidates(context, uri, query = true).map { File(it).canonicalPath }
            .firstOrNull { it.startsWith("/storage/") && !ownedByAnotherApp(it) }
    }.getOrNull()

    /**
     * Write [file] over [uri] (truncating it), then check that the provider holds exactly those
     * bytes; throws when it does not, so the caller keeps its recovery marker (#102). The caller
     * keeps a durable recovery copy.
     */
    fun writeBack(file: File, uri: Uri) {
        if (!writeThroughDescriptor(file, uri)) {
            val out = resolver.openOutputStream(uri, "wt") ?: error(context.getString(R.string.files_error_write))
            out.use { o -> file.inputStream().use { it.copyTo(o, PdfSnapshotCopy.BUFFER_BYTES) } }
        }
        val tail = tailOf(file)
        if (!writeBackMatches(file.length(), tail, readBack(uri, tail.size))) {
            throw IOException(context.getString(R.string.files_error_write_unverified))
        }
    }

    /**
     * Write [file] through a read-write descriptor, so that a regular file can be truncated to
     * the new length explicitly (some providers ignore the `t` mode) and synced to storage.
     * Returns false, having written nothing, when the provider offers no such descriptor.
     */
    private fun writeThroughDescriptor(file: File, uri: Uri): Boolean {
        waitUntilUnmapped(uri)
        val pfd = try {
            openPfd(uri, "rwt")
        } catch (e: java.io.FileNotFoundException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: UnsupportedOperationException) {
            null
        } catch (e: SecurityException) {
            null
        } ?: return false
        pfd.use {
            val out = java.io.FileOutputStream(pfd.fileDescriptor)
            file.inputStream().use { it.copyTo(out, PdfSnapshotCopy.BUFFER_BYTES) }
            out.flush()
            val regular = runCatching { android.system.OsConstants.S_ISREG(android.system.Os.fstat(pfd.fileDescriptor).st_mode) }.getOrDefault(false)
            if (regular) {
                out.channel.truncate(file.length())
                out.fd.sync()
            }
        }
        return true
    }

    /**
     * Before [uri]'s file is truncated and rewritten: wait (up to 3 s) while the engine still
     * maps it in place (#453) — a thumbnail being drawn, or a document whose mapping a render
     * still holds — since a mapped file that shrinks can't be read. Throws when it stays mapped.
     */
    private fun waitUntilUnmapped(uri: Uri) {
        // the file as its provider lends it and as its real path names it (#491) may report
        // different identities (shared storage is reached through a translating filesystem)
        val stats = listOfNotNull(
            runCatching { openPfd(uri, "r")?.use { android.system.Os.fstat(it.fileDescriptor) } }.getOrNull(),
            runCatching { resolver.openFileDescriptor(uri, "r")?.use { android.system.Os.fstat(it.fileDescriptor) } }.getOrNull(),
        ).filter { android.system.OsConstants.S_ISREG(it.st_mode) }
        if (stats.isEmpty()) return
        repeat(60) {
            if (stats.none { io.github.artcraftandroid.pdfcraft.core.lentFileInUse(it.st_dev.toULong(), it.st_ino.toULong()) }) return
            Thread.sleep(50)
        }
        throw IOException(context.getString(R.string.in_place_write_back_waiting))
    }

    /** The last bytes of [file] that a write-back compares. */
    private fun tailOf(file: File): ByteArray = java.io.RandomAccessFile(file, "r").use { raf ->
        val n = minOf(raf.length(), WRITE_BACK_TAIL_BYTES.toLong()).toInt()
        raf.seek(raf.length() - n)
        ByteArray(n).also { raf.readFully(it) }
    }

    /** What [uri] holds now, read through a fresh descriptor; null when it can't be read back. */
    private fun readBack(uri: Uri, tailBytes: Int): WrittenBack? = runCatching {
        openAsset(uri)?.use { afd ->
            val stat = afd.parcelFileDescriptor.statSize
            val length = when {
                afd.declaredLength >= 0 -> afd.declaredLength
                stat >= 0 -> stat - afd.startOffset
                else -> return@use WrittenBack(null, null)
            }
            val tail = runCatching {
                java.io.FileInputStream(afd.fileDescriptor).use { input ->
                    val n = minOf(length, tailBytes.toLong()).toInt()
                    input.channel.position(afd.startOffset + length - n)
                    val buf = java.nio.ByteBuffer.allocate(n)
                    while (buf.hasRemaining()) if (input.channel.read(buf) < 0) break
                    buf.array().copyOf(buf.position())
                }
            }.getOrNull()
            WrittenBack(length, tail)
        }
    }.getOrNull()

    /** Keep access to [uri] across restarts, for Recent files (when the provider allows it). */
    fun keepAccess(uri: Uri) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return
        runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            .recoverCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /**
     * Give back the lasting access taken by [keepAccess] for documents that left Recent, and keep
     * the rest within [maxDocumentGrants], so document grants never push the user's folder
     * grants out of Android's per-app limit (#108). Folder (tree) grants are never released here,
     * nor one taken in the last few minutes: its document may still be opening, not yet in
     * Recent (#705). Those of [keepFirst], starred files and the Library, are the last to go.
     */
    fun releaseUnusedAccess(recent: Collection<String>, open: String?, keepFirst: Set<String> = emptySet()) {
        // the real paths of documents that left Recent are forgotten with their grants (#491)
        runCatching {
            val keep = (recent + listOfNotNull(open)).map(::sha).toSet()
            val gone = realPaths.all.keys.filter { it !in keep }
            if (gone.isNotEmpty()) realPaths.edit().apply { gone.forEach(::remove) }.apply()
        }
        val grants = runCatching { resolver.persistedUriPermissions }.getOrDefault(emptyList())
        if (grants.isEmpty()) return
        val release = documentGrantsToRelease(
            grants.map { UriGrant(it.uri.toString(), runCatching { DocumentsContract.isTreeUri(it.uri) }.getOrDefault(false), it.persistedTime) },
            recent = recent.toSet(),
            open = open,
            cap = maxDocumentGrants(Build.VERSION.SDK_INT),
            keepFirst = keepFirst,
        )
        if (release.isEmpty()) return
        for (g in grants) {
            if (g.uri.toString() !in release) continue
            val flags = (if (g.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                (if (g.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            if (flags != 0) runCatching { resolver.releasePersistableUriPermission(g.uri, flags) }
        }
    }

    /** A PDF copy of [file] under [name] that other apps may read, and its URI. */
    fun shareable(file: File, name: String = file.name): Uri = shareableAll(listOf(file to safeName(name))).first()

    /** Non-PDF exports and embedded files keep their actual extension. */
    fun shareableExport(file: File, name: String): Uri = shareableAll(listOf(file to name)).first()

    /**
     * Copies of [files] that other apps may read (a document, pictures of pages), each under its
     * own name, and their URIs. Copies handed out more than [CacheCleanup.SHARE_KEEP_MS] ago are
     * cleared first; newer ones stay, since the app that received them may still be reading (#105).
     * The temporary files of [owned] are moved there rather than copied.
     * When the copies can't be made (a full phone has no room for them), the error says so in words.
     */
    fun shareableAll(files: List<Pair<File, String>>, owned: Set<File> = emptySet()): List<Uri> {
        CacheCleanup.removeOlderThan(shareDir, System.currentTimeMillis() - CacheCleanup.SHARE_KEEP_MS, directoriesOnly = true)
        var batch: File? = null
        try {
            val dir = java.nio.file.Files.createTempDirectory(shareDir.toPath(), "batch-").toFile()
            batch = dir
            return stageSharedCopies(dir, files, owned).map { copy ->
                FileProvider.getUriForFile(context, "${context.packageName}.files", copy)
            }
        } catch (e: IOException) {
            batch?.deleteRecursively()
            val full = shareDir.usableSpace < files.sumOf { it.first.length() } + 1024 * 1024
            throw IOException(context.getString(if (full) R.string.files_error_share_no_space else R.string.files_error_share), e)
        }
    }

    /** A new file in the app's own space for a document it makes, named [name] (made unique). */
    fun newCreated(name: String): File {
        val base = safeName(name).removeSuffix(".pdf")
        var f = File(createdDir, "$base.pdf")
        var n = 1
        while (f.exists()) f = File(createdDir, "$base (${n++}).pdf")
        return f
    }

    /**
     * Save [file] into the phone's Downloads as [name] (made unique by the system if taken) and
     * return its URI; no storage permission is needed for the app's own downloads. It throws when
     * the entry can't be reserved, written or published (an update that changes no row is a
     * failure too, #787); the pending entry is removed then, so nothing half-written is left.
     */
    fun saveToDownloads(file: File, name: String, mime: String = "application/pdf"): Uri {
        val collection = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
        return publishDownload(
            reserve = {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                    put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                }
                resolver.insert(collection, values) ?: throw IOException(context.getString(R.string.files_error_save_downloads))
            },
            write = { uri ->
                resolver.openOutputStream(uri).use { out ->
                    if (out == null) throw IOException(context.getString(R.string.files_error_save_downloads))
                    file.inputStream().use { it.copyTo(out) }
                }
            },
            publish = { uri ->
                resolver.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            },
            remove = { uri -> resolver.delete(uri, null, null) },
            notPublished = { IOException(context.getString(R.string.files_error_save_downloads)) },
        )
    }

    /** A new app-owned pending row, with cooperative cancellation and no replacement path. */
    internal fun saveBatesCopy(file: File, name: String, checkpoint: () -> Unit): Uri = publishNewBatchCopy(
        reserve = {
            val values = android.content.ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException(context.getString(R.string.files_error_save_downloads))
        },
        write = { uri ->
            resolver.openOutputStream(uri, "w").use { out ->
                if (out == null) throw IOException(context.getString(R.string.files_error_save_downloads))
                file.inputStream().use { input -> SafBoundedCopy.copy(input, out, MAX_BATES_BYTES, "PDF", checkpoint) }
            }
        },
        commit = { uri ->
            val values = android.content.ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(uri, values, null, null) != 1) throw IOException(context.getString(R.string.files_error_save_downloads))
        },
        rollback = { uri ->
            if (resolver.delete(uri, null, null) != 1) throw IOException("Could not remove the incomplete new download.")
        },
        checkpoint = checkpoint,
    )

    /**
     * Write [files] into the folder tree the person picked ([tree], from OpenDocumentTree), each
     * under its name (the provider makes taken names unique). Returns how many were written; a
     * failure part-way removes the file it was writing and says which.
     */
    fun saveAllToTree(tree: Uri, files: List<Pair<File, String>>, mime: String, next: (done: Int) -> Boolean = { true }): Int {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        var saved = 0
        for ((file, name) in files) {
            // before each file: the count so far, and whether to go on (#614: Cancel keeps the files saved)
            if (!next(saved)) break
            val doc = DocumentsContract.createDocument(resolver, parent, mime, name)
                ?: throw IOException(context.getString(R.string.files_error_save_folder, name))
            try {
                resolver.openOutputStream(doc, "w").use { out ->
                    if (out == null) throw IOException(context.getString(R.string.files_error_save_folder, name))
                    file.inputStream().use { it.copyTo(out) }
                }
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver, doc) }
                throw e
            }
            saved++
        }
        return saved
    }

    /**
     * Save an image into Pictures/PdfCraft (exported pages, a scan's pages #470). No storage
     * permission is needed for the app's own pictures. The picture stays hidden from the gallery
     * until it is written whole, and an unfinished one is removed.
     */
    fun saveToPictures(file: File, name: String, mime: String): Uri {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/PdfCraft")
            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error(context.getString(R.string.files_error_save_image))
        try {
            resolver.openOutputStream(uri).use { out ->
                requireNotNull(out) { context.getString(R.string.files_error_save_image) }
                file.inputStream().use { it.copyTo(out) }
            }
            resolver.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return uri
    }

    /** Where [uri] is, as a person would say it: a folder path, or the app that provided it. */
    fun displayLocation(uri: Uri): String = when (uri.scheme) {
        ContentResolver.SCHEME_FILE -> uri.path?.substringBeforeLast('/')?.replace("/storage/emulated/0", context.getString(R.string.files_location_internal_storage)) ?: context.getString(R.string.files_location_this_device)
        else -> {
            val auth = uri.authority.orEmpty()
            when {
                auth.contains("downloads") -> context.getString(R.string.files_location_downloads)
                auth.contains("externalstorage") -> context.getString(
                    if (isExternalVolume(Uri.decode(uri.lastPathSegment ?: "").substringBefore(':', ""))) R.string.files_location_external_storage else R.string.files_location_internal_storage,
                ) + (Uri.decode(uri.lastPathSegment ?: "").substringAfter(':', "").substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "/$it" })
                auth.contains("media") -> context.getString(R.string.files_location_media)
                else -> context.packageManager.resolveContentProvider(auth, 0)?.loadLabel(context.packageManager)?.toString() ?: context.getString(R.string.files_location_another_app)
            }
        }
    }

    companion object {
        /**
         * At most this many document grants are kept, which leaves room for folders: Android 10 and
         * earlier allow an app 128 grants, Android 11 and later 512. Recent, the starred files and
         * the Library share them.
         */
        fun maxDocumentGrants(sdk: Int): Int = if (sdk >= Build.VERSION_CODES.R) 448 else 96

        /** A file name without path separators or control characters, ending in `.pdf`. */
        fun safeName(name: String): String {
            val clean = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimStart('.').ifEmpty { "Document" }
            return if (clean.lowercase().endsWith(".pdf")) clean else "$clean.pdf"
        }

        private fun sha(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    }
}
