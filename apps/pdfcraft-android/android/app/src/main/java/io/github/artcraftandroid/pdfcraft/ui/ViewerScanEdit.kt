package io.github.artcraftandroid.pdfcraft.ui

import android.content.Intent
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.viewModelScope
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.plural
import io.github.artcraftandroid.pdfcraft.text
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.artcraftandroid.pdfcraft.scanner.ScanActivity
import io.github.artcraftandroid.pdfcraft.scanner.ScanArchive

/** The custom document property (/Info) naming the scan a PDF was made from. */
internal const val SCAN_LINK_KEY = ScanArchive.LINK_KEY

/** A PDF that names a scanner draft ([ScanArchive.LINK_PATTERN]), or one saved by the earlier scanner (`scan-<millis>-<n>`). */
private val SCAN_LINK = Regex("${ScanArchive.LINK_PATTERN}|scan-[0-9]{1,19}-[0-9]{1,9}")

/** The scan [custom] (a PDF's custom properties, name to value) names; null for a PDF that is not one. */
internal fun scanLinkId(custom: List<Pair<String, String>>): String? =
    custom.firstOrNull { it.first == SCAN_LINK_KEY }?.second?.trim()?.takeIf { SCAN_LINK.matches(it) }

/** Share of a page one picture must cover for the page to be edited as a scan. */
internal const val SCAN_PICTURE_COVER = 0.9f

/**
 * Whether a page whose pictures' boxes are [rects] (points: x0, y0, x1, y1) is one picture covering
 * the page ([width] × [height] points): exactly one picture, over at least [SCAN_PICTURE_COVER] of
 * the page's area (the part inside the page).
 */
internal fun scanPictureCovers(rects: List<FloatArray>, width: Float, height: Float): Boolean {
    if (rects.size != 1 || width <= 0f || height <= 0f) return false
    val r = rects[0]
    if (r.size < 4) return false
    val w = (minOf(maxOf(r[0], r[2]), width) - maxOf(minOf(r[0], r[2]), 0f)).coerceAtLeast(0f)
    val h = (minOf(maxOf(r[1], r[3]), height) - maxOf(minOf(r[1], r[3]), 0f)).coerceAtLeast(0f)
    return w * h >= SCAN_PICTURE_COVER * width * height
}

/** One step that puts a scan's [made] pages back into a PDF over [replaced] (1-based, in order). */
internal sealed class ScanPutStep {
    data class Replace(val pages: List<Int>, val from: List<Int>) : ScanPutStep()
    data class Insert(val at: Int, val from: List<Int>) : ScanPutStep()
    data class Delete(val pages: List<Int>) : ScanPutStep()
}

/**
 * The engine calls that make the PDF's pages [replaced] (consecutive, 1-based) the [made] pages of the
 * scan, in order: as many as both have are replaced (keeping their links and comments), the rest of
 * the scan's pages go in after them, or the PDF's extra pages go.
 */
internal fun scanPutSteps(replaced: IntRange, made: Int): List<ScanPutStep> {
    if (replaced.isEmpty() || made < 1) return emptyList()
    val count = replaced.last - replaced.first + 1
    val shared = minOf(count, made)
    return buildList {
        add(ScanPutStep.Replace((replaced.first until replaced.first + shared).toList(), (1..shared).toList()))
        if (made > count) add(ScanPutStep.Insert(replaced.last + 1, (count + 1..made).toList()))
        if (count > made) add(ScanPutStep.Delete((replaced.first + made..replaced.last).toList()))
    }
}

/**
 * Whether a scanner draft of [draftPages] pages may go back over all [pdfPages] pages of the PDF
 * it names (#973): only while they have as many pages, so no page the reader added in the viewer
 * is replaced or deleted. A draft that is gone (0 pages) never does.
 */
internal fun draftWholePdf(draftPages: Int, pdfPages: Int): Boolean = draftPages > 0 && draftPages == pdfPages

/**
 * Edit as scan from the viewer (#513, #877), in the scanner. A tap on a page of a PDF the scanner
 * made shows the page alone with Edit. Edit reopens the scanner's draft the PDF names, when it is
 * still kept and has as many pages as the PDF ([draftWholePdf], #973), and Done puts its pages
 * back over the PDF's pages. Otherwise, and from a picture's
 * Edit as scan, the page's picture opens in the scanner and Done puts the result over that page.
 * Testing option `editFromViewer`.
 */
internal class ViewerScanEdit(private val vm: AppViewModel) {
    /** The page shown alone after a tap in the viewer (0-based), and its document. */
    var shown by mutableStateOf<Pair<OpenDocument, Int>?>(null)

    /** The PDF the scanner was opened from, and its pages the scanner's PDF goes over (1-based). */
    private class Pending(val doc: OpenDocument, val pages: IntRange, val source: String)

