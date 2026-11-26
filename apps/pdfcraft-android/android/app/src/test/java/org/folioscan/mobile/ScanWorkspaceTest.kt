package org.folioscan.mobile

import android.app.Application
import io.github.artcraftandroid.pdfcraft.core.ScanOutlineDecision
import io.github.artcraftandroid.pdfcraft.core.ScanOutlineTweenInterface
import io.github.artcraftandroid.pdfcraft.core.ScanPageTrackerInterface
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
    fun shutterCardUsesDisplayPixelsInBothOrientationsAndBoundsSmallCrops() {
        val portrait = CapturePreviewSize.fit(675, 900, 600, 800, 1080, 1920)
        val landscape = CapturePreviewSize.fit(900, 675, 800, 600, 1920, 1080)
        assertEquals(1440, portrait.cropLongEdge)
        assertEquals(1620, portrait.sourceLongEdge)
        assertEquals(portrait.cropLongEdge, landscape.cropLongEdge)
        assertEquals(portrait.sourceLongEdge, landscape.sourceLongEdge)

        val smallView = CapturePreviewSize.fit(675, 900, 600, 800, 240, 320)
        assertEquals(320, smallView.cropLongEdge)
        val tinyCrop = CapturePreviewSize.fit(675, 900, 30, 40, 1440, 3120)
        assertEquals(true, tinyCrop.sourceLongEdge.toLong() * tinyCrop.sourceLongEdge * 3 / 4 <= 4_000_000)
        assertEquals(true, tinyCrop.cropLongEdge <= 40 * tinyCrop.sourceLongEdge / 900 + 1)
    }

    @Test
    fun liveGuidePreservesDetectorArrayIdentityAcrossRustDecisions() {
        val page = floatArrayOf(.1f,.2f,.8f,.2f,.8f,.7f,.1f,.7f)
        val duplicate = page.copyOf()
        var decision = ScanOutlineDecision.ACCEPTED
        var reset = false
        var closed = false
        val native = object : ScanPageTrackerInterface, AutoCloseable {
            override fun observe(quad: List<Float>, width: Int, height: Int, now: Long): ScanOutlineDecision {
                assertEquals(if (decision == ScanOutlineDecision.CLEARED) emptyList<Float>() else page.asList(), quad)
                assertEquals(720, width)
                assertEquals(1080, height)
                assertEquals(160L, now)
                return decision
            }
            override fun reset() { reset = true }
            override fun close() { closed = true }
        }
        TrackedPageOutline(native).use { guide ->
            fun see(q: FloatArray?) = guide.observe(q, 720, 1080, 160)
            assertEquals(page, see(page))
            decision = ScanOutlineDecision.HELD
            assertEquals(page, see(duplicate))
            assertEquals(false, guide.accepted(duplicate))
            decision = ScanOutlineDecision.ACCEPTED
            assertEquals(duplicate, see(duplicate))
            assertEquals(true, guide.accepted(duplicate))
            decision = ScanOutlineDecision.CLEARED
            assertEquals(null, see(null))
            assertEquals(false, guide.accepted(duplicate))
            decision = ScanOutlineDecision.ACCEPTED
            see(duplicate)
            guide.reset()
            assertEquals(true, reset)
            assertEquals(false, guide.accepted(duplicate))
        }
        assertEquals(true, closed)
    }

    @Test
    fun drawingUsesRustFramesWhileAnimatingThenPaintsTheExactTarget() {
        val page = floatArrayOf(.1f,.2f,.8f,.2f,.8f,.7f,.1f,.7f)
        val next = page.copyOf().apply { this[2] += .04f }
        val midpoint = page.copyOf().apply { this[2] += .02f }
        val out = FloatArray(8)
        var samples = 0
        var closed = false
        val native = object : ScanOutlineTweenInterface, AutoCloseable {
            override fun retarget(shown: List<Float>, target: List<Float>, width: Int, height: Int, now: Long, easePanJitter: Boolean): Boolean {
                assertEquals(page.asList(), shown)
                assertEquals(next.asList(), target)
                assertEquals(1000, width)
                assertEquals(1500, height)
                assertEquals(100L, now)
                assertEquals(false, easePanJitter)
                return true
            }
            override fun sample(target: List<Float>, now: Long): List<Float> {
                samples++
                assertEquals(next.asList(), target)
                return if (now == 350L) midpoint.asList() else emptyList()
            }
            override fun close() { closed = true }
        }
        OutlineTransition(native).use { transition ->
            transition.update(page, next, 1000, 1500, 100, false)
            assertEquals(true, transition.draw(next, out, 350))
            assertEquals(midpoint.asList(), out.asList())
            assertEquals(false, transition.draw(next, out, 600))
            assertEquals(next.asList(), out.asList())
            assertEquals(false, transition.draw(next, out, 610))
            assertEquals(2, samples)
        }
        assertEquals(true, closed)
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
    fun geometryOptionsAreGlobalAndFingerDefaultsDependOnThePreset() {
        val defaults = MagicProOptions.DEFAULT
        val withoutFlatten = MagicProOptions.set(defaults, MagicProOptions.FLATTEN, false)
        val withoutFill = MagicProOptions.set(defaults, MagicProOptions.FILL, false)
        assertEquals(7, defaults)
        for (preset in ScanFilters.NAMES.indices) {
            assertEquals(true, MagicProOptions.flattenGeometry(preset, false, defaults))
            assertEquals(false, MagicProOptions.flattenGeometry(preset, true, withoutFlatten))
            assertEquals(true, MagicProOptions.fillMargins(preset, withoutFlatten))
            assertEquals(false, MagicProOptions.fillMargins(preset, withoutFill))
            assertEquals(true, MagicProOptions.flattenGeometry(preset, false, withoutFill))
            assertEquals(preset == 3, MagicProOptions.removeFingers(preset, defaults))
            assertEquals(preset == 3, MagicProOptions.removeFingers(preset, withoutFill))
        }
    }

    @Test
    fun enablingFingerCleanupNeverChangesTheOtherEightPresets() {
        val presets = ScanFilters.NAMES.indices
        val bits = presets.map(MagicProOptions::fingerBit)
        assertEquals(presets.count(), bits.distinct().size)
        for (preset in presets) {
            val bit = bits[preset]
            val enabled = MagicProOptions.set(0, bit, true)
            for (other in presets) {
                assertEquals(other == preset, MagicProOptions.removeFingers(other, enabled))
            }
            assertEquals(0, MagicProOptions.set(enabled, bit, false))
            assertEquals(0, bit and (MagicProOptions.FLATTEN or MagicProOptions.FILL))
        }
    }

    @Test
    fun switchingPresetsPersistsTheirIndividualFingerOptInsAndSharedGeometry() {
        val app = RuntimeEnvironment.getApplication()
        val document = Store(app).use { store ->
            val id = store.append(0, "Preset choices", listOf("choices.jpg"))
            val page = store.pages(id).single()
            page.filter = 1
            page.magicOptions = MagicProOptions.set(page.magicOptions, MagicProOptions.fingerBit(1), true)
            page.magicOptions = MagicProOptions.set(page.magicOptions, MagicProOptions.FILL, false)
            store.edit(page)
            val switched = store.pages(id).single()
            switched.filter = 2
            assertEquals(false, MagicProOptions.removeFingers(switched.filter, switched.magicOptions))
            assertEquals(false, MagicProOptions.fillMargins(switched.filter, switched.magicOptions))
            switched.magicOptions = MagicProOptions.set(switched.magicOptions, MagicProOptions.fingerBit(2), true)
            store.edit(switched)
            id
        }
        Store(app).use { reopened ->
            val saved = reopened.pages(document).single()
            assertEquals(2, saved.filter)
            assertEquals(false, MagicProOptions.fillMargins(saved.filter, saved.magicOptions))
            assertEquals(listOf(1, 2, 3), ScanFilters.NAMES.indices.filter {
                MagicProOptions.removeFingers(it, saved.magicOptions)
            })
            saved.filter = 1
            saved.magicOptions = MagicProOptions.set(saved.magicOptions, MagicProOptions.fingerBit(1), false)
            reopened.edit(saved)
            val changed = reopened.pages(document).single()
            assertEquals(1, changed.filter)
            assertEquals(listOf(2, 3), ScanFilters.NAMES.indices.filter {
                MagicProOptions.removeFingers(it, changed.magicOptions)
            })
        }
    }

    @Test
    fun magicProOptionsPersistAcrossReopenAndApplyToAllWithoutReplacingPageGeometryOrInk() {
        val app = RuntimeEnvironment.getApplication()
        var document = 0L
        var firstId = 0L
        var secondId = 0L
        Store(app).use { store ->
            document = store.append(0, "Options", listOf("first.jpg", "second.jpg"))
            val pages = store.pages(document)
            firstId = pages[0].id; secondId = pages[1].id
            assertEquals(MagicProOptions.DEFAULT, pages[0].magicOptions)
            pages[0].corners = "0.1,0.2,0.9,0.1,0.8,0.9,0.2,0.8"
            pages[0].turns = 1
            pages[0].ink = "[]"
            store.edit(pages[0])
            pages[0].filter = 3
            pages[0].magicOptions = MagicProOptions.set(MagicProOptions.DEFAULT, MagicProOptions.FINGERS, false)
            store.edit(pages[0], true)
            val applied = store.pages(document)
            assertEquals(listOf(pages[0].corners, Store.FULL), applied.map { it.corners })
            assertEquals(listOf(1, 0), applied.map { it.turns })
            assertEquals(listOf(pages[0].magicOptions, pages[0].magicOptions), applied.map { it.magicOptions })
        }
        Store(app).use { reopened ->
            val pages = reopened.pages(document)
            assertEquals(listOf(firstId, secondId), pages.map { it.id })
            assertEquals(MagicProOptions.set(MagicProOptions.DEFAULT, MagicProOptions.FINGERS, false), pages[1].magicOptions)
        }
    }

    @Test
    fun batchLookSharesGeometryAndActiveFingerChoiceWhileRetainingHiddenOptIns() {
        val app = RuntimeEnvironment.getApplication()
        Store(app).use { store ->
            val document = store.append(0, "Separate finger choices", listOf("source.jpg", "target.jpg"))
            val (source, target) = store.pages(document)
            source.filter = 1
            source.magicOptions = MagicProOptions.set(MagicProOptions.DEFAULT, MagicProOptions.FILL, false)
            source.magicOptions = MagicProOptions.set(source.magicOptions, MagicProOptions.fingerBit(0), true)
            source.magicOptions = MagicProOptions.set(source.magicOptions, MagicProOptions.fingerBit(1), true)
            target.filter = 2
            target.magicOptions = MagicProOptions.set(MagicProOptions.DEFAULT, MagicProOptions.fingerBit(3), false)
            target.magicOptions = MagicProOptions.set(target.magicOptions, MagicProOptions.fingerBit(2), true)
            store.edit(target)

            store.edit(source, true)
            val (selected, changed) = store.pages(document)
            assertEquals(listOf(1, 1), listOf(selected.filter, changed.filter))
            assertEquals(source.magicOptions, selected.magicOptions)
            assertEquals(true, MagicProOptions.flattenGeometry(changed.filter, false, changed.magicOptions))
            assertEquals(false, MagicProOptions.fillMargins(changed.filter, changed.magicOptions))
            assertEquals(listOf(1, 2), ScanFilters.NAMES.indices.filter {
                MagicProOptions.removeFingers(it, changed.magicOptions)
            })

            selected.magicOptions = MagicProOptions.set(selected.magicOptions, MagicProOptions.fingerBit(1), false)
            store.edit(selected, true)
            val savedTarget = store.pages(document)[1]
            assertEquals(listOf(2), ScanFilters.NAMES.indices.filter {
                MagicProOptions.removeFingers(it, savedTarget.magicOptions)
            })
        }
    }

    @Test
    fun explicitBatchTurnAppliesTheSameRelativeDeltaToEachExistingRotation() {
        val app = RuntimeEnvironment.getApplication()
        Store(app).use { store ->
            val doc = store.append(0, "Rotate remaining pages", listOf("rotate-a.jpg", "rotate-b.jpg", "rotate-c.jpg"))
            val other = store.append(0, "Unrelated", listOf("rotate-unrelated.jpg"))
            val pages = store.pages(doc)
            val independent = store.pages(other).single()
            val initial = listOf(1, 0, 3)
            val corners = "0.1,0.2,0.9,0.1,0.9,0.9,0.1,0.8"
            for ((index, page) in pages.withIndex()) {
                page.turns = initial[index]
                if (index == 1) page.corners = corners
                if (index == 1) page.ink = "[{}]"
                page.ocr = "before"
                store.edit(page)
            }
            independent.turns = 2
            store.edit(independent)

            val selected = store.pages(doc).first()
            selected.turns = 0
            store.edit(selected, true, -1)
            val rotated = store.pages(doc)
            assertEquals(listOf(0, 3, 2), rotated.map { it.turns })
            assertEquals(pages.map { it.id }, rotated.map { it.id })
            assertEquals(listOf(Store.FULL, corners, Store.FULL), rotated.map { it.corners })
            assertEquals("[{}]", rotated[1].ink)
            assertEquals(2, store.pages(other).single().turns)
        }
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
