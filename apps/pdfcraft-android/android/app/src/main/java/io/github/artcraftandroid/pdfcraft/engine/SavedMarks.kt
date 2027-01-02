package io.github.artcraftandroid.pdfcraft.engine

import java.io.File
import java.io.IOException

/**
 * A drawing or stamp picture kept for every file: a drawing is its comments' XFDF with a [picture]
 * of it, a stamp is its picture alone. [width] by [height] is its size on a page, in points.
 */
class SavedMark(val id: Long, val drawing: Boolean, val width: Float, val height: Float, val file: File, val picture: File) {
    override fun equals(other: Any?) = other is SavedMark && other.id == id
    override fun hashCode() = id.hashCode()
}

/**
 * The saved drawings and stamps, in the app's private files. Everything a mark needs is in its
 * file's name (`d-<id>-<w>x<h>.xfdf`, `p-<id>-<w>x<h>.png`; sizes in tenths of a point), so there
 * is no list that could be lost or disagree with the files.
 */
class SavedMarkStore(dir: File) {
    private val root = File(dir, "saved-marks")
    private val removed = File(root, "removed")

    /** The saved marks, newest first. */
    fun list(): List<SavedMark> = root.listFiles().orEmpty().mapNotNull(::read).sortedByDescending { it.id }

    private fun read(f: File): SavedMark? {
        val m = NAME.matchEntire(f.name) ?: return null
        val drawing = m.groupValues[1] == "d"
        if (drawing != (m.groupValues[5] == "xfdf")) return null
        val picture = if (drawing) pictureOf(f) else f
        val (w, h) = m.groupValues[3].toFloatOrNull() to m.groupValues[4].toFloatOrNull()
        if (w == null || h == null || w <= 0f || h <= 0f) return null
        return SavedMark(m.groupValues[2].toLongOrNull() ?: return null, drawing, w / 10f, h / 10f, f, picture)
    }

    private fun pictureOf(f: File) = File(f.parentFile, f.nameWithoutExtension + ".preview")

    /** Keep a drawing: its [xfdf] and a PNG [preview] of it. */
    fun addDrawing(xfdf: String, preview: ByteArray, width: Float, height: Float): SavedMark {
        val f = newFile("d", width, height, "xfdf")
        // the picture first: a drawing listed is then always whole
        write(pictureOf(f), preview)
        try {
            write(f, xfdf.toByteArray(Charsets.UTF_8))
        } catch (e: IOException) {
            pictureOf(f).delete()
            throw e
        }
        return checkNotNull(read(f))
    }

    /** Keep a stamp picture ([png]), placed [width] by [height] points. */
    fun addPicture(png: ByteArray, width: Float, height: Float): SavedMark =
        newFile("p", width, height, "png").let { write(it, png); checkNotNull(read(it)) }

    private fun newFile(kind: String, width: Float, height: Float, ext: String): File {
        if (!root.isDirectory && !root.mkdirs()) throw IOException("Cannot make the saved marks folder")
        val id = maxOf(System.currentTimeMillis(), (list().firstOrNull()?.id ?: 0L) + 1)
        fun tenths(v: Float) = Math.round(v * 10f).coerceAtLeast(1)
        return File(root, "$kind-$id-${tenths(width)}x${tenths(height)}.$ext")
    }

    private fun write(f: File, bytes: ByteArray) {
        val part = File(f.parentFile, f.name + ".part")
        try {
            part.writeBytes(bytes)
            if (!part.renameTo(f)) throw IOException("Cannot keep ${f.extension}")
        } finally {
            part.delete()
        }
    }

    /** Take [marks] out of the list. [restore] puts them back, until the next removal. */
    fun remove(marks: List<SavedMark>) {
        removed.deleteRecursively()
        removed.mkdirs()
        for (m in marks) for (f in setOf(m.file, m.picture)) if (!f.renameTo(File(removed, f.name))) f.delete()
    }

    fun restore() {
        // a drawing's picture before the drawing itself, as when it was added
        removed.listFiles().orEmpty().sortedBy { it.extension == "xfdf" }.forEach { it.renameTo(File(root, it.name)) }
    }

    /** Deleted marks are gone for good: their Undo ended with the last run of the app. */
    fun forgetRemoved() { removed.deleteRecursively() }

    private companion object {
        val NAME = Regex("""([dp])-(\d{1,18})-(\d{1,7})x(\d{1,7})\.(xfdf|png)""")
    }
}
