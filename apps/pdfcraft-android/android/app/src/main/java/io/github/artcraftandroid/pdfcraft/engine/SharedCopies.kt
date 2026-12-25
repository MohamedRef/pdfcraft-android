package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.io.IOException

private val invalidShareChars = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

/** Use the same name when checking an embedded attachment's type and when handing it out. */
internal fun String.cleanShareName(): String {
    val name = replace(invalidShareChars, "_").trim()
    return if (name.all { it == '.' }) "" else name
}

/** Keep the extension and the counter inside Android's 255-byte filename limit. */
private fun shareName(stem: String, tail: String): String {
    val data = stem.toByteArray()
    var end = 255 - tail.toByteArray().size
    if (data.size <= end) return stem + tail
    // If the cut lands on a UTF-8 continuation byte, back up to the start of that character.
    while ((data[end].toInt() and 0xc0) == 0x80) end--
    return data.decodeToString(endIndex = end) + tail
}

/**
 * Each URI must keep pointing at its own bytes, even if two providers supply the same
 * display name or different names become identical after replacing separators.
 * A file of [owned], a temporary copy nobody else reads, is moved instead of copied again (#1246).
 * The caller owns [dir], a fresh directory per share, and cleans up incomplete batches.
 */
internal fun stageSharedCopies(dir: File, files: List<Pair<File, String>>, owned: Set<File> = emptySet()): List<File> {
    val used = mutableSetOf<String>()
    val next = mutableMapOf<String, Int>()
    return files.map { (file, requested) ->
        if (!file.isFile) throw IOException("Cannot share a missing file or directory")
        val name = requested.cleanShareName().ifBlank { file.name.cleanShareName().ifBlank { "Document" } }
        val dot = name.lastIndexOf('.')
        val extension = if (dot > 0 && name.length - dot in 2..32) name.substring(dot) else ""
        val stem = name.removeSuffix(extension)
        val key = name.lowercase()
        var n = next[key] ?: 1
        var candidate: String
        do {
            val suffix = if (n == 1) "" else " ($n)"
            candidate = shareName(stem, suffix + extension)
            n++
        } while (!used.add(candidate.lowercase()))
        next[key] = n
        val copy = File(dir, candidate)
        if (file in owned && file.renameTo(copy)) copy else file.copyTo(copy)
    }
}
