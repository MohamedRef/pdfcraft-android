package io.github.artcraftandroid.pdfcraft.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import io.github.artcraftandroid.pdfcraft.ui.viewer.ExportKind
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageExport
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.plural
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.engine.userMessage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.artcraftandroid.pdfcraft.engine.review
import android.content.Intent
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import io.github.artcraftandroid.pdfcraft.core.MobileException
import io.github.artcraftandroid.pdfcraft.engine.DocumentFiles
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.engine.EmbeddedBookmarkJson
import io.github.artcraftandroid.pdfcraft.engine.SafBoundedCopy
import io.github.artcraftandroid.pdfcraft.engine.withTemporaryBookmarkSource
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable

class ToolsController internal constructor(private val vm: AppViewModel) {
    private val app: Application get() = vm.getApplication()

    // ---- Tool screens (Compress, Combine, Protect, Create, Crop, Recognize text, Scan, Redact, Organize) ----

    /** The full-screen tool over the app, if one is open. */
    var toolScreen by mutableStateOf<ToolScreen?>(null)

    /** The Pages screen is organizing (not just showing thumbnails). */
    var organizing by mutableStateOf(false)

    fun openCompress(doc: OpenDocument) { toolScreen = ToolScreen.Compress(doc) }
    fun openCombine(doc: OpenDocument?) {
        // like the reference, the open document is the first file
        if (doc != null && vm.combineFiles.isEmpty()) {
            val uri = doc.source ?: Uri.fromFile(doc.file)
            vm.combineFiles.add(PickedFile(uri, doc.name, doc.info.fileSize.toLong()))
        }
        toolScreen = ToolScreen.Combine(doc)
    }
    fun openProtect(doc: OpenDocument) { toolScreen = ToolScreen.Protect(doc) }
    /** Create PDF starts on its own page of sources (photos, files, a scan), as the reference's. */
    fun openCreate() { toolScreen = ToolScreen.Create }
    fun openCrop(doc: OpenDocument) { toolScreen = ToolScreen.Crop(doc) }

    // ---- Tool screens, continued --------------------------------------------------------------
    /** Recognize text: its options, review and batch state (#166). */
    val ocr = io.github.artcraftandroid.pdfcraft.ui.viewer.OcrState()

    /** Undo [steps] edits of [doc] in a row (a recognition made page by page), then redraw. */
    internal fun undoSteps(doc: OpenDocument, steps: Int) {
        val eng = vm.engine ?: return
        vm.viewModelScope.launch {
            try {
                repeat(steps) { if (vm.document === doc && doc.info.undo != null) { eng.tool("edit_undo", mapOf("doc" to doc.id)); vm.refresh(doc) } }
            } catch (e: MobileException) {
                vm.fail(e.userMessage)
            }
        }
    }

    /** The busy dialog's count (done, total) when the job knows it, for a determinate bar (#200). */
    var busyProgress by mutableStateOf<Pair<Int, Int>?>(null)

    /** The busy dialog's Cancel, when the job can stop safely (between pages). */
    var busyCancel by mutableStateOf<(() -> Unit)?>(null)

    /** What the busy dialog's Cancel does, when the job says it in its own words (#504); null for text recognition's sentence. */
    var busyCancelNote by mutableStateOf<String?>(null)

    /** The busy dialog's Cancel button named for what it does, such as Skip (#504); null for Cancel. */
    var busyCancelLabel by mutableStateOf<String?>(null)

    /** Redact: marks, the box being drawn, the look, and the checks after applying (#163). */
    val redact = io.github.artcraftandroid.pdfcraft.ui.viewer.RedactState()
    /** Compare files: the older document and the differences found (#171). */
    val compare = io.github.artcraftandroid.pdfcraft.ui.viewer.CompareState()
    /** Accessibility: the last check, figures and auto-tag preview (#182). */
    val accessibility = io.github.artcraftandroid.pdfcraft.ui.viewer.AccessibilityState()
    /** Prepare form: the document being prepared, the kind to place and the selected field (#164). */
    val prepareForm = io.github.artcraftandroid.pdfcraft.ui.viewer.PrepareFormState()

    /** A finished job's green banner over the viewer's bar, with Undo. */
    var success by mutableStateOf<SuccessBanner?>(null)

    /** A long-running job's message (a progress dialog over everything), or null. */
    var busy: String?
        get() = busyState
        set(v) {
            // a new job starts its clock (#614); the message changing within a job keeps it
            if (busyState == null && v != null) busySince = android.os.SystemClock.elapsedRealtime()
            if (v == null) busyNote = null
            busyState = v
        }
    private var busyState by mutableStateOf<String?>(null)

