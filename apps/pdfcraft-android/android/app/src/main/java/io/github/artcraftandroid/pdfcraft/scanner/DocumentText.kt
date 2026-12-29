package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.net.Uri
import io.github.artcraftandroid.pdfcraft.core.PageReader
import io.github.artcraftandroid.pdfcraft.core.ReadWord
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea

/**
 * The scanner's Tesseract for Recognize text on an open document. The engine's own reader knows
 * only unaccented Latin letters and turns Arabic into them; this one reads Arabic, and any
 * language model added here or in the scanner.
 */
internal class DocumentText(context: Context) : PageReader {
    private val context = context.applicationContext

    override fun languages(): List<String> = OfflineOcr.languages(context).toList()

    override fun read(gray: ByteArray, width: UInt, height: UInt, language: String): List<ReadWord>? = synchronized(LOCK) {
        val started = System.nanoTime()
        var error: Throwable? = null
        val runs = try {
            // kept open between pages: loading a model takes longer than reading a short page
            val reader = reader?.takeIf { it.language == language } ?: run {
                close()
                OfflineOcr(context, language).also { reader = it }
            }
            ScanTextLayer.runs(reader.read(gray, width.toInt(), height.toInt()).toString())
        } catch (e: Exception) {
            error = e
            null
        } catch (e: OutOfMemoryError) {
            error = e
            null
        }
        if (error != null) close()
        Diag.event(
            DiagArea.Edit, "page_text_read", "language" to language, "width" to width.toInt(), "height" to height.toInt(),
            "words" to (runs?.size ?: 0), "ms" to (System.nanoTime() - started) / 1_000_000, "error" to (error?.javaClass?.simpleName ?: "none"),
        )
        runs?.map {
            ReadWord(it.text, it.left * width.toFloat(), it.top * height.toFloat(), it.right * width.toFloat(), it.bottom * height.toFloat(), it.confidence, it.line.toUInt())
        }
    }

    companion object {
        private val LOCK = Any()
        private var reader: OfflineOcr? = null

        /** Let the model go once a run is over. Blocking while a page is being read. */
        fun close() = synchronized(LOCK) {
            reader?.close()
            reader = null
        }

        /** The languages Tesseract can read here (code, name), Arabic with English first. */
        fun languages(context: Context): List<Pair<String, String>> = OfflineOcr.languages(context).map { it to OfflineOcr.label(context, it) }

        /** Add the model in [uri] (a `.traineddata` file) and return its code. Blocking. */
        fun install(context: Context, uri: Uri): String = OfflineOcr.install(context, uri)
    }
}
