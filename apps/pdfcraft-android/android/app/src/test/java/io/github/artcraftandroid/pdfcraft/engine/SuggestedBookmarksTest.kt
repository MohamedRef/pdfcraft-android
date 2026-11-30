package io.github.artcraftandroid.pdfcraft.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class SuggestedBookmarksTest {
    private val result = JSONObject(
        """
        {"source": "layout", "bookmarks": [
          {"title": "1 Intro", "page": 1, "open": true, "view": {"type": "XYZ", "values": [72.0, 700.5, null]}, "children": [
            {"title": "1.1 Scope", "page": 2, "open": true, "children": [
              {"title": "1.1.1 Terms", "page": 2, "open": true}
            ]}
          ]},
          {"title": "2 Method", "page": 5, "open": true}
        ], "headings": 4}
        """,
    )

    @Test fun flattensTheTreeInDocumentOrderWithDepthAndPlace() {
        assertEquals(listOf(
            SuggestedHeading("1 Intro", 1, 0, 72.0, 700.5),
            SuggestedHeading("1.1 Scope", 2, 1),
            SuggestedHeading("1.1.1 Terms", 2, 2),
            SuggestedHeading("2 Method", 5, 0),
        ), suggestedHeadings(result))
    }

    @Test fun allChosenRebuildsTheSameNesting() {
        val tree = suggestedBookmarkTree(suggestedHeadings(result))
        assertEquals(listOf("1 Intro", "2 Method"), tree.map { it["title"] })
        val intro = tree[0]
        assertEquals(mapOf("type" to "XYZ", "values" to listOf(72.0, 700.5, null)), intro["view"])
        @Suppress("UNCHECKED_CAST")
        val scope = (intro["children"] as List<Map<String, Any?>>).single()
        assertEquals("1.1 Scope", scope["title"])
        @Suppress("UNCHECKED_CAST")
        assertEquals("1.1.1 Terms", (scope["children"] as List<Map<String, Any?>>).single()["title"])
        assertEquals(null, tree[1]["children"])
    }

    @Test fun aLeftOutParentLiftsItsChildrenInsteadOfDroppingThem() {
        val all = suggestedHeadings(result)
        val tree = suggestedBookmarkTree(all.filter { it.title != "1 Intro" })
        assertEquals(listOf("1.1 Scope", "2 Method"), tree.map { it["title"] })
        @Suppress("UNCHECKED_CAST")
        assertEquals("1.1.1 Terms", (tree[0]["children"] as List<Map<String, Any?>>).single()["title"])
    }

    @Test fun asTheEngineArgumentTheViewKeepsItsEmptyZoom() {
        val json = Engine.toJson(mapOf("bookmarks" to suggestedBookmarkTree(suggestedHeadings(result).take(1)))) as JSONObject
        val values = json.getJSONArray("bookmarks").getJSONObject(0).getJSONObject("view").getJSONArray("values")
        assertEquals(3, values.length())
        assertEquals(true, values.isNull(2))
    }

    @Test fun noBookmarksIsNoHeadings() {
        assertEquals(emptyList<SuggestedHeading>(), suggestedHeadings(JSONObject("""{"bookmarks": []}""")))
        assertEquals(emptyList<Map<String, Any?>>(), suggestedBookmarkTree(emptyList()))
    }

    @Test fun theLevelsMenuKeepsLevelsOneToN() {
        val all = suggestedHeadings(result)
        assertEquals(3, headingLevels(all))
        assertEquals(0, headingLevels(emptyList()))
        assertEquals(setOf(0, 3), headingsUpToLevel(all, 1))
        assertEquals(setOf(0, 1, 3), headingsUpToLevel(all, 2))
        assertEquals(all.indices.toSet(), headingsUpToLevel(all, 3))
        val kept = headingsUpToLevel(all, 2)
        val tree = suggestedBookmarkTree(all.filterIndexed { i, _ -> i in kept })
        assertEquals(listOf("1 Intro", "2 Method"), tree.map { it["title"] })
        @Suppress("UNCHECKED_CAST")
        val scope = (tree[0]["children"] as List<Map<String, Any?>>).single()
        assertEquals("1.1 Scope", scope["title"])
        assertEquals(null, scope["children"])
    }

    private fun h(title: String, depth: Int) = SuggestedHeading(title, 1, depth)

    @Test fun aHeadingMovesNoDeeperThanOneBelowTheHeadingBeforeIt() {
        val list = listOf(h("1", 0), h("1.1", 1), h("2", 0))
        assertEquals(0..0, headingDepthChoices(list, 0))
        assertEquals(0..1, headingDepthChoices(list, 1))
        assertEquals(0..2, headingDepthChoices(list, 2))
    }

    @Test fun movingAHeadingTakesWhatIsUnderItAlong() {
        val list = listOf(h("1", 0), h("2", 0), h("2.1", 1), h("2.1.1", 2), h("3", 0))
        val moved = withHeadingDepth(list, 1, 1)
        assertEquals(listOf(0, 1, 2, 3, 0), moved.map { it.depth })
        // and back up again
        assertEquals(listOf(0, 0, 1, 2, 0), withHeadingDepth(moved, 1, 0).map { it.depth })
    }

    @Test fun promotingKeepsChildrenAtOrBelowTheTop() {
        val list = listOf(h("1", 0), h("1.1", 1), h("1.1.1", 2))
        assertEquals(listOf(0, 0, 1), withHeadingDepth(list, 1, 0).map { it.depth })
    }

    @Test fun aLevelOutOfReachIsClampedAndTheSameLevelChangesNothing() {
        val list = listOf(h("1", 0), h("2", 0))
        assertEquals(listOf(0, 1), withHeadingDepth(list, 1, 5).map { it.depth })
        assertEquals(true, withHeadingDepth(list, 1, 0) === list)
        assertEquals(true, withHeadingDepth(list, 0, 1) === list)
        assertEquals(true, withHeadingDepth(list, 9, 1) === list)
    }
}