    /** When the job in the busy dialog started (elapsedRealtime), for the time shown after a few seconds (#614). */
    var busySince by mutableStateOf(0L)
        private set

    /**
     * A line under the busy message for a job that can neither count nor stop (#614): how large
     * the file is, so a long wait is expected. Never a promised time.
     */
    var busyNote by mutableStateOf<String?>(null)

    // ---- Remove hidden information (#177) ------------------------------------------------------

    /** Categories of hidden information with their counts (`doc_hidden_info`), or null. */
    suspend fun hiddenInfo(doc: OpenDocument): List<Pair<String, Int>>? {
        val eng = vm.engine ?: return null
        return try {
            val a = eng.tool("doc_hidden_info", mapOf("doc" to doc.id)).optJSONArray("categories") ?: return emptyList()
            (0 until a.length()).map { a.getJSONObject(it).let { o -> o.optString("category") to o.optInt("count") } }
        } catch (e: MobileException) { vm.fail(e.userMessage); null }
    }

    /** Remove [categories] (all of them, Sanitize, when null); undoable until saved. */
    fun removeHidden(doc: OpenDocument, categories: List<String>?) {
        doc.commitTool?.invoke()
        vm.runTool(doc, "doc_remove_hidden", if (categories == null) emptyMap() else mapOf("categories" to categories)) {
            doc.controller.sheet = io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerSheet.None
            Diag.event(DiagArea.Pages, "hidden_removed", "doc" to doc.diagNumber, "all" to (categories == null), "categories" to (categories?.size ?: -1))
            vm.tellUndoable(text(R.string.msg_hidden_removed), doc)
        }
    }

    /** Crop [page] (or every page) to [rect]: left, top, right and bottom as fractions of the page as shown. */
    fun crop(doc: OpenDocument, page: Int?, rect: FloatArray) {
        val args = mutableMapOf<String, Any?>("fractions" to rect.map { it.toDouble() })
        if (page != null) args["pages"] = listOf(page + 1)
        vm.runTool(doc, "page_set_box", args) {
            toolScreen = null
            vm.tellUndoable(text(if (page == null) R.string.msg_crop_all else R.string.msg_crop_page), doc)
        }
    }

    /**
     * Export the PDF's embedded outline (not the reader's private, on-device bookmarks) to a
     * portable JSON tree. Rust owns the schema, nesting limit and atomic temporary write.
     * Only the finished JSON is published to Downloads; source PDF bytes are never modified.
     */
    fun exportEmbeddedBookmarks(doc: OpenDocument) = vm.job(text(R.string.sheet_export_embedded_bookmarks)) { eng ->
        val out = vm.tempFile("json")
        try {
            eng.tool("bookmark_export", mapOf("doc" to doc.id, "out" to out.absolutePath))
            require(out.isFile && out.length() > 0L) { text(R.string.sheet_export_embedded_bookmarks_failed) }
            vm.deliver(out, "${DocumentFiles.safeName(doc.title)}_bookmarks.json", "application/json")
        } finally {
            // deliver() removes the temp file on success; an engine/provider error must do so too.
            out.delete()
        }
    }

    /**
     * Append heading-derived contents with the native engine; reject stale style analyses. The
     * pages read for the headings are counted, with Cancel between them (#652): a stop adds no
     * contents and leaves no undo step. The job's `job_end` line has its time, pages and size.
     */
    internal fun createStyleBookmarks(
        doc: OpenDocument,
        generation: ULong,
        styles: List<io.github.artcraftandroid.pdfcraft.engine.PdfTextStyle>,
    ) = vm.job(text(R.string.text_styles_creating)) { eng ->
        if (vm.document !== doc || doc.info.generation != generation || !doc.writable ||
            doc.info.signed || doc.info.readOnlyReason != null || !doc.info.allowsCopying || !doc.info.allowsAssembly) {
            vm.fail(text(R.string.text_styles_unavailable))
            return@job
        }
        val levels = io.github.artcraftandroid.pdfcraft.engine.headingStyleArguments(styles)
        val args = mapOf("doc" to doc.id, "levels" to levels)
        vm.watchedTool(eng, doc, "contents_from_headings", "bookmark_from_text_styles", args,
            text(R.string.busy_cancel_text_styles), ::textStylesLine) { work ->
            eng.command {
                // Check and mutate in one serialized native command: a queued double tap or another
                // edit cannot apply a second tree from the same stale analysis.
                val current = document(doc.id)
                require(current.generation == generation && !current.signed && current.readOnlyReason == null &&
                    current.allowsCopying && current.allowsAssembly) { text(R.string.text_styles_unavailable) }
                val out = executeWatched("bookmark_from_text_styles", Engine.toJson(args).toString(), work)
                if (out.trimStart().startsWith("{")) org.json.JSONObject(out) else org.json.JSONObject()
            }
        } ?: return@job // stopped: nothing was added
        vm.refresh(doc)
        if (vm.document === doc) doc.controller.sheet = io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerSheet.Bookmarks
        vm.tell(text(R.string.text_styles_created))
    }

