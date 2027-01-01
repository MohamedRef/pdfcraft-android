package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Read Aloud's stop timer (#1408): after the minutes chosen, [onEnd] pauses the reading, so it goes
 * on from there next time. It is kept apart from the voice, which "Start over" replaces, and goes
 * by the clock, whether the reading plays or is paused.
 */
class StopTimer(private val scope: CoroutineScope, private val clock: () -> Long = SystemClock::elapsedRealtime, private val onEnd: () -> Unit) {
    /** The minutes chosen, 0 when it is off. */
    var minutes by mutableIntStateOf(0)
        private set

    /** Seconds left. */
    var left by mutableIntStateOf(0)
        private set

    private var job: Job? = null

    /** Start again from [minutes] minutes; 0 turns it off. */
    fun start(minutes: Int) {
        job?.cancel()
        this.minutes = minutes
        left = minutes * 60
        if (minutes == 0) return
        val end = clock() + minutes * 60_000L
        job = scope.launch {
            while (true) {
                val rest = end - clock()
                if (rest <= 0) break
                left = ((rest + 999) / 1000).toInt()
                // a phone that slept meanwhile sees at its next look that the time is over
                delay(minOf(rest, 1000L))
            }
            this@StopTimer.minutes = 0
            left = 0
            onEnd()
        }
    }

    fun off() = start(0)

    companion object {
        val CHOICES = listOf(15, 30, 45, 60)
    }
}
