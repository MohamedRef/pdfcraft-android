package io.github.artcraftandroid.pdfcraft.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** #1123: a page the editor makes again (new look tag, curve recipe, batch) never keeps its old grid tile. */
class ScanTileTokenTest {
    private fun page() = Store.Page().apply {
        file = "p1.jpg"; corners = "0,0,1,0,1,1,0,1"; filter = 3; ord = 0
    }

    @Test
    fun aNewLookTagGivesANewTile() {
        val p = page()
        assertNotEquals(
            DocumentSurface.tileToken(p, 400, "|pdfcraft-pro-scan-net-v1", "|curve"),
            DocumentSurface.tileToken(p, 400, "|pdfcraft-pro-scan-net-v2", "|curve"))
    }

    @Test
    fun batchRenderGivesANewTile() {
        val a = page()
        val b = page().apply { batchRender = true }
        assertNotEquals(DocumentSurface.tileToken(a, 400, "", ""), DocumentSurface.tileToken(b, 400, "", ""))
    }

    @Test
    fun theCurveRecipeCountsOnlyForAFlattenedPage() {
        val flat = page().apply { lookOptions = ProScanOptions.FLATTEN }
        val plain = page().apply { lookOptions = 0 }
        assertNotEquals(DocumentSurface.tileToken(flat, 400, "", "|c1"), DocumentSurface.tileToken(flat, 400, "", "|c2"))
        assertEquals(DocumentSurface.tileToken(plain, 400, "", "|c1"), DocumentSurface.tileToken(plain, 400, "", "|c2"))
    }

    @Test
    fun aMovedPageKeepsItsTile() {
        val a = page()
        val b = page().apply { ord = 5 }
        assertEquals(DocumentSurface.tileToken(a, 400, "|t", "|c"), DocumentSurface.tileToken(b, 400, "|t", "|c"))
    }

    @Test
    fun aMixedGridQueuesOnlyMissingTilesInPageOrder() {
        val tokens = arrayOf("disk", "first", "failed", "memory", "second")
        val pending = DocumentSurface.pendingTiles(tokens) { it in setOf("disk", "memory", "failed") }
        assertEquals(2, pending.cardinality())
        assertEquals(1, pending.nextSetBit(0))
        assertEquals(4, pending.nextSetBit(2))
    }

    @Test
    fun cachedGridNeedsNoWorkerAndOneEditQueuesOneTile() {
        val tokens = Array(100) { "page-$it" }
        assertEquals(0, DocumentSurface.pendingTiles(tokens) { true }.cardinality())
        val pending = DocumentSurface.pendingTiles(tokens) { it != "page-42" }
        assertEquals(1, pending.cardinality())
        assertEquals(42, pending.nextSetBit(0))
    }
}