    /**
     * Add the suggested headings the reader kept ([TextStylesSheet]'s Suggest headings), nested as
     * they were suggested, after the existing bookmarks. One undo step; never run on its own.
     */
    internal fun addSuggestedBookmarks(
        doc: OpenDocument,
        generation: ULong,
        chosen: List<io.github.artcraftandroid.pdfcraft.engine.SuggestedHeading>,
    ) = vm.job(text(R.string.text_styles_creating)) { eng ->
        if (chosen.isEmpty() || vm.document !== doc || doc.info.generation != generation || !doc.writable ||
            doc.info.signed || doc.info.readOnlyReason != null || !doc.info.allowsCopying || !doc.info.allowsAssembly) {
            vm.fail(text(R.string.text_styles_unavailable))
            return@job
        }
        val args = mapOf(
            "doc" to doc.id, "replace" to false,
            "bookmarks" to io.github.artcraftandroid.pdfcraft.engine.suggestedBookmarkTree(chosen),
        )
        eng.command {
            // As createStyleBookmarks: check and edit in one native command, so a double tap or
            // another edit in between cannot add a second copy from the same stale suggestion.
            val current = document(doc.id)
            require(current.generation == generation && !current.signed && current.readOnlyReason == null &&
                current.allowsCopying && current.allowsAssembly) { text(R.string.text_styles_unavailable) }
            execute("bookmark_import", Engine.toJson(args).toString())
        }
        vm.refresh(doc)
        if (vm.document === doc) doc.controller.sheet = io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerSheet.Bookmarks
        vm.tell(text(R.string.text_styles_created))
    }

    /** Ask Android SAF to pick JSON for the currently displayed PDF, not for private bookmarks. */
    val bookmarkJsonPicks = Channel<Unit>(Channel.CONFLATED)
    private var bookmarkJsonTarget: OpenDocument? = null

    fun pickEmbeddedBookmarksImport(doc: OpenDocument) {
        if (vm.document !== doc || !doc.writable || doc.info.signed || doc.info.readOnlyReason != null) {
            vm.fail(text(R.string.sheet_import_embedded_bookmarks_unavailable))
            return
        }
        bookmarkJsonTarget = doc
        bookmarkJsonPicks.trySend(Unit)
    }

    /** SAF picker result, including cancellation. A changed/closed target is never edited. */
    fun onBookmarkJsonPicked(uri: Uri?) {
        val doc = bookmarkJsonTarget
        bookmarkJsonTarget = null
        if (uri == null || doc == null) return
        if (vm.document !== doc || !doc.writable || doc.info.signed || doc.info.readOnlyReason != null) {
            vm.fail(text(R.string.sheet_import_embedded_bookmarks_unavailable))
            return
        }
        vm.job(text(R.string.sheet_import_embedded_bookmarks)) { eng ->
            val staged = vm.tempFile("json")
            try {
                withContext(Dispatchers.IO) {
                    val stream = app.contentResolver.openInputStream(uri)
                        ?: throw java.io.IOException(text(R.string.sheet_import_embedded_bookmarks_unreadable))
                    val copyContext = currentCoroutineContext()
                    stream.use { input ->
                        staged.outputStream().use { output ->
                            EmbeddedBookmarkJson.copyBounded(input, output) { copyContext.ensureActive() }
                        }
                    }
                }
                // The SAF provider may be slow. Recheck after staging and before every write.
                if (vm.document !== doc || !doc.writable || doc.info.signed || doc.info.readOnlyReason != null) {
                    vm.fail(text(R.string.sheet_import_embedded_bookmarks_unavailable))
                    return@job
                }
                val result = eng.tool("bookmark_import", mapOf(
                    "doc" to doc.id, "file" to staged.absolutePath, "replace" to false,
                ))
                vm.refresh(doc) // Rebuild the outline, generation, and Undo / Redo state.
                vm.tell(text(R.string.sheet_import_embedded_bookmarks_done))
                val unmapped = result.optJSONArray("unmapped")?.length() ?: 0
                if (unmapped > 0) vm.tell(text(R.string.sheet_import_embedded_bookmarks_unmapped, unmapped))
                if (result.optBoolean("truncated", false)) {
                    vm.tell(text(R.string.sheet_import_embedded_bookmarks_truncated))
                }
            } finally {
                // Failure, cancellation, bad JSON and no-storage paths must not persist source data.
                staged.delete()
            }
        }
    }

