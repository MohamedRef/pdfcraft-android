package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeUp
import io.github.artcraftandroid.pdfcraft.engine.Engine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Touches on the pages themselves. There is no engine behind them, so the pages stay blank. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-mdpi")
class PageCanvasTouchTest {
    @get:Rule val rule = createComposeRule()

    private var taps = 0

    /** An engine without its native library: every call to it fails. */
    private val noEngine: Engine = run {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, Engine::class.java) as Engine
    }

    private fun show(mode: PageMode): ViewerState {
        val state = ViewerState(List(60) { PageSize(600f, 800f) })
        state.mode = mode
        val images = PageImages(noEngine, 1uL, CoroutineScope(Dispatchers.Default), 1 shl 20)
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                PageCanvas(state, images, PageGenerations(1), CanvasLook(Color.Gray, Color.Black, false), onTap = { _, _ -> taps++ })
            }
        }
        rule.waitForIdle()
        return state
    }

    private fun tap() {
        rule.onRoot().performTouchInput { down(center); advanceEventTime(40); up() }
        // past the wait for a double tap
        rule.mainClock.advanceTimeBy(600)
    }

    @Test fun aTouchThatStopsAFlingIsNotATap() {
        val state = show(PageMode.Continuous)
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { swipeUp(durationMillis = 80) }
        rule.mainClock.advanceTimeBy(100)
        val moving = state.scrollY
        rule.mainClock.advanceTimeBy(50)
        assertTrue("still flinging", state.scrollY > moving + 5f)
        tap()
        assertEquals(0, taps)
        val stopped = state.scrollY
        rule.mainClock.advanceTimeBy(1000)
        assertEquals("the touch stopped it", stopped, state.scrollY, 0.5f)
        tap()
        assertEquals("the next touch is a tap again", 1, taps)
    }

    @Test fun aTapOnPagesAtRestIsATap() {
        show(PageMode.Continuous)
        rule.mainClock.autoAdvance = false
        tap()
        assertEquals(1, taps)
    }

    @Test fun aSlightPinchDoesNotStopSinglePagesFromTurning() {
        val state = show(PageMode.SinglePage)
        rule.onRoot().performTouchInput {
            pinch(Offset(100f, 400f), Offset(93f, 400f), Offset(300f, 400f), Offset(307f, 400f))
        }
        rule.waitForIdle()
        assertEquals(1f, state.zoom, 0.0001f)
        assertEquals("on a page, not between two", 0f, state.scrollX % state.viewW, 0.5f)
    }

    @Test fun textThatCannotBeReadSelectsNothingAndDoesNotCrash() = runBlocking {
        val selection = TextSelectionState(noEngine, 1uL, this)
        assertFalse(selection.selectWordAt(PagePoint(0, 10f, 10f), 4f))
        selection.selectSpan(PagePoint(0, 10f, 10f), PagePoint(0, 90f, 10f))
        selection.selectPage(0)
        assertNull(selection.selection)
    }
}
