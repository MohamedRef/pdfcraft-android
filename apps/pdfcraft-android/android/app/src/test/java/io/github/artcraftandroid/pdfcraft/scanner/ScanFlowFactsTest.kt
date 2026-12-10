package io.github.artcraftandroid.pdfcraft.scanner

import android.app.Application
import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** After Enhance, a picture shared from another app opens its document (#1042). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ScanFlowFactsTest {
    @Test
    fun onlySharesFromOtherAppsSkipThePageReview() {
        assertTrue(ScanFlowFacts.sharedIn(Intent.ACTION_SEND))
        assertTrue(ScanFlowFacts.sharedIn(Intent.ACTION_SEND_MULTIPLE))
        assertFalse(ScanFlowFacts.sharedIn(null))
        assertFalse(ScanFlowFacts.sharedIn(ScanActivity.ACTION_CAMERA))
        assertFalse(ScanFlowFacts.sharedIn(ScanActivity.ACTION_PHOTOS))

        assertTrue(ScanFlowFacts.straightToDocument(shared = true, optionOn = true))
        assertFalse(ScanFlowFacts.straightToDocument(shared = true, optionOn = false))
        assertFalse(ScanFlowFacts.straightToDocument(shared = false, optionOn = true))
    }
}
