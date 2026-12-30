package io.github.artcraftandroid.pdfcraft.engine

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ExifInterface
import java.io.File
import kotlin.math.sqrt

/** Pictures the phone can read and the engine can't (HEIC, HEIF, AVIF, WebP), made into ones it can (#1277). */
internal object Pictures {
    /** The most pixels a converted picture keeps: a 24-megapixel photo whole, a larger one scaled down. */
    private const val MAX_PIXELS = 24_000_000L

    /** Decode [source] turned the way it was taken, at most [maxPixels] in all. */
    fun decode(source: ImageDecoder.Source, maxPixels: Long = MAX_PIXELS): Bitmap =
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
            val (w, h) = fitted(info.size.width, info.size.height, maxPixels)
            if (w != info.size.width || h != info.size.height) decoder.setTargetSize(w, h)
        }

    /** [w] by [h] scaled down to at most [maxPixels], keeping its shape. */
    fun fitted(w: Int, h: Int, maxPixels: Long): Pair<Int, Int> {
        val pixels = w.toLong() * h
        if (pixels <= maxPixels) return w to h
        val scale = sqrt(maxPixels.toDouble() / pixels)
        return (w * scale).toInt().coerceAtLeast(1) to (h * scale).toInt().coerceAtLeast(1)
    }

    /** The width and height [file] is shown at: turned as the camera says, which is how the engine draws it. Null: no picture. */
    fun shownSize(file: File): Pair<Int, Int>? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val turn = runCatching { ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)
        return if (liesDown(turn)) bounds.outHeight to bounds.outWidth else bounds.outWidth to bounds.outHeight
    }

    /** Whether EXIF orientation [turn] is a quarter turn, which swaps width and height. */
    fun liesDown(turn: Int): Boolean = turn in 5..8

    /** Whether a file starting with [head] is a picture the engine refuses: WebP, or an ISO media picture (HEIC, HEIF, AVIF). */
    fun needsConverting(head: ByteArray): Boolean {
        fun word(at: Int) = if (head.size >= at + 4) String(head, at, 4, Charsets.ISO_8859_1) else ""
        if (word(0) == "RIFF" && word(8) == "WEBP") return true
        if (word(4) != "ftyp") return false
        // the brand itself, or one of those it says it goes with
        val length = head.take(4).fold(0L) { n, b -> n * 256 + (b.toInt() and 0xFF) }.coerceAtMost(head.size.toLong()).toInt()
        val brands = listOf(word(8)) + (16..length - 4 step 4).map { word(it) }
        return brands.any { it in ISO_PICTURES }
    }

    private val ISO_PICTURES = setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1", "avif", "avis")

    /**
     * [file] as a picture the engine reads: itself when it already is one (or no picture at all),
     * else a JPEG, or a PNG when it is see-through, beside it. The converted original is deleted.
     */
    fun forEngine(file: File): File {
        val head = file.inputStream().use { input -> ByteArray(64).let { it.copyOf(input.read(it).coerceAtLeast(0)) } }
        if (!needsConverting(head)) return file
        val bitmap = decode(ImageDecoder.createSource(file))
        try {
            val png = bitmap.hasAlpha()
            val out = File(file.parentFile, "${file.nameWithoutExtension}.${if (png) "png" else "jpg"}")
            // a WebP saved under a .jpg name is written over only once it is whole
            val part = File(file.parentFile, "${file.name}.part")
            part.outputStream().use {
                check(bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it)) { "picture not written" }
            }
            file.delete()
            check(part.renameTo(out)) { "picture not renamed" }
            return out
        } finally {
            bitmap.recycle()
        }
    }
}
