package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.io.IOException

/**
 * A small private file that is always written whole, such as the library or the flashcards. A write
 * reaches the storage before it takes the file's place, and a second copy (`.bak`) is written after
 * it. Without the copy a file damaged on the storage read as an empty one, and the next change
 * saved that over everything. The copy holds the same as the file, so what was deleted stays gone.
 *
 * Not thread-safe: each store holds its own lock. A store reads before it writes.
 */
internal class SafeFile(private val file: File) {
    private val spare = File(file.path + ".bak")
    private val damaged = File(file.path + ".damaged")

    /** The last [read] found something, and neither the file nor its copy could be used. */
    private var lost = false

    /** What [parse] makes of the file, or of its copy when the file can't be read; null when neither can. */
    fun <T : Any> read(parse: (String) -> T): T? {
        fun from(f: File) = if (f.isFile) runCatching { parse(f.readText()) }.getOrNull() else null
        from(file)?.let { lost = false; return it }
        val kept = from(spare)
        val nowLost = kept == null && file.isFile
        if (kept != null || (nowLost && !lost)) Diag.event(DiagArea.App, "private_file_unreadable", "file" to file.name, "copy_used" to (kept != null))
        lost = nowLost
        return kept
    }

    /** Replace the file with [text]; when that fails it throws and the file stays as it was. */
    @Throws(IOException::class)
    fun write(text: String) {
        // nothing could be read: what is there is set aside, not written over
        if (lost && file.length() > 0) runCatching { file.copyTo(damaged, overwrite = true) }
        replace(file, text, sync = true)
        lost = false
        runCatching { replace(spare, text, sync = false) }
    }

    private fun replace(target: File, text: String, sync: Boolean) {
        val pending = File(target.path + ".tmp")
        try {
            pending.outputStream().use {
                it.write(text.toByteArray())
                if (sync) it.fd.sync()
            }
            if (!pending.renameTo(target)) throw IOException("could not put the new version in place")
        } finally {
            pending.delete()
        }
    }

    /** Remove the file and every copy of it (the person cleared it). */
    fun delete() {
        listOf(file, spare, damaged).forEach { it.delete() }
        lost = false
    }
}
