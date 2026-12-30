package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.os.Bundle
import android.os.Parcel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The editor's saved state stays far under what Android can pass (#1331). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StateTextsTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun size(b: Bundle): Int {
        val p = Parcel.obtain()
        try {
            p.writeBundle(b)
            return p.dataSize()
        } finally {
            p.recycle()
        }
    }

    @Test
    fun longTextsGoToAFileAndComeBack() {
        val texts = arrayOf("صفحة ".repeat(40_000), null, "b")
        val state = Bundle().apply {
            putLong("doc", 7)
            putString("title", null)
            putStringArray("ink", texts)
            putString("one", "x")
        }
        val slim = StateTexts.slim(app, "test", state)
        assertTrue("saved ${size(slim)} bytes", size(slim) < 2_000)
        val back = StateTexts.fill(app, "test", slim)!!
        assertEquals(7L, back.getLong("doc"))
        assertEquals("x", back.getString("one"))
        assertArrayEquals(texts, back.getStringArray("ink"))
    }

    @Test
    fun shortTextsStayInTheState() {
        val state = Bundle().apply { putString("ink", "[]") }
        assertSame(state, StateTexts.slim(app, "test", state))
        assertSame(state, StateTexts.fill(app, "test", state))
        assertNull(StateTexts.fill(app, "test", null))
    }

    @Test
    fun aLaterStatesFileIsNotTakenForThisOne() {
        val first = StateTexts.slim(app, "test", Bundle().apply { putString("ink", "a".repeat(60_000)) })
        StateTexts.slim(app, "test", Bundle().apply { putString("ink", "b".repeat(60_000)) })
        assertNull(StateTexts.fill(app, "test", first))
    }
}
