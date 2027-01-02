package io.github.artcraftandroid.pdfcraft.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.viewModelScope
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.TileRect
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.engine.Pictures
import io.github.artcraftandroid.pdfcraft.engine.SavedMark
import io.github.artcraftandroid.pdfcraft.engine.SavedMarkStore
import io.github.artcraftandroid.pdfcraft.engine.toBitmap
import io.github.artcraftandroid.pdfcraft.engine.userMessage
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkClip
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkLassoBounds
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkSaveStroke
import io.github.artcraftandroid.pdfcraft.ui.viewer.cutOutSignature
import io.github.artcraftandroid.pdfcraft.ui.viewer.hex
import io.github.artcraftandroid.pdfcraft.ui.viewer.inkPasteOffset
import io.github.artcraftandroid.pdfcraft.ui.viewer.inkSaveCommandGroups
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An edit that puts a saved mark on a page: the engine tool and its arguments. */
internal class MarkEdit(val tool: String, val args: Map<String, Any?>)

/** A picture chosen for a stamp, and the same without its paper when there is ink on it to cut out. */
class NewStamp(val doc: OpenDocument, val picture: Bitmap, val cutOut: Bitmap?)

/** Drawings saved with the lasso and stamp pictures of one's own, kept for every file (#1424). */
class SavedMarksController internal constructor(private val vm: AppViewModel) {
    private val store = SavedMarkStore(vm.getApplication<Application>().filesDir)

    /** What is saved, newest first. */
    var marks by mutableStateOf<List<SavedMark>>(emptyList())
        private set

    /** A stamp picture being added, before it is kept. */
    var newStamp by mutableStateOf<NewStamp?>(null)

    /** The lasso's list of saved marks is open over a document: what choosing one does. */
    internal var choosing by mutableStateOf<Choosing?>(null)
    internal class Choosing(val doc: OpenDocument, val place: (SavedMark) -> Unit)

    init {
        vm.viewModelScope.launch {
            withContext(Dispatchers.IO) { store.forgetRemoved() }
            reload()
        }
    }

    private suspend fun reload() { marks = withContext(Dispatchers.IO) { store.list() } }

    /**
     * Run [block] on a blank page of its own, a [side] points square, which is closed after it: a
     * drawing is put together and turned there, never in the reader's document.
     */
    private suspend fun <T> onBlankPage(eng: Engine, side: Float, block: suspend (ULong) -> T): T {
        val id = eng.tool("doc_create", mapOf("from" to "blank", "width" to side.toDouble(), "height" to side.toDouble())).getLong("doc").toULong()
        try {
            return block(id)
        } finally {
            withContext(NonCancellable) { runCatching { eng.command { close(id, true) } } }
        }
    }

    /** Turn (clockwise as seen) and scale every comment on the blank page [id] about its middle. */
    private suspend fun turn(eng: Engine, id: ULong, side: Float, scale: Float, degrees: Int) {
        val middle = side / 2.0
        val n = eng.command { comments(id) }.size
        for (part in (1..n).chunked(MAX_AT_ONCE)) {
            eng.tool("comments_edit_many", mapOf("doc" to id.toLong(), "page" to 1, "comments" to part, "transform" to listOf(middle, middle, scale.toDouble(), degrees.toDouble())))
        }
    }

    /** All of blank page [id] as XFDF. */
    private suspend fun copyAll(eng: Engine, id: ULong): String {
        val all = eng.command { comments(id) }
        return eng.tool("comments_copy", mapOf("doc" to id.toLong(), "comments" to all.map { listOf(1, it.index.toInt() + 1) })).getString("xfdf")
    }

