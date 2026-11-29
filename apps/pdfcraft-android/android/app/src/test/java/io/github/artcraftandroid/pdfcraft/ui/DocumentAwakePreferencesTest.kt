package io.github.artcraftandroid.pdfcraft.ui

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DocumentAwakePreferencesTest {
    @Test fun choicesAreIndependentAndPersistWhenReopened() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("document_awake", Context.MODE_PRIVATE).edit().clear().commit()
        val first = DocumentAwakePreferences(context)
        val a = "content://docs/a.pdf"; val b = "content://docs/b.pdf"
        assertFalse(first.get(a)); assertFalse(first.get(b)); assertFalse(first.get(null))
        first.set(a, true)
        val reopened = DocumentAwakePreferences(context)
        assertTrue(reopened.get(a)); assertFalse(reopened.get(b)); assertFalse(reopened.get(null))
        reopened.set(b, true); reopened.set(a, false)
        assertFalse(first.get(a)); assertTrue(first.get(b))
        reopened.set(null, true)
        assertFalse(first.get(null))
    }
}
