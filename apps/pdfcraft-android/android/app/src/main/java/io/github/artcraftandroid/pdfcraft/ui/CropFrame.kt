package io.github.artcraftandroid.pdfcraft.ui

/** What a drag on the crop frame moves, from where on the page it starts. */
internal enum class CropGrip(val left: Boolean = false, val top: Boolean = false, val right: Boolean = false, val bottom: Boolean = false) {
    LeftTop(left = true, top = true),
    RightTop(right = true, top = true),
    RightBottom(right = true, bottom = true),
    LeftBottom(left = true, bottom = true),
    Left(left = true),
    Top(top = true),
    Right(right = true),
    Bottom(bottom = true),
    /** The whole frame, keeping its size. */
    Whole,
}

/** The least width and height of the crop frame, as a fraction of the page. */
internal const val CROP_MIN = 0.1f

/** How near a side a touch takes hold of it, as a fraction of the page. */
private const val CROP_NEAR = 0.08f

/** The part of [rect] (left, top, right, bottom as fractions of the page) a touch at [x], [y] holds. */
internal fun cropGrip(rect: FloatArray, x: Float, y: Float): CropGrip? {
    val l = kotlin.math.abs(x - rect[0]) < CROP_NEAR
    val t = kotlin.math.abs(y - rect[1]) < CROP_NEAR
    val r = kotlin.math.abs(x - rect[2]) < CROP_NEAR
    val b = kotlin.math.abs(y - rect[3]) < CROP_NEAR
    return when {
        l && t -> CropGrip.LeftTop
        r && t -> CropGrip.RightTop
        r && b -> CropGrip.RightBottom
        l && b -> CropGrip.LeftBottom
        l -> CropGrip.Left
        t -> CropGrip.Top
        r -> CropGrip.Right
        b -> CropGrip.Bottom
        x in rect[0]..rect[2] && y in rect[1]..rect[3] -> CropGrip.Whole
        else -> null
    }
}

/**
 * [rect] after [grip] moved by [dx], [dy] (fractions of the page). Only the held sides move: each
 * stops at the page's edge and [CROP_MIN] short of the side across from it (#1273).
 */
internal fun cropDrag(rect: FloatArray, grip: CropGrip, dx: Float, dy: Float): FloatArray {
    val n = rect.copyOf()
    if (grip == CropGrip.Whole) {
        val mx = dx.coerceIn(minOf(-n[0], 0f), maxOf(1f - n[2], 0f))
        val my = dy.coerceIn(minOf(-n[1], 0f), maxOf(1f - n[3], 0f))
        n[0] += mx; n[2] += mx; n[1] += my; n[3] += my
        return n
    }
    if (grip.left) n[0] = (n[0] + dx).coerceIn(0f, maxOf(n[2] - CROP_MIN, 0f))
    if (grip.top) n[1] = (n[1] + dy).coerceIn(0f, maxOf(n[3] - CROP_MIN, 0f))
    if (grip.right) n[2] = (n[2] + dx).coerceIn(minOf(n[0] + CROP_MIN, 1f), 1f)
    if (grip.bottom) n[3] = (n[3] + dy).coerceIn(minOf(n[1] + CROP_MIN, 1f), 1f)
    return n
}
