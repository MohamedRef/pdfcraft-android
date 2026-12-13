package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Magnifier
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [BookReviewTurnTest.NoPopup::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BookReviewTurnTest {
    // Robolectric has no popup Surface for Magnifier. Exercise the real view and touch events.
    @Implements(Magnifier::class)
    class NoPopup {
        @Implementation
        @Suppress("UNUSED_PARAMETER")
        fun show(x: Float, y: Float) = Unit
    }

    private fun View.byDescription(description: String): View? {
        if (contentDescription?.toString() == description) return this
        if (this is ViewGroup) for (i in 0 until childCount) {
            getChildAt(i).byDescription(description)?.let { return it }
        }
        return null
    }

    // Keep detection queued so the user can accept immediately after pressing Auto.
    private fun review(
        turns: Int,
        auto: Boolean,
        enabled: Boolean = true,
        edgeDrag: Boolean = true,
        adjust: ((View) -> Unit)? = null,
    ): List<Float> {
        val lifecycle = Robolectric.buildActivity(Activity::class.java).setup()
        val host = lifecycle.get()
        val prefs = host.getSharedPreferences("app", Context.MODE_PRIVATE)
        val previous = prefs.getString("scanLab", null)
        val preview = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
        val queued = mutableListOf<Runnable>()
        var accepted = ""
        try {
            prefs.edit().putString("scanLab", ScanLab(bookTurnAuto = enabled, bookEdgeDrag = edgeDrag).encode()).commit()
            BookReview.show(host, preview, File(host.cacheDir, "unused.jpg"), { queued.add(it) }, { accepted = it }, {})
            val root = requireNotNull(ShadowDialog.getLatestDialog().window).decorView
            fun click(title: String) = assertTrue(requireNotNull(root.byDescription(title)).performClick())
            repeat(turns) { click(ScanCaption.label(host, "Right").toString()) }
            if (auto) click(host.getString(R.string.scan_caption_auto))
            if (adjust != null) {
                val label = host.getString(R.string.scan_caption_book_page_boundaries_drag_a_handle_to_adjust)
                adjust(requireNotNull(root.byDescription(label)))
            }
            click(host.getString(R.string.scan_caption_use_both_pages))
            return accepted.split(",").map(String::toFloat)
        } finally {
            prefs.edit().putString("scanLab", previous).commit()
            lifecycle.pause().stop().destroy()
        }
    }

    private fun View.drag(x: Float, y: Float, toX: Float, toY: Float) {
        fun send(action: Int, u: Float, v: Float) {
            val event = MotionEvent.obtain(0, 0, action, u, v, 0)
            try {
                assertTrue(onTouchEvent(event))
            } finally {
                event.recycle()
            }
        }
        send(MotionEvent.ACTION_DOWN, x, y)
        send(MotionEvent.ACTION_MOVE, toX, toY)
        send(MotionEvent.ACTION_UP, toX, toY)
    }

    @Test
    fun lowerFoldSlidesAtTheBorderAndStaysSharedEvenWhenTheFingerLeavesThePhoto() {
        val result = review(0, auto = false) { view ->
            // The 120 by 160 preview fits at 3x, centred horizontally.
            view.layout(0, 0, 600, 480)
            view.drag(300f, 478f, 336f, 490f)
        }
        assertEquals(22, result.size)
        assertEquals(.6f, result[10], .00001f)
        assertEquals(1f, result[11])
        assertEquals(result.subList(10, 12), result.subList(20, 22))
        assertEquals(listOf(.5f, 0f), result.subList(8, 10))
    }

    @Test
    fun overlappingTargetsUseTheNearestPointAndCanBeSwitchedOff() {
        fun drag(enabled: Boolean) = review(0, auto = false, edgeDrag = enabled) { view ->
            // At 1x the top left handle is also within 100 pixels of the fold.
            view.layout(0, 0, 240, 160)
            view.drag(120f, 1f, 132f, 9f)
        }
        val nearest = drag(true)
        assertEquals(listOf(0f, 0f), nearest.subList(6, 8))
        assertEquals(.6f, nearest[8], .00001f)
        assertEquals(.05f, nearest[9], .00001f)
        val first = drag(false)
        assertEquals(.1f, first[6], .00001f)
        assertEquals(listOf(.5f, 0f), first.subList(8, 10))
    }

    @Test
    fun sidewaysPreviewMapsTheEdgeDragBackToTheSource() {
        val result = review(1, auto = false) { view ->
            view.layout(0, 0, 600, 360)
            // The lower fold now appears halfway down the left side.
            view.drag(61f, 180f, 48f, 216f)
        }
        assertEquals(.6f, result[10], .00001f)
        assertEquals(1f, result[11])
        assertEquals(listOf(0f, 1f), result.subList(12, 14))
    }

    @Test
    fun merelyTurningThePreviewOrDisablingTheOptionKeepsTheOriginalSplit() {
        val original = review(1, auto = false)
        assertEquals(6, original.size)
        assertEquals(1f, original[4])
        assertEquals(original, review(1, auto = true, enabled = false))
    }

    @Test
    fun autoKeepsTheGuideAndBothLeavesInDisplayedOrder() {
        for (turn in 1..3) {
            val recipe = review(turn, auto = true)
            assertEquals(23, recipe.size)
            assertEquals(turn.toFloat(), recipe[22])
            for (side in 0..1) {
                val start = 6 + 8 * side
                val actual = recipe.subList(start, start + 8).chunked(2).flatMap { point ->
                    var (x, y) = point
                    repeat(turn) {
                        val old = x
                        x = 1 - y
                        y = old
                    }
                    listOf(x, y)
                }
                val left = side * 0.5f
                val right = left + 0.5f
                assertEquals(listOf(left, 0f, right, 0f, right, 1f, left, 1f), actual)
            }
        }
    }

    @Test
    fun keptPagesRecordTheSelectedSplitAfterFallback() {
        checkFallback(false)
    }

    @Test
    fun aFallbackMustNotClaimToHaveUsedTheProposedCorrection() {
        checkFallback(true)
    }

    @Test
    fun uprightFallbackRecordsBothLeavesWithoutTheCorrection() {
        checkFallback(true, splitTurns = 0)
    }

    private fun checkFallback(corrected: Boolean, splitTurns: Int = 3) {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("app", Context.MODE_PRIVATE)
        val previous = prefs.getString("scanLab", null)
        val source = Bitmap.createBitmap(9, 7, Bitmap.Config.ARGB_8888)
        val photo = File(app.cacheDir, "spread.jpg")
        photo.outputStream().use { source.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val directory = File(app.filesDir, "scan-tests")
        val old = directory.listFiles().orEmpty().toSet()
        try {
            prefs.edit().putString("scanLab", ScanLab(keep = true, bookAvoidPrint = corrected).encode()).commit()
            val facts = BookScanFacts(app)
            // Invalid quads force the fallback. The final turn is independent of the split axis.
            val fields = listOf(.5f, .5f, .5f, 0f, 2f, 1f) + List(16) { 0f } + splitTurns.toFloat()
            val recipe = (if (corrected) fields + 1f else fields).joinToString(",")
            val pages = CaptureScenes.bookPages(app, source, recipe, facts)
            assertEquals(if (splitTurns == 0) listOf(7, 7) else listOf(3, 4), pages.map { it.height })
            pages.forEach { it.recycle() }
            facts.keep(photo, app.cacheDir, listOf(photo.name, photo.name), recipe)
            val kept = directory.listFiles().orEmpty().filterNot { it in old }.single()
            val records = kept.listFiles().orEmpty().filter { it.extension == "json" }
            assertEquals(2, records.size)
            records.forEach {
                val record = JSONObject(it.readText())
                assertEquals(splitTurns, record.getInt("split_turns"))
                assertTrue(record.getBoolean("book_turn_auto"))
                assertTrue(record.getBoolean("book_edge_drag"))
                assertTrue(record.getBoolean("finger_print_guard"))
                assertEquals(0, record.getInt("protected_regions"))
                assertEquals(corrected, record.getBoolean("book_avoid_print"))
                assertFalse(record.getBoolean("moved_from_print"))
                assertEquals("halves", record.getString("geometry"))
                assertEquals(recipe, record.getString("reviewed_spread"))
            }
        } finally {
            directory.listFiles().orEmpty().filterNot { it in old }.forEach { it.deleteRecursively() }
            source.recycle()
            photo.delete()
            prefs.edit().putString("scanLab", previous).commit()
        }
    }

    @Test
    fun fallbackUsesTheChosenAxisEvenAfterAnotherTurn() {
        val source = Bitmap.createBitmap(9, 7, Bitmap.Config.ARGB_8888)
        for (y in 0..6) for (x in 0..8) source.setPixel(x, y, Color.rgb(x * 20, y * 30, 0))
        for (basis in 1..3) for (turn in 0..3) {
            val pages = CaptureScenes.turnedHalves(source, basis, turn)
            assertEquals(2, pages.size)
            assertEquals(63, pages.sumOf { it.width * it.height })
            val offsets = when (basis) {
                1 -> listOf(0 to 3, 0 to 0)
                2 -> listOf(4 to 0, 0 to 0)
                else -> listOf(0 to 0, 0 to 3)
            }
            pages.forEachIndexed { i, page ->
                val x = if (turn == 1 || turn == 2) page.width - 1 else 0
                val y = if (turn == 2 || turn == 3) page.height - 1 else 0
                assertEquals(source.getPixel(offsets[i].first, offsets[i].second), page.getPixel(x, y))
                page.recycle()
            }
        }
        assertFalse(source.isRecycled)
        source.recycle()
    }
}
