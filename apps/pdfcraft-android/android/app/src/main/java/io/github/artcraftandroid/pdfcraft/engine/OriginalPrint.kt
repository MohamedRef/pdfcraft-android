package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest

/**
 * What an original held when PdfCraft last read or wrote it (#1319): its [length] and a digest of
 * [sample] windows over it ([appendCheckOffsets]). A save that would write the whole file over
 * the original compares it first, so another app's changes are never written over unseen. Dates
 * are left out: providers change them on their own.
 */
internal data class OriginalPrint(val length: Long, val sample: String) {
    companion object {
        const val FILE = ".original-print"

        /** Of the [length] bytes from [start] in [channel]; null when it can't be read at any place (a pipe). */
        fun of(channel: FileChannel, start: Long = 0, length: Long = channel.size() - start): OriginalPrint? {
            if (length <= 0) return null
            val digest = MessageDigest.getInstance("SHA-256")
            val window = WRITE_BACK_TAIL_BYTES.toLong()
            for (at in appendCheckOffsets(length, window)) {
                val buf = ByteBuffer.allocate(minOf(window, length - at).toInt())
                while (buf.hasRemaining()) if (channel.read(buf, start + at + buf.position()) < 0) return null
                digest.update(buf.array())
            }
            return OriginalPrint(length, digest.digest().joinToString("") { "%02x".format(it) })
        }

        /** The one kept beside a working copy that owes its changes to the original, if any. */
        fun read(dir: File): OriginalPrint? = runCatching {
            val p = File(dir, FILE).readText().trim().split(' ')
            if (p.size != 3 || p[0] != "v1") null else OriginalPrint(p[1].toLong(), p[2])
        }.getOrNull()

        fun write(dir: File, print: OriginalPrint) {
            val tmp = File(dir, "$FILE.part")
            tmp.writeText("v1 ${print.length} ${print.sample}\n")
            if (!tmp.renameTo(File(dir, FILE))) {
                tmp.delete()
                throw IOException("Cannot record the original's state")
            }
        }

        fun clear(dir: File) {
            File(dir, FILE).delete()
        }
    }
}

/** Whether the original is known to have changed: what it held and what it holds [now] are both known and differ. */
internal fun originalChanged(expected: OriginalPrint?, now: OriginalPrint?): Boolean =
    expected != null && now != null && expected != now

/** The original holds another app's changes (#1319): PdfCraft's stay in its working copy, and nothing was written. */
internal class ChangedElsewhereException(message: String) : IOException(message)
