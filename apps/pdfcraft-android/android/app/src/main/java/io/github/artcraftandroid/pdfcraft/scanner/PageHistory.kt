package io.github.artcraftandroid.pdfcraft.scanner

/**
 * Undo and Redo for each page: every change stored to a page's crop, turn, look or marks is a step
 * of that page, in the order it was stored. A change stored on several pages at once (Apply to All,
 * Batch Edit, turning picked pages) is one step on each of them, and Undo or Redo on any of them
 * takes it back or brings it back on all of them together. Kept while the app runs.
 */
internal object PageHistory {
    private const val STEPS = 50
    private const val PAGES = 300

    /** What Undo puts back: all an edit changes on a page but its recognized text. */
    data class Recipe(
        val turns: Int,
        val filter: Int,
        val brightness: Int,
        val contrast: Int,
        val sharpness: Int,
        val lookOptions: Int,
        val curvedCrop: Boolean,
        val corners: String?,
        val ink: String?,
    ) {
        /** Whether the page sits on the photo as in [other]: its recognized lines still fit. */
        fun samePlace(other: Recipe) = turns == other.turns && curvedCrop == other.curvedCrop && corners == other.corners

        fun into(page: Store.Page) {
            page.turns = turns
            page.filter = filter
            page.brightness = brightness
            page.contrast = contrast
            page.sharpness = sharpness
            page.lookOptions = lookOptions
            page.curvedCrop = curvedCrop
            page.corners = corners
            page.ink = ink
        }
    }

    private class Step(val recipe: Recipe, val action: Long)

    /** One page's steps; [at] is the one stored now. */
    private class Line(val file: String?, first: Recipe) {
        val steps = arrayListOf(Step(first, 0))
        var at = 0
        fun now() = steps[at].recipe
    }

    private val lines = object : LinkedHashMap<Long, Line>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Line>) = size > PAGES
    }
    private var lastAction = 0L
    private val group = ThreadLocal<Long?>()

    @Volatile private var replaying = false

    @JvmStatic
    fun recipe(p: Store.Page) =
        Recipe(p.turns, p.filter, p.brightness, p.contrast, p.sharpness, p.lookOptions, p.curvedCrop, p.corners, p.ink)

    /** Whether a store should read pages before an edit to keep its step: not while Undo writes. */
    @JvmStatic
    fun watching() = !replaying

    /** Runs [edits] as one step: Undo takes all of them back at once. */
    @JvmStatic
    fun together(edits: Runnable) {
        if (group.get() != null) {
            edits.run()
            return
        }
        group.set(synchronized(this) { ++lastAction })
        try {
            edits.run()
        } finally {
            group.remove()
        }
    }

    /** Keeps the step of one stored edit: each page of [before] as it was, then as in [after]. */
    @JvmStatic
    @Synchronized
    fun stored(before: List<Store.Page>, after: List<Store.Page>) {
        val was = before.associateBy { it.id }
        var action = 0L
        for (page in after) {
            val old = was[page.id] ?: continue
            val then = recipe(old)
            val now = recipe(page)
            if (then == now) continue
            if (action == 0L) action = group.get() ?: ++lastAction
            var line = lines[page.id]
            // first change seen, or a new photo in the page's place (Retake): start from how it was
            if (line == null || line.file != old.file || line.now() != then) {
                line = Line(old.file, then)
                lines[page.id] = line
            }
            while (line.steps.size > line.at + 1) line.steps.removeAt(line.steps.size - 1)
            line.steps.add(Step(now, action))
            line.at++
            if (line.steps.size > STEPS) {
                line.steps.removeAt(0)
                line.at--
            }
        }
    }

    @JvmStatic
    @Synchronized
    fun canUndo(page: Long) = (lines[page]?.at ?: 0) > 0

    @JvmStatic
    @Synchronized
    fun canRedo(page: Long) = lines[page]?.let { it.at + 1 < it.steps.size } ?: false

    /** Takes the page's last step back, on every page it reached. False when there is none. */
    @JvmStatic
    fun undo(store: Store, page: Long) = move(store, page, -1)

    /** Brings back the step Undo took, on every page it reached. False when there is none. */
    @JvmStatic
    fun redo(store: Store, page: Long) = move(store, page, 1)

    /** A page that is gone, or whose photo was replaced, starts again with no steps. */
    @JvmStatic
    @Synchronized
    fun forget(page: Long) {
        lines.remove(page)
    }

    @JvmStatic
    @Synchronized
    fun clear() {
        lines.clear()
    }

    private fun move(store: Store, page: Long, direction: Int): Boolean {
        val moves = ArrayList<Pair<Long, Recipe>>()
        synchronized(this) {
            val line = lines[page] ?: return false
            val step = stepOf(line, direction) ?: return false
            for ((id, other) in lines) {
                if (id == page || stepOf(other, direction)?.action == step.action) {
                    val from = other.now()
                    other.at += direction
                    moves.add(id to from)
                }
            }
        }
        val pages = store.pagesById(moves.map { it.first })
        replaying = true
        try {
            for ((id, from) in moves) {
                val p = pages[id] ?: continue
                // a page id given again to another photo is not the page these steps were kept for
                if (synchronized(this) { lines[id]?.file.let { it != null && it != p.file } }) {
                    forget(id)
                    continue
                }
                val to = synchronized(this) { lines[id]?.now() } ?: continue
                to.into(p)
                // Edit Text changes the marks and the text together: the text goes when its marks do
                if (!to.samePlace(from) || to.ink != from.ink) {
                    p.ocr = ""
                    p.ocrLayout = ""
                }
                store.edit(p)
            }
        } finally {
            replaying = false
        }
        return true
    }

    /** The step Undo ([direction] -1) or Redo (+1) would take next on [line], or null. */
    private fun stepOf(line: Line, direction: Int): Step? =
        if (direction < 0) line.steps.getOrNull(line.at)?.takeIf { line.at > 0 }
        else line.steps.getOrNull(line.at + 1)
}
