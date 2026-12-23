package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context

/** Saved scans with recognized text, for tests outside the scanner's package. */
object ScanTexts {
    fun save(context: Context, title: String, texts: List<String>): Long = Store(context).use { store ->
        val id = store.append(0, title, texts.indices.map { "$title-$it.jpg" })
        for ((page, text) in store.pages(id).zip(texts)) { page.ocr = text; store.edit(page) }
        id
    }
}
