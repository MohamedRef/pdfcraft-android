package io.github.artcraftandroid.pdfcraft.engine

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LecturesTest {
    @Test
    fun recordingsAreKeptPerDocumentNewestFirst() {
        val dir = Files.createTempDirectory("lectures").toFile()
        val store = Lectures(dir)
        val (id1, f1) = store.newFile(1_000)
        f1.writeText("audio")
        store.put("content://a", Lecture(id1, 1_000, 60_000, listOf(LectureMark("c1", 0, 5_000))))
        store.put("content://a", Lecture("lecture-2000", 2_000, 30_000, emptyList()))
        store.put("content://b", Lecture("lecture-3000", 3_000, 10_000, emptyList()))
        assertEquals(listOf("lecture-2000", id1), store.list("content://a").map { it.id })
        // marks added later replace the entry
        store.put("content://a", Lecture(id1, 1_000, 61_000, listOf(LectureMark("c1", 0, 5_000), LectureMark("c2", 3, 40_000))))
        assertEquals(2, Lectures(dir).list("content://a").first { it.id == id1 }.marks.size)
        store.delete("content://a", id1)
        assertEquals(listOf("lecture-2000"), store.list("content://a").map { it.id })
        assertTrue(!f1.exists())
        assertEquals(1, store.list("content://b").size)
    }

    /** One ADTS frame of [body] bytes: AAC LC, 44.1 kHz, one channel. */
    private fun frame(body: Int): ByteArray {
        val length = body + 7
        return byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(), 0x50, (0x40 or (length shr 11)).toByte(), (length shr 3).toByte(), ((length and 7 shl 5) or 0x1F).toByte(), 0xFC.toByte(),
        ) + ByteArray(body) { it.toByte() }
    }

    @Test
    fun soundCutShortIsReadToItsLastWholeFrame() {
        val whole = (1..100).fold(ByteArray(0)) { all, i -> all + frame(100 + i * 5) }
        val sizes = mutableListOf<Int>()
        val (format, frames) = AdtsAudio.read((whole + frame(300).copyOf(120)).inputStream()) { _, f -> sizes += f.size }!!
        assertEquals(AdtsAudio.Format(2, 4, 1), format)
        assertEquals(44_100, format.rate)
        // AudioSpecificConfig for AAC LC, 44.1 kHz, mono
        assertEquals(listOf(0x12, 0x08), format.config().map { it.toInt() })
        assertEquals(100L, frames)
        assertEquals(listOf(105, 600), listOf(sizes.first(), sizes.last()))
        assertEquals(2_321L, AdtsAudio.lengthMs(format, frames))
        assertNull(AdtsAudio.read("not sound".byteInputStream()) { _, _ -> })
        assertNull(AdtsAudio.read(ByteArray(0).inputStream()) { _, _ -> })
    }

    @Test
    fun aRecordingTheAppWasClosedInComesBack() {
        val dir = Files.createTempDirectory("lectures").toFile()
        val mp4 = { raw: java.io.File, out: java.io.File ->
            AdtsAudio.read(raw.inputStream()) { _, _ -> }?.let { (f, n) -> out.writeText("mp4"); AdtsAudio.lengthMs(f, n) }
        }
        val before = Lectures(dir, mp4)
        val (cut, sound) = before.newFile(1_000)
        sound.writeBytes(frame(50) + frame(50) + byteArrayOf(-1, -15))
        before.levelsFile(cut).writeBytes(byteArrayOf(0, -1))
        before.put("content://a", Lecture(cut, 1_000, 0, listOf(LectureMark("c1", 0, 20))))
        val (empty, nothing) = before.newFile(2_000)
        nothing.writeBytes(ByteArray(0))
        before.put("content://a", Lecture(empty, 2_000, 0, emptyList()))
        val (running, live) = before.newFile(9_000)
        live.writeBytes(frame(50))

        val store = Lectures(dir, mp4)
        assertEquals(1, store.recover(begun = 5_000))
        val back = store.list("content://a").first { it.id == cut }
        assertEquals(46L, back.durationMs)
        assertEquals("c1", back.marks.single().comment)
        assertEquals("mp4", store.audio(back).readText())
        assertEquals(listOf(0f, 1f), store.levels(back))
        assertTrue(!sound.exists() && !nothing.exists())
        assertTrue("one begun since is left alone", live.exists())
        assertEquals(0, store.recover(begun = 5_000))

        // no room for the finished file: the sound itself is kept
        val full = Lectures(dir) { _, _ -> throw java.io.IOException("no space") }
        assertEquals(23L, full.finish(running))
        assertTrue(java.io.File(dir, "$running.m4a").isFile)
    }

    @Test
    fun idsCannotLeaveTheFolder() {
        assertTrue(Lectures.validId("lecture-123"))
        for (bad in listOf("../x", "lecture-1/../../a", "lecture-", "x")) assertTrue(!Lectures.validId(bad))
        assertNull(Lecture.from(org.json.JSONObject().put("id", "../../etc")))
    }

    @Test
    fun tappingACommentPlaysFromJustBeforeItWasWritten() {
        val old = Lecture("lecture-1", 1, 100_000, listOf(LectureMark("c1", 0, 50_000)))
        val new = Lecture("lecture-2", 2, 100_000, listOf(LectureMark("c2", 1, 1_000), LectureMark("c3", 1, 20_000)))
        assertEquals(old to 47_000L, Lectures.seekFor(listOf(new, old), "c1"))
        assertEquals("never before the start", new to 0L, Lectures.seekFor(listOf(old, new), "c2"))
        assertNull(Lectures.seekFor(listOf(old, new), "nope"))
        assertEquals(setOf("c2"), Lectures.writtenBy(new, 10_000))
    }

    @Test
    fun theClockLeavesPausesOut() {
        var t = 0L
        val clock = RecordingClock { t }
        clock.start(); t = 1_000; clock.pause(); t = 5_000
        assertEquals(1_000, clock.elapsed())
        clock.start(); t = 7_500
        assertEquals(3_500, clock.elapsed())
    }
}
