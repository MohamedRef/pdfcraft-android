package io.github.artcraftandroid.pdfcraft.ui

import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import io.github.artcraftandroid.pdfcraft.core.DocumentInfo
import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.ui.viewer.LinkFlash
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageImages
import io.github.artcraftandroid.pdfcraft.ui.viewer.Paragraph
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageSize
import io.github.artcraftandroid.pdfcraft.ui.viewer.SearchState
import io.github.artcraftandroid.pdfcraft.ui.viewer.TextSelectionState
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerController
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerState
import java.io.File
import kotlinx.coroutines.CoroutineScope

/**
 * A document open in the viewer: the engine's id for it, what the engine says about it, where it
 * came from (so saving can write back), and its view, tools and search.
 */
@Stable
class OpenDocument(
    val id: ULong,
    info: DocumentInfo,
    /** Where it was opened from (a picked or shared document, or a file), for writing back. */
    val source: Uri?,
    /**
     * The working file the engine saves to. A document opened in place ([lent]) reads its
     * original and has no working file until its first save.
     */
    val file: File,
    val images: PageImages,
    /** The password it was opened with. */
    val password: String?,
    engine: Engine,
    scope: CoroutineScope,
) {
    var info by mutableStateOf(info)
        private set

    /** Which generation each page is drawn at (see [io.github.artcraftandroid.pdfcraft.ui.viewer.PageGenerations]). */
    var pageGenerations by mutableStateOf(io.github.artcraftandroid.pdfcraft.ui.viewer.PageGenerations(info.generation.toLong()))
        private set

    val viewer = ViewerState(info.pages.map { PageSize(it.width, it.height) })
    val controller = ViewerController()

    /** This document at another page beside itself, or null (#1420); see [TabsController.splitSelf]. */
    var second by mutableStateOf<io.github.artcraftandroid.pdfcraft.ui.viewer.SecondPlace?>(null)
        private set
    private var secondSpot: io.github.artcraftandroid.pdfcraft.ui.viewer.JumpSpot? = null

    /** Show it there, its page images in [images]: where that half was last, or at first where the reader is. */
    internal fun openSecond(images: PageImages) {
        closeSecond()
        second = io.github.artcraftandroid.pdfcraft.ui.viewer.SecondPlace(viewer.pages, images, secondSpot ?: viewer.spot()).also { it.layOutAs(viewer) }
    }

    /** Let that half and its page images go; the document itself stays open. */
    internal fun closeSecond() {
        val s = second ?: return
        secondSpot = s.spot()
        second = null
        s.images.close()
    }

    /** The pages draw differently now with no edit made (a layer, hidden comments): draw them again. */
    internal fun redrawPages() {
        images.invalidate()
        second?.images?.invalidate()
    }
    /** Its page direction was looked for already (#1219). */
    internal var directionFound = false
    /** Keep the screen on only while this document is the active reader. */
    var keepAwake by mutableStateOf(false)
    val search = SearchState(engine, id, scope)
    val selection = TextSelectionState(engine, id, scope)

    /** A link's area flashing after it was tapped. */
    var linkFlash by mutableStateOf<LinkFlash?>(null)

    /** Opened by another app (a file manager's Open with, a share): closing it goes back there. */
    var fromOtherApp = false

    companion object {
        /** [readOnlyReason] when a write to the original failed. */
        const val WRITE_FAILED = "write_failed"

        /** Longest an eraser or lasso gesture waits for the edits before it, then for the page's comments, and how often it looks. */
        private const val EDITS_WAIT_MS = 15_000L
        private const val COMMENTS_WAIT_MS = 2_000L
        private const val COMMENTS_POLL_MS = 16L
    }

    /** Opened in place from its provider's file (#453): how its saves reach that file. */
    var lent: io.github.artcraftandroid.pdfcraft.engine.LentState? = null

    /**
     * Another app cut its original short while it was open in place (#476): the lost pages read as
     * zeros, so nothing is saved from it any more and it is opened again.
     */
    var lentChanged = false

    /** The kept scan this PDF was made from (#513), as its document information names it; null for any other PDF. */
    var scanLink by mutableStateOf<String?>(null)

    /** Its number in the diagnostics log, which never names the file. */
    var diagNumber = 0

    /** Whether saving can write back to [source] (else changes need Save a copy). */
    var writable by mutableStateOf(true)

    /**
     * Why [writable] is false (#491): the app was never allowed to write there (a [WriteAccess]
     * reason from opening), or [WRITE_FAILED] when writing the original failed during this visit.
     */
    var readOnlyReason: String? = null

    /** What [source] held when it was opened or last written (#1319): a save doesn't write over another app's changes. */
    internal var originalPrint: io.github.artcraftandroid.pdfcraft.engine.OriginalPrint? = null

    /** [file] was saved with changes no backup has yet (#1322): the next save hands it to the backups, once. */
    internal var backupOwed = false

    /** Changes saved into [file] that [source] doesn't have (it couldn't be written): closing offers a copy. */
    var notWrittenBack by mutableStateOf(false)

    /** A save is running now: the top bar says Saving… (#190). */
    var saving by mutableStateOf(false)

    /** Some save of this visit reached [source]: Save a copy can't leave the original as it was opened (#190). */
    var wroteOriginal = false

    /**
     * Save a copy's picker is open: saves keep the changes in [file] (with its recovery marker)
     * and don't write them over [source], so the original can stay as it was (#190).
     */
    var holdWriteBack = false

    /** The "can't save to the original" banner was closed for this visit (#191). */
    var readOnlyNoticeClosed by mutableStateOf(false)

    /** A file a chat or mail app sent, kept only in PdfCraft's own copy until it is saved to Downloads (#881). */
    var onlyInApp by mutableStateOf(false)

    /** Whether the "not in your files" notice was closed for this visit. */
    var onlyInAppNoticeClosed by mutableStateOf(false)

    /** Whether that notice was shown for an earlier file, so it stays hidden for this one (#1079). */
    var onlyInAppNoticeSeenBefore = false

    /** The links of each page (0-based), refreshed when the document changes. */
    var links by mutableStateOf<Map<Int, List<io.github.artcraftandroid.pdfcraft.core.LinkInfo>>>(emptyMap())
    /** Only visible page links are loaded; the initial open never scans every page. */
    val linkPagesLoaded = HashSet<Int>()

    /** The 3D models of each page loaded with its links (#1161). */
    var models3d by mutableStateOf<Map<Int, List<io.github.artcraftandroid.pdfcraft.core.Model3dSpot>>>(emptyMap())

    /** The 3D model open in the 3D viewer, if any (#1161). */
    var model3dOpen by mutableStateOf<io.github.artcraftandroid.pdfcraft.ui.viewer.Model3dOpen?>(null)

    /** The 3D model alive in its box on the page, if any (#1180): one at a time. */
    var model3dLive by mutableStateOf<io.github.artcraftandroid.pdfcraft.ui.viewer.Model3dOpen?>(null)

    /** Models that come alive by themselves but were closed: they stay closed until their page leaves the screen. */
    val model3dClosed = HashSet<Pair<Int, UInt>>()

    /** The comments, refreshed when the document changes (tapping one selects it). */
    var comments by mutableStateOf<List<io.github.artcraftandroid.pdfcraft.core.CommentInfo>>(emptyList())
    var commentsComplete by mutableStateOf(false)

    /** Tape lifted, tape drawing and a quiz (#143): the viewer's alone, never saved. */
    val study = io.github.artcraftandroid.pdfcraft.ui.viewer.StudyState()
    val overlayPagesLoaded = HashSet<Int>()

    /** Its signatures and signature fields with what validating them found, refreshed when the document changes. */
    var signatures by mutableStateOf<List<io.github.artcraftandroid.pdfcraft.ui.viewer.SignatureEntry>>(emptyList())

    /** The form fields' widgets, refreshed when the document changes. */
    var widgets by mutableStateOf<List<io.github.artcraftandroid.pdfcraft.core.WidgetInfo>>(emptyList())
    var widgetsComplete by mutableStateOf(false)

    /** Undo and Redo of the document's steps, one at a time (#945): each sees the history the one before left. */
    internal val stepLock = kotlinx.coroutines.sync.Mutex()

    /** No edit or Undo/Redo still on its way: a held Undo or Redo may take its next step (#945). */
    internal fun stepsSettled(): Boolean = pendingEdits.value <= 0 && !stepLock.isLocked

    /**
     * Whether [comments] has [page]'s comments as they are now. An edit under way can still change
     * their places on the page, and right after one the list is empty until it is read again.
     */
    internal fun commentsCurrent(page: Int): Boolean = stepsSettled() && (commentsComplete || page in overlayPagesLoaded)

    /** Waits for the edits under way, then for [page]'s comments to be read ([commentsCurrent]); whether they are. */
    internal suspend fun awaitComments(page: Int): Boolean {
        kotlinx.coroutines.withTimeoutOrNull(EDITS_WAIT_MS) { while (!stepsSettled()) kotlinx.coroutines.delay(COMMENTS_POLL_MS) }
        kotlinx.coroutines.withTimeoutOrNull(COMMENTS_WAIT_MS) { while (!commentsCurrent(page)) kotlinx.coroutines.delay(COMMENTS_POLL_MS) }
        return commentsCurrent(page)
    }

    /** What the active tool still holds (ink being drawn), to add when the tool is left. */
    var commitTool: (() -> Unit)? = null

    /**
     * Edits sent to the engine and not yet seen in [info] (#597): a save waits for them, so ink
     * added as the document closes is saved, not dropped as "nothing changed".
     */
    internal val pendingEdits = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** The Draw tool's ink the document does not have yet (see [InkDrafts]). */
    internal val ink = io.github.artcraftandroid.pdfcraft.ui.viewer.InkDrafts()

    /** The journal of [ink]'s strokes the file does not have yet (#680); null when it is off or the document has no source. */
    internal var inkJournal: io.github.artcraftandroid.pdfcraft.ui.viewer.DocInkJournal? = null

    /**
     * Undo and redo inside the active tool (strokes drawn but not yet added): while it is set the
     * top bar's undo and redo act on it and never reach the document, as the reference's do.
     */
    var localUndo by mutableStateOf<LocalUndo?>(null)

    /** The file name without its extension, as the reference titles documents. */
    private val editPages = EditPages()
    internal val editParagraphs get() = editPages.paragraphs

    val reader = io.github.artcraftandroid.pdfcraft.ui.viewer.ReaderState()
    internal var pendingPage: Int? = null
    internal var pendingSpot: Triple<Float, Float, Float>? = null

    val title: String get() = info.name.removeSuffix(".pdf").removeSuffix(".PDF")
    val name: String get() = info.name
    val pageCount: Int get() = info.pages.size

    /** The engine's view of the document changed (an edit, undo, save): refresh what follows from it. */
    /** Which page is which (a number that stays with a page), once known, and as the file on the phone has them. */
    internal var pageObjects: List<UInt>? = null
    internal var filePageObjects: List<UInt>? = null

    /** The bookmarks of pages deleted since the document opened, by page, for Undo. */
    internal var lostBookmarks: Map<UInt, io.github.artcraftandroid.pdfcraft.engine.UserBookmark> = emptyMap()

    /** The flashcards whose page was deleted since the document opened, by card, with the page, for Undo. */
    @Volatile
    internal var lostCards: Map<String, UInt> = emptyMap()

    fun update(newInfo: DocumentInfo, touchedPage: Int? = null) {
        val pagesChanged = newInfo.pages.size != info.pages.size ||
            newInfo.pages.zip(info.pages).any { (a, b) -> a.width != b.width || a.height != b.height }
        val generationChanged = newInfo.generation != info.generation
        if (pagesChanged || generationChanged) {
            editPages.invalidate()
            links = emptyMap()
            models3d = emptyMap()
            model3dLive = null
            linkPagesLoaded.clear()
            comments = emptyList()
            widgets = emptyList()
            commentsComplete = false
            widgetsComplete = false
            overlayPagesLoaded.clear()
        }
        pageGenerations = pageGenerations.next(newInfo.generation.toLong(), touchedPage, newInfo.pages.size, pagesChanged)
        info = newInfo
        if (pagesChanged) {
            viewer.pages = newInfo.pages.map { PageSize(it.width, it.height) }
            second?.pagesChanged(viewer.pages)
        }
        selection.clear()
        // hits found before pages were deleted or moved, or text changed, point at the wrong place
        if (pagesChanged || (generationChanged && touchedPage == null)) search.again(pageCount, viewer.currentPage)
    }
}

/**
 * A tool's own undo history (see [OpenDocument.localUndo]); the checks read Compose state.
 * [ownSteps] is whether Undo would now take back a step of the tool's own (a stroke not yet added)
 * and not the document's newest step: a message's Undo button must not be spent on it (#635).
 */
class LocalUndo(
    val canUndo: () -> Boolean, val canRedo: () -> Boolean, val undo: () -> Unit, val redo: () -> Unit,
    val ownSteps: () -> Boolean = { false },
)


/** Each document owns one cache. Even two empty maps must have different identities:
 * a load for an older revision may still be in flight when the first edit arrives. */
internal class EditPages {
    var paragraphs by mutableStateOf(mutableStateMapOf<Int, List<Paragraph>>(), referentialEqualityPolicy())
        private set

    fun invalidate() { paragraphs = mutableStateMapOf() }
}
