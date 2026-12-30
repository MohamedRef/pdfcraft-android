package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.geometry.Offset

/** Reversible changes to the uncommitted Draw layer, in actual gesture order. */
internal sealed class DraftInkEdit {
    /** One gesture's strokes (several when the pen left the page and came back, #75). */
    data class Added(val strokes: List<InkStroke>) : DraftInkEdit()
    data class Moved(val strokes: List<InkStroke>, val offset: Offset) : DraftInkEdit()
    /** Lasso Delete of draft strokes, each restored at its own position in paint order. */
    data class Removed(val strokes: List<Pair<Int, InkStroke>>) : DraftInkEdit()
    /**
     * A smart-gesture stroke that became a text highlight or underline (#148): the markup is the
     * document's own step [ownStep] (the session's step count right after it). Undoing this puts
     * the raw stroke back and takes the markup back; a second Undo then removes the stroke.
     */
    data class BecameMarkup(val index: Int, val stroke: InkStroke, val ownStep: Int) : DraftInkEdit()
    /** The eraser over drafts: all of them [before] and after it, in paint order. */
    data class Erased(val before: List<InkStroke>, val after: List<InkStroke>) : DraftInkEdit()
    /**
     * [steps] steps the document took from Draw (saved ink erased, moved, deleted) while drafts
     * were waiting: kept among the drafts' own edits, so Undo takes the newest change back first,
     * whichever of the two it changed. [draft] is what the same gesture did to the drafts: the
     * two are undone together.
     */
    class OfDocument(val steps: Int, val draft: DraftInkEdit? = null) : DraftInkEdit()
}

internal fun applyDraftInkEdit(strokes: SnapshotStateList<InkStroke>, edit: DraftInkEdit, forward: Boolean) {
    when (edit) {
        is DraftInkEdit.Added -> {
            if (forward) strokes.addAll(edit.strokes) else strokes.removeAll(edit.strokes)
        }
        is DraftInkEdit.Removed -> {
            if (forward) edit.strokes.forEach { (_, s) -> strokes.remove(s) }
            else edit.strokes.sortedBy { it.first }.forEach { (i, s) -> strokes.add(i.coerceIn(0, strokes.size), s) }
        }
        is DraftInkEdit.BecameMarkup -> {
            // Only the stroke's side; the caller undoes or redoes the document's markup step.
            if (forward) strokes.remove(edit.stroke) else strokes.add(edit.index.coerceIn(0, strokes.size), edit.stroke)
        }
        is DraftInkEdit.Erased -> {
            // a stroke this edit never saw (one the document refused and gave back meanwhile) stays, first in paint order
            val seen = (edit.before + edit.after).toHashSet()
            val others = strokes.filter { it !in seen }
            strokes.clear()
            strokes.addAll(others + (if (forward) edit.after else edit.before))
        }
        // Only the drafts' side; the caller undoes or redoes the document's steps.
        is DraftInkEdit.OfDocument -> edit.draft?.let { applyDraftInkEdit(strokes, it, forward) }
        is DraftInkEdit.Moved -> {
            val d = if (forward) edit.offset else -edit.offset
            edit.strokes.forEach { stroke ->
                for (i in stroke.points.indices) stroke.points[i] = stroke.points[i] + d
                stroke.preview = null
            }
        }
    }
}

/**
 * The Draw tool's ink that the document does not have yet. It belongs to the document, not to
 * the Draw layer on screen, so a save the engine refuses after the tool was left still finds
 * its strokes to keep (#73).
 */
internal class InkDrafts {
    /** Drafts, in paint order. */
    val strokes = mutableStateListOf<InkStroke>()
    /** A single ordered history keeps mixed draw/lasso/transform gestures undoable in the right order. */
    val edits = mutableStateListOf<DraftInkEdit>()
    val undone = mutableStateListOf<DraftInkEdit>()
    /** Strokes handed to the engine and not yet accepted: still drawn, no longer editable. */
    val saving = mutableStateListOf<InkStroke>()
    /**
     * Strokes the engine has, still drawn until their page is drawn with them (#921): without
     * this the page shown is the older one without the ink, and the ink vanishes until it renders.
     */
    val landing = mutableStateListOf<InkLanding>()

    /** Lets go of the landed strokes whose page [drawnGen] is drawn at least at their generation, or older than [maxMs]. */
    fun landed(drawnGen: (page: Int) -> Long, now: Long, maxMs: Long = LANDING_MAX_MS): Boolean =
        landing.removeAll { l -> now - l.at > maxMs || l.gens.all { (page, gen) -> drawnGen(page) >= gen } }

    /** Every draft on screen, in paint order: landed strokes, then those being saved, then drafts. */
    fun shown(): List<InkStroke> = landing.flatMap { it.strokes } + saving + strokes

    /** The drafts as they were when the eraser touched down: its undo step, or what a cancel puts back; null between gestures. */
    var eraseBefore: List<InkStroke>? = null

    /** The eraser's gesture was cancelled: the drafts it cut come back whole. */
    fun cancelErase() {
        eraseBefore?.let { before ->
            if (strokes.toList() != before) { strokes.clear(); strokes.addAll(before) }
        }
        eraseBefore = null
    }

