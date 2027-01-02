package io.github.artcraftandroid.pdfcraft.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.MobileException
import io.github.artcraftandroid.pdfcraft.core.TextRange
import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.engine.userMessage
import io.github.artcraftandroid.pdfcraft.plural
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.ui.viewer.FieldMeaning
import io.github.artcraftandroid.pdfcraft.ui.viewer.PagePoint
import io.github.artcraftandroid.pdfcraft.ui.viewer.TextPrompt
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerTool
import io.github.artcraftandroid.pdfcraft.ui.viewer.besideMeaning
import io.github.artcraftandroid.pdfcraft.ui.viewer.editEvent
import io.github.artcraftandroid.pdfcraft.ui.viewer.fieldMeaning
import io.github.artcraftandroid.pdfcraft.ui.viewer.fillPlan
import io.github.artcraftandroid.pdfcraft.ui.viewer.labelRects
import io.github.artcraftandroid.pdfcraft.ui.viewer.prepareGroupedText
import io.github.artcraftandroid.pdfcraft.ui.viewer.takesDetails
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class EditController internal constructor(private val vm: AppViewModel) {
    private val app: Application get() = vm.getApplication()

    // ---- Edit PDF ----------------------------------------------------------------------------

    var editMode by mutableStateOf(io.github.artcraftandroid.pdfcraft.ui.viewer.EditMode.Select)

    /** The paragraph tapped once (outlined), and the one open in the editor. */
    var editSelection by mutableStateOf<io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph?>(null)
    var editing by mutableStateOf<io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph?>(null)

    suspend fun loadParagraphs(doc: OpenDocument, page: Int) {
        val eng = vm.engine ?: return
        val paragraphs = doc.editParagraphs
        if (paragraphs.containsKey(page)) return
        val r = runCatching { eng.tool("text_paragraphs", mapOf("doc" to doc.id, "page" to page + 1)) }.getOrNull() ?: return
        val arr = r.optJSONArray("paragraphs") ?: return
        paragraphs[page] = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val rect = o.optJSONArray("rect") ?: return@mapNotNull null
            val font = o.optString("font")
            io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph(
                page = page, number = o.optInt("paragraph"), text = o.optString("text"),
                box = FloatArray(4) { k -> rect.optDouble(k).toFloat() }, font = font, size = o.optDouble("size", 12.0).toFloat(),
                bold = if (o.has("bold")) o.optBoolean("bold") else font.contains("Bold", true) || font.contains("Black", true) || font.contains("Heavy", true),
                italic = if (o.has("italic")) o.optBoolean("italic") else font.contains("Italic", true) || font.contains("Oblique", true),
                color = o.optString("color").takeIf { it.startsWith("#") },
            )
        }
        if (doc.editParagraphs !== paragraphs || vm.document !== doc) return
        editSelection?.takeIf { it.page == page }?.let { sel -> editSelection = paragraphs[page]?.firstOrNull { it.number == sel.number } }
        editing?.takeIf { it.page == page }?.let { sel -> editing = paragraphs[page]?.firstOrNull { it.number == sel.number } }
    }

    /** A tap in Edit PDF: finish typing, place new text, or select the paragraph or picture under it. */
    fun editTap(doc: OpenDocument, at: PagePoint?) {
        editing?.let { commitInlineEdit(doc) }
        editImage = null
        imageEdit.crop = null
        if (at == null) {
            editSelection = null
            return
        }
        if (editMode == io.github.artcraftandroid.pdfcraft.ui.viewer.EditMode.AddText) {
            editMode = io.github.artcraftandroid.pdfcraft.ui.viewer.EditMode.Select
            editSelection = null
            addTextPrompt = TextPrompt(doc, at)
            return
        }
        if (editMode == io.github.artcraftandroid.pdfcraft.ui.viewer.EditMode.AddImage) {
            editMode = io.github.artcraftandroid.pdfcraft.ui.viewer.EditMode.Select
            editSelection = null
            addImageAt(doc, at)
            return
        }
        val hit = doc.editParagraphs[at.page].orEmpty().firstOrNull { p -> at.x in (p.box[0] - 4)..(p.box[2] + 4) && at.y in (p.box[1] - 4)..(p.box[3] + 4) }
        editSelection = hit
        if (hit == null) selectImageAt(doc, at)
    }

    /** The picture selected in Edit PDF. */
    var editImage by mutableStateOf<io.github.artcraftandroid.pdfcraft.ui.viewer.EditImage?>(null)

    /** The picture tools' state: a crop being framed, the Rotate dialog (#161). */
    val imageEdit = io.github.artcraftandroid.pdfcraft.ui.viewer.ImageEditState()

    /** Editing existing text: document fonts, spacing and the overflow warning (#167). */
    val textFormat = io.github.artcraftandroid.pdfcraft.ui.viewer.TextFormatState()

    /** Several objects selected together in Edit PDF, and the copied count (#162). */
    val objectSelect = io.github.artcraftandroid.pdfcraft.ui.viewer.ObjectSelectState()

    /** Formatting the engine doesn't report back, kept per paragraph (page to number) while editing. */
    val editFont = androidx.compose.runtime.mutableStateMapOf<Pair<Int, Int>, String>()
    val editAlign = androidx.compose.runtime.mutableStateMapOf<Pair<Int, Int>, String>()
    val editUnderline = androidx.compose.runtime.mutableStateMapOf<Pair<Int, Int>, Boolean>()

    /** The document the formatting kept above belongs to. */
    private var formattingOf: OpenDocument? = null

    /** Edit PDF shows [doc]: formatting kept for another document's paragraphs says nothing about its own. */
    fun formattingFor(doc: OpenDocument) {
        if (formattingOf !== doc) forgetFormatting()
        formattingOf = doc
    }

    /** What was kept no longer holds: an undo or redo changed the paragraphs, or another document shows. */
    fun forgetFormatting() {
        editFont.clear()
        editAlign.clear()
        editUnderline.clear()
        textFormat.spacing.clear()
    }

    /** Typing in a paragraph: whether it opened with everything selected, and the text so far. */
    var editSelectAll = false
    var editDraft: String? = null
    var editTextSelection: Pair<Int, Int>? = null
    var editComposing by mutableStateOf(false)

    fun startInlineEdit(para: io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph, selectAll: Boolean) {
        editSelectAll = selectAll
        editDraft = para.text
        editComposing = false
        editTextSelection = if (selectAll) 0 to para.text.length else para.text.length to para.text.length
        editSelection = para
        editing = para
    }

    /** Write the paragraph being typed in into the page (when it changed) and stop typing. */
    fun commitInlineEdit(doc: OpenDocument) {
        val para = editing ?: return
        val text = editDraft ?: para.text
        editing = null
        editDraft = null
        editTextSelection = null
        editComposing = false
        if (text != para.text) vm.runTool(doc, "text_edit", mapOf("page" to para.page + 1, "paragraph" to para.number, "text" to text), onRefused = {
            // the page is as it was: open it again with what was typed, not to be typed twice
            if (stillEditing(doc) && editing == null) {
                startInlineEdit(para, selectAll = false)
                editDraft = text
            }
        })
    }

    /** Whether Edit PDF is still open on [doc], in front. */
    private fun stillEditing(doc: OpenDocument) = vm.document === doc && doc.controller.tool == io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerTool.Edit

    private fun paraArgs(para: io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph) = mapOf<String, Any?>("page" to para.page + 1, "paragraph" to para.number)

    /** Make [para] a list of [style] (or plain again), with any typing so far. */
    fun listParagraph(doc: OpenDocument, para: io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph, style: io.github.artcraftandroid.pdfcraft.ui.viewer.ListStyle) {
        val typing = editing != null && editing?.number == para.number && editing?.page == para.page
        val base = if (typing) editDraft ?: para.text else para.text
        val text = io.github.artcraftandroid.pdfcraft.ui.viewer.ListStyle.apply(base, style)
        if (text == base) return
        if (typing) editDraft = text
        vm.runTool(doc, "text_edit", paraArgs(para) + ("text" to text))
    }

    /** A formatting change to [para], applied to the page at once (with any typing so far). */
    fun styleParagraph(doc: OpenDocument, para: io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph, style: Map<String, Any?>) {
        val typed = editDraft?.takeIf { editing != null && it != para.text }
        vm.runTool(doc, "text_edit", paraArgs(para) + style + (if (typed != null) mapOf("text" to typed) else emptyMap()))
    }

    /** Unicode script toggle for selected text or a paragraph; no uncommitted draft is lost. */
    fun scriptParagraph(doc: OpenDocument, para: io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph, script: String) {
        val typing = editing
        if (script !in setOf("superscript", "subscript") || (typing != null &&
            (typing.number != para.number || typing.page != para.page || editDraft != para.text || editComposing)) || vm.document !== doc ||
            !doc.writable || doc.info.signed || doc.info.readOnlyReason != null) {
            vm.fail(text(R.string.edit_script_unavailable))
            return
        }
        val range = if (typing != null) {
            val (anchor, focus) = editTextSelection ?: (0 to 0)
            try { io.github.artcraftandroid.pdfcraft.engine.nativeUtf8Range(para.text, anchor, focus) }
            catch (_: IllegalArgumentException) { vm.fail(text(R.string.edit_script_unavailable)); return }
        } else null
        // Only an unchanged draft reaches here, so dismissing the inline editor loses no typing.
        editing = null
        editDraft = null
        editTextSelection = null
        editComposing = false
        val generation = doc.info.generation
        vm.job(text(R.string.edit_script_applying)) { eng ->
            if (vm.document !== doc || editing != null || !doc.writable) {
                vm.fail(text(R.string.edit_script_unavailable))
                return@job
            }
            val raw = eng.command {
                val current = document(doc.id)
                require(current.generation == generation && !current.signed && current.readOnlyReason == null) {
                    text(R.string.edit_script_unavailable)
                }
                if (range != null) {
                    val listed = JSONObject(execute("text_paragraphs", Engine.toJson(
                        mapOf("doc" to doc.id, "page" to para.page + 1)).toString())).getJSONArray("paragraphs")
                    val row = (0 until listed.length()).map { listed.getJSONObject(it) }
                        .firstOrNull { it.getInt("paragraph") == para.number }
                    // A range is valid only against the exact native editor text, not display
                    // text normalized differently by PDF extraction or a stale local draft.
                    require(row != null && row.optString("editor_text", row.optString("text")) == para.text) {
                        text(R.string.edit_script_unavailable)
                    }
                }
                execute("text_script", Engine.toJson(paraArgs(para) + mapOf("doc" to doc.id, "script" to script) +
                    (range?.let { mapOf("range" to it) } ?: emptyMap())).toString())
            }
            vm.refresh(doc)
            val warnings = JSONObject(raw).optJSONArray("warnings")
            for (i in 0 until minOf(warnings?.length() ?: 0, 3)) vm.tell(warnings!!.getString(i).take(500))
        }
    }

    /** Move [para] by ([dx], [dy]) points (right and down on screen). */
    fun moveParagraph(doc: OpenDocument, para: io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph, dx: Float, dy: Float) {
        val (x, y) = onPage(dx, dy, doc.info.pages.getOrNull(para.page)?.rotation?.toInt() ?: 0)
        vm.runTool(doc, "text_edit", paraArgs(para) + mapOf("dx" to x.toDouble(), "dy" to y.toDouble()))
    }

    /** Rewrap [para] to [width] points, moving it [shift] points right first (dragged from the left). */
    fun resizeParagraph(doc: OpenDocument, para: io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph, width: Float, shift: Float) {
        val (x, y) = onPage(shift, 0f, doc.info.pages.getOrNull(para.page)?.rotation?.toInt() ?: 0)
        val args = paraArgs(para) + ("width" to width.toDouble()) + (if (shift != 0f) mapOf("dx" to x.toDouble(), "dy" to y.toDouble()) else emptyMap())
        vm.runTool(doc, "text_edit", args)
    }

    fun deleteParagraph(doc: OpenDocument, para: io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph) {
        editSelection = null
        editing = null
        vm.runTool(doc, "text_edit", paraArgs(para) + ("text" to ""))
    }

    /** The page's colour just outside [para], for typing over it. */
    suspend fun paperColor(doc: OpenDocument, para: io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph): androidx.compose.ui.graphics.Color? {
        val eng = vm.engine ?: return null
        val x = (para.box[0] - 4f).coerceAtLeast(0f).toInt().toUInt()
        val y = (para.box[1] - 4f).coerceAtLeast(0f).toInt().toUInt()
        val img = runCatching {
            withContext(eng.interactive) { eng.session.renderPage(doc.id, para.page.toUInt(), 1f, io.github.artcraftandroid.pdfcraft.core.TileRect(x, y, 2u, 2u)) }
        }.getOrNull() ?: return null
        val px = img.rgba
        if (px.size < 4) return null
        return androidx.compose.ui.graphics.Color(px[0].toInt() and 0xff, px[1].toInt() and 0xff, px[2].toInt() and 0xff)
    }

    private fun selectImageAt(doc: OpenDocument, at: PagePoint) {
        vm.viewModelScope.launch {
            val img = imageUnder(doc, at) ?: return@launch
            editImage = img
            // text drawn inside grouped artwork has no paragraph until the page is prepared (#167)
            if (img.kind == "form") {
                vm.tell(text(R.string.edit_grouped_text), text(R.string.edit_grouped_make_editable)) {
                    vm.prepareGroupedText(doc, at)
                }
            }
        }
    }

    /** The picture drawn under [at], topmost first, if any. */
    private suspend fun imageUnder(doc: OpenDocument, at: PagePoint): io.github.artcraftandroid.pdfcraft.ui.viewer.EditImage? {
        val eng = vm.engine ?: return null
        val r = runCatching { eng.tool("page_images", mapOf("doc" to doc.id, "page" to at.page + 1)) }.getOrNull() ?: return null
        val arr = r.optJSONArray("images") ?: return null
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            val rect = (o.optJSONArray("visible_rect") ?: o.optJSONArray("rect")) ?: continue
            val box = FloatArray(4) { k -> rect.optDouble(k).toFloat() }
            if (at.x in box[0]..box[2] && at.y in box[1]..box[3]) {
                return io.github.artcraftandroid.pdfcraft.ui.viewer.editImageFrom(at.page, o)
            }
        }
        return null
    }

    /** The menu a long press on an empty part of a page opens. */
    var pageMenu by mutableStateOf<io.github.artcraftandroid.pdfcraft.ui.viewer.PageMenu?>(null)

    /**
     * A long press where no word is: the page menu at that point. On a picture the menu also
     * offers Edit image, but nothing is edited until that row is tapped: a long press must
     * never open Edit PDF by itself, or the next pan of a zoomed page moves the picture (#1129).
     */
    fun longPressPage(doc: OpenDocument, at: PagePoint, screen: androidx.compose.ui.geometry.Offset) {
        val eng = vm.engine ?: return
        vm.viewModelScope.launch {
            val img = imageUnder(doc, at)
            val glyphs = runCatching { withContext(eng.commands) { eng.session.glyphCount(doc.id, at.page.toUInt()) } }.getOrDefault(1u)
            pageMenu = io.github.artcraftandroid.pdfcraft.ui.viewer.PageMenu(doc, at, screen, pageHasText = glyphs > 0u, image = img)
        }
    }

    /** The page menu's Edit image: Edit PDF opens with [img] selected, as the user asked. */
    fun editPictureFromMenu(doc: OpenDocument, img: io.github.artcraftandroid.pdfcraft.ui.viewer.EditImage) {
        vm.enterTool(doc, io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerTool.Edit)
        if (doc.controller.tool == io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerTool.Edit) editImage = img
    }

    /** Put [img] in [rect] (points): a move or a resize. */
    fun placeImage(doc: OpenDocument, img: io.github.artcraftandroid.pdfcraft.ui.viewer.EditImage, rect: FloatArray) {
        editImage = img.copy(rect = rect)
        vm.runTool(doc, "image_edit", mapOf("page" to img.page + 1, "image" to img.number, "action" to "move", "rect" to rect.map { it.toDouble() }))
    }

    fun turnImage(doc: OpenDocument, img: io.github.artcraftandroid.pdfcraft.ui.viewer.EditImage, quarters: Int) {
        vm.runTool(doc, "image_edit", mapOf("page" to img.page + 1, "image" to img.number, "action" to "rotate", "quarters" to quarters)) {
            // the turned picture keeps its centre; read its new box
            selectImageAt(doc, PagePoint(img.page, (img.rect[0] + img.rect[2]) / 2f, (img.rect[1] + img.rect[3]) / 2f))
        }
    }

    fun deleteImage(doc: OpenDocument, img: io.github.artcraftandroid.pdfcraft.ui.viewer.EditImage) {
        editImage = null
        vm.runTool(doc, "image_edit", mapOf("page" to img.page + 1, "image" to img.number, "action" to "delete"))
    }

    /** New page text being typed in Edit PDF (Add text). */
    var addTextPrompt by mutableStateOf<TextPrompt?>(null)

    fun postAddText(prompt: TextPrompt, text: String) {
        addTextPrompt = null
        if (text.isBlank()) return
        val page = prompt.doc.info.pages.getOrNull(prompt.at.page) ?: return
        val spot = addedTextSpot(text, ADDED_TEXT_SIZE, prompt.at.x, prompt.at.y, page.width, page.height)
        vm.runTool(prompt.doc, "page_add_text", mapOf(
            "page" to prompt.at.page + 1, "text" to text, "at" to listOf(spot.x.toDouble(), spot.y.toDouble()),
            "width" to spot.width.toDouble(), "size" to ADDED_TEXT_SIZE.toDouble(), "font" to "helvetica",
        ), onRefused = {
            if (stillEditing(prompt.doc) && addTextPrompt == null) addTextPrompt = TextPrompt(prompt.doc, prompt.at, initial = text)
        })
    }

    /** Add image: the activity picks a picture, then [addImage] places it on the current page. */
    val imagePicks = Channel<OpenDocument>(Channel.BUFFERED)
    internal var imageFor: OpenDocument? = null

    /** Where the picture being picked goes (centred there); null: the current page as before. */
    internal var imageAt: PagePoint? = null

    fun pickEditImage(doc: OpenDocument) {
        imageFor = doc
        imagePicks.trySend(doc)
    }

    /** Add image at a tapped point (Edit PDF's Add image mode, or the page menu): first, from where. */
    fun addImageAt(doc: OpenDocument, at: PagePoint) {
        imageSource = doc to at
    }

    /** Asking where the picture comes from (photos or the camera), as the reference's menu does. */
    var imageSource by mutableStateOf<Pair<OpenDocument, PagePoint>?>(null)

    fun addImageFrom(camera: Boolean) {
        val (doc, at) = imageSource ?: return
        imageSource = null
        imageAt = at
        if (!camera) {
            pickEditImage(doc)
            return
        }
        imageFor = doc
        val dir = File(app.cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "image-${System.nanoTime()}.jpg")
        vm.shotFile = f
        imageShot = true
        vm.cameraShots.trySend(f)
    }

    /** The camera's photo is for Add image, not a scan. */
    internal var imageShot = false

    fun addImage(uri: Uri?) {
        val doc = imageFor ?: return
        imageFor = null
        if (uri == null) return
        vm.viewModelScope.launch {
            var copy: File? = null
            try {
                val name = vm.files.displayName(uri).removeSuffix(".pdf")
                var f = File(app.cacheDir, "image-${System.nanoTime()}-${name}")
                copy = f
                withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri).use { input ->
                        requireNotNull(input) { text(R.string.msg_picture_unreadable) }
                        f.outputStream().use { input.copyTo(it) }
                    }
                    // HEIC, WebP and AVIF pictures are made into ones the engine reads (#1277)
                    f = io.github.artcraftandroid.pdfcraft.engine.Pictures.forEngine(f)
                }
                copy = f
                if (name.lowercase().endsWith(".gif")) {
                    vm.fail(text(R.string.msg_gif_not_supported))
                    return@launch
                }
                val eng = vm.engine ?: return@launch
                val at = imageAt
                imageAt = null
                val args = mutableMapOf<String, Any?>("doc" to doc.id, "page" to (at?.page ?: doc.viewer.currentPage) + 1, "path" to f.absolutePath)
                // centred on the tapped point, a third of the page wide, kept on the page
                val page = at?.let { doc.info.pages.getOrNull(it.page) }
                val shown = withContext(Dispatchers.IO) { io.github.artcraftandroid.pdfcraft.engine.Pictures.shownSize(f) }
                if (at != null && page != null && shown != null) {
                    val (across, down) = shown
                    var w = page.width / 3f
                    var h = w * down / across
                    if (h > page.height / 2f) {
                        h = page.height / 2f
                        w = h * across / down
                    }
                    val x0 = (at.x - w / 2f).coerceIn(0f, (page.width - w).coerceAtLeast(0f))
                    val y0 = (at.y - h / 2f).coerceIn(0f, (page.height - h).coerceAtLeast(0f))
                    args["rect"] = listOf(x0, y0, x0 + w, y0 + h).map { it.toDouble() }
                }
                eng.tool("page_add_image", args)
                vm.refresh(doc)
            } catch (e: Exception) {
                vm.fail(e.userMessage)
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { copy?.delete() }
            }
        }
    }

    // ---- Forms -------------------------------------------------------------------------------

    /** The field being filled in. */
    var fieldEdit by mutableStateOf<io.github.artcraftandroid.pdfcraft.ui.viewer.FieldEdit?>(null)

    /** The top bar's Reset and arrows while a text field is filled. */
    var fieldActions by mutableStateOf<io.github.artcraftandroid.pdfcraft.ui.viewer.FieldActions?>(null)

    /**
     * A tap at [at]: fill the form field there, if any (a check box or radio button toggles at
     * once). Returns whether the tap was for a field. Not [filling], the document is only being
     * read: nothing is filled in or changed, and the tap is the page's (#1418).
     */
    fun tapField(doc: OpenDocument, at: PagePoint?, filling: Boolean = true): Boolean {
        if (at == null || doc.widgets.isEmpty()) return false
        val w = io.github.artcraftandroid.pdfcraft.ui.viewer.fieldAt(doc.widgets, at) ?: return false
        if (!filling) {
            if (!io.github.artcraftandroid.pdfcraft.ui.viewer.tapsWhileReading(w.kind, doc.signatures.any { it.field == w.field && it.signed })) return false
            if (w.kind == "button") {
                if (!w.readOnly) pressButton(doc, w, filling = false)
                return true
            }
        }
        if (w.readOnly) return true
        if (!doc.info.allowsFormFilling) {
            vm.fail(text(R.string.msg_tool_blocked_security))
            return true
        }
        when (w.kind) {
            // by its own choice: a Yes and a No box can share one field, and "on" alone means the first
            "checkbox" -> fillField(doc, w.field, if (w.on) false else w.export ?: true)
            "radio" -> w.export?.let { fillField(doc, w.field, it) }
            "text", "combo", "list" -> fieldEdit = fieldEditOf(doc, w)
            // a signed field shows its signature's details; an empty one, a drawn or a digital signature
            "signature" -> if (doc.signatures.any { it.field == w.field && it.signed }) {
                doc.controller.sheet = io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerSheet.Signatures
            } else {
                vm.signing.signFieldChoice = doc to w
            }
            "button" -> pressButton(doc, w)
            else -> return false
        }
        return true
    }

    /** The page menu's Fill in form on field [w]: Fill & Sign opens, with a field for text or a choice ready to fill. */
    fun fillFieldFromMenu(doc: OpenDocument, w: io.github.artcraftandroid.pdfcraft.core.WidgetInfo) {
        vm.enterTool(doc, io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerTool.FillSign)
        if (doc.controller.tool != io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerTool.FillSign) return
        if (doc.info.allowsFormFilling && w.kind in setOf("text", "combo", "list")) fieldEdit = fieldEditOf(doc, w)
    }

    /**
     * A form button: does what its release action says, as far as a reader does on a phone:
     * clear the form (or the fields it names), open a web address after asking, go to a page, or
     * run its script. Sending the form online isn't done. Not [filling], what could change the form
     * waits until the reader opens Fill & Sign.
     */
    private fun pressButton(doc: OpenDocument, w: io.github.artcraftandroid.pdfcraft.core.WidgetInfo, filling: Boolean = true) {
        val eng = vm.engine ?: return
        vm.viewModelScope.launch {
            val r = runCatching { eng.tool("form_actions", mapOf("doc" to doc.id, "field" to w.field)) }.getOrNull() ?: return@launch
            val acts = r.optJSONArray("actions") ?: return@launch
            val all = (0 until acts.length()).mapNotNull { acts.optJSONObject(it) }
            val act = all.firstOrNull { it.optString("trigger") == "mouse_up" } ?: all.firstOrNull() ?: return@launch
            when {
                !filling && (act.has("reset") || act.has("javascript")) -> vm.tell(text(R.string.msg_button_open_fill_sign))
                act.has("reset") -> {
                    val names = act.optJSONArray("reset")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                    vm.runTool(doc, "form_reset", if (names.isEmpty()) emptyMap() else mapOf("fields" to names)) { vm.tell(text(R.string.msg_form_cleared)) }
                }
                act.has("url") -> vm.sharing.linkPrompt = act.optString("url")
                act.has("page") -> doc.viewer.goToPage((act.optInt("page") - 1).coerceIn(0, doc.pageCount - 1))
                act.has("submit") -> vm.tell(text(R.string.msg_button_submit))
                act.has("javascript") -> vm.runTool(doc, "js_run", mapOf("field" to w.field, "script" to act.optString("javascript"))) { scriptOutput(doc, it) }
            }
        }
    }

    /**
     * Put what is typed in [doc]'s open field into the document, before the document closes, goes
     * behind another tab or the app is left (#1276). [close] false keeps the field open.
     */
    internal fun commitField(doc: OpenDocument, close: Boolean = true) {
        if (fieldEdit?.doc !== doc) return
        fieldActions?.commit?.invoke()
        if (close) fieldEdit = null
    }

    /** What was typed in a field the form refused it in: its place shows it again to be put right. */
    private val refusedText = mutableMapOf<Pair<ULong, String>, String>()

    private fun fieldEditOf(doc: OpenDocument, w: io.github.artcraftandroid.pdfcraft.core.WidgetInfo) =
        io.github.artcraftandroid.pdfcraft.ui.viewer.FieldEdit(doc, w, refusedText[doc.id to w.field])

    /** Give the open field [w] back the value its form starts with (nothing, for most), and keep it open. */
    fun resetField(doc: OpenDocument, w: io.github.artcraftandroid.pdfcraft.core.WidgetInfo) {
        refusedText.remove(doc.id to w.field)
        vm.runTool(doc, "form_reset", mapOf("fields" to listOf(w.field))) {
            if (fieldEdit?.widget?.field != w.field) return@runTool
            val now = doc.widgets.firstOrNull { it.field == w.field && it.page == w.page && it.rect == w.rect } ?: return@runTool
            fieldEdit = fieldEditOf(doc, now)
        }
    }

    /** Put [value] into [field]; [typedIn] is the text field it was typed in, opened again when the form refuses it. */
    fun fillField(doc: OpenDocument, field: String, value: Any, typedIn: io.github.artcraftandroid.pdfcraft.core.WidgetInfo? = null) {
        val eng = vm.engine ?: return
        // counted, so a save made meanwhile waits for it, as for any other edit (#597)
        val pending = PendingEdit(doc)
        vm.viewModelScope.launch {
            try {
                val r = try {
                    eng.tool("form_fill", mapOf("doc" to doc.id, "values" to mapOf(field to value)))
                } catch (e: MobileException) {
                    // a number or date field reads only the digits 0 to 9: an Arabic keyboard's are the same number
                    val plain = (value as? String)?.let(::plainDigits)?.takeIf { it != value } ?: throw e
                    eng.tool("form_fill", mapOf("doc" to doc.id, "values" to mapOf(field to plain)))
                }
                refusedText.remove(doc.id to field)
                vm.refresh(doc)
                pending.done()
                scriptOutput(doc, r)
            } catch (e: MobileException) {
                // the field refused the value (its format, or its own script's check): said in a
                // dialog, in the form's own words
                showScriptAlert(e.userMessage)
                if (typedIn != null && value is String) {
                    refusedText[doc.id to field] = value
                    if (fieldEdit == null && vm.document === doc) fieldEdit = fieldEditOf(doc, typedIn)
                }
            } finally {
                pending.done()
            }
        }
    }

    /** What a form's scripts said (their alerts), shown one at a time. */
    val scriptAlerts = androidx.compose.runtime.mutableStateListOf<String>()

    private fun showScriptAlert(message: String) {
        // a script that alerts in a loop can't queue dialogs without end
        if (message.isNotBlank() && scriptAlerts.size < MAX_SCRIPT_ALERTS) scriptAlerts.add(message)
    }

    fun dismissScriptAlert() {
        if (scriptAlerts.isNotEmpty()) scriptAlerts.removeAt(0)
    }

    /**
     * What a form's scripts said and asked of the viewer, from a tool's result: alerts are shown, a
     * page is shown, a web address asks first and printing prints; sending the form online isn't done.
     */
    private fun scriptOutput(doc: OpenDocument, r: JSONObject) {
        // a script that failed: kept out of sight, as the reference keeps it, but in the log
        r.optString("error").takeIf { it.isNotEmpty() && it != "null" }?.let { android.util.Log.w("PdfCraft", "form script: $it") }
        r.optJSONArray("alerts")?.let { a -> for (i in 0 until a.length()) showScriptAlert(a.optString(i)) }
        val requests = r.optJSONArray("requests") ?: return
        for (i in 0 until requests.length()) {
            val q = requests.optJSONObject(i) ?: continue
            when {
                q.has("page") -> doc.viewer.goToPage((q.optInt("page") - 1).coerceIn(0, doc.pageCount - 1))
                q.has("url") -> vm.sharing.linkPrompt = q.optString("url")
                q.has("print") -> vm.sharing.print(doc)
                q.has("submit") -> vm.tell(text(R.string.msg_button_submit))
            }
        }
    }

    /** Move to the next (or previous) fillable text or choice field in reading order. */
    fun nextField(doc: OpenDocument, from: io.github.artcraftandroid.pdfcraft.core.WidgetInfo, forward: Boolean) {
        vm.viewModelScope.launch {
            vm.loadAllWidgets(doc)
            if (vm.document !== doc || !doc.widgetsComplete) return@launch
            // the document's own tab order (Prepare form ▸ Tab order) leads; fields it doesn't name keep reading order
            val order = runCatching {
                val t = vm.engine?.tool("form_tab_order", mapOf("doc" to doc.id))?.optJSONArray("tab_order")
                if (t == null) emptyList() else (0 until t.length()).map { t.getString(it) }
            }.getOrDefault(emptyList())
            val fillable = io.github.artcraftandroid.pdfcraft.ui.viewer.inTabOrder(
                doc.widgets.filter { !it.readOnly && (it.kind == "text" || it.kind == "combo" || it.kind == "list") }, order,
            ) { it.field }
            val i = fillable.indexOfFirst { it.field == from.field && it.page == from.page && it.rect == from.rect }
            val next = fillable.getOrNull(if (forward) i + 1 else i - 1)
            fieldEdit = next?.let {
                if (it.page.toInt() != doc.viewer.currentPage) doc.viewer.goToPage(it.page.toInt(), (it.rect[1] - 60f).coerceAtLeast(0f))
                fieldEditOf(doc, it)
            }
        }
    }

    // ---- The reader's own details (#1423) ------------------------------------------------------

    /** The name, phone, email and address offered while a form is filled in. */
    val details = SavedDetails(vm.settings.appPrefs)

    /** Whether the details are being written or changed. */
    var editingDetails by mutableStateOf(false)

    /** What the fields of one document ask for, by field name. */
    private var meanings by mutableStateOf<Pair<ULong, Map<String, FieldMeaning>>?>(null)
    private var meaningsRead: Pair<ULong, Set<String>>? = null

    internal fun meaningsOf(doc: OpenDocument): Map<String, FieldMeaning> =
        meanings?.takeIf { it.first == doc.id }?.second.orEmpty()

    /** Read what [doc]'s text fields ask for: their description in the form, the words printed by them and their names. Nothing is sent anywhere. */
    internal suspend fun readMeanings(doc: OpenDocument) {
        vm.loadAllWidgets(doc)
        val eng = vm.engine ?: return
        if (vm.document !== doc || !doc.widgetsComplete) return
        val all = doc.widgets
        val asked = all.filter { takesDetails(it) }.distinctBy { it.field }.take(MAX_READ_FIELDS)
        val key = doc.id to asked.mapTo(HashSet()) { it.field }
        if (meaningsRead == key) return
        val found = HashMap<String, FieldMeaning>()
        try {
            val fields = eng.tool("form_fields", mapOf("doc" to doc.id)).optJSONArray("fields")
            val tips = (0 until (fields?.length() ?: 0)).mapNotNull { fields?.optJSONObject(it) }
                .filter { it.has("tooltip") }.associate { it.optString("name") to it.optString("tooltip") }
            for ((page, on) in asked.groupBy { it.page }) {
                val near = all.filter { it.page == page }
                val rects = on.flatMap { w -> labelRects(w, near) }
                // a page whose text can't be read still has its fields' names
                val printed = runCatching {
                    eng.command {
                        glyphsIn(doc.id, page, rects.flatten()).groupBy({ it.rect.toInt() }) { textOf(doc.id, TextRange(page, it.start, it.end)) }
                            .mapValues { it.value.joinToString(" ") }
                    }
                }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else emptyMap() }
                on.forEachIndexed { i, w ->
                    fun by(side: Int) = printed[i * 3 + side].orEmpty()
                    val beside = besideMeaning(by(0), by(1), by(2))
                    fieldMeaning(tips[w.field], w.field, beside)?.let { found[w.field] = it }
                }
            }
        } catch (_: MobileException) {
            return
        }
        if (vm.document !== doc) return
        meanings = doc.id to found
        meaningsRead = key
    }

    /** What "Fill all" would put in [doc]; [except] is a field with words typed in it. */
    internal fun detailsToFill(doc: OpenDocument, except: String? = null): Map<String, String> =
        if (!doc.info.allowsFormFilling) emptyMap()
        else fillPlan(doc.widgets, meaningsOf(doc), details.values, except)

    /** The reader tapped "Fill all": [values] go in as one step, which Undo takes back. */
    internal fun fillDetails(doc: OpenDocument, values: Map<String, String>) {
        val eng = vm.engine ?: return
        if (values.isEmpty()) return
        val pending = PendingEdit(doc)
        vm.viewModelScope.launch {
            try {
                var refused = 0
                val r = try {
                    eng.tool("form_fill", mapOf("doc" to doc.id, "values" to values))
                } catch (_: MobileException) {
                    // one field's own check refuses all of them: each by itself, a number with plain digits
                    val outputs = values.mapNotNull { (field, value) ->
                        listOf(value, plainDigits(value)).distinct().firstNotNullOfOrNull { v ->
                            try { eng.tool("form_fill", mapOf("doc" to doc.id, "values" to mapOf(field to v))) } catch (_: MobileException) { null }
                        }
                    }
                    refused = values.size - outputs.size
                    outputs.lastOrNull()
                }
                val filled = values.size - refused
                values.keys.forEach { refusedText.remove(doc.id to it) }
                vm.refresh(doc)
                pending.done()
                editEvent(doc, "form_fill_details", "filled" to filled, "refused" to refused)
                when {
                    refused == 0 -> vm.tellUndoable(plural(R.plurals.details_filled, filled, filled), doc)
                    filled == 0 -> vm.fail(text(R.string.details_refused_all))
                    else -> vm.tell(text(R.string.details_refused_some, filled, refused))
                }
                r?.let { scriptOutput(doc, it) }
            } catch (e: MobileException) {
                vm.fail(e.userMessage)
            } finally {
                pending.done()
            }
        }
    }

    // ---- Form auto-suggestions -----------------------------------------------------------------

    var formSuggestions by mutableStateOf(vm.settings.appPrefs.getBoolean("formSuggestions", true))
        private set

    fun updateFormSuggestions(on: Boolean) {
        formSuggestions = on
        vm.settings.appPrefs.edit().putBoolean("formSuggestions", on).apply()
    }

    /** Words typed into form fields before, newest first. */
    fun suggestionsFor(prefix: String): List<String> {
        if (!formSuggestions || prefix.isBlank()) return emptyList()
        val all = vm.settings.appPrefs.getString("suggestions", "").orEmpty().split('\n').filter { it.isNotBlank() }
        return all.filter { it.startsWith(prefix, ignoreCase = true) && !it.equals(prefix, ignoreCase = true) }.take(3)
    }

    fun rememberSuggestion(value: String) {
        if (!formSuggestions || value.isBlank() || value.length > 200 || details.holds(value)) return
        val all = vm.settings.appPrefs.getString("suggestions", "").orEmpty().split('\n').filter { it.isNotBlank() && it != value }
        vm.settings.appPrefs.edit().putString("suggestions", (listOf(value) + all).take(200).joinToString("\n")).apply()
    }

    fun clearFormSuggestions() {
        vm.settings.appPrefs.edit().remove("suggestions").apply()
        vm.tell(text(R.string.msg_suggestions_cleared))
    }
}

