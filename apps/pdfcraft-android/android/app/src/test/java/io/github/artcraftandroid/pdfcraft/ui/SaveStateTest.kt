package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.viewer.SaveState
import io.github.artcraftandroid.pdfcraft.ui.viewer.inkNotInEngine
import io.github.artcraftandroid.pdfcraft.ui.viewer.saveState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The top bar says whether changes are in the file (#190). */
class SaveStateTest {
    private fun state(edited: Boolean = true, saving: Boolean = false, dirty: Boolean = false, notWrittenBack: Boolean = false, writable: Boolean = true, hasSource: Boolean = true) =
        saveState(edited, saving, dirty, notWrittenBack, writable, hasSource)

    @Test
    fun nothingIsShownBeforeTheFirstEdit() {
        assertNull(state(edited = false))
    }

    @Test
    fun anEditIsUnsavedUntilASaveFinishes() {
        assertEquals(SaveState.Unsaved, state(dirty = true))
        assertEquals(SaveState.Saving, state(dirty = true, saving = true))
        assertEquals(SaveState.Saved, state())
    }

    @Test
    fun changesHeldBackFromTheOriginalAreNotSaved() {
        // saved into the working copy only, while Save a copy's picker was open
        assertEquals(SaveState.Unsaved, state(notWrittenBack = true))
    }

    @Test
    fun aFileThatCannotBeWrittenKeepsTheChangesInTheApp() {
        assertEquals(SaveState.KeptInApp, state(dirty = true, writable = false))
        assertEquals(SaveState.KeptInApp, state(notWrittenBack = true, writable = false))
    }

    @Test
    fun inkTheEngineDoesNotHaveYetIsUnsaved() {
        // #930: the mark shows with the first draft and while drafts are handed over, not when the engine has them
        assertFalse(inkNotInEngine(drafts = 0, handingOver = 0))
        assertTrue(inkNotInEngine(drafts = 1, handingOver = 0))
        assertTrue(inkNotInEngine(drafts = 0, handingOver = 20))
        assertEquals(SaveState.Unsaved, state(edited = false, dirty = inkNotInEngine(drafts = 0, handingOver = 20)))
    }

    @Test
    fun aHeldUndoRepeatsFasterButNotFasterThanItsFloor() {
        // #931
        assertEquals(HOLD_REPEAT_FIRST_GAP_MS, holdRepeatGap(0))
        assertTrue(holdRepeatGap(3) < holdRepeatGap(1))
        assertEquals(HOLD_REPEAT_FASTEST_MS, holdRepeatGap(50))
    }
}
