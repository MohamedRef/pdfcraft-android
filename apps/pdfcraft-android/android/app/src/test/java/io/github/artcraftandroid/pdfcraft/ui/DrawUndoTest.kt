package io.github.artcraftandroid.pdfcraft.ui

import androidx.compose.ui.geometry.Offset
import io.github.artcraftandroid.pdfcraft.engine.ToolBatchException
import io.github.artcraftandroid.pdfcraft.engine.runToolBatch
import io.github.artcraftandroid.pdfcraft.ui.viewer.DraftInkEdit
import io.github.artcraftandroid.pdfcraft.ui.viewer.DrawUndoSteps
import io.github.artcraftandroid.pdfcraft.ui.viewer.DrawUndoSteps.Route
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkAppearance
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkDrafts
import io.github.artcraftandroid.pdfcraft.ui.viewer.InkStroke
import io.github.artcraftandroid.pdfcraft.ui.viewer.applyDraftInkEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** #72, #73, #78: the Draw tool's drafts, their save and its Undo. */
class DrawUndoTest {
    private fun stroke() = InkStroke(0, InkAppearance(0xFF000000.toInt(), 1f, 2f, null)).apply {
        points.add(Offset(0f, 0f)); points.add(Offset(1f, 1f))
        scales.add(1f); scales.add(1f)
    }

    /** A fake document history: each command is one undo step, `bad` ones are refused. */
    private class History(val bad: Set<String> = emptySet()) {
        val steps = ArrayList<String>()
        fun execute(args: Map<String, Any?>) {
            val id = args["id"] as String
            if (id in bad) throw IllegalStateException("refused $id")
            steps.add(id)
        }
        fun undo(@Suppress("UNUSED_PARAMETER") args: Map<String, Any?>) { steps.removeAt(steps.lastIndex) }
    }

    private fun groups(vararg ids: List<String>) = ids.map { g -> g.map { mapOf<String, Any?>("id" to it) } }

    @Test fun aBatchAppliesEveryGroupInOrder() {
        val h = History()
        assertEquals(2, runToolBatch(groups(listOf("a"), listOf("b1", "b2")), h::execute, h::undo))
        assertEquals(listOf("a", "b1", "b2"), h.steps)
    }

    @Test fun aRefusedGroupIsTakenBackWholeAndTheEarlierOnesStay() {
        val h = History(bad = setOf("b2"))
        try {
            runToolBatch(groups(listOf("a"), listOf("b1", "b2"), listOf("c")), h::execute, h::undo)
            fail("expected the refusal")
        } catch (e: ToolBatchException) {
            assertEquals(1, e.applied)
            assertTrue(e.rolledBack)
            assertEquals("refused b2", e.cause.message)
        }
        // b1 was undone with its group; c never ran.
        assertEquals(listOf("a"), h.steps)
    }

    @Test fun aChangeToSavedInkStandsAmongTheDraftsInOrder() {
        val d = InkDrafts()
        val first = DraftInkEdit.Added(listOf(stroke()))
        d.edits.add(first)
        d.undone.add(DraftInkEdit.Added(listOf(stroke())))
        // sent with only the first stroke there; a second was drawn before it was done
        val second = DraftInkEdit.Added(listOf(stroke()))
        d.edits.add(second)
        d.documentTook(null, first)
        assertEquals(3, d.edits.size)
        assertTrue(d.edits[0] === first && d.edits[2] === second)
        assertEquals(1, (d.edits[1] as DraftInkEdit.OfDocument).steps)
        assertTrue("redo is over", d.undone.isEmpty())
    }

    @Test fun oneGestureOverDraftsAndSavedInkIsOneStep() {
        val d = InkDrafts()
        val (a, b) = stroke() to stroke()
        d.strokes.addAll(listOf(a, b))
        val erased = DraftInkEdit.Erased(listOf(a, b), listOf(a))
        applyDraftInkEdit(d.strokes, erased, forward = true)
        d.edits.add(erased)
        // its text markups and its ink
        repeat(2) { d.documentTook(erased, erased) }
        val step = d.edits.single() as DraftInkEdit.OfDocument
        assertEquals(2, step.steps)
        applyDraftInkEdit(d.strokes, step, forward = false)
        assertEquals(listOf(a, b), d.strokes.toList())
        applyDraftInkEdit(d.strokes, step, forward = true)
        assertEquals(listOf(a), d.strokes.toList())
        // the next change to saved ink goes above it
        d.documentTook(null, erased)
        assertEquals(listOf(2, 1), d.edits.map { (it as DraftInkEdit.OfDocument).steps })
    }

    @Test fun withNoDraftsLeftTheDocumentsHistoryHasTheOrder() {
        val d = InkDrafts()
        d.documentTook(null, null)
        val saved = DraftInkEdit.Added(listOf(stroke()))
        d.edits.add(saved)
        d.takeForSaving()
        d.documentTook(null, saved)
        assertTrue(d.edits.isEmpty())
    }

