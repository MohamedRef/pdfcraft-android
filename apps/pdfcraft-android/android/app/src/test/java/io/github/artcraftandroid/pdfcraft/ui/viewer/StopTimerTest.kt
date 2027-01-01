package io.github.artcraftandroid.pdfcraft.ui.viewer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Test

/** Read Aloud's stop timer (#1408). */
@OptIn(ExperimentalCoroutinesApi::class)
class StopTimerTest {
    private val scope = TestScope(StandardTestDispatcher())
    private var ended = 0
    private var slept = 0L
    private val timer = StopTimer(scope, { scope.currentTime + slept }) { ended++ }

    private fun pass(ms: Long) {
        scope.advanceTimeBy(ms)
        scope.runCurrent()
    }

    @Test fun itCountsDownAndEndsOnce() {
        timer.start(15)
        pass(60_000)
        assertEquals(14 * 60, timer.left)
        pass(14 * 60_000L)
        assertEquals(1, ended)
        assertEquals(0, timer.minutes)
        pass(60 * 60_000L)
        assertEquals(1, ended)
    }

    @Test fun anotherChoiceStartsAgainAndOffStopsIt() {
        timer.start(15)
        pass(10 * 60_000L)
        timer.start(30)
        pass(20 * 60_000L)
        assertEquals(0, ended)
        timer.off()
        pass(60 * 60_000L)
        assertEquals(0, ended)
    }

    @Test fun aPhoneThatSleptEndsItWhenItWakes() {
        timer.start(30)
        pass(1000)
        slept = 40 * 60_000L
        pass(1000)
        assertEquals(1, ended)
    }
}
