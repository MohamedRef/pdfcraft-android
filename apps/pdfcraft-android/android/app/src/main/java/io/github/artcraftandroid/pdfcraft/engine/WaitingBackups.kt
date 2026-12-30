package io.github.artcraftandroid.pdfcraft.engine

import java.io.File

/** A saved version waiting to be copied to the backup folder: of the document kept under [base], saved at [time]. */
internal data class WaitingBackup(val base: String, val time: Long, val pdf: File, val xfdf: File?) {
    fun delete() {
        // the note goes first: without it the rest is only a leftover
        WaitingBackups.note(pdf).delete()
        pdf.delete()
        xfdf?.delete()
    }
}

/**
 * The versions in [dir] still to be copied out (#1323). Each has a note naming its document,
 * written once its files are whole, so a version the app was closed on is copied at the next start.
 */
internal object WaitingBackups {
    fun note(pdf: File): File = File(pdf.parentFile, pdf.nameWithoutExtension + ".base")

    /** [backup]'s files are whole: from now on it is found again after a restart. */
    fun keep(backup: WaitingBackup) = note(backup.pdf).writeText(backup.base)

    /**
     * The newest version waiting for each document. Older ones, and files no version claims that
     * were last written before [staleBefore] (a copy the app was closed on), are deleted.
     */
    fun load(dir: File, staleBefore: Long): List<WaitingBackup> {
        val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
        val found = files.filter { it.extension == "base" }.mapNotNull { note ->
            val stem = note.nameWithoutExtension
            val pdf = File(dir, "$stem.pdf").takeIf { it.isFile } ?: return@mapNotNull null
            val base = runCatching { note.readText() }.getOrNull()?.ifBlank { null } ?: return@mapNotNull null
            val time = stem.substringBefore('-').toLongOrNull() ?: return@mapNotNull null
            WaitingBackup(base, time, pdf, File(dir, "$stem.xfdf").takeIf { it.isFile })
        }
        val newest = found.groupBy { it.base }.map { (_, versions) -> versions.maxBy { it.time } }
        (found - newest.toSet()).forEach { it.delete() }
        val kept = newest.flatMapTo(HashSet()) { listOfNotNull(it.pdf, it.xfdf, note(it.pdf)) }
        files.filter { it !in kept && it.lastModified() < staleBefore }.forEach { it.delete() }
        return newest
    }
}
