package io.github.artcraftandroid.pdfcraft.ui.viewer

import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A voice comment whose microphone or storage fails ends by itself and keeps what it had. */
class VoiceCaptureTest {
    private val file = File.createTempFile("voice", ".wav").apply { deleteOnExit() }
    private var ms = 0L

    /** Records from [reads], one result a read (the last one again and again), for at most [parts] parts. */
    private fun capture(vararg reads: Int, parts: Int = Int.MAX_VALUE): Boolean = RandomAccessFile(file, "rw").use { out ->
        out.setLength(0); out.write(ByteArray(44))
        var at = 0
        var heard = 0
        runBlocking {
            withTimeout(20_000) {
                VoiceRecorder.capturePcm(out, 16_000, { buf -> reads[minOf(at++, reads.lastIndex)].also { if (it > 0) buf.fill(16384, 0, it) } }, { heard < parts }) { peak, now ->
                    heard++
                    ms = now
                    assertEquals(0.5f, peak, 0.001f)
                }
            }
        }
    }

    @Test fun aMicrophoneTakenAwayEndsItWithAWholeFile() {
        // AudioRecord.ERROR_DEAD_OBJECT
        assertFalse(capture(800, 800, -6))
        assertEquals(100L, ms)
        assertEquals(44L + 2 * 800 * 2, file.length())
        assertTrue(wavLevels(file).let { it.isNotEmpty() && it.all { v -> v == 0.5f } })
    }

    @Test fun aMicrophoneThatBringsNothingAnyMoreEndsItToo() = assertFalse(capture(800, 0))

    @Test fun anEmptyReadNowAndThenDoesNot() {
        assertTrue(capture(800, 0, 0, 800, 0, 800, parts = 3))
        assertEquals(150L, ms)
    }
}
