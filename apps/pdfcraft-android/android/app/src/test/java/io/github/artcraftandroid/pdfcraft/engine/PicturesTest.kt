package io.github.artcraftandroid.pdfcraft.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Which picked pictures are converted for the engine (#1277). ImageDecoder itself needs a device. */
class PicturesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun iso(vararg brands: String): ByteArray {
        val rest = brands.first() + "\u0000\u0000\u0000\u0000" + brands.drop(1).joinToString("")
        return byteArrayOf(0, 0, 0, (8 + rest.length).toByte()) + ("ftyp$rest").toByteArray(Charsets.ISO_8859_1)
    }

    @Test fun picturesTheEngineRefusesAreTold() {
        assertTrue(Pictures.needsConverting("RIFF\u0010\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)))
        assertTrue(Pictures.needsConverting(iso("heic", "mif1", "heic")))
        assertTrue(Pictures.needsConverting(iso("avif")))
        assertTrue("named only among the others", Pictures.needsConverting(iso("abcd", "miaf", "heix")))
    }

    @Test fun otherFilesAreLeftAlone() {
        assertFalse(Pictures.needsConverting(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertFalse(Pictures.needsConverting("%PDF-1.7 and so on".toByteArray()))
        assertFalse(Pictures.needsConverting("RIFF....WAVEfmt ".toByteArray()))
        assertFalse("a video", Pictures.needsConverting(iso("mp42", "isom")))
        assertFalse("brands past the box's end aren't its own", Pictures.needsConverting(iso("mp42", "isom") + "heic".toByteArray()))
        assertFalse(Pictures.needsConverting(ByteArray(0)))
        assertFalse(Pictures.needsConverting(ByteArray(5)))
        val text = folder.newFile("notes.txt").apply { writeText("hello") }
        assertSame(text, Pictures.forEngine(text))
        val empty = folder.newFile("empty.jpg")
        assertSame(empty, Pictures.forEngine(empty))
    }

    @Test fun largePicturesAreScaledKeepingTheirShape() {
        assertEquals(4000 to 3000, Pictures.fitted(4000, 3000, 24_000_000))
        val (w, h) = Pictures.fitted(12_000, 9_000, 24_000_000)
        assertTrue(w.toLong() * h <= 24_000_000)
        assertEquals(12.0 / 9, w.toDouble() / h, 0.001)
    }
}
