package io.github.artcraftandroid.pdfcraft.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.viewer.DetailsDialog
import io.github.artcraftandroid.pdfcraft.ui.viewer.OfferBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The reader's own details for forms (#1423): kept, changed and deleted with nothing left behind. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SavedDetailsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("details-test", 0).apply { edit().clear().commit() }

    @Test fun keptAndReadAgain() {
        SavedDetails(prefs).save(mapOf(Detail.Name to " Sara Ali ", Detail.Phone to "0100 555", Detail.Email to "  "))
        assertEquals(mapOf(Detail.Name to "Sara Ali", Detail.Phone to "0100 555"), SavedDetails(prefs).values)
    }

    @Test fun deletingLeavesNothing() {
        prefs.edit().putString("suggestions", "Cairo\nSara Ali\n0100555\nSara\nSalma").commit()
        val d = SavedDetails(prefs)
        d.save(mapOf(Detail.Name to "Sara Ali", Detail.Phone to "0100 555"))
        assertTrue(d.holds("Ali") && d.holds("0100555"))
        assertFalse(d.holds("Al") || d.holds("Cairo"))
        d.clear()
        assertEquals(emptyMap<Detail, String>(), SavedDetails(prefs).values)
        assertEquals("only words that aren't the reader's details", mapOf("suggestions" to "Cairo\nSalma"), prefs.all)
    }

    @Test fun writtenInTheDialog() {
        val d = SavedDetails(prefs)
        var closed = false
        rule.setContent { DetailsDialog(d) { closed = true } }
        val save = rule.onNodeWithText(rule.activity.getString(R.string.common_save))
        save.assertIsNotEnabled()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.details_email)).performTextInput("sara@example.com")
        save.performClick()
        rule.runOnIdle { assertTrue(closed); assertEquals(mapOf(Detail.Email to "sara@example.com"), d.values) }
    }

    @Test fun offersGoInOnATapOnly() {
        val got = mutableListOf<String>()
        rule.setContent { Box(Modifier.fillMaxSize()) { OfferBar(listOf("Sara Ali"), { got += it }, onAll = { got += "all" }) } }
        rule.runOnIdle { assertEquals(emptyList<String>(), got) }
        rule.onNodeWithText("Sara Ali").performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.details_fill_all)).performClick()
        rule.runOnIdle { assertEquals(listOf("Sara Ali", "all"), got) }
    }
}
