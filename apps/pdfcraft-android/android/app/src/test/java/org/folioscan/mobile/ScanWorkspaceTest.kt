package org.folioscan.mobile

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ScanWorkspaceTest {
    @Test
    fun drawingAnIsolatedCornerCorrectionKeepsCameraMotionImmediate() {
        val old = floatArrayOf(.1f,.2f,.8f,.2f,.8f,.7f,.1f,.7f)
        val single = old.clone().also { it[2] += .04f }
        val out = FloatArray(8)
        val transition = OutlineTransition()
        transition.update(old, single, 1000, 1500, 100)
        assertEquals(true, transition.draw(single, out, 350))
        assertEquals(.82f, out[2], .0001f)
        assertEquals(false, transition.draw(single, out, 600))
        assertEquals(single.toList(), out.toList())
        val moved = FloatArray(8) { old[it] + .035f }
        transition.update(old, moved, 1000, 1500, 700)
        assertEquals(false, transition.draw(moved, out, 700))
        assertEquals(moved.toList(), out.toList())
    }

    @Test
    fun smallOpposingCornerJitterEasesAndNewPageAppearsImmediately() {
        val page = floatArrayOf(.1f,.2f,.8f,.2f,.8f,.7f,.1f,.7f)
        val jitter = page.clone().apply { this[0] += .006f; this[2] -= .006f }
        val transition = OutlineTransition()
        val out = FloatArray(8)
        transition.update(page, jitter, 1000, 1400, 0)
        assertEquals(true, transition.draw(jitter, out, 115))
        assertEquals(.103f, out[0], .0001f)
        assertEquals(.797f, out[2], .0001f)
        val different = jitter.clone().apply { this[4] -= .3f }
        transition.update(out, different, 1000, 1400, 140)
        assertEquals(false, transition.draw(different, out, 140))
        assertEquals(different.toList(), out.toList())
    }

    @Test
    fun stillBorderCheckRequiresBothExtrapolationAndSeverePerspective() {
        val mixed = intArrayOf(100, 200, 1050, 325, 690, 830, 555, 820)
        assertEquals(true, OverlapCrop.suspect(mixed, 1000, 1000))
        val inside = mixed.clone().apply { this[2] = 990 }
        assertEquals(false, OverlapCrop.suspect(inside, 1000, 1000))
        val receipt = intArrayOf(-15, 80, 105, 65, 225, 940, 105, 955)
        assertEquals(false, OverlapCrop.suspect(receipt, 1000, 1000))
    }

    @Test
    fun resizedImportsCheckTheArchivedImageBeforeApplyingASuspectCrop() {
        val skew = "0.25,0.27,0.98,0.40,0.82,0.70,0.53,0.71"
        val centered = "0.3,0.35,0.56,0.30,0.87,0.68,0.57,0.74"
        assertEquals(true, OverlapCrop.recheckImport(skew, 2120, 3768))
        assertEquals(false, OverlapCrop.recheckImport(centered, 2120, 3768))
        assertEquals(skew, OverlapCrop.reconcile(skew, skew))
        assertEquals(OverlapCrop.REVIEW, OverlapCrop.reconcile(skew, centered))
        val recovered = centered + OverlapCrop.RECOVERED
        assertEquals(recovered, OverlapCrop.reconcile(skew, recovered))
    }

    @Test
    fun acceptingOrEditingTheWholePhotoClearsCropReview() {
        val full = Images.corners(Store.FULL)
        assertEquals(CaptureScenes.PRESERVE_SOURCE, CaptureScenes.editedCrop(OverlapCrop.REVIEW, full))
        val manual = full.clone().also { it[0] = .2f }
        assertEquals(Images.encode(manual), CaptureScenes.editedCrop(OverlapCrop.REVIEW, manual))
    }

    @Test
    fun applyToAllKeepsThePageOrderAndEachPagesCropAndRotation() {
        val app = RuntimeEnvironment.getApplication()
        Store(app).use { store ->
            val document = store.append(0, "Batch", listOf("first.jpg", "second.jpg"))
            val separate = store.append(0, "Separate", listOf("third.jpg"))
            val (first, second) = store.pages(document)
            first.corners = "0.1,0.1,0.9,0.1,0.9,0.9,0.1,0.9"
            first.turns = 2
            store.edit(first)
            second.filter = 3
            second.contrast = 24
            store.edit(second, true)
            val applied = store.pages(document)
            assertEquals(listOf(first.id, second.id), applied.map { it.id })
            assertEquals(listOf("first.jpg", "second.jpg"), applied.map { it.file })
            assertEquals(listOf(3, 3), applied.map { it.filter })
            assertEquals(listOf(24, 24), applied.map { it.contrast })
            assertEquals(listOf(first.corners, second.corners), applied.map { it.corners })
            assertEquals(listOf(2, 0), applied.map { it.turns })
            assertEquals(0, store.pages(separate).single().filter)
        }
    }
}
