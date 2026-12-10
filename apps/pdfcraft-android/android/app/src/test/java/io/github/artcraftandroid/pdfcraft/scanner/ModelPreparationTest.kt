package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The scanner's networks are found only once the models are prepared (#1080). Nothing made
 * before that may be kept: a page drawn then came out without the flatten network.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ModelPreparationTest {
    @Test
    fun preparingOnTheMainThreadDoesNotWaitAndIsNotTakenAsDone() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        // not PdfCraft's application and on the main thread: nothing is prepared, nothing blocks
        assertFalse(ScanRust.prepareModels(context))
        assertFalse(ScanRust.modelsPrepared())
        // without the models (and without the native library here) the network is not claimed
        assertFalse(ScanRust.proScanNetwork)
        assertFalse(ScanRust.colorBoostNetwork)
    }

    @Test
    fun pagesMadeByTheEarlierRouteAreMadeAgain() {
        // v1's grids and flattened trims could have been made without the network
        assertTrue(CurvedPage.recipe().contains("page-grid-v2"))
    }
}
