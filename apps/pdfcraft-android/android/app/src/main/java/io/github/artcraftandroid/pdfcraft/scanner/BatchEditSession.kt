package io.github.artcraftandroid.pdfcraft.scanner

import android.os.Bundle
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea

/**
 * One Batch Edit pass over a document (#824). Every page's recipe is copied when the pass starts,
 * so the editor can store each page's crop as the user moves between pages, and Cancel can put
 * every page back as it was.
 */
internal class BatchEditSession private constructor(
    @JvmField val doc: Long,
    private val before: List<Store.Page>,
) {
    /** Puts every page that existed when the pass started back to its recipe from then. */
    fun restore(store: Store) {
        // one step: Undo on any page brings the whole pass back
        PageHistory.together {
            val now = store.pagesById(ids().toList())
            for (page in before) {
                // Retake put another photo in the page's place: the old crop and marks are not its own
                if (now[page.id]?.file == page.file) store.edit(page)
            }
        }
        Diag.event(DiagArea.Scan, "batch_edit_cancelled", "pages" to before.size)
    }

    /** The pages this pass edits: every page, or the ones selected in the grid. */
    fun ids(): LongArray = LongArray(before.size) { before[it].id }

    fun finished(screen: String) {
        Diag.event(DiagArea.Scan, "batch_edit_done", "pages" to before.size, "screen" to screen)
    }

    fun save(): Bundle = Bundle().apply {
        putLong("doc", doc)
        putLongArray("id", LongArray(before.size) { before[it].id })
        putIntArray("turns", IntArray(before.size) { before[it].turns })
        putIntArray("filter", IntArray(before.size) { before[it].filter })
        putIntArray("brightness", IntArray(before.size) { before[it].brightness })
        putIntArray("contrast", IntArray(before.size) { before[it].contrast })
        putIntArray("sharpness", IntArray(before.size) { before[it].sharpness })
        putIntArray("lookOptions", IntArray(before.size) { before[it].lookOptions })
        putBooleanArray("curvedCrop", BooleanArray(before.size) { before[it].curvedCrop })
        putBooleanArray("batchRender", BooleanArray(before.size) { before[it].batchRender })
        putStringArray("file", Array(before.size) { before[it].file })
        putStringArray("corners", Array(before.size) { before[it].corners })
        putStringArray("ocr", Array(before.size) { before[it].ocr })
        putStringArray("ocrLayout", Array(before.size) { before[it].ocrLayout })
        putStringArray("ink", Array(before.size) { before[it].ink })
    }

    companion object {
        @JvmStatic
        fun start(store: Store, doc: Long): BatchEditSession = start(store, doc, null)

        /** Batch Edit on just the pages selected in the grid when [only] is given. */
        @JvmStatic
        fun start(store: Store, doc: Long, only: Set<Long>?): BatchEditSession {
            val pages = store.pages(doc).filter { only == null || it.id in only }.map(::copy)
            Diag.event(DiagArea.Scan, "batch_edit_started", "pages" to pages.size, "screen" to "crop")
            return BatchEditSession(doc, pages)
        }

        @JvmStatic
        fun filterApplied(filter: Int, pages: Int) {
            Diag.event(DiagArea.Scan, "batch_filter_applied", "filter" to filter, "pages" to pages)
        }

        @JvmStatic
        fun from(state: Bundle?): BatchEditSession? {
            if (state == null) return null
            val ids = state.getLongArray("id") ?: return null
            val turns = state.getIntArray("turns") ?: return null
            val filter = state.getIntArray("filter") ?: return null
            val brightness = state.getIntArray("brightness") ?: return null
            val contrast = state.getIntArray("contrast") ?: return null
            val sharpness = state.getIntArray("sharpness") ?: return null
            val options = state.getIntArray("lookOptions") ?: return null
            val curved = state.getBooleanArray("curvedCrop") ?: return null
            val batch = state.getBooleanArray("batchRender") ?: return null
            val file = state.getStringArray("file") ?: return null
            val corners = state.getStringArray("corners") ?: return null
            val ocr = state.getStringArray("ocr") ?: return null
            val layout = state.getStringArray("ocrLayout") ?: return null
            val ink = state.getStringArray("ink") ?: return null
            val sizes = listOf(turns.size, filter.size, brightness.size, contrast.size, sharpness.size, options.size,
                curved.size, batch.size, file.size, corners.size, ocr.size, layout.size, ink.size)
            if (sizes.any { it != ids.size }) return null
            val pages = ids.indices.map { i ->
                Store.Page().apply {
                    id = ids[i]
                    doc = state.getLong("doc")
                    this.file = file[i]
                    this.turns = turns[i]
                    this.filter = filter[i]
                    this.brightness = brightness[i]
                    this.contrast = contrast[i]
                    this.sharpness = sharpness[i]
                    lookOptions = options[i]
                    curvedCrop = curved[i]
                    batchRender = batch[i]
                    this.corners = corners[i]
                    this.ocr = ocr[i]
                    ocrLayout = layout[i]
                    this.ink = ink[i]
                }
            }
            return BatchEditSession(state.getLong("doc"), pages)
        }

        private fun copy(p: Store.Page) = Store.Page().also { c ->
            c.id = p.id
            c.doc = p.doc
            c.ord = p.ord
            c.file = p.file
            c.turns = p.turns
            c.filter = p.filter
            c.brightness = p.brightness
            c.contrast = p.contrast
            c.sharpness = p.sharpness
            c.lookOptions = p.lookOptions
            c.curvedCrop = p.curvedCrop
            c.batchRender = p.batchRender
            c.corners = p.corners
            c.ocr = p.ocr
            c.ocrLayout = p.ocrLayout
            c.ink = p.ink
            c.galleryPending = p.galleryPending
        }
    }
}
