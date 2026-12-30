package io.github.artcraftandroid.pdfcraft.ui

import android.media.MediaRecorder
import androidx.test.core.app.ApplicationProvider
import io.github.artcraftandroid.pdfcraft.engine.RecordingClock
import io.github.artcraftandroid.pdfcraft.ui.viewer.LectureMoment
import io.github.artcraftandroid.pdfcraft.ui.viewer.WrittenInk
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ink written in a lecture is marked with when it was written, not with when it was saved. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LectureInkTest {
    private fun session(id: String) = NoteTakingController.LectureSession("u", "t", id, File(id), 0, MediaRecorder(ApplicationProvider.getApplicationContext()), RecordingClock { 0 })
    private fun Map<NoteTakingController.LectureSession, List<io.github.artcraftandroid.pdfcraft.engine.LectureMark>>.plain() = entries.associate { (s, m) -> s.id to m.map { it.comment to it.atMs } }

    @Test fun eachStrokeKeepsItsOwnTime() {
        val s = session("a")
        val written = listOf(WrittenInk(0, LectureMoment(s, 1000)), WrittenInk(1, LectureMoment(s, 2000)), WrittenInk(0, LectureMoment(s, 3000)))
        // page 0 had ink before; the page's list need not be in order
        val inks = mapOf(0 to listOf(7 to "new2", 2 to "old", 6 to "new1"), 1 to listOf(0 to "other"))
        assertEquals(mapOf("a" to listOf("new1" to 1000L, "new2" to 3000L, "other" to 2000L)), inkMarks(written, inks).plain())
    }

    @Test fun inkWrittenBeforeTheLectureAndInTwoLecturesIsToldApart() {
        val (a, b) = session("a") to session("b")
        val written = listOf(WrittenInk(0, null), WrittenInk(0, LectureMoment(a, 5)), WrittenInk(0, LectureMoment(b, 6)))
        assertEquals(mapOf("a" to listOf("y" to 5L), "b" to listOf("z" to 6L)), inkMarks(written, mapOf(0 to listOf(0 to "x", 1 to "y", 2 to "z"))).plain())
    }

    @Test fun inkThatIsNotThereIsNotGuessed() {
        assertEquals(emptyMap<String, Any>(), inkMarks(listOf(WrittenInk(0, LectureMoment(session("a"), 5))), emptyMap()).plain())
    }
}
