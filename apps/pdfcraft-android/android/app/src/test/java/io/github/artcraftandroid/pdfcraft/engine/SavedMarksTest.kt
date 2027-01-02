package io.github.artcraftandroid.pdfcraft.engine

import io.github.artcraftandroid.pdfcraft.ui.stampSize
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Drawings and stamps kept for every file (#1424). */
class SavedMarksTest {
    private val dir: File = Files.createTempDirectory("marks").toFile()
    private val store get() = SavedMarkStore(dir)

    @Test fun whatIsSavedIsThereForTheNextStart() {
        store.addDrawing("<xfdf/>", byteArrayOf(1, 2), 40.25f, 12f)
        store.addPicture(byteArrayOf(3), 160f, 80f)
        val (stamp, drawing) = store.list()
        assertFalse(stamp.drawing)
        assertEquals(160f to 80f, stamp.width to stamp.height)
        assertEquals(stamp.file, stamp.picture)
        assertTrue(drawing.drawing)
        assertEquals("<xfdf/>", drawing.file.readText())
        assertArrayEquals(byteArrayOf(1, 2), drawing.picture.readBytes())
        assertEquals(40.3f, drawing.width, 0.01f)
    }

    @Test fun marksSavedInOneMomentAreAllKeptNewestFirst() {
        val added = List(5) { store.addPicture(byteArrayOf(it.toByte()), 10f, 10f) }
        assertEquals(added.reversed(), store.list())
    }

    @Test fun deletingCanBeTakenBackUntilTheNextOne() {
        val a = store.addDrawing("a", byteArrayOf(1), 10f, 10f)
        val b = store.addPicture(byteArrayOf(2), 10f, 10f)
        val c = store.addPicture(byteArrayOf(3), 10f, 10f)
        store.remove(listOf(a, b))
        assertEquals(listOf(c), store.list())
        store.restore()
        assertEquals(listOf(c, b, a), store.list())
        assertEquals("a", store.list().last().file.readText())
        assertTrue(store.list().last().picture.isFile)
        store.remove(listOf(a))
        store.remove(listOf(b))
        store.restore()
        assertEquals(listOf(c, b), store.list())
    }

    @Test fun halfWrittenAndForeignFilesAreNotListed() {
        store.addPicture(byteArrayOf(1), 10f, 10f)
        val root = File(dir, "saved-marks")
        for (name in listOf("d-5-10x10.xfdf.part", "d-5-10x10.preview", "p-5-10x10.xfdf", "d-6-10x10.png", "p-7-0x10.png", "x.png")) File(root, name).writeText("x")
        assertEquals(1, store.list().size)
    }

    @Test fun aStampKeepsItsShapeAndIsNeverHuge() {
        assertEquals(160f to 80f, stampSize(2000, 1000))
        // a small picture keeps its own size
        assertEquals(75f to 37.5f, stampSize(100, 50))
        assertEquals(1f, stampSize(4000, 2).second, 0f)
    }
}