    /** Copy another PDF's actual embedded outline, never the reader's private bookmark store. */
    val bookmarkPdfPicks = Channel<Unit>(Channel.CONFLATED)
    private var bookmarkCopyTarget: OpenDocument? = null

    fun pickEmbeddedBookmarksCopy(doc: OpenDocument) {
        if (vm.document !== doc || !doc.writable || doc.info.signed || doc.info.readOnlyReason != null) {
            vm.fail(text(R.string.sheet_copy_embedded_bookmarks_unavailable))
            return
        }
        bookmarkCopyTarget = doc
        bookmarkPdfPicks.trySend(Unit)
    }

    /** SAF result can be null on cancel; a stale/closed target is never edited. */
    fun onBookmarkPdfPicked(uri: Uri?) {
        val doc = bookmarkCopyTarget
        bookmarkCopyTarget = null
        if (uri == null || doc == null) return
        if (vm.document !== doc || !doc.writable || doc.info.signed || doc.info.readOnlyReason != null) {
            vm.fail(text(R.string.sheet_copy_embedded_bookmarks_unavailable))
            return
        }
        if (uri == doc.source) {
            vm.tell(text(R.string.sheet_copy_embedded_bookmarks_same_source))
            return
        }
        vm.job(text(R.string.sheet_copy_embedded_bookmarks_busy)) { eng ->
            val source = vm.tempFile("pdf")
            try {
                withContext(Dispatchers.IO) {
                    val size = vm.files.size(uri)
                    if (size != null && size > SafBoundedCopy.MAX_BOOKMARK_SOURCE_PDF_BYTES) {
                        throw java.io.IOException(text(R.string.sheet_copy_embedded_bookmarks_too_large))
                    }
                    val stream = app.contentResolver.openInputStream(uri)
                        ?: throw java.io.IOException(text(R.string.sheet_copy_embedded_bookmarks_unreadable))
                    val copyContext = currentCoroutineContext()
                    stream.use { input ->
                        source.outputStream().use { output ->
                            SafBoundedCopy.copy(input, output, SafBoundedCopy.MAX_BOOKMARK_SOURCE_PDF_BYTES, "PDF") {
                                copyContext.ensureActive()
                            }
                        }
                    }
                }
                if (vm.document !== doc || !doc.writable || doc.info.signed || doc.info.readOnlyReason != null) {
                    vm.fail(text(R.string.sheet_copy_embedded_bookmarks_unavailable))
                    return@job
                }

                // A second native document is opened read-only. The originating SAF URI is never
                // passed to Rust, and the temporary source is closed and removed in all outcomes.
                withTemporaryBookmarkSource(
                    open = {
                        val opened = eng.tool("doc_open", mapOf("path" to source.absolutePath))
                        opened.optLong("doc", 0L).also {
                            if (it <= 0L) throw java.io.IOException(text(R.string.sheet_copy_embedded_bookmarks_unreadable))
                        }
                    },
                    close = { from ->
                        runCatching { eng.tool("doc_close", mapOf("doc" to from, "discard_changes" to true)) }
                        Unit
                    },
                ) { from ->
                    val sourceInfo = eng.command { document(from.toULong()) }
                    if (!sourceInfo.allowsCopying) {
                        vm.fail(text(R.string.sheet_copy_embedded_bookmarks_copy_restricted))
                        return@withTemporaryBookmarkSource
                    }
                    if (!sourceInfo.hasOutline) {
                        vm.tell(text(R.string.sheet_copy_embedded_bookmarks_empty))
                        return@withTemporaryBookmarkSource
                    }
                    if (vm.document !== doc || !doc.writable || doc.info.signed || doc.info.readOnlyReason != null) {
                        vm.fail(text(R.string.sheet_copy_embedded_bookmarks_unavailable))
                        return@withTemporaryBookmarkSource
                    }
                    val result = eng.tool("bookmark_copy", mapOf("doc" to doc.id, "from" to from, "replace" to false))
                    vm.refresh(doc)
                    vm.tell(text(R.string.sheet_copy_embedded_bookmarks_done))
                    val unmapped = result.optJSONArray("unmapped")?.length() ?: 0
                    if (unmapped > 0) vm.tell(text(R.string.sheet_import_embedded_bookmarks_unmapped, unmapped))
                    if (result.optBoolean("truncated", false)) {
                        vm.tell(text(R.string.sheet_import_embedded_bookmarks_truncated))
                    }
                }
            } finally {
                source.delete()
            }
        }
    }

