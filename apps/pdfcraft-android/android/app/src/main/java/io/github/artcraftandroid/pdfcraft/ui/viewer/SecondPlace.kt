package io.github.artcraftandroid.pdfcraft.ui.viewer

/**
 * The open document shown again beside itself (#1420): its own scroll and zoom ([viewer]) and its
 * own page images, over the same document in the engine. The book is not opened twice. The images
 * can't be shared with the first half: the two halves are seldom as wide, and an image is kept
 * under its page and zoom level, not its size.
 */
class SecondPlace(pages: List<PageSize>, val images: PageImages, private val start: JumpSpot) {
    val viewer = ViewerState(pages)
    private var arrived = false

    /** The half has its size: go to where it starts, once, before anything is drawn. */
    fun arrive() {
        if (arrived || viewer.viewW <= 0f) return
        arrived = true
        viewer.goTo(start)
    }

    /** Where the reader is in this half, also when it closes before it was laid out. */
    fun spot(): JumpSpot = if (arrived) viewer.spot() else start

    /** The document's pages changed (deleted, moved, turned): show them as they are now. */
    fun pagesChanged(pages: List<PageSize>) {
        viewer.pages = pages
        viewer.clamp()
    }

    /**
     * Lay the pages out as [first] does: the page mode, pages side by side, the direction and the
     * fit to the width. Trimmed margins stay out: they are measured on the pages the first half
     * shows, and elsewhere a guess could cut text here.
     */
    fun layOutAs(first: ViewerState) {
        if (viewer.mode != first.mode) viewer.switchMode(first.mode)
        viewer.showSpread(first.spread)
        if (viewer.fitEachChoice != first.fitEachChoice) viewer.chooseFitEach(first.fitEachChoice)
        viewer.markMadeScan(first.madeScan)
        viewer.chooseDirection(first.directionChoice, first.fileRightToLeft)
    }

    companion object {
        /** The page images the second half may keep, as a share of a document's own. */
        const val IMAGE_SHARE = 2
    }
}
