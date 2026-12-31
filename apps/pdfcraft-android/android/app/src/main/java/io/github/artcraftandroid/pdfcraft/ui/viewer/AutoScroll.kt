package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.BarIcon
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.localNumber
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlin.math.pow
import kotlinx.coroutines.delay

/** Pages that move by themselves while reading (#1390), at [level] of [AUTO_SCROLL_LEVELS]. */
@Stable
class AutoScroll(level: Int) {
    var running by mutableStateOf(true)
        private set
    var level by mutableIntStateOf(level.coerceIn(1, AUTO_SCROLL_LEVELS))
        private set

    /** The touch that paused it does nothing else when its tap arrives. */
    private var pausedByTouch = false

    /** A finger is on the page: stop there. */
    fun touched() {
        if (!running) return
        running = false
        pausedByTouch = true
    }

    /** Whether the tap that arrives now is the one that paused it. */
    fun takeTap(): Boolean = pausedByTouch.also { pausedByTouch = false }

    fun pause() { running = false }

    fun resume() {
        pausedByTouch = false
        running = true
    }

    fun change(by: Int) { level = (level + by).coerceIn(1, AUTO_SCROLL_LEVELS) }
}

const val AUTO_SCROLL_LEVELS = 10

/** The level a first use starts at: a page of a book in about a minute and a half on a phone. */
const val AUTO_SCROLL_START = 3

/** How fast [level] moves the page, in dp a second: a slow careful read to a quick skim. */
fun autoScrollSpeed(level: Int): Float = 4f * 1.4f.pow(level.coerceIn(1, AUTO_SCROLL_LEVELS) - 1)

/** Moves [doc]'s pages while its auto-scroll runs, and shows its controls: always when paused, for a moment when it starts. */
@Composable
internal fun AutoScrollBar(vm: AppViewModel, doc: OpenDocument, free: Boolean, bottom: Dp, modifier: Modifier = Modifier) {
    val ctl = doc.controller
    val auto = ctl.autoScroll ?: return
    val v = doc.viewer
    val possible = v.mode == PageMode.Continuous
    LaunchedEffect(auto, free, possible) {
        if (!possible) ctl.autoScroll = null else if (!free) auto.pause()
    }
    val density = LocalDensity.current.density
    LaunchedEffect(auto, auto.running) {
        if (!auto.running) return@LaunchedEffect
        ctl.barsVisible = false
        var last = withFrameNanos { it }
        while (auto.running) {
            val now = withFrameNanos { it }
            // a frame that took long moves the page by a short step, never a jump
            val step = autoScrollSpeed(auto.level) * density * ((now - last) / 1e9f).coerceAtMost(0.1f)
            last = now
            val before = v.scrollY
            v.scrollBy(0f, -step)
            // the end of the document
            if (step > 0f && v.scrollY <= before && v.scrollY + v.viewH >= v.layout.height * v.zoom - 1f) auto.pause()
        }
    }
    // out of the way of the text once it runs
    var shown by remember(auto) { mutableStateOf(true) }
    LaunchedEffect(auto, auto.running, auto.level) {
        shown = true
        if (auto.running) {
            delay(AUTO_SCROLL_BAR_MS)
            shown = false
        }
    }
    val c = pdfColors
    val speed = stringResource(R.string.auto_scroll_speed, localNumber(auto.level))
    AnimatedVisibility(shown && free, modifier.padding(bottom = bottom + 16.dp), enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier.testTag("auto_scroll_bar").shadow(3.dp, RoundedCornerShape(24.dp)).background(c.surface, RoundedCornerShape(24.dp)).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            fun change(by: Int) {
                auto.change(by)
                vm.settings.rememberAutoScroll(auto.level)
            }
            BarIcon(LucideIcons.Minus, stringResource(R.string.auto_scroll_slower), { change(-1) }, enabled = auto.level > 1)
            Text(localNumber(auto.level), color = c.label, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 24.dp).semantics { contentDescription = speed })
            BarIcon(LucideIcons.Plus, stringResource(R.string.auto_scroll_faster), { change(1) }, enabled = auto.level < AUTO_SCROLL_LEVELS)
            if (auto.running) BarIcon(LucideIcons.Pause, stringResource(R.string.common_pause), { auto.pause() })
            else BarIcon(LucideIcons.Play, stringResource(R.string.common_play), { auto.resume() })
            BarIcon(LucideIcons.X, stringResource(R.string.auto_scroll_stop), { ctl.autoScroll = null; ctl.barsVisible = true })
        }
    }
}

private const val AUTO_SCROLL_BAR_MS = 3000L