    /** What pages were last exported as in Organize pages, offered first next time (#1308). */
    internal val lastPageExport: PageExport get() = PageExport.of(vm.settings.appPrefs.getString("pagesExport", null))

    /** Organize pages, Export as (#1308): [pages] (0-based) of [doc] as [choice], saved or shared. */
    internal fun exportPages(doc: OpenDocument, pages: List<Int>, choice: PageExport, share: Boolean) {
        vm.settings.appPrefs.edit().putString("pagesExport", choice.id).apply()
        Diag.event(DiagArea.Pages, "export_pages", "doc" to doc.diagNumber, "as" to choice.id, "pages" to pages.size, "share" to share)
        when {
            choice == PageExport.OnePdf -> extractPages(doc, pages, share)
            choice == PageExport.PdfPerPage -> extractEachPage(doc, pages, share)
            choice.kind == ExportKind.Image -> writeImages(doc, choice.id, pages, share)
            else -> exportDocument(doc, choice.id, pages, share)
        }
    }

    /**
     * Export [doc], or only [pages] of it (0-based), as a Word, RTF, Excel or PowerPoint document,
     * a web page or text: saved in Downloads, or handed to the share sheet.
     */
    fun exportDocument(doc: OpenDocument, ext: String, pages: List<Int>? = null, share: Boolean = false) = vm.docJob(doc, text(R.string.msg_busy_exporting_to, ext.uppercase())) { eng ->
        val out = vm.tempFile(ext)
        // How far it is, with Cancel (#634): the file is written last, so a stop leaves nothing.
        val tool = if (ext == "txt") "doc_export_text" else "doc_export_office"
        val args = mutableMapOf<String, Any?>("doc" to doc.id, "path" to out.absolutePath)
        if (pages != null) args["pages"] = pages.map { it + 1 }
        vm.watchedTool(eng, doc, "export", tool, args, text(R.string.busy_cancel_export), ::exportLine, pages = pages?.size ?: doc.pageCount) ?: run {
            out.delete()
            return@docJob
        }
        toolScreen = null
        val mime = when (ext) {
            "txt" -> "text/plain"
            "md" -> "text/markdown"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "rtf" -> "application/rtf"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            else -> "text/html"
        }
        val name = exportName(if (pages == null) doc.title else text(R.string.tools_pages_from, doc.title), ext)
        if (share) shareFiles(listOf(out to name), mime) else vm.deliver(out, name, mime)
    }

    /** Hand the temporary files [named] to the share sheet under their names; the share folder keeps the copies. */
    private suspend fun shareFiles(named: List<Pair<File, String>>, mime: String) {
        val uris = try {
            withContext(Dispatchers.IO) { vm.files.shareableAll(named) }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { named.forEach { it.first.delete() } }
        }
        vm.intents.trySend(Intent.createChooser(vm.sharing.sendIntent(uris, mime), null))
    }

    /** Export to images: the format chosen, while its pages are being picked in the page grid. */
    var imageExport by mutableStateOf<String?>(null)

    /** The image format last exported to, offered first next time (as the reference remembers it). */
    val lastImageFormat: String get() = vm.settings.appPrefs.getString("imageFormat", "jpg") ?: "jpg"

    /** Export to images: remember the format, then pick the pages in the page grid (Save or Share there). */
    fun exportImages(doc: OpenDocument, ext: String) {
        vm.settings.appPrefs.edit().putString("imageFormat", ext).apply()
        toolScreen = null
        imageExport = ext
        organizing = true
        doc.controller.pagesOpen = true
    }

    /** Export to images: resolution (dpi) and JPEG quality, as last used. */
    var imageDpi by mutableStateOf(vm.settings.appPrefs.getInt("imageDpi", 150))
        internal set
    var imageQuality by mutableStateOf(vm.settings.appPrefs.getInt("imageQuality", 85))
        internal set

    fun updateImageSettings(dpi: Int, quality: Int) {
        imageDpi = dpi
        imageQuality = quality
        vm.settings.appPrefs.edit().putInt("imageDpi", dpi).putInt("imageQuality", quality).apply()
    }