    @Test fun refusedDraftsComeBackBeforeNewerOnesAndUndoable() {
        val d = InkDrafts()
        val (a, b, c) = List(3) { stroke() }
        d.strokes.addAll(listOf(a, b, c))
        d.edits.addAll(listOf(a, b, c).map { DraftInkEdit.Added(listOf(it)) })
        val taken = d.takeForSaving()
        assertEquals(listOf(a, b, c), d.saving.toList())
        assertTrue(d.strokes.isEmpty() && d.edits.isEmpty())
        // drawn while the save runs
        val newer = stroke()
        d.strokes.add(newer)
        d.edits.add(DraftInkEdit.Added(listOf(newer)))
        // the engine took only the first
        assertEquals(2, d.settle(taken, applied = 1))
        assertTrue(d.saving.isEmpty())
        assertEquals(listOf(b, c, newer), d.strokes.toList())
        assertEquals(listOf(b, c, newer).map { DraftInkEdit.Added(listOf(it)) }, d.edits.toList())
    }

    @Test fun acceptedDraftsLeaveNothingBehind() {
        val d = InkDrafts()
        d.strokes.add(stroke())
        val taken = d.takeForSaving()
        assertEquals(0, d.settle(taken, applied = 1))
        assertTrue(d.saving.isEmpty() && d.strokes.isEmpty() && d.edits.isEmpty())
    }

    /** #921: ink the engine took stays drawn until its page is drawn with it, never longer than the cap. */
    @Test fun acceptedDraftsStayShownUntilTheirPageIsDrawn() {
        val d = InkDrafts()
        val a = stroke()
        val b = InkStroke(3, InkAppearance(0xFF000000.toInt(), 1f, 2f, null))
        d.strokes.addAll(listOf(a, b))
        val taken = d.takeForSaving()
        assertEquals(listOf(a, b), d.shown())
        // page 0 now at generation 7, page 3 at 9
        assertEquals(0, d.settle(taken, applied = 2, landedGen = { if (it == 0) 7L else 9L }, now = 1_000L))
        assertEquals(listOf(a, b), d.shown())
        // only page 0 drawn anew: both stay, one landing is one save
        d.landed({ if (it == 0) 7L else 8L }, now = 1_100L)
        assertEquals(listOf(a, b), d.shown())
        d.landed({ if (it == 0) 7L else 9L }, now = 1_200L)
        assertTrue(d.shown().isEmpty())
    }

    @Test fun landedInkIsLetGoAfterTheCapWhenItsPageIsNotDrawn() {
        val d = InkDrafts()
        d.strokes.add(stroke())
        d.settle(d.takeForSaving(), applied = 1, landedGen = { 5L }, now = 0L)
        d.landed({ 4L }, now = 4_999L)
        assertEquals(1, d.landing.size)
        d.landed({ 4L }, now = 5_001L)
        assertTrue(d.landing.isEmpty())
    }

    @Test fun refusedDraftsDoNotLand() {
        val d = InkDrafts()
        val a = stroke()
        d.strokes.add(a)
        assertEquals(1, d.settle(d.takeForSaving(), applied = 0, landedGen = { 5L }, now = 0L))
        assertTrue(d.landing.isEmpty())
        assertEquals(listOf(a), d.shown())
    }

    /** #78: rotate, enter Draw, draw and save a stroke, Undo twice. */
    @Test fun undoNamesAnEditMadeBeforeDraw() {
        val s = DrawUndoSteps()
        s.started(); s.finished(steps = 1) // the stroke, saved
        assertEquals(Route.Quiet, s.undo()) // takes the stroke back
        assertEquals(Route.Announced, s.undo()) // "Rotate page undone"
        // Redo goes back in the opposite order.
        assertTrue(s.redoesDocumentFirst())
        assertEquals(Route.Announced, s.redo())
        assertEquals(Route.Quiet, s.redo())
        assertFalse(s.redoesDocumentFirst())
    }

    @Test fun editsThatAddNoStepAreNotCounted() {
        val s = DrawUndoSteps()
        s.started()
        assertFalse(s.idle) // Undo waits while a Draw edit runs
        s.finished(steps = 0) // an eraser that met no ink, or a refused save
        assertTrue(s.idle)
        assertEquals(0, s.own)
        assertEquals(Route.Announced, s.undo())
    }

    @Test fun aNewDraftEndsTheDocumentsRedo() {
        val s = DrawUndoSteps()
        s.started(); s.finished(steps = 2)
        s.undo()
        assertTrue(s.canRedoDocument(documentHasRedo = true))
        s.drafted()
        assertFalse(s.redoesDocumentFirst())
        assertFalse(s.canRedoDocument(documentHasRedo = true))
        // Saving that draft is a new document edit: redo is possible again later.
        s.started(); s.finished(steps = 1)
        assertEquals(2, s.own)
        assertTrue(s.canRedoDocument(documentHasRedo = true))
    }