/** Past this many text fields in one form, the rest are offered every detail and not filled with the others. */
private const val MAX_READ_FIELDS = 600

/** The size Add text writes in, in points. */
internal const val ADDED_TEXT_SIZE = 12f

/** Where added text goes: its box's top-left corner and the width it wraps at, in points. */
internal class AddedTextSpot(val x: Float, val y: Float, val width: Float)

/**
 * The box for [text] added at ([x], [y]) of a [pageWidth] x [pageHeight] page: the engine's usual
 * width where there is room, narrower towards the right edge, and moved in only as far as the
 * text needs to stay on the page.
 */
internal fun addedTextSpot(text: String, size: Float, x: Float, y: Float, pageWidth: Float, pageHeight: Float): AddedTextSpot {
    val edge = 6f
    val most = (pageWidth - 2 * edge).coerceAtLeast(size)
    val width = (pageWidth - edge - x).coerceIn(minOf(size * 6, most), minOf(200f, most))
    val left = x.coerceAtMost(pageWidth - edge - width).coerceAtLeast(0f)
    val (lines, _, _) = FreeTextLayout.layout(text, size, width)
    val top = y.coerceAtMost(pageHeight - edge - lines.size * size * 1.2f).coerceAtLeast(0f)
    return AddedTextSpot(left, top, width)
}

/** A move of ([dx], [dy]) points right and down on screen, as right and up on a page shown turned [rotation] degrees clockwise. */
internal fun onPage(dx: Float, dy: Float, rotation: Int): Pair<Float, Float> = when (((rotation % 360) + 360) % 360) {
    90 -> dy to dx
    180 -> -dx to dy
    270 -> -dy to -dx
    else -> dx to -dy
}

/** [text] with Arabic and Persian digits, decimal and thousands marks as the ones form fields read. */
internal fun plainDigits(text: String): String = buildString(text.length) {
    for (c in text) append(
        when (c) {
            in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
            in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
            '\u066B' -> '.'
            '\u066C' -> ','
            '\u066A' -> '%'
            else -> c
        },
    )
}