    /**
     * Pictures of [pages] (0-based) drawn by the engine (`doc_export_images`) at [imageDpi], saved
     * (TIFF to Downloads, the others to Pictures/PdfCraft) or handed to the share sheet. The engine
     * writes no WebP: its PNG is turned into one here.
     */
    fun writeImages(doc: OpenDocument, ext: String, pages: List<Int>, share: Boolean) = vm.docJob(doc, text(R.string.msg_busy_exporting_images)) { eng ->
        val webp = ext == "webp"
        val format = when (ext) { "png", "webp" -> "png"; "tif", "tiff" -> "tiff"; else -> "jpeg" }
        val mime = when { webp -> "image/webp"; format == "png" -> "image/png"; format == "tiff" -> "image/tiff"; else -> "image/jpeg" }
        val dir = File(app.cacheDir, "images/${System.nanoTime()}").apply { mkdirs() }
        try {
            // a page at a time, counted, and Cancel stops before the next with nothing saved (#614)
            val stop = vm.offerCancel(text(R.string.busy_cancel_export_images))
            val r = JSONObject().put("files", org.json.JSONArray()).put("lower_dpi", org.json.JSONArray())
            Diag.measure(DiagArea.Pages, "export_pages_render", "doc" to doc.diagNumber, "format" to ext, "dpi" to imageDpi, "pages" to pages.size) {
                for ((i, page) in pages.withIndex()) {
                    if (stop.asked) break
                    vm.tools.busyProgress = i to pages.size
                    val one = eng.tool("doc_export_images", mapOf(
                        "doc" to doc.id, "folder" to dir.absolutePath, "format" to format, "dpi" to imageDpi, "quality" to imageQuality,
                        "pages" to listOf(page + 1),
                    ))
                    if (webp) withContext(Dispatchers.IO) { pagesToWebp(one, page + 1, imageQuality) }
                    mergeExportReport(r, one)
                }
            }
            if (stop.asked) {
                Diag.event(DiagArea.Pages, "job_cancelled", "job" to "export_images", "done" to (r.optJSONArray("files")?.length() ?: 0), "pages" to pages.size)
                return@docJob
            }
            vm.tools.busyProgress = pages.size to pages.size
            vm.withdrawCancel()
            val made = exportedFiles(r).map { f -> f to "${doc.title}_${f.name.substringAfterLast("_page_")}" }
            if (Diag.enabled()) Diag.event(DiagArea.Pages, "export_pages_result", "doc" to doc.diagNumber, "files" to made.size,
                "bytes" to made.sumOf { it.first.length() }, "lower_dpi" to (r.optJSONArray("lower_dpi")?.length() ?: 0), "share" to share)
            // picking pages was only for this export; from Organize pages (#1308) the grid stays
            if (imageExport != null) {
                imageExport = null
                organizing = false
                doc.controller.pagesOpen = false
            }
            val lower = r.optJSONArray("lower_dpi")?.length() ?: 0
            if (share) {
                val uris = withContext(Dispatchers.IO) { vm.files.shareableAll(made) }
                vm.intents.trySend(Intent.createChooser(vm.sharing.sendIntent(uris, mime), null))
            } else {
                Diag.measure(DiagArea.Pages, "export_pages_save", "files" to made.size, "to_downloads" to (format == "tiff")) {
                    withContext(Dispatchers.IO) {
                        for ((f, name) in made) if (format == "tiff") vm.files.saveToDownloads(f, name, mime) else vm.files.saveToPictures(f, name, mime)
                    }
                }
                vm.tell(plural(if (format == "tiff") R.plurals.msg_images_saved_downloads else R.plurals.msg_images_saved, made.size, made.size))
            }
            if (lower > 0) vm.tell(plural(R.plurals.msg_images_lower_dpi, lower, lower))
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
        }
    }

    /** Add one page's `doc_export_images` report ([one]) to the whole export's ([into]): its files and its pages drawn at a lower resolution (#614). */
    private fun mergeExportReport(into: JSONObject, one: JSONObject) {
        for (key in listOf("files", "lower_dpi")) {
            val from = one.optJSONArray(key) ?: continue
            val to = into.getJSONArray(key)
            for (i in 0 until from.length()) to.put(from.get(i))
        }
    }