    /** #148: a gesture stroke that became a highlight comes back on the first Undo and goes on the second. */
    @Test fun aStrokeThatBecameMarkupIsUndoneInTwoSteps() {
        val d = InkDrafts()
        val steps = DrawUndoSteps()
        val (a, g) = List(2) { stroke() }
        d.strokes.add(a); d.edits.add(DraftInkEdit.Added(listOf(a)))
        d.strokes.add(g); d.edits.add(DraftInkEdit.Added(listOf(g)))
        // the gesture: the stroke steps aside and the markup is the session's own step
        d.strokes.remove(g)
        steps.started(); steps.finished(1)
        val became = DraftInkEdit.BecameMarkup(1, g, steps.own)
        d.edits.add(became)
        assertEquals(listOf(a), d.strokes.toList())
        // Undo 1: the raw stroke is back where it was, and the markup step is no longer counted as own
        val e1 = d.edits.removeAt(d.edits.lastIndex)
        assertEquals(became, e1)
        assertEquals(steps.own, (e1 as DraftInkEdit.BecameMarkup).ownStep)
        steps.releaseOwn()
        io.github.artcraftandroid.pdfcraft.ui.viewer.applyDraftInkEdit(d.strokes, e1, forward = false)
        assertEquals(listOf(a, g), d.strokes.toList())
        assertEquals(0, steps.own)
        assertFalse(steps.redoesDocumentFirst())
        // Undo 2: the stroke itself goes
        val e2 = d.edits.removeAt(d.edits.lastIndex)
        io.github.artcraftandroid.pdfcraft.ui.viewer.applyDraftInkEdit(d.strokes, e2, forward = false)
        assertEquals(listOf(a), d.strokes.toList())
        // Redo twice: stroke, then markup again (stroke steps aside, the step is own again)
        io.github.artcraftandroid.pdfcraft.ui.viewer.applyDraftInkEdit(d.strokes, e2, forward = true)
        steps.reclaimOwn()
        io.github.artcraftandroid.pdfcraft.ui.viewer.applyDraftInkEdit(d.strokes, e1, forward = true)
        assertEquals(listOf(a), d.strokes.toList())
        assertEquals(e1.ownStep, steps.own)
    }

    @Test fun markupArgumentsCarryOneQuadPerRectangle() {
        val args = io.github.artcraftandroid.pdfcraft.ui.viewer.markupArgs(
            io.github.artcraftandroid.pdfcraft.ui.viewer.TextMarkup.Underline, 2, listOf(floatArrayOf(10f, 20f, 50f, 30f)),
            androidx.compose.ui.graphics.Color(0xFF0072B2), 0.5f, "Mo",
        )
        assertEquals(3, args["page"])
        assertEquals(listOf(listOf(10.0, 20.0, 50.0, 20.0, 10.0, 30.0, 50.0, 30.0)), args["quads"])
        assertEquals("#0072B2", args["color"])
        assertEquals(0.5, args["opacity"])
        assertEquals("Mo", args["author"])
    }

    /** A refused save gives its strokes back; undoing an eraser cut made while it ran must not drop them. */
    @Test fun undoingAnEraserCutKeepsStrokesTheDocumentGaveBack() {
        val d = InkDrafts()
        val a = stroke()
        d.strokes.add(a)
        val taken = d.takeForSaving()
        val b = stroke()
        val piece = stroke()
        d.strokes.add(b)
        val cut = DraftInkEdit.Erased(listOf(b), listOf(piece))
        applyDraftInkEdit(d.strokes, cut, forward = true)
        d.edits.add(cut)
        assertEquals(1, d.settle(taken, applied = 0))
        assertEquals(listOf(a, piece), d.strokes.toList())
        applyDraftInkEdit(d.strokes, cut, forward = false)
        assertEquals(listOf(a, b), d.strokes.toList())
        applyDraftInkEdit(d.strokes, cut, forward = true)
        assertEquals(listOf(a, piece), d.strokes.toList())
    }

    @Test fun cancellingTheEraserKeepsStrokesGivenBackMeanwhile() {
        val d = InkDrafts()
        val a = stroke()
        d.strokes.add(a)
        val taken = d.takeForSaving()
        val b = stroke()
        d.strokes.add(b)
        d.eraseBefore = d.strokes.toList()
        d.strokes.remove(b)
        d.settle(taken, applied = 0)
        d.cancelErase()
        assertEquals(listOf(a, b), d.strokes.toList())
        assertEquals(null, d.eraseBefore)
    }

    /** The app left with the eraser down: the drafts are saved whole, once, and the cancel brings no second copy. */
    @Test fun aSaveWithTheEraserDownDoesNotDoubleTheDrafts() {
        val d = InkDrafts()
        val a = stroke()
        val b = stroke()
        d.strokes.addAll(listOf(a, b))
        d.eraseBefore = d.strokes.toList()
        d.strokes.remove(b)
        assertEquals(listOf(a, b), d.takeForSaving())
        d.cancelErase()
        assertTrue(d.strokes.isEmpty())
    }
}
