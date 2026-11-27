package io.github.artcraftandroid.pdfcraft.ui.viewer

/** Immutable appearance captured when ink begins, retained through undo/redo and save. */
internal data class InkAppearance(
    val argb: Int, val opacity: Float, val width: Float, val author: String?, val style: InkStyle = InkStyle.Ballpoint,
    /** The stroke is written on dark paper (#610): a marker is then drawn and saved with Lighten. */
    val onDark: Boolean = false,
    /** The oval tip a pressure stroke is drawn and saved with (#896); `null` for a round one. */
    val nib: InkNib? = null,
)

/**
 * An oval pen tip (#896): its long axis at [angleDeg] on the page (clockwise as seen, page y
 * pointing down), and [roundness] its width across that axis over its length (0.1…1). A point's
 * width is the long axis. Saved as the engine's `nib` (`/PCNib`).
 *
 * It is drawn as the round tip's outline in the nib's own space, [toNib], mapped back by a
 * rotation and a stretch ([angleDeg], then 1 × [roundness]): the line through a turned disc of
 * one width is the same smoothed outline the engine builds, so the draft and the saved stroke match.
 */
internal data class InkNib(val angleDeg: Float, val roundness: Float) {
    private val rad = Math.toRadians(angleDeg.toDouble())
    private val c = kotlin.math.cos(rad).toFloat()
    private val s = kotlin.math.sin(rad).toFloat()
    private val r = roundness.takeIf { it.isFinite() }?.coerceIn(PEN_MIN_OVAL, 1f) ?: 1f

    /** [p] (page points) in the nib's space: turned back by the angle and stretched by 1 / roundness across. */
    fun toNib(p: androidx.compose.ui.geometry.Offset) = androidx.compose.ui.geometry.Offset(c * p.x + s * p.y, (-s * p.x + c * p.y) / r)

    /** A point in the nib's space back on the page: the inverse of [toNib]. */
    fun fromNib(p: androidx.compose.ui.geometry.Offset) = androidx.compose.ui.geometry.Offset(c * p.x - s * r * p.y, s * p.x + c * r * p.y)

    /** The same tip on a drawing turned by [deg] (clockwise as seen), its angle kept in -90…90. */
    fun turned(deg: Float): InkNib {
        var a = (angleDeg + deg) % 180f
        if (a > 90f) a -= 180f
        if (a < -90f) a += 180f
        return copy(angleDeg = a)
    }
}

/** Merge only adjacent equal appearances; globally grouping red/blue/red changes paint order. */
internal fun <T, K> consecutiveInkBatches(items: List<T>, key: (T) -> K): List<List<T>> {
    val batches = ArrayList<MutableList<T>>()
    for (item in items) {
        val last = batches.lastOrNull()
        if (last != null && key(last.last()) == key(item)) last.add(item)
        else batches.add(arrayListOf(item))
    }
    return batches
}