    /** The files an export reports in `files` (paths, or objects with a `path`), in its order. */
    private fun exportedFiles(r: JSONObject): List<File> {
        val a = r.optJSONArray("files") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i -> (a.optJSONObject(i)?.optString("path") ?: a.optString(i)).takeIf { it.isNotEmpty() }?.let(::File) }.filter { it.isFile }
    }

    /**
     * Pictures in the PDF: every image the pages use, once each (`doc_export_all_images`), saved
     * into a folder the person picks or shared; images under 64 px are skipped when [skipSmall].
     */
    fun exportAllImages(doc: OpenDocument, skipSmall: Boolean, share: Boolean) = vm.docJob(doc, text(R.string.msg_busy_exporting_images)) { eng ->
        val dir = File(app.cacheDir, "images/${System.nanoTime()}").apply { mkdirs() }
        try {
            val r = Diag.measure(DiagArea.Pages, "export_all_images", "doc" to doc.diagNumber, "skip_small" to skipSmall) {
                eng.tool("doc_export_all_images", mapOf("doc" to doc.id, "folder" to dir.absolutePath, "min_size" to if (skipSmall) 64 else 0))
            }
            val made = exportedFiles(r).map { it to it.name }
            val skipped = r.optJSONArray("skipped")
            if (Diag.enabled()) Diag.event(DiagArea.Pages, "export_all_images_result", "doc" to doc.diagNumber, "files" to made.size,
                "bytes" to made.sumOf { it.first.length() }, "skipped" to (skipped?.length() ?: 0), "share" to share)
            val reasons = (0 until (skipped?.length() ?: 0)).mapNotNull { skipped!!.optJSONObject(it)?.optString("reason")?.takeIf(String::isNotBlank) }.distinct()
            toolScreen = null
            if (made.isEmpty()) {
                vm.tell(text(R.string.msg_no_images_found))
                dir.deleteRecursively()
                return@docJob
            }
            if (reasons.isNotEmpty()) vm.tell(plural(R.plurals.msg_images_skipped, skipped!!.length(), skipped.length(), reasons.take(3).joinToString("; ")))
            if (share) {
                val uris = try { withContext(Dispatchers.IO) { vm.files.shareableAll(made) } } finally { dir.deleteRecursively() }
                vm.intents.trySend(Intent.createChooser(vm.sharing.sendIntent(uris, "image/*"), null))
            } else {
                vm.docTools.saveAllToFolder(made, "image/*", cleanup = dir)
            }
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    /** Create PDF from picked files (images, text, Office documents, PDFs), combined in order, then open it. */
    internal fun createFrom(picked: List<Uri>) = vm.job(text(R.string.msg_busy_creating_pdf)) { eng ->
        // a limit, so one tap on a whole gallery doesn't fill the phone
        if (picked.size > MAX_CREATE_FILES) vm.tell(plural(R.plurals.msg_create_first_files, MAX_CREATE_FILES, MAX_CREATE_FILES))
        val uris = picked.take(MAX_CREATE_FILES)
        val copies = mutableListOf<File>()
        val out = vm.tempFile("pdf")
        try {
            // read in one by one, counted; Cancel stops before the next with nothing made (#614)
            val stop = vm.offerCancel(text(R.string.busy_cancel_combine))
            val paths = vm.copyInCounted(uris, copies, stop)
            if (paths == null) {
                Diag.event(DiagArea.Pages, "job_cancelled", "job" to "create", "copied" to copies.size, "files" to uris.size)
                out.delete()
                return@job
            }
            vm.withdrawCancel()
            vm.tools.busyProgress = null
            // converting and combining, file by file, with Cancel (#634): the file is written last
            vm.watchedTool(eng, null, "create", "doc_create_multiple", mapOf("paths" to paths, "out" to out.absolutePath, "mode" to "combine"),
                text(R.string.busy_cancel_combine_step), ::createLine, bytes = copies.sumOf { it.length() }, pages = 0) ?: run {
                Diag.event(DiagArea.Pages, "job_cancelled", "job" to "create", "copied" to copies.size, "files" to uris.size)
                out.delete()
                return@job
            }
        } catch (e: Exception) {
            out.delete()
            throw e
        } finally {
            vm.dropPicked(copies)
        }
        val name = vm.files.displayNameRaw(uris.first()).substringBeforeLast('.') + ".pdf"
        val uri = withContext(Dispatchers.IO) { vm.files.saveToDownloads(out, DocumentFiles.safeName(name)).also { out.delete() } }
        vm.tell(text(R.string.msg_saved_downloads, name))
        vm.open(uri)
    }

    /** Pages [pages] (0-based) of [doc] as a new PDF, in Downloads or handed to the share sheet. */
    fun extractPages(doc: OpenDocument, pages: List<Int>, share: Boolean = false) = vm.docJob(doc, text(R.string.msg_busy_extracting)) { eng ->
        val out = vm.tempFile("pdf")
        // What it is doing, with Cancel (#634): a stop makes no file and leaves the document as it was.
        Diag.measure(DiagArea.Pages, "extract_pages", "doc" to doc.diagNumber, "pages" to pages.size) {
            vm.watchedTool(eng, doc, "extract", "page_extract", mapOf("doc" to doc.id, "pages" to pages.map { it + 1 }, "out" to out.absolutePath),
                text(R.string.busy_cancel_extract), ::extractLine)
        } ?: run {
            out.delete()
            return@docJob
        }
        val name = DocumentFiles.safeName(text(R.string.tools_pages_from, doc.title) + ".pdf")
        if (share) shareFiles(listOf(out to name), "application/pdf") else vm.deliver(out, name)
    }

    /** Each of [pages] (0-based) of [doc] as its own PDF (#1308), in a folder the person picks or handed to the share sheet. */
    private fun extractEachPage(doc: OpenDocument, pages: List<Int>, share: Boolean) = vm.docJob(doc, text(R.string.msg_busy_extracting)) { eng ->
        val dir = File(app.cacheDir, "split/${System.nanoTime()}")
        try {
            // page by page, with Cancel: a stop takes back the files already made
            val r = Diag.measure(DiagArea.Pages, "extract_each_page", "doc" to doc.diagNumber, "pages" to pages.size) {
                vm.watchedTool(eng, doc, "extract", "page_extract",
                    mapOf("doc" to doc.id, "pages" to pages.map { it + 1 }, "separate" to true, "out_dir" to dir.absolutePath),
                    text(R.string.busy_cancel_extract), ::extractLine)
            } ?: run {
                dir.deleteRecursively()
                return@docJob
            }
            val made = exportedFiles(r).map { it to it.name }
            if (share) {
                try { shareFiles(made, "application/pdf") } finally { dir.deleteRecursively() }
            } else {
                vm.docTools.saveAllToFolder(made, "application/pdf", cleanup = dir)
            }
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }
}

/** An exported document's file name: [title] without the characters a file name can't have, and [ext]. */
internal fun exportName(title: String, ext: String): String = DocumentFiles.safeName("${title.ifBlank { "Document" }}.pdf").dropLast(4) + "." + ext

/** Android reads and writes WebP pictures up to this many pixels a side. */
internal const val WEBP_MAX_SIDE = 16_383

/** Above this many pixels a page isn't held as one picture (160 MB): it is made at a half, a quarter and so on. */
internal const val WEBP_MAX_PIXELS = 40_000_000L

/** How many times smaller each side of a [width] x [height] page is made for WebP: 1, 2, 4… */
internal fun webpShrink(width: Int, height: Int): Int {
    var by = 1
    while (maxOf(width, height) / by > WEBP_MAX_SIDE || (width / by).toLong() * (height / by) > WEBP_MAX_PIXELS) by *= 2
    return by
}

/**
 * Turn the PNG of page [page] that a `doc_export_images` report ([report]) lists into a WebP on white
 * paper beside it (#1308), and list that instead. A page made smaller is added to `lower_dpi`.
 */
internal fun pagesToWebp(report: JSONObject, page: Int, quality: Int) {
    val files = report.optJSONArray("files") ?: return
    for (i in 0 until files.length()) {
        val png = File(files.getString(i))
        val size = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(png.path, size)
        val shrink = webpShrink(size.outWidth, size.outHeight)
        val options = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = shrink
            inMutable = true
        }
        val out = File(png.parentFile, png.nameWithoutExtension + ".webp")
        val picture = android.graphics.BitmapFactory.decodeFile(png.path, options) ?: throw java.io.IOException(text(R.string.files_error_save_image))
        try {
            // a PNG page has no paper of its own
            android.graphics.Canvas(picture).drawColor(android.graphics.Color.WHITE, android.graphics.PorterDuff.Mode.DST_OVER)
            @Suppress("DEPRECATION") // WEBP_LOSSY is Android 11's name for what this does below 100
            val made = out.outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.WEBP, quality.coerceIn(1, 99), it) }
            if (!made) throw java.io.IOException(text(R.string.files_error_save_image))
        } finally {
            picture.recycle()
        }
        png.delete()
        files.put(i, out.path)
        if (shrink > 1 && report.optJSONArray("lower_dpi") == null) report.put("lower_dpi", org.json.JSONArray().put(JSONObject().put("page", page)))
    }
}

/** From this size a job without a count says the file is large (#614). */
internal const val BUSY_LARGE_FILE_BYTES = 50L * 1024 * 1024

/** The busy dialog's line for a large file (#614), or null under [BUSY_LARGE_FILE_BYTES]. */
internal fun busyLargeFileNote(bytes: Long): String? =
    if (bytes < BUSY_LARGE_FILE_BYTES) null else text(R.string.busy_large_file, io.github.artcraftandroid.pdfcraft.ui.viewer.formatSize(bytes))

/** The time a job has taken, as the busy dialog shows it from [BUSY_SHOW_TIME_AFTER_MS] (#614): "0:07", "12:30", "1:02:03". */
internal fun busyElapsed(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(java.util.Locale.ROOT, h, m, sec) else "%d:%02d".format(java.util.Locale.ROOT, m, sec)
}

/** After this long the busy dialog shows the time taken so far (#614). */
internal const val BUSY_SHOW_TIME_AFTER_MS = 3_000L

/** A job's Cancel was pressed (#614): the job's loop reads it before each page or file. */
internal class JobStop {
    @Volatile var asked = false
}
