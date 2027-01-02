package io.github.artcraftandroid.pdfcraft.ui.viewer

import io.github.artcraftandroid.pdfcraft.engine.Diag as DIAG
import io.github.artcraftandroid.pdfcraft.engine.DiagArea.Viewer as VIEWER
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The tool the viewer's bottom bar has switched to (none: plain viewing). */
enum class ViewerTool {
    None,

    /** Comment: a note pinned where the page is tapped. */
    Comment,

    /** Highlight, underline or strikethrough over text dragged across ([TextMarkup]). */
    Markup,

    /** Freehand ink. */
    Draw,

    /** Free text typed onto the page. */
    Text,

    /** Fill & Sign: text, marks and signatures placed on a flat form. */
    FillSign,

    /** Edit PDF: the page's own text and images. */
    Edit,

    /** Measure distances, perimeters and areas on plans and drawings (#135, #180). */
    Measure,
}

/** The text-markup sub-tools, in the sub-toolbar's order. */
enum class TextMarkup { Highlight, Underline, Strikethrough, Squiggly }

/** The Comment tool's sub-tools: a typed note or a voice recording where the page is tapped. */
enum class CommentMode { Text, Voice, Stamp }

/** What the bottom sheet over the viewer shows. */
enum class ViewerSheet { None, More, FileDetails, Backdrops, TextStyles, ViewSettings, Attachments, Bookmarks, Comments, MoreTools, Signatures, ScanEnhance, OcrConfidence, SearchResults, Layers, EditContents, HiddenInfo, FocusTimer, Backups, NoteMargin, Redact, Compare, Share, Study, Lectures, Accessibility }

/**
 * The viewer's own state for one document, beside the page view ([ViewerState]): whether the
 * bars show, the active tool, the open sheet, search, Night Mode, and when the page indicator last
 * had reason to show.
 */
@Stable
class ViewerController {
    /** The top bar and bottom toolbar (a tap on the page toggles them). */
    var barsVisible by mutableStateOf(true)

    /** The layers' visibility when the Layers sheet first listed them: what Reset goes back to. */
    var initialLayers: List<Boolean>? = null

    var tool by mutableStateOf(ViewerTool.None)
    var markup by mutableStateOf(TextMarkup.Highlight)
    var commentMode by mutableStateOf(CommentMode.Text)
    /** The stamp the Comment tool's Stamp mode places ([STANDARD_STAMPS]). */
    var stamp by mutableStateOf(STANDARD_STAMPS.first())
    /** One of the reader's own saved drawings or stamps, placed by the Stamp mode instead of [stamp]; null for a standard one. */
    var savedMark by mutableStateOf<io.github.artcraftandroid.pdfcraft.engine.SavedMark?>(null)
    /** The Text tool places a callout (a text box with a leader to the tapped point). */
    var textCallout by mutableStateOf(false)
    /** Drawing sub-tool. Stylus eraser/button may temporarily override it per gesture. */
    var eraserMode by mutableStateOf(false)
    /** Select or move still-uncommitted Draw strokes without modifying saved PDF annotations. */
    var lassoMode: Boolean
        get() = lassoOn
        set(on) {
            lassoOn = on
            // the lasso itself first, whatever it was last used for
            spaceMode = false
        }
    private var lassoOn by mutableStateOf(false)
    /** With [lassoMode]: a drag opens a space between written lines instead of looping them (#1422). */
    var spaceMode by mutableStateOf(false)

    /** Draw: the ruler is shown (#150) and where it is, on screen; never saved to the PDF. */
    var rulerOn by mutableStateOf(false)
    internal var ruler by mutableStateOf<Ruler?>(null)

    /** Draw: the protractor is shown (#150) and where it is, on screen; never saved to the PDF. */
    /** The pen's last position in root coordinates, for the toolbars' palm guard (#156). */
    internal val penInRoot = PenTracker()

    var protractorOn by mutableStateOf(false)
    internal var protractor by mutableStateOf<Protractor?>(null)

    /** Draw: the zoom writing box (#130) and its frame on the page; viewer-only. */
    var zoomBoxOn by mutableStateOf(false)
    internal var zoomBox by mutableStateOf<ZoomBox?>(null)