    /**
     * The document took one step from a Draw edit. [draft] is what the edit's gesture did to the
     * drafts, when it did; else [below] is the newest of [edits] as the edit was sent. The step goes
     * with the first or right after the second, so strokes drawn while it ran stay above it. With
     * neither there (no drafts, or saved meanwhile) the document's own history has the order.
     */
    fun documentTook(draft: DraftInkEdit?, below: DraftInkEdit?) {
        undone.clear()
        fun find(e: DraftInkEdit?) = if (e == null) -1 else edits.indexOfLast { it === e || (it is DraftInkEdit.OfDocument && it.draft === e) }
        val own = find(draft)
        if (own >= 0) {
            val was = edits[own]
            edits[own] = if (was is DraftInkEdit.OfDocument) DraftInkEdit.OfDocument(was.steps + 1, was.draft) else DraftInkEdit.OfDocument(1, was)
            return
        }
        val after = find(below)
        if (after >= 0) edits.add(after + 1, DraftInkEdit.OfDocument(1))
    }

    /** Strokes the document did not take are drafts (again): before anything drawn since, and undoable. */
    fun giveBack(kept: List<InkStroke>) {
        strokes.addAll(0, kept)
        edits.addAll(0, kept.map { DraftInkEdit.Added(listOf(it)) })
        // an eraser gesture under way did not take them away either
        eraseBefore = eraseBefore?.let { kept + it }
    }

    /** Hand every draft over for saving; the caller passes them to [settle] when the engine is done. */
    fun takeForSaving(): List<InkStroke> {
        // The eraser is still down (the app was left mid-gesture): the drafts go as they were before
        // it. Finished, its path is erased from them once they are saved; cancelled, nothing is, and
        // they must not come back as drafts beside their saved copies.
        cancelErase()
        val taken = strokes.toList()
        saving.addAll(taken)
        strokes.clear()
        edits.clear()
        undone.clear()
        return taken
    }

    /**
     * The engine accepted the first [applied] of [taken] (see [inkSaveCommandGroups]). The others
     * go back to the drafts, before anything drawn since and undoable again, never dropped.
     * Returns how many were kept.
     */
    fun settle(taken: List<InkStroke>, applied: Int, landedGen: (page: Int) -> Long = { Long.MIN_VALUE }, now: Long = 0L): Int {
        saving.removeAll(taken.toSet())
        val took = taken.take(applied.coerceIn(0, taken.size))
        // the page shown still is the one without them until it is drawn again (#921)
        if (took.isNotEmpty()) landing.add(InkLanding(took, took.map { it.page }.distinct().associateWith(landedGen), now))
        val kept = taken.drop(applied.coerceIn(0, taken.size))
        if (kept.isEmpty()) return 0
        giveBack(kept)
        return kept.size
    }
}

/** Strokes the engine took, with the generation each page has with them, from [at] (uptime ms). */
internal class InkLanding(val strokes: List<InkStroke>, val gens: Map<Int, Long>, val at: Long)

/** At the latest this long after the engine took them, landed strokes stop being drawn: a page off screen is not drawn. */
internal const val LANDING_MAX_MS = 5_000L

/**
 * Which of the document's undo steps the current Draw session made (#78). Draw's Undo takes back
 * drafts first and then the document's steps; the steps made in this session (saved ink, the
 * eraser, lasso edits, shapes) are taken back quietly, as part of drawing, while an older step,
 * one made before Draw was entered, is [Route.Announced], with its name, as the top bar's Undo
 * does outside Draw. A Draw edit made while one is still running holds Undo and Redo until it
 * ends, since only then is it known whether it became a step.
 */
internal class DrawUndoSteps {
    enum class Route { Quiet, Announced }

    /** This session's steps at the top of the document's history. */
    var own by mutableIntStateOf(0)
        private set
    private var ownUndone by mutableIntStateOf(0)
    /** Older steps undone from Draw, redone (announced) before this session's own. */
    private var olderUndone by mutableIntStateOf(0)
    /** False once a draft was drawn after an undo: redoing a document step would reorder ink. */
    private var redoKept by mutableStateOf(true)
    /** Draw edits sent to the engine and not finished yet. */
    var running by mutableIntStateOf(0)
        private set

    val idle: Boolean get() = running == 0

    fun started() { running++ }

    /** A Draw edit ended; [steps] undo steps it added to the document (0 when refused or a no-op). */
    fun finished(steps: Int) {
        running = (running - 1).coerceAtLeast(0)
        if (steps > 0) {
            own += steps
            ownUndone = 0
            olderUndone = 0
            redoKept = true
        }
    }

    /** A new draft: the document's redo steps are no longer the next thing to redo. */
    fun drafted() {
        ownUndone = 0
        olderUndone = 0
        redoKept = false
    }

    fun undo(): Route = if (own > 0) {
        own--
        ownUndone++
        Route.Quiet
    } else {
        olderUndone++
        Route.Announced
    }

    /** Whether Redo goes to the document first: it undid something since the last draft was undone. */
    fun redoesDocumentFirst(): Boolean = ownUndone + olderUndone > 0

    /** The top own step is taken back as part of a draft edit ([DraftInkEdit.BecameMarkup]), not as a document undo. */
    fun releaseOwn() { own = (own - 1).coerceAtLeast(0) }

    /** ...and put back by its redo. */
    fun reclaimOwn() { own++ }

    fun canRedoDocument(documentHasRedo: Boolean): Boolean = documentHasRedo && redoKept

    fun redo(): Route = if (olderUndone > 0) {
        olderUndone--
        Route.Announced
    } else if (ownUndone > 0) {
        ownUndone--
        own++
        Route.Quiet
    } else {
        Route.Announced
    }
}