    private var pending: Pending? = null

    private val on: Boolean get() = vm.scanLab.options.editFromViewer

    /** Read which scan [doc] names, once its information is read. */
    suspend fun load(doc: OpenDocument) {
        if (!on || doc.info.preparing) return
        val eng = vm.engine ?: return
        val props = runCatching { eng.command { fileProperties(doc.id) } }.getOrNull() ?: return
        doc.scanLink = scanLinkId(props.customMetadata.map { it.name to it.value })
        // a scan the app made fits each page to the width in the continuous view (#524)
        doc.viewer.markMadeScan(doc.scanLink != null)
    }

    /** A tap on [page] (0-based) of [doc] with no tool out: true when it showed the page alone. */
    fun tapPage(doc: OpenDocument, page: Int): Boolean {
        if (!on || doc.scanLink == null) return false
        shown = doc to page
        return true
    }

    /** Edit on the page shown alone: the scanner's draft when it is kept, else the page's picture. */
    fun edit(doc: OpenDocument, page: Int) {
        vm.viewModelScope.launch {
            val app = vm.getApplication<android.app.Application>()
            // a PDF saved on another phone or tablet, or before this app's data was cleared, names a
            // draft id that is another scan here (or none): only its picture is edited then
            val named = ScanArchive.linkedDraft(doc.scanLink)
            val draft = if (named > 0) withContext(Dispatchers.IO) { runCatching { ScanArchive.ownDraft(app, doc.scanLink) }.getOrDefault(0L) } else 0L
            if (named > 0 && draft == 0L) {
                Diag.event(DiagArea.Scan, "viewer_edit_draft_skipped", "why" to "other_install", "index" to page + 1, "pages" to doc.pageCount)
            }
            val draftPages = if (draft > 0) withContext(Dispatchers.IO) { runCatching { ScanArchive.pageCount(app, draft) }.getOrDefault(0) } else 0
            shown = null
            // The draft's pages go back over all of the PDF's, page for page. A PDF whose pages
            // no longer match the draft (pages added or removed in the viewer since the scan was
            // saved) would lose pages that never came from the scan (#973): only this page's
            // picture is edited then.
            val matches = draftWholePdf(draftPages, doc.pageCount)
            if (draftPages > 0 && !matches) {
                Diag.event(DiagArea.Scan, "viewer_edit_draft_skipped", "why" to "pages_differ", "index" to page + 1,
                    "draft_pages" to draftPages, "pages" to doc.pageCount)
            }
            if (matches) {
                Diag.event(DiagArea.Scan, "viewer_edit_scan", "index" to page + 1, "source" to "draft", "pages" to doc.pageCount)
                pending = Pending(doc, 1..doc.pageCount, "draft")
                vm.insertScanAt = null
                vm.intents.trySend(
                    Intent(app, ScanActivity::class.java)
                        .setAction(ScanActivity.ACTION_EDIT_DRAFT)
                        .putExtra(ScanActivity.EXTRA_DOCUMENT_ID, draft)
                        .putExtra(ScanActivity.EXTRA_INSERT, true),
                )
                return@launch
            }
            // the photos are gone only when the draft is; a kept draft that no longer matches says the page isn't a picture
            if (!editPictureNow(doc, page)) vm.tell(text(if (draftPages > 0) R.string.scan_edit_not_a_picture else R.string.scan_edit_gone))
        }
    }

    /** Edit as scan on a page's picture (the viewer's picture menu). */
    fun editPicture(doc: OpenDocument, page: Int) {
        vm.viewModelScope.launch {
            if (!on) return@launch
            if (!editPictureNow(doc, page)) vm.tell(text(R.string.scan_edit_not_a_picture))
        }
    }

