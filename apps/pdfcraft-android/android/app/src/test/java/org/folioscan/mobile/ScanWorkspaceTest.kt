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