    /** Keep what the lasso took from page [page] of [doc]. */
    internal suspend fun saveDrawing(doc: OpenDocument, page: Int, clip: InkClip) {
        val eng = vm.engine ?: return
        val turned = doc.info.pages.getOrNull(page)?.rotation?.toInt() ?: 0
        try {
            val b = clip.bounds
            val side = ((b.right - b.left) + (b.bottom - b.top)) * 1.5f + 100f
            // what is at the selection's middle goes to the blank page's middle
            val by = Offset(side / 2f, side / 2f) - clip.center
            onBlankPage(eng, side) { id ->
                val center = clip.savedCenter
                if (clip.xfdf != null && center != null) {
                    eng.tool("comments_paste", mapOf("doc" to id.toLong(), "page" to 1, "xfdf" to clip.xfdf, "at" to listOf((center.x + by.x).toDouble(), (center.y + by.y).toDouble())))
                    // replies are a talk about this file, not part of the drawing
                    val replies = eng.command { comments(id) }.filter { it.replyTo != null }
                    if (replies.isNotEmpty()) eng.tool("comments_delete", mapOf("doc" to id.toLong(), "comments" to replies.map { listOf(1, it.index.toInt() + 1) }))
                    // kept upright, as it was seen on a page shown turned
                    if (turned != 0) turn(eng, id, side, 1f, turned)
                }
                val drafts = clip.strokes.map { s -> InkSaveStroke(0, s.appearance, s.points.map { it + by }, s.scales.toList(), s.pressureSensitive, s.densities.toList(), s.group) }
                if (drafts.isNotEmpty()) eng.commentAddSteps(id.toLong(), inkSaveCommandGroups(drafts) { androidx.compose.ui.graphics.Color(it).hex() })
                val rects = eng.command { comments(id) }.map { it.rect }.filter { it.size == 4 }
                check(rects.isNotEmpty()) { "nothing to keep" }
                val box = InkLassoBounds(rects.minOf { min(it[0], it[2]) }, rects.minOf { min(it[1], it[3]) }, rects.maxOf { max(it[0], it[2]) }, rects.maxOf { max(it[1], it[3]) })
                val xfdf = copyAll(eng, id)
                val preview = preview(eng, id, side, box)
                withContext(Dispatchers.IO) { store.addDrawing(xfdf, preview, box.right - box.left, box.bottom - box.top) }
            }
            reload()
            Diag.event(DiagArea.Ink, "saved_mark", "action" to "save_drawing", "drafts" to clip.strokes.size, "saved" to clip.savedCount, "page_turned" to turned, "kept" to marks.size)
            vm.tell(text(R.string.saved_marks_saved))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            vm.fail(e.userMessage)
        }
    }

    /** A PNG of [box] on blank page [id]; light ink, made for dark paper, is shown on dark. */
    private suspend fun preview(eng: Engine, id: ULong, side: Float, box: InkLassoBounds): ByteArray {
        val scale = (PREVIEW_PX / max(box.right - box.left, box.bottom - box.top)).coerceAtMost(4f)
        val px = ceil(side * scale).toInt()
        val x = floor((box.left - 2f) * scale).toInt().coerceIn(0, px - 1)
        val y = floor((box.top - 2f) * scale).toInt().coerceIn(0, px - 1)
        val w = ceil((box.right - box.left + 4f) * scale).toInt().coerceIn(1, px - x)
        val h = ceil((box.bottom - box.top + 4f) * scale).toInt().coerceIn(1, px - y)
        suspend fun draw() = withContext(eng.thumbnails) {
            eng.session.renderPage(id, 0u, scale, TileRect(x.toUInt(), y.toUInt(), w.toUInt(), h.toUInt())).toBitmap()
        }
        var picture = draw()
        if (!withContext(Dispatchers.Default) { picture.showsInk() }) {
            eng.tool("doc_background", mapOf("doc" to id.toLong(), "color" to DARK_PAPER))
            picture = draw()
        }
        return withContext(Dispatchers.Default) { picture.png() }
    }

    /**
     * The edit that puts [mark] on [page] of [doc] with its middle at ([x], [y]), moved in from the
     * page's edges, made smaller when it is larger than the page, and upright on a page shown turned.
     * Null, and a message, when the mark can't be read.
     */
    internal suspend fun edit(doc: OpenDocument, mark: SavedMark, page: Int, x: Float, y: Float): MarkEdit? {
        val eng = vm.engine ?: return null
        val size = doc.viewer.pages.getOrNull(page) ?: return null
        val fits = mark.width <= size.width && mark.height <= size.height
        val scale = if (fits) 1f else min(size.width / mark.width, size.height / mark.height) * 0.9f
        val w = mark.width * scale
        val h = mark.height * scale
        val at = inkPasteOffset(InkLassoBounds(0f, 0f, w, h), Offset(x, y), size.width, size.height)
        return try {
            if (!mark.drawing) {
                if (!withContext(Dispatchers.IO) { mark.file.isFile }) throw java.io.FileNotFoundException()
                MarkEdit("stamp_custom", mapOf(
                    "page" to page + 1, "path" to mark.file.absolutePath, "name" to STAMP_NAME, "author" to vm.commenting.author,
                    "rect" to listOf(at.x, at.y, at.x + w, at.y + h).map { it.toDouble() },
                ))
            } else {
                val kept = withContext(Dispatchers.IO) { mark.file.readText() }
                val turned = doc.info.pages.getOrNull(page)?.rotation?.toInt() ?: 0
                val side = (mark.width + mark.height) * 1.5f + 100f
                val xfdf = if (turned == 0 && scale == 1f) kept else onBlankPage(eng, side) { id ->
                    eng.tool("comments_paste", mapOf("doc" to id.toLong(), "page" to 1, "xfdf" to kept, "at" to listOf(side / 2.0, side / 2.0)))
                    turn(eng, id, side, scale, -turned)
                    copyAll(eng, id)
                }
                MarkEdit("comments_paste", mapOf("page" to page + 1, "xfdf" to xfdf, "at" to listOf((at.x + w / 2f).toDouble(), (at.y + h / 2f).toDouble())))
            }.also { Diag.event(DiagArea.Ink, "saved_mark", "action" to "place", "drawing" to mark.drawing, "scaled" to (scale != 1f)) }
        } catch (e: java.io.IOException) {
            vm.fail(text(R.string.saved_marks_unreadable))
            reload()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            vm.fail(e.userMessage)
            null
        }
    }