    /** Open [page]'s picture in the scanner; false when the page is not one picture covering it or it can't be read. */
    private suspend fun editPictureNow(doc: OpenDocument, page: Int): Boolean {
        val eng = vm.engine ?: return false
        val info = doc.info.pages.getOrNull(page) ?: return false
        val images = runCatching { eng.tool("page_images", mapOf("doc" to doc.id, "page" to page + 1)) }.getOrNull()?.optJSONArray("images")
        val rects = (0 until (images?.length() ?: 0)).mapNotNull { i ->
            val o = images?.optJSONObject(i) ?: return@mapNotNull null
            val r = (o.optJSONArray("visible_rect") ?: o.optJSONArray("rect")) ?: return@mapNotNull null
            FloatArray(4) { k -> r.optDouble(k).toFloat() }
        }
        // a page turned a quarter is as wide as it is tall turned: the area is the same either way
        if (!scanPictureCovers(rects, info.width, info.height) && !scanPictureCovers(rects, info.height, info.width)) {
            Diag.event(DiagArea.Scan, "viewer_edit_refused", "why" to "not_a_picture", "index" to page + 1, "pictures" to rects.size)
            return false
        }
        val number = images?.optJSONObject(0)?.optInt("image", 1) ?: 1
        val app = vm.getApplication<android.app.Application>()
        // the FileProvider's camera folder, which the scanner reads shared pictures from
        val work = File(app.cacheDir, "camera").apply { mkdirs() }
        val base = File(work, "scan-${System.nanoTime()}")
        val photo = runCatching { File(eng.tool("image_save", mapOf("doc" to doc.id, "page" to page + 1, "image" to number, "path" to base.absolutePath)).getString("path")) }
            .onFailure { Diag.failure(DiagArea.Scan, "viewer_edit_picture", it) }.getOrNull()
        if (photo == null || !photo.isFile) return false
        val uri = runCatching { FileProvider.getUriForFile(app, app.packageName + ".files", photo) }
            .onFailure { Diag.failure(DiagArea.Scan, "viewer_edit_picture", it) }.getOrNull() ?: return false
        shown = null
        pending = Pending(doc, page + 1..page + 1, "picture")
        vm.insertScanAt = null
        Diag.event(DiagArea.Scan, "viewer_edit_scan", "index" to page + 1, "source" to "picture", "pages" to 1)
        vm.intents.trySend(
            Intent(app, ScanActivity::class.java)
                .setAction(Intent.ACTION_SEND)
                .setType("image/*")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(ScanActivity.EXTRA_INSERT, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
        // it starts from the picture in the PDF, not the photo the camera took
        vm.tell(text(R.string.scan_edit_from_picture))
        return true
    }

    /** The scanner closed: true when it was opened from here, so its PDF went back over the pages. */
    fun closed(uri: Uri?): Boolean {
        val p = pending ?: return false
        pending = null
        if (uri == null) return true
        if (vm.document !== p.doc && vm.tabs.tabs.none { it.doc === p.doc }) {
            // the PDF was closed meanwhile: the scan opens as a PDF of its own
            Diag.event(DiagArea.Scan, "scan_replace_failed", "reason" to "closed")
            vm.open(uri)
            vm.tell(text(R.string.scan_edit_closed))
            return true
        }
        vm.viewModelScope.launch { putBack(p, uri) }
        return true
    }

    private suspend fun putBack(p: Pending, uri: Uri) {
        val eng = vm.engine ?: return
        val doc = p.doc
        val started = SystemClock.elapsedRealtime()
        val file = try {
            withContext(Dispatchers.IO) { vm.copyIn(uri) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            vm.fail(text(R.string.msg_that_file_unreadable))
            return
        }
        try {
            val made = withContext(Dispatchers.IO) {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } }
            }
            // the pages may have changed since the scan was opened: never past the PDF's end
            val last = minOf(p.pages.last, doc.pageCount)
            val steps = scanPutSteps(p.pages.first..last, made)
            if (steps.isEmpty()) return
            val pagesBefore = doc.pageCount
            var applied = 0
            try {
                for (step in steps) {
                    val args = when (step) {
                        is ScanPutStep.Replace -> "page_replace" to mapOf("doc" to doc.id, "pages" to step.pages, "path" to file.absolutePath, "from_pages" to step.from)
                        is ScanPutStep.Insert -> "page_insert_file" to mapOf("doc" to doc.id, "path" to file.absolutePath, "at" to step.at, "pages" to step.from)
                        is ScanPutStep.Delete -> "page_delete" to mapOf("doc" to doc.id, "pages" to step.pages)
                    }
                    eng.tool(args.first, args.second)
                    applied++
                }
            } catch (e: Exception) {
                // undo what went in, as Undo in the viewer does, so the PDF has the pages it had
                repeat(applied) {
                    doc.inkJournal?.documentStepped()
                    runCatching { eng.tool("edit_undo", mapOf("doc" to doc.id)) }
                }
                Diag.failure(DiagArea.Scan, "scan_replace", e)
                runCatching { vm.refresh(doc) }
                vm.fail(text(R.string.scan_edit_partial))
                return
            }
            vm.refresh(doc)
            // into the file it came from; one that can't be written says so and offers Save a copy (#491)
            val written = vm.save(doc, trigger = "scan_replace")
            Diag.event(DiagArea.Scan, "scan_replace", "source" to p.source, "pages_before" to pagesBefore, "pages_after" to doc.pageCount,
                "made" to made, "written" to written, "ms" to SystemClock.elapsedRealtime() - started)
            if (written) vm.tell(plural(R.plurals.scan_edit_replaced, made, made))
            doc.viewer.goToPage(p.pages.first - 1)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.failure(DiagArea.Scan, "scan_replace", e)
            vm.fail(text(R.string.msg_that_file_unreadable))
        } finally {
            vm.dropPicked(listOf(file))
        }
    }
}
