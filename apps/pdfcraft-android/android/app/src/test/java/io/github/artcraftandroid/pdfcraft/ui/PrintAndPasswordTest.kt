package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.copyUnless
import io.github.artcraftandroid.pdfcraft.core.MobileException
import io.github.artcraftandroid.pdfcraft.ui.viewer.VoiceRecorder
import io.github.artcraftandroid.pdfcraft.ui.viewer.wavLevels
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintAndPasswordTest {
    @Test
    fun aFileIsAskedForItsPasswordUntilOneFits() = runBlocking {
        val asked = mutableListOf<Boolean>()
        val answers = ArrayDeque(listOf("bad", "", "right"))
        val opened = openWithPassword(ask = { wrong -> asked += wrong; answers.removeFirst() }) { password ->
            when (password) {
                null -> throw MobileException.NeedsPassword("")
                "right" -> "open"
                else -> throw MobileException.WrongPassword("")
            }
        }
        assertEquals("open", opened)
        assertEquals(listOf(false, true, true), asked)
        assertNull(openWithPassword<String>(ask = { null }) { throw MobileException.NeedsPassword("") })
        assertEquals("plain", openWithPassword(ask = { error("not asked") }) { "plain" })
    }

    @Test
    fun printingStopsWhenItIsCancelled() {
        val bytes = ByteArray(600_000) { it.toByte() }
        val whole = ByteArrayOutputStream()
        assertTrue(copyUnless(bytes.inputStream(), whole) { false })
        assertArrayEquals(bytes, whole.toByteArray())
        val part = ByteArrayOutputStream()
        assertFalse(copyUnless(bytes.inputStream(), part) { part.size() > 0 })
        assertTrue(part.size() in 1 until bytes.size)
    }

    @Test
    fun aWavFileShowsHowLoudItIs() {
        val file = File.createTempFile("voice", ".wav")
        RandomAccessFile(file, "rw").use { out ->
            out.write(ByteArray(44))
            // a quiet half, then a loud one
            for (i in 0 until 1_000) { val v = if (i < 500) 0 else 16_384; out.write(v and 0xFF); out.write(v shr 8) }
            VoiceRecorder.writeWavHeader(out, 2_000, 16_000)
        }
        assertEquals(listOf(0f, 0f, 0.5f, 0.5f), wavLevels(file, 4))
        file.writeText("not a recording at all")
        assertTrue(wavLevels(file).isEmpty())
        file.delete()
    }
}
