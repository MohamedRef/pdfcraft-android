package io.github.artcraftandroid.pdfcraft

import android.content.Context
import android.content.Intent
import android.media.session.PlaybackState
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** From Android 13 the reading notification's buttons are the media session's: 15 seconds each way, and stop. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReadAloudButtonsTest {
    private val did = mutableListOf<String>()

    @After fun clear() { ReadAloudService.controls = null }

    private fun listen() {
        ReadAloudService.controls = object : ReadAloudService.Controls {
            override fun play() { did += "play" }
            override fun pause() { did += "pause" }
            override fun skip(forward: Boolean) { did += if (forward) "forward" else "back" }
            override fun stop() { did += "stop" }
        }
    }

    @Test fun theSessionOffersEveryButtonAndEachWorks() {
        listen()
        val state = ReadAloudService.playbackState(ApplicationProvider.getApplicationContext<Context>(), playing = true)
        assertEquals(PlaybackState.STATE_PLAYING, state.state)
        assertEquals(3, state.customActions.size)
        assertTrue(state.customActions.all { it.name.isNotBlank() && it.icon != 0 })
        state.customActions.forEach { ReadAloudService.Buttons.onCustomAction(it.action, null) }
        assertEquals(listOf("back", "forward", "stop"), did)
    }

    @Test fun aHeadsetsNextAndPreviousMoveFifteenSeconds() {
        listen()
        for (code in listOf(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS)) for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            assertTrue(ReadAloudService.Buttons.onMediaButtonEvent(Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(action, code))))
        }
        assertEquals(listOf("forward", "back"), did)
    }
}