    /** Draw: the next tap on the page picks the pen colour from the ink or comment there (#149). */
    var inkEyedropper by mutableStateOf(false)
    /** Explicit annotation shape, independent of freehand snap recognition. */
    internal var inkShapeMode by mutableStateOf(InkShapeMode.Freehand)

    var sheet by mutableStateOf(ViewerSheet.None)

    /** The Rename dialog of the top bar's name is open (#912). */
    var renaming by mutableStateOf(false)

    /** Where File details' back arrow goes: the More sheet, or closed when the name in the top bar opened it (#525). */
    var fileDetailsBack = ViewerSheet.More

    /** Where Bookmarks & contents' back arrow goes: the More sheet, or closed when the reading page's button opened it (#647). */
    var bookmarksBack = ViewerSheet.More

    /** The tab of the contents last used, in the sheet or the side panel; null until one is (#647). */
    var contentsTab by mutableStateOf<ContentsTab?>(null)

    /** Where the contents open in this window: the sheet (a phone), or the side panel docked or over the page (a tablet, #659). */
    var contentsPlace by mutableStateOf(ContentsPlace.Sheet)

    /** The docked side panel is open, not folded to its strip (#647); kept for each document (#659). */
    var panelOpen by mutableStateOf(true)

    /** The side panel shows over the page, in a tablet window too narrow to dock it (#659). */
    var overlayOpen by mutableStateOf(false)

    /** The comments' list is open beside the page (a tablet, #1384); over it, it is [ViewerSheet.Comments]. */
    var commentsPane by mutableStateOf(false)

    /** This window has room for the comments' list beside the page (#1384). */
    var commentsBeside by mutableStateOf(false)

    /** What the panels beside the page take of the window's width (dp), for automatic two pages (#1384). */
    var panelsWidthDp by mutableStateOf(0)

    /** The window's width and the device's smallest width (dp), for the diagnostics log (#659). */
    var windowWidthDp = 0
    var windowSmallestWidthDp = 0

    /** The active tool's open picker (colour, thickness, text size), and Fill & Sign's Sign panel. */
    var picker by mutableStateOf(Picker.None)
    var signPanel by mutableStateOf(false)

    /** Fill & Sign's sheet of the reader's saved details (#1423). */
    var detailsPanel by mutableStateOf(false)

    /** Find is open in the top bar. */
    var searching by mutableStateOf(false)

    /** Pages drawn as inverted greyscale (View settings ▸ Night Mode). */
    var nightMode by mutableStateOf(false)

    /** The document is a notebook made here with Dark paper (#610): pens start light and the marker lightens. */
    var darkPaper by mutableStateOf(false)

    /** View settings ▸ Reading colours, as set in the engine for this document. */
    var readingColors by mutableStateOf(ReadingColors.Off)

    /** Uptime (ms) of the last scroll or zoom: the scrubber and page pill show for a while after it. */
    var lastMoved by mutableLongStateOf(0L)

    /** The pages move by themselves (#1390), or null. */
    var autoScroll by mutableStateOf<AutoScroll?>(null)

    /** The place a held link goes to, shown small over the page (#1389). */
    var linkPeek by mutableStateOf<LinkPeek?>(null)

    /** Presentation mode (#157): the page alone, taps turn pages, a drag is a laser pointer. */
    var presenting by mutableStateOf(false)

    /** The comment list's filters: kept while the list is closed, so the page can dim what they leave out (#155). */
    var commentFilters by mutableStateOf(CommentFilters())

    /** The comments the filters leave out, dimmed on the page, and the document generation they are of. */
    var dimmedComments by mutableStateOf<List<DimmedComment>>(emptyList())
    var dimmedGeneration = -1L

    /** The laser pointer's trail while presenting, shared with an external display. */
    val laser = LaserTrail()

    /** Temporary ink written while presenting (#327), shared with an external display too. */
    val tempInk = TempInk()

    /** When the presentation started (uptime ms) and what was drawn in it, for the diagnostics log. */
    internal var presentingSince = 0L
    internal var laserStrokes = 0
    internal var inkStrokes = 0