    /** Put [mark] on [page] of [doc] where it was tapped (the Stamp tool). */
    fun place(doc: OpenDocument, mark: SavedMark, page: Int, x: Float, y: Float) {
        vm.viewModelScope.launch {
            val edit = edit(doc, mark, page, x, y) ?: return@launch
            if (vm.document === doc) vm.runTool(doc, edit.tool, edit.args)
        }
    }

    /** Choose a picture to keep as a stamp. */
    fun pickStamp(doc: OpenDocument) = vm.requests.image { uri -> if (uri != null) readStamp(doc, uri) }

    private fun readStamp(doc: OpenDocument, uri: Uri) {
        vm.viewModelScope.launch {
            val read = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = vm.getApplication<Application>().contentResolver
                    val picture = Pictures.decode(android.graphics.ImageDecoder.createSource(resolver, uri), STAMP_PIXELS)
                    val px = IntArray(picture.width * picture.height)
                    picture.getPixels(px, 0, picture.width, 0, 0, picture.width, picture.height)
                    val cut = cutOutSignature(px, picture.width, picture.height)?.let { Bitmap.createBitmap(it.pixels, it.width, it.height, Bitmap.Config.ARGB_8888) }
                    NewStamp(doc, picture, cut)
                }.getOrNull()
            }
            if (read == null) vm.fail(text(R.string.msg_image_unreadable)) else if (vm.document === doc) newStamp = read
        }
    }

    /** Keep the picture of [stamp] and make it the one the next tap places. */
    fun keepStamp(stamp: NewStamp, withoutPaper: Boolean) {
        newStamp = null
        val picture = if (withoutPaper) stamp.cutOut ?: stamp.picture else stamp.picture
        vm.viewModelScope.launch {
            try {
                val (w, h) = stampSize(picture.width, picture.height)
                val mark = withContext(Dispatchers.IO) { store.addPicture(picture.png(), w, h) }
                reload()
                Diag.event(DiagArea.Ink, "saved_mark", "action" to "add_stamp", "without_paper" to withoutPaper, "kept" to marks.size)
                stamp.doc.controller.savedMark = mark
                vm.tell(text(R.string.viewer_hint_stamp))
            } catch (e: java.io.IOException) {
                vm.fail(e.userMessage)
            }
        }
    }

    /** Delete [gone] from what is saved, with Undo; what is already on pages stays there. */
    fun delete(doc: OpenDocument, gone: List<SavedMark>) {
        if (gone.isEmpty()) return
        vm.viewModelScope.launch {
            withContext(Dispatchers.IO) { store.remove(gone) }
            reload()
            if (doc.controller.savedMark in gone) doc.controller.savedMark = null
            vm.tell(text(R.string.saved_marks_deleted), text(R.string.common_undo)) {
                vm.viewModelScope.launch {
                    withContext(Dispatchers.IO) { store.restore() }
                    reload()
                }
            }
        }
    }

    private companion object {
        /** The most comments one engine call takes. */
        const val MAX_AT_ONCE = 500
        const val PREVIEW_PX = 240f
        const val DARK_PAPER = "#2B2B2B"
        /** As the engine names its own stamps, in English in every file. */
        const val STAMP_NAME = "Stamp"
        /** Plenty for a stamp 160 points across, and small enough to put in a file many times. */
        const val STAMP_PIXELS = 640_000L
    }
}

/** How large a stamp picture of [w] by [h] pixels is placed, in points: its own size, at most 160 points a side. */
internal fun stampSize(w: Int, h: Int): Pair<Float, Float> {
    val scale = min(0.75f, 160f / max(w, h))
    return (w * scale).coerceAtLeast(1f) to (h * scale).coerceAtLeast(1f)
}

/** Whether anything in this picture stands out from white paper. */
private fun Bitmap.showsInk(): Boolean {
    val px = IntArray(width * height)
    getPixels(px, 0, width, 0, 0, width, height)
    return px.any { min(Color.red(it), min(Color.green(it), Color.blue(it))) < 200 }
}

private fun Bitmap.png(): ByteArray = ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