    /** The page mode to go back to after presenting. */
    internal var modeBeforePresenting: PageMode? = null

    /** The Pages screen (thumbnails, and organizing) covers the viewer. */
    var pagesOpen by mutableStateOf(false)

    /** The Go to page dialog. */
    var goToPage by mutableStateOf(false)

    /**
     * Suggest headings' list while the reader looks at one of its headings in the PDF (#935): the
     * "Back to suggested headings" chip reopens it as it was. Null when there is none to go back to.
     */
    internal var headingsReview by mutableStateOf<HeadingsReview?>(null)

    /** Where jumps (link, bookmark, contents, Go to page) came from, for Back and the "‹ Page N" chip. */
    val jumps = JumpHistory()

    /** Bumped when [jumps] changes, so the chip recomposes. */
    var jumpsVersion by mutableLongStateOf(0L)
        private set

    /** Uptime (ms) until which the jump chip shows. */
    var jumpChipUntil by mutableLongStateOf(0L)
        private set

    /** Bars can't hide while a tool, search or sheet is up (as the reference's). */
    val barsLocked: Boolean get() = tool != ViewerTool.None || searching || sheet != ViewerSheet.None

    fun toggleBars() {
        if (!barsLocked && !presenting) barsVisible = !barsVisible
    }

    /** Switch to [t]; tapping the active tool again goes back to plain viewing. */
    fun switchTool(t: ViewerTool) {
        tool = if (tool == t) ViewerTool.None else t
        if (tool != ViewerTool.Draw) {
            eraserMode = false
            lassoMode = false
            inkShapeMode = InkShapeMode.Freehand
        }
        picker = Picker.None
        signPanel = false
        detailsPanel = false
        barsVisible = true
        sheet = ViewerSheet.None
    }

    /** A jump is about to leave where [viewer] is: remember it and show the way back for a while. */
    fun rememberJump(viewer: ViewerState) {
        val from = viewer.spot()
        jumps.push(from)
        DIAG.event(VIEWER, "jump", "from_page" to from.page + 1, "mode" to viewer.mode)
        jumpsChanged()
    }

    /** Back to where the last jump came from; false when there is nowhere to go back to. */
    fun jumpBack(viewer: ViewerState): Boolean {
        val to = jumps.goBack(viewer.spot()) ?: return false
        DIAG.event(VIEWER, "jump_back", "from_page" to viewer.currentPage + 1, "to_page" to to.page + 1, "can_forward" to true)
        viewer.goTo(to)
        jumpsChanged()
        return true
    }

    /** Forward again to where [jumpBack] came from. */
    fun jumpForward(viewer: ViewerState): Boolean {
        val to = jumps.goForward(viewer.spot()) ?: return false
        DIAG.event(VIEWER, "jump_forward", "from_page" to viewer.currentPage + 1, "to_page" to to.page + 1)
        viewer.goTo(to)
        jumpsChanged()
        return true
    }

    /** Show the chip again for a while (the reader stopped scrolling). */
    fun showJumpChip() {
        val now = android.os.SystemClock.uptimeMillis()
        if ((jumps.canGoBack || jumps.canGoForward) && now - lastJumpAt < JUMP_RESHOW_MS) jumpChipUntil = android.os.SystemClock.uptimeMillis() + JUMP_CHIP_MS
    }

    fun hideJumpChip() {
        jumpChipUntil = 0L
    }

    private var lastJumpAt = 0L

    private fun jumpsChanged() {
        jumpsVersion++
        lastJumpAt = android.os.SystemClock.uptimeMillis()
        jumpChipUntil = android.os.SystemClock.uptimeMillis() + JUMP_CHIP_MS
    }

    companion object {
        /** How long the scrubber and page pill stay after the last scroll or zoom. */
        const val INDICATOR_MS = 2000L
        /** How long the "‹ Page N" chip shows after a jump. */
        const val JUMP_CHIP_MS = 10_000L

        /** Scrolling to a stop shows the chip again for this long after the last jump. */
        const val JUMP_RESHOW_MS = 2L * 60 * 1000
    }
}
