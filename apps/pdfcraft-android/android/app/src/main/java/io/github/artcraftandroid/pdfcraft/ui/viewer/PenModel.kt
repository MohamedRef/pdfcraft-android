package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow

/**
 * One pen's dials (#569). Every pen is the same model; the pens differ only in these numbers. A
 * width is a multiple of the pen's chosen width (its thickness in the popover).
 *
 * - [minScale]…[maxScale] is the pressure range: the width at the lightest and the hardest touch,
 *   [curve] the shape between (1 = straight, more = stays thin longer).
 * - [speedThin] is how much a fast stroke thins (0.3 = down to 70 % at [speedRef] and faster).
 *   [speedRef] is the pen's speed on the glass, in dp per second, so the same hand movement
 *   thins the same at every zoom and on a phone as on a tablet. It is also the speed that counts
 *   as the lightest touch when pressure is made from speed.
 * - [nib] flattens the tip: a stroke along [nibAngleDeg] is thinner by that fraction (0 = round).
 * - [taperStart] and [taperEnd] draw the stroke's ends out to a point over that many pen widths.
 * - [dampingMs] is how fast the width may follow a change (a time constant; 0 = at once).
 * - [densityMin]…[densityMax] is how much of the paper the ink covers at the lightest and the
 *   hardest touch (1 = solid ink; less shows the paper through a grain, as a pencil does).
 * - [tilt] is how much leaning the pen widens the line (up to 3 times) and lightens it.
 * - [smoothing] takes the hand's tremor out of the line itself (0 = the points as the pen gave
 *   them, 1 = the most), see [InkSmoother].
 * - [widthSlope] is how fast the width may change along the line, per point of travel and pen
 *   width ([PEN_MAX_WIDTH_SLOPE] for most pens; a flat nib turns from thick to thin at once, #678).
 * - [oval] is the tip's shape (#896): 1 is a round tip, less an oval that wide across its long
 *   axis, held at [ovalAngleDeg] (on the page, clockwise as seen). A line along the long axis is
 *   thin and one across it thick, as a fountain pen's or a brush's nib writes, drawn and saved the
 *   same ([InkNib]). The widths above are then the oval's long axis.
 * - [tiltNib] is how much the pen's lean lays an oval tip down (#893), as a brush lies on the paper
 *   the way the pen leans: the tip's long axis turns to the way the pen points and the tip gets
 *   flatter, up to [oval], the further it leans ([penLeanNib]). Read once as the pen comes down and
 *   kept for the stroke, so the line under the pen is the saved one. Nothing for a finger or a pen
 *   that does not report its lean.
 *
 * The chosen width is the width of ordinary writing: every pen's range sits around 1, so a pen set
 * to 2 pt writes about 2 pt wide and gets thinner and thicker from there. Whatever the dials say,
 * the width never changes faster along the line than [widthSlope] (at least [PEN_MAX_TAPER_SLOPE]
 * inside a tapered end) (#601).
 */
internal data class PenDials(
    val minScale: Float,
    val maxScale: Float,
    val curve: Float = 1f,
    val speedThin: Float = 0f,
    val speedRef: Float = 600f,
    val nib: Float = 0f,
    val nibAngleDeg: Float = 0f,
    val taperStart: Float = 0f,
    val taperEnd: Float = 0f,
    val dampingMs: Float = 20f,
    val smoothing: Float = 0f,
    val densityMin: Float = 1f,
    val densityMax: Float = 1f,
    val tilt: Float = 0f,
    val widthSlope: Float = PEN_MAX_WIDTH_SLOPE,
    val oval: Float = 1f,
    val ovalAngleDeg: Float = 0f,
    val tiltNib: Float = 0f,
) {
    /** The same dials kept inside their slider ranges, so a stored value can never break a stroke. */
    fun sanitized(): PenDials {
        fun Float.ok(lo: Float, hi: Float, def: Float) = if (isFinite()) coerceIn(lo, hi) else def
        val lo = minScale.ok(0.05f, PEN_MAX_SCALE, 1f)
        return PenDials(
            minScale = lo,
            maxScale = maxScale.ok(0.05f, PEN_MAX_SCALE, 1f).coerceAtLeast(lo),
            curve = curve.ok(0.3f, 3f, 1f),
            speedThin = speedThin.ok(0f, 0.9f, 0f),
            speedRef = speedRef.ok(100f, 3000f, 600f),
            nib = nib.ok(0f, 0.9f, 0f),
            nibAngleDeg = nibAngleDeg.ok(-90f, 90f, 0f),
            taperStart = taperStart.ok(0f, 10f, 0f),
            taperEnd = taperEnd.ok(0f, 10f, 0f),
            dampingMs = dampingMs.ok(0f, 200f, 20f),
            smoothing = smoothing.ok(0f, 1f, 0f),
            densityMin = densityMin.ok(0.05f, 1f, 1f).let { dl -> minOf(dl, densityMax.ok(0.05f, 1f, 1f)) },
            densityMax = densityMax.ok(0.05f, 1f, 1f).let { dh -> maxOf(dh, densityMin.ok(0.05f, 1f, 1f)) },
            tilt = tilt.ok(0f, 1f, 0f),
            widthSlope = widthSlope.ok(0.1f, 4f, PEN_MAX_WIDTH_SLOPE),
            oval = oval.ok(PEN_MIN_OVAL, 1f, 1f),
            ovalAngleDeg = ovalAngleDeg.ok(-90f, 90f, 0f),
            tiltNib = tiltNib.ok(0f, 1f, 0f),
        )
    }

    /**
     * How much wider an oval tip's long axis is than the line it draws, on average (1 / sqrt of
     * [oval]): the limits on how fast the width changes are scaled by it, so an oval pen fills a
     * dot and narrows to a point as fast as a round one (#896).
     */
    val ovalGrow: Float get() = 1f / kotlin.math.sqrt(oval.takeIf { it.isFinite() }?.coerceIn(PEN_MIN_OVAL, 1f) ?: 1f)

    /** The oval tip these dials draw with, or `null` for a round one. */
    val inkNib: InkNib? get() = if (oval.isFinite() && oval < 1f - 1e-3f) InkNib(ovalAngleDeg, oval.coerceAtLeast(PEN_MIN_OVAL)) else null

    /** Whether the width can change along a stroke; a constant pen saves as one plain line. */
    val varies: Boolean get() = maxScale - minScale > 1e-3f || speedThin > 0f || nib > 0f || taperStart > 0f || taperEnd > 0f || grain || tilt > 0f || inkNib != null

    /** Whether the ink shows the paper through a grain somewhere (a pencil). */
    val grain: Boolean get() = densityMin < 1f - 1e-3f || densityMax < 1f - 1e-3f

    companion object {
        /**
         * The starting values. The first ones (#569) gave the fountain pen a range of 0.25…1.6 and
         * the brush 0.1…2.5, both further thinned by speed, nib and tapers 2.5 to 6 widths long: on
         * the owner's phone one fountain stroke went from 0.6 pt to 8 pt and a brush stroke from
         * 0.2 pt to 35 pt (0.0.36 log), a blob in the middle of every stroke (#601). These keep
         * each pen's character inside a range the eye reads as one line.
         */
        fun default(style: InkStyle): PenDials = when (style) {
            // nearly constant: a ballpoint moves a little with pressure, nothing else
            InkStyle.Ballpoint -> PenDials(minScale = 0.85f, maxScale = 1f, smoothing = 0.4f)
            // A mildly oval nib keeps the fountain character without huge width changes at turns.
            // The narrower pressure range and rescaled midpoint keep the average line weight close
            // to the former .35 oval while responding to pressure and preserving the visible end.
            InkStyle.Fountain -> PenDials(1.05f, 1.70f, speedThin = 0.15f, taperStart = 1.5f, taperEnd = 0f, dampingMs = 25f, smoothing = 0.5f, oval = 0.70f, ovalAngleDeg = -35f)
            // a flat nib held at 45° rising to the right (page y points down, so -45°): a stroke
            // along the nib is a fifth as wide as one across it, and the width turns with the
            // stroke at once (#678): little damping and a fast width change, since the width follows
            // the stroke's direction rather than a noisy pressure; pressure moves it a little, and
            // the ends stay as the nib leaves them
            InkStyle.Calligraphy -> PenDials(0.85f, 1.15f, nib = 0.8f, nibAngleDeg = -45f, dampingMs = 3f, smoothing = 0.4f, widthSlope = 2f)
            // eight times from lightest to hardest, most of it above the middle, so ordinary
            // writing already varies about twice (the fountain pen's about one and a half times);
            // thinner when fast, longer pointed ends (#608: 0.25…1.8 with a flatter curve wrote
            // nearly the fountain pen's line for a light hand)
            // (#896) a rounder oval than the fountain pen's, a little less slanted; the old range
            // 0.3…2.4 over the square root of the oval again
            // (#893) leaning the pen lays the oval along the way the pen points, as a brush lies down
            InkStyle.Brush -> PenDials(0.45f, 3.6f, curve = 1.8f, speedThin = 0.3f, taperStart = 2f, taperEnd = 3f, dampingMs = 25f, smoothing = 0.5f, oval = 0.45f, ovalAngleDeg = -30f, tiltNib = 1f)
            // graphite: lighter and grainier at a light touch, broader and lighter when leaned
            InkStyle.Pencil -> PenDials(0.8f, 1.1f, smoothing = 0.3f, densityMin = 0.35f, densityMax = 0.9f, tilt = 1f)
            // the marker keeps one width (its own factor), whatever the pen does
            InkStyle.Highlighter -> PenDials(1f, 1f, dampingMs = 0f, smoothing = 0.5f)
        }
    }
}

/**
 * [d] with its oval tip laid down by the pen's lean (#893, [PenDials.tiltNib]): [leanRad] is how far
 * the pen leans from upright and [pointingRad] the way it points on the screen (Android's
 * AXIS_ORIENTATION: 0 up, π/2 right; the tip's long axis is the same line either way it points).
 *
 * Upright the tip is round; leaning [PEN_LEAN_FULL_DEG] or more it is as flat as [PenDials.oval],
 * its long axis along the pen. Below [PEN_LEAN_TURN_DEG] the way it points is too unsteady to
 * follow and the dial's angle stays. The widths are the long axis, so they are scaled by the square
 * root of the change of roundness: the line keeps its weight as the tip changes shape, as the
 * oval's own widths do ([PenDials.ovalGrow]). [d] as it is for a pen that does not lean it, does not
 * report its lean, or has a round tip. papercraft (MIT OR Apache-2.0, `crates/paint/src/dynamics.rs`,
 * the brush pen) turns and flattens its brush by the lean the same way, per point.
 */
internal fun penLeanNib(d: PenDials, leanRad: Float, pointingRad: Float): PenDials {
    if (!(d.tiltNib > 0f) || !leanRad.isFinite() || !pointingRad.isFinite()) return d
    val oval = d.oval.takeIf { it.isFinite() }?.coerceIn(PEN_MIN_OVAL, 1f) ?: return d
    if (oval >= 1f - 1e-3f) return d
    val leanDeg = Math.toDegrees(leanRad.toDouble()).toFloat()
    if (leanDeg < PEN_LEAN_TURN_DEG) return d
    val k = d.tiltNib.coerceIn(0f, 1f) * (leanDeg / PEN_LEAN_FULL_DEG).coerceIn(0f, 1f)
    val round = (1f - (1f - oval) * k).coerceIn(oval, 1f)
    // the pen pointing up the screen (0) lies along -90° on the page, pointing right (π/2) along 0°
    var angle = (Math.toDegrees(pointingRad.toDouble()).toFloat() - 90f) % 180f
    if (angle > 90f) angle -= 180f
    if (angle < -90f) angle += 180f
    val grow = kotlin.math.sqrt(oval / round)
    val lo = (d.minScale * grow).coerceAtMost(PEN_MAX_SCALE)
    return d.copy(minScale = lo, maxScale = (d.maxScale * grow).coerceIn(lo, PEN_MAX_SCALE), oval = round, ovalAngleDeg = angle)
}

/** Leaning less than this (degrees from upright), the pen's lean leaves the tip as the dials hold it (#893). */
internal const val PEN_LEAN_TURN_DEG = 12f

/** Leaning this far (degrees) or more, the tip is as flat as the dials' oval (#893); the owner writes at 41°–50°. */
internal const val PEN_LEAN_FULL_DEG = 50f

/**
 * A pen's Pressure setting (#608, in the pen's popover) is how much its line answers pressure, 0…1.
 * This one, the middle, is the pen as its dials make it.
 */
internal const val PEN_PRESSURE_DEFAULT = 0.5f

/**
 * What a Pressure setting does to a stroke: how far the pressure the pen feels (after the stretch,
 * or made from speed) is moved away from the middle of the pen's range, 0…2 times. At 0 every touch
 * is the middle one, so the line keeps the chosen width (a flat nib and pointed ends stay); at 2
 * the pen's thinnest and broadest come at half the change of pressure. The width at the middle
 * never moves, so the chosen width stays the width of ordinary writing at every setting.
 */
internal fun penPressureGain(setting: Float): Float = penPressureSetting(setting) / PEN_PRESSURE_DEFAULT

/**
 * The end of a line while it is written ([PenDynamics.endPreview]): the points from [from] on are
 * drawn with [scales] in place of their own, and the line runs on through [extra] (page points),
 * whose widths are the last of [scales].
 */
internal class InkEndPreview(val from: Int, val extra: List<Offset>, val scales: List<Float>)

/** A stored or dragged Pressure setting kept inside 0…1 in steps of 5 %; the default when it is not a number. */
internal fun penPressureSetting(v: Float): Float =
    if (v.isFinite()) kotlin.math.round(v.coerceIn(0f, 1f) * 20f) / 20f else PEN_PRESSURE_DEFAULT

internal fun penPressureKey(style: InkStyle) = "ink.${style.key}.pressure"

/**
 * A pen's Tip setting (#569, in the pen's popover), 0…1: how its line starts and ends. This one,
 * the middle, is the pen's own ends; 0 is round ends, 1 draws both ends out to a point.
 */
internal const val PEN_TIP_DEFAULT = 0.5f

internal fun penTipKey(style: InkStyle) = "ink.${style.key}.tip"

/** The longest a Tip setting of 100 % draws an end out, in pen widths, for a pen whose own ends are shorter. */
internal const val PEN_TIP_SHARP = 2.5f

/**
 * The Stabilisation setting (#569, Pen settings), 0…1, one for every pen: how much of the hand's
 * tremor is taken out of the line. The middle is each pen's own [PenDials.smoothing]; 0 keeps the
 * points as the pen gave them; 1 goes up to [PEN_STABILISATION_MAX].
 */
internal const val PEN_STABILISATION_DEFAULT = 0.5f

internal const val PEN_STABILISATION_KEY = "ink.stabilisation"

/** The most smoothing the Stabilisation setting gives; the slider's own maximum lets the line trail too far behind the pen. */
internal const val PEN_STABILISATION_MAX = 0.85f

/**
 * [d] with the owner's Tip setting of its pen and the Stabilisation setting applied (#569). Both
 * settings at the middle give [d] itself, so a pen's dials (Pen lab) stay what the pen draws by
 * default. Below the middle the pen's own ends (or smoothing) shrink to none; above it they grow,
 * the ends to at least [PEN_TIP_SHARP] widths (or twice their own) and the smoothing to
 * [PEN_STABILISATION_MAX].
 */
internal fun penSettingsApplied(d: PenDials, tip: Float, stabilisation: Float): PenDials {
    val t = penPressureSetting(tip)
    val s = penPressureSetting(stabilisation)
    fun taper(own: Float): Float = when {
        t <= PEN_TIP_DEFAULT -> own * t / PEN_TIP_DEFAULT
        else -> own + (maxOf(own * 2f, PEN_TIP_SHARP) - own) * (t - PEN_TIP_DEFAULT) / (1f - PEN_TIP_DEFAULT)
    }.coerceIn(0f, 10f)
    val smoothing = when {
        s <= PEN_STABILISATION_DEFAULT -> d.smoothing * s / PEN_STABILISATION_DEFAULT
        else -> d.smoothing + (maxOf(PEN_STABILISATION_MAX, d.smoothing) - d.smoothing) * (s - PEN_STABILISATION_DEFAULT) / (1f - PEN_STABILISATION_DEFAULT)
    }.coerceIn(0f, 1f)
    if (t == PEN_TIP_DEFAULT && s == PEN_STABILISATION_DEFAULT) return d
    return d.copy(taperStart = taper(d.taperStart), taperEnd = taper(d.taperEnd), smoothing = smoothing)
}

/** The thinnest a tapered end goes, as a fraction of the width it would have had. */
internal const val PEN_TAPER_FLOOR = 0.2f

/**
 * The most a stroke's width may change per distance the pen travels (points of width per point of
 * line, at every zoom): each edge of the line leaves its centre by at most about 11°. A width that
 * jumps while the pen has hardly moved is what shows as a blob (#601), whatever caused it: a hard
 * press, a pause, a turn of a flat nib, a taper longer than the stroke. perfect-freehand (MIT)
 * bounds it the same way, by letting pressure follow only as far as the pen has moved.
 */
internal const val PEN_MAX_WIDTH_SLOPE = 0.4f

/** The widest a point may be, in pen widths: an oval nib's long axis is wider than the line it draws (#896). */
internal const val PEN_MAX_SCALE = 5f

/** The thinnest oval nib, as wide as this part of its length (the engine's `/PCNib` floor). */
internal const val PEN_MIN_OVAL = 0.1f

/** The same bound inside a tapered end, which is drawn to a point: each edge at up to about 27°. */
internal const val PEN_MAX_TAPER_SLOPE = 1f

/**
 * A pen held still may still swell, as ink does, but slowly: its width changes as if the pen were
 * moving this fast on the glass (dp per second). It is also what lets a dot reach its width.
 */
internal const val PEN_STILL_CREEP_DP_PER_S = 40f

/**
 * A pen resting where it came down fills its dot in this long (#661): the pointed start is for a
 * pen that moves off, and a pen that stays is making a dot, which is drawn at its width while the
 * pen is still on it. Before, a dot was drawn a fifth as wide and given its width on lift, so
 * every dot and full stop of a fountain pen or brush grew the moment the pen left it.
 */
internal const val PEN_DOT_FILL_MS = 60f

/** Slower than this on the glass (dp per second) the pen counts as resting, the more the slower. */
internal const val PEN_REST_SPEED_DP_PER_S = 200f

/** The least a lifted dot's width may be of the width its pressure asked for, however short the touch. */
internal const val PEN_DOT_MIN = 0.5f

/**
 * Pressure made from speed (a finger) stays inside the middle of the pen's range, this far either
 * side of the middle: a finger that stops does not draw the pen's thickest line, and a fast one not
 * its thinnest.
 */
internal const val PEN_MADE_PRESSURE_SPAN = 0.35f

/** Where a stroke's pressure comes from: the pen's sensor, or made from the stroke's speed. */
internal enum class PressureSource(val key: String) { Pen("pen"), Speed("speed") }

/**
 * The pressure band ordinary handwriting uses on this pen ([lo]…[hi], its 10th and 90th percentile,
 * measured, see [PressureCalibration]), stretched over the pen's range. The identity (0…1) until
 * it is measured.
 *
 * The band takes the middle of the range ([BAND_LOW]…[BAND_HIGH]), not all of it: a touch lighter
 * than usual still gets thinner and a press harder than usual still gets thicker, up to the pen's
 * real limits. Stretching the band over the whole range left a tenth of ordinary writing at the
 * thinnest width, a tenth at the thickest, and nothing more to give when pressing for emphasis.
 */
internal data class PressureRange(val lo: Float = 0f, val hi: Float = 1f) {
    fun stretch(raw: Float): Float {
        val p = raw.takeIf { it.isFinite() && it > 0f }?.coerceIn(0f, 1f) ?: return 1f
        // A band is widened whatever its width (#607). It used to be left alone below 0.08, which
        // is the width of the owner's own band: his line was stretched 2.6 times for one stroke
        // and not at all for the next. Only a band with no width at all (never measured) is not one.
        if (!(hi > lo)) return p
        // the unmeasured 0…1 is the pen's own pressure
        if (lo <= 0f && hi >= 1f) return p
        // A narrow band is widened around its middle first (0.0.33 log: a light hand wrote at
        // 0.07…0.15, stretched about ten times, so a touch more pressure jumped the line to its
        // thickest). A light hand's band is widened to twice its middle, so it starts at zero and
        // ordinary writing sits in the middle of the pen (#608); the widening was to a fixed 0.35
        // before, which put this hand's writing in the pen's lower third. The stretch never
        // multiplies the pen's pressure by more than 4 ([LIGHTEST_STRETCH_SPAN]).
        val span = maxOf(hi - lo, minOf(MIN_STRETCH_SPAN, maxOf(lo + hi, LIGHTEST_STRETCH_SPAN)))
        val lo = ((lo + hi - span) / 2f).coerceIn(0f, 1f - span)
        val hi = lo + span
        // the band's ends are where a tenth of this hand's writing is lighter and a tenth harder,
        // also when the widened band starts at 0; only a band that ends at 1 has no room above it
        val low = BAND_LOW
        val high = if (hi < 1f) BAND_HIGH else 1f
        return when {
            p < lo -> low * p / lo
            p > hi -> high + (1f - high) * (p - hi) / (1f - hi)
            else -> low + (high - low) * (p - lo) / (hi - lo)
        }
    }

    companion object {
        /** A narrower band than this is widened: to this, or for a light hand to twice its middle. */
        const val MIN_STRETCH_SPAN = 0.35f
        /** The narrowest a band is widened to, so the stretch is at most 0.8 / 0.2 = 4 times the pen's own change. */
        const val LIGHTEST_STRETCH_SPAN = 0.2f
        /** Where the measured band's ends land in the pen's range: its percentiles, 10 % and 90 %. */
        const val BAND_LOW = 0.1f
        const val BAND_HIGH = 0.9f
    }
}

/**
 * What one stroke used, for its `stroke` log line (#569): numbers only. [dpPerPt] is the page's
 * size on the glass while it was drawn (dp per page point): the zoom the owner writes at.
 */
internal class PenStrokeStats(
    val style: InkStyle, val source: PressureSource, val penWidth: Float, val dials: PenDials, val opacity: Float,
    val dpPerPt: Float = 1f,
    /** The pen's Pressure setting the stroke was drawn with (#608). */
    val pressureSetting: Float = PEN_PRESSURE_DEFAULT,
    /** The way the pen pointed as it came down, in degrees (Android's orientation), when it laid the tip down (#893). */
    val pointingDeg: Float? = null,
    /** The pen's Tip setting and the Stabilisation setting the stroke was drawn with (#569). */
    val tipSetting: Float = PEN_TIP_DEFAULT,
    val stabilisationSetting: Float = PEN_STABILISATION_DEFAULT,
) {
    val pressures = FloatSampleList()
    /** The raw sensor pressures (pen only), for the pressure range measurement. */
    val raw = FloatSampleList()
    val speeds = FloatSampleList()
    val widths = FloatSampleList()
    val densities = FloatSampleList()
    /** How many samples the pen gave this stroke, and how many became points of the line (#609). */
    var given = 0
    var kept = 0
    /** How many of those points the lifted line still needed (#894); the same as [kept] when none were dropped. */
    var saved = -1
    /** The drafts already on the screen when this stroke began, and their points (#609): what is drawn again each frame. */
    var draftsBefore = 0
    var draftPointsBefore = 0

    /** How many of those drafts were shown from their picture while this stroke was written (#609); 0 when each was drawn. */
    var draftsPictured = 0
    val taperStartPt: Float get() = dials.taperStart * penWidth
    val taperEndPt: Float get() = dials.taperEnd * penWidth
}

/** A bounded list of samples: past [cap] it keeps every other one, so a long stroke stays small. */
internal class FloatSampleList(private val cap: Int = 2048) {
    private var data = FloatArray(64)
    var size = 0
        private set
    private var stride = 1
    private var seen = 0

    fun add(v: Float) {
        if (!v.isFinite()) return
        if (seen++ % stride != 0) return
        if (size == cap) {
            // halve: keep every other sample and take every other one from now on
            for (i in 0 until size / 2) data[i] = data[i * 2]
            size /= 2
            stride *= 2
        }
        if (size == data.size) data = data.copyOf(minOf(cap, data.size * 2))
        data[size++] = v
    }

    fun toList(): List<Float> = data.copyOf(size).toList()
}

/** The [q] quantile (0…1) of [values] by nearest rank; null when empty. */
internal fun quantile(values: List<Float>, q: Float): Float? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    return sorted[((sorted.size - 1) * q.coerceIn(0f, 1f)).let { kotlin.math.round(it).toInt() }]
}

/**
 * The width of one stroke as it grows (#569): each new sample gets its width from the pressure
 * (measured range stretched, or made from speed), speed, direction, start taper and damping.
 * Everything is worked out from the samples so far, so the line drawn under the pen is the line
 * that is saved; only the end taper ([inkEndTaper]) is added on lift.
 *
 * Speed is the pen's speed on the glass (dp per second), not on the page: [dpPerPt] is how many dp
 * one page point takes on screen while the stroke is drawn. Measured on the page, the same hand
 * movement was several times "faster" at fit-width on a phone than zoomed in on a tablet, so a
 * pen tuned at one zoom drew a different line at another.
 */
internal class PenDynamics(
    dials: PenDials,
    private val source: PressureSource,
    private val range: PressureRange,
    /** The pen's width in points; the start taper's length is counted in it. */
    private val penWidth: Float,
    val stats: PenStrokeStats? = null,
    /** This hand's pressure curve (Pen lab), applied to the pen's own pressure after the stretch. */
    private val pressureCurve: PressureCurve = PressureCurve.LINEAR,
    dpPerPt: Float = 1f,
    /** The pen's Pressure setting, 0…1 ([penPressureGain]). */
    pressureSetting: Float = PEN_PRESSURE_DEFAULT,
) {
    private val d = dials.sanitized()
    private val gain = penPressureGain(pressureSetting)
    private val dpPerPt = dpPerPt.takeIf { it.isFinite() && it > 0f } ?: 1f
    private var last: Offset? = null
    private var lastTime = Long.MIN_VALUE
    private var pendingDist = 0f
    private var speed = 0f
    private var travelled = 0f
    private var dirX = 0f
    private var dirY = 0f
    private var scale = Float.NaN
    /** Whether a time step has measured the speed yet. */
    private var speedKnown = false
    /** The last pressure the pen's sensor gave (after the stretch and curve, before the Pressure setting); NaN before the first. */
    private var lastP01 = Float.NaN
    /** The width given for the last sample, which the next may leave only by [PenDials.widthSlope]. */
    private var lastOut = Float.NaN

    /** The ink density (0…1) of the sample [next] gave last; 1 for solid ink. */
    var density = 1f
        private set
    private var lean = Float.NaN

    /**
     * The width (a multiple of the pen width) of the sample at [p] (page points), [timeMs],
     * [pressure] (0…1 from the pen) and [tiltRad] (the pen's lean from upright; NaN when the pen
     * does not report it, as a finger never does).
     */
    fun next(p: Offset, timeMs: Long, pressure: Float, tiltRad: Float = Float.NaN): Float {
        val prev = last
        var dtMs = 0f
        var stepPt = 0f
        var restedStepMs = 0f
        if (prev != null) {
            val dx = p.x - prev.x
            val dy = p.y - prev.y
            val len = hypot(dx, dy)
            if (len.isFinite()) {
                stepPt = len
                travelled += len
                pendingDist += len
                // the stroke's direction over its last few samples
                dirX = dirX * 0.5f + dx
                dirY = dirY * 0.5f + dy
            }
            if (timeMs > lastTime) {
                // batched samples can share one time: their distance waits for the next time step
                dtMs = (timeMs - lastTime).toFloat()
                val instant = pendingDist * dpPerPt / (dtMs / 1000f)
                // the first step starts the measure where the pen is (no faster than the pen's
                // reference speed, one step being a rough measure), not at a standstill: a stroke
                // that began "still" began at its thickest and its slowest
                // how long the pen has rested: all of a step at a standstill, none of one at writing speed
                if (instant.isFinite()) restedStepMs = dtMs * (1f - instant / PEN_REST_SPEED_DP_PER_S).coerceIn(0f, 1f)
                restedMs += restedStepMs
                speed = if (!speedKnown) minOf(instant, d.speedRef) else speed + (instant - speed) * (1f - exp(-dtMs / SPEED_TAU_MS))
                speedKnown = true
                pendingDist = 0f
            }
        }
        if (prev == null || timeMs > lastTime) lastTime = timeMs
        last = p

        val made = source == PressureSource.Speed
        val felt = when {
            // Made from speed: the middle of the range at the reference speed, heavier when slower
            // and lighter when faster, levelling off smoothly instead of hitting an end (a finger
            // writes at 600…950 dp/s and pauses at every turn, 0.0.36 log: the old straight ramp
            // drew its thinnest line all along and its thickest at each pause).
            made -> if (!speedKnown) 0.5f else 0.5f + PEN_MADE_PRESSURE_SPAN * (1f - 2f * speed / (speed + d.speedRef))
            // a sample without a pressure (0, or not a number) keeps the last one: it used to
            // count as the hardest press
            pressure.isFinite() && pressure > 0f -> despike(pressureCurve.map(range.stretch(pressure)))
            lastP01.isFinite() -> lastP01
            else -> 0.5f
        }
        if (!made) lastP01 = felt
        // the pen's Pressure setting: every touch nearer to the middle one, or further from it
        val p01 = (0.5f + (felt - 0.5f) * gain).coerceIn(0f, 1f)
        val shaped = p01.pow(d.curve)
        var target = d.minScale + (d.maxScale - d.minScale) * shaped
        // made pressure already is the speed
        if (d.speedThin > 0f && !made) target *= 1f - d.speedThin * minOf(gain, 1f) * (speed / d.speedRef).coerceIn(0f, 1f)
        if (d.nib > 0f && (dirX != 0f || dirY != 0f)) {
            target *= nibWidth(atan2(dirY, dirX) - Math.toRadians(d.nibAngleDeg.toDouble()).toFloat(), d.nib)
        }
        // A leaned pencil lays its side on the paper: broader and lighter. The lean follows the
        // pen smoothly, as the width does.
        val leanNow = if (d.tilt > 0f && tiltRad.isFinite()) ((tiltRad - TILT_UPRIGHT_RAD) / TILT_SPAN_RAD).coerceIn(0f, 1f) else 0f
        lean = if (lean.isNaN() || d.dampingMs <= 0f) leanNow else lean + (leanNow - lean) * (1f - exp(-maxOf(dtMs, 2f) / maxOf(d.dampingMs, 20f)))
        target *= 1f + TILT_WIDEN * d.tilt * lean
        density = if (!d.grain) 1f else
            ((d.densityMin + (d.densityMax - d.densityMin) * shaped) * (1f - TILT_LIGHTEN * d.tilt * lean)).coerceIn(0.05f, 1f)
        scale = if (scale.isNaN() || d.dampingMs <= 0f) target else {
            // same-time samples still move a little, as if 2 ms apart
            val alpha = 1f - exp(-maxOf(dtMs, 2f) / d.dampingMs)
            scale + (target - scale) * alpha
        }
        untaperedScale = scale
        var out = scale
        // the start is pointed for a pen that moves off; one that rests there fills its dot (#661)
        if (d.taperStart > 0f) out *= taperFactor(maxOf(travelled / (d.taperStart * penWidth), restedMs / PEN_DOT_FILL_MS))
        // however the width came about, it leaves the last one only as far as the pen has moved
        if (lastOut.isFinite()) {
            val creepPt = PEN_STILL_CREEP_DP_PER_S * maxOf(dtMs, 0f) / 1000f / dpPerPt
            val slope = if (d.taperStart > 0f && travelled < d.taperStart * penWidth) maxOf(PEN_MAX_TAPER_SLOPE, d.widthSlope) else d.widthSlope
            // a resting pen's dot fills in [PEN_DOT_FILL_MS], which the creep alone would not let it
            val fill = if (d.taperStart > 0f && travelled < d.taperStart * penWidth) restedStepMs / PEN_DOT_FILL_MS else 0f
            val room = (slope * (stepPt + creepPt) / penWidthPt + fill) * d.ovalGrow
            out = out.coerceIn(lastOut - room, lastOut + room)
        }
        lastOut = out
        stats?.let {
            it.pressures.add(felt)
            if (!made) it.raw.add(pressure)
            it.speeds.add(speed)
            it.widths.add(out * penWidth * inkStyleWidthFactor(it.style))
            it.densities.add(density)
        }
        return out
    }

    /** The two pen pressures before this one, for [despike]; NaN before there are any. */
    private var felt1 = Float.NaN
    private var felt2 = Float.NaN

    /**
     * A pen sometimes reports one packet far lighter or harder than the ones around it (#892).
     * Taken as it came, that one packet pulls the width toward it for a damping time and leaves a
     * small bump or a pale nick in the line. The median of this pressure and the two before it
     * keeps any change that lasts two samples (about 4 ms on an S Pen) and drops one that does not.
     * It looks only back, so the line drawn under the pen stays the line saved. papercraft
     * (Alyx-Labs, MIT OR Apache-2.0) smooths pressure over a few pixels for the same reason, but
     * with samples still to come.
     */
    private fun despike(p: Float): Float {
        val a = felt2
        val b = felt1
        felt2 = b
        felt1 = p
        if (a.isNaN() || b.isNaN()) return p
        return maxOf(minOf(a, b), minOf(maxOf(a, b), p))
    }

    /** How long the pen has rested so far, in ms (see [PEN_REST_SPEED_DP_PER_S]). */
    private var restedMs = 0f

    /** Latest width before the start taper, for the live touch. */
    private var untaperedScale = Float.NaN

    /** Width shown for a stationary touch, before it becomes a moving stroke. */
    val tapScale: Float? get() = if (d.taperStart > 0f && untaperedScale.isFinite()) maxOf(lastOut, untaperedScale * PEN_DOT_MIN) else null

    /** Allow a held pen to respond to pressure while the initial width joins the raw stroke. */
    fun transitionRoom(distance: Float, dtMs: Long): Float {
        val creep = PEN_STILL_CREEP_DP_PER_S * dtMs.coerceAtLeast(0L) / 1000f / dpPerPt
        val slope = if (d.taperStart > 0f && travelled < d.taperStart * penWidthPt) maxOf(PEN_MAX_TAPER_SLOPE, d.widthSlope) else d.widthSlope
        return slope * (distance + creep) * d.ovalGrow / penWidthPt
    }

    /** The pen's width in points, never so small that a width could not be told from it. */
    private val penWidthPt = penWidth.takeIf { it.isFinite() && it > 0.01f } ?: 1f

    /**
     * The stroke is lifted: its end is drawn out to a point ([inkEndTaper]) over at most a third
     * of its length, and no more steeply than [PEN_MAX_TAPER_SLOPE] allows. A short mark keeps
     * the widths it was drawn with, including a stationary touch.
     *
     * Every stroke shorter than its start taper used to be given its untapered widths here. With
     * tapers counted in pen widths that was most of handwriting with a thick pen: the line swelled
     * to full width the moment the pen was lifted (#601).
     */
    fun finish(points: List<Offset>, scales: MutableList<Float>) {
        if (points.size != scales.size || points.isEmpty()) return
        if (travelled < penWidthPt) return
        if (d.taperEnd > 0f) inkEndTaper(points, scales, minOf(d.taperEnd * penWidthPt, travelled / 3f), PEN_MAX_TAPER_SLOPE * d.ovalGrow / penWidthPt)
    }

    /**
     * The end of the line as it is drawn while the pen is still down (#611): what [finish] would
     * make of it if the pen lifted now, so the line always ends in a point at the pen and the lift
     * changes nothing that can be seen. Drawn only; [scales] are not touched. The line then runs
     * on from its last point through [pending] (the last sample, when thinning has not made it a
     * point yet) to [tip] (the pen, which smoothing keeps a little ahead), as it will after the
     * lift. Only the last stretch is walked: the end taper's length, not the stroke.
     *
     * Null when there is nothing to change; untapered ends still preview pending points at their own widths.
     * Short marks keep their sampled widths on lift.
     */
    fun endPreview(points: List<Offset>, scales: List<Float>, pending: Triple<Offset, Float, Float>? = null, tip: Offset? = null): InkEndPreview? {
        if (points.isEmpty() || points.size != scales.size) return null
        if (!(d.taperEnd > 0f)) return levelEnd(points, scales, pending, tip)
        val extra = ArrayList<Offset>(2)
        val extraScales = ArrayList<Float>(2)
        var end = points.last()
        var endScale = scales.last()
        var beyond = 0f
        pending?.let {
            beyond += (it.first - end).getDistance()
            extra += it.first
            extraScales += it.second
            end = it.first
            endScale = it.second
        }
        var total = travelled
        if (tip != null && tip.x.isFinite() && tip.y.isFinite()) {
            val gap = (tip - end).getDistance()
            // as [InkSmoother.end]: the line is taken to the pen only when it stopped short of it
            if (gap > InkSmoother.END_SLOP_PT) {
                beyond += gap
                total += gap
                extra += tip
                extraScales += endScale
            }
        }
        if (!beyond.isFinite()) return null
        if (total < penWidthPt) return levelEnd(points, scales, pending, tip)
        val length = minOf(d.taperEnd * penWidthPt, total / 3f)
        // back from the end to the first point the taper leaves as it is
        var from = points.lastIndex
        var fromEnd = beyond
        while (from > 0 && fromEnd < length) {
            fromEnd += (points[from] - points[from - 1]).getDistance()
            from--
        }
        val stretch = points.subList(from, points.size) + extra
        val tapered = (scales.subList(from, scales.size) + extraScales).toMutableList()
        inkEndTaper(stretch, tapered, length, PEN_MAX_TAPER_SLOPE * d.ovalGrow / penWidthPt)
        return InkEndPreview(from, extra, tapered)
    }

    /**
     * A pen whose width follows the stroke's direction at once (#678, the calligraphy nib: a
     * [PenDials.widthSlope] above the others'): the last sample not yet a point of the line can have
     * a width the line's last point does not, so the end is drawn through it at its own width and on
     * to the pen at that width, and the lift ([liftScale]) gives the line no other.
     */
    private val turnsAtOnce: Boolean get() = d.widthSlope > PEN_MAX_WIDTH_SLOPE + 1e-6f

    private fun levelEnd(points: List<Offset>, scales: List<Float>, pending: Triple<Offset, Float, Float>?, tip: Offset?): InkEndPreview? {
        val extra = ArrayList<Offset>(2)
        val extraScales = ArrayList<Float>(2)
        var end = points.last()
        var endScale = scales.last()
        pending?.let {
            extra += it.first
            extraScales += it.second
            end = it.first
            endScale = it.second
        }
        // as [InkSmoother.end]: the line is taken to the pen only when it stopped short of it
        if (tip != null && tip.x.isFinite() && tip.y.isFinite() && (tip - end).getDistance() > InkSmoother.END_SLOP_PT) {
            extra += tip
            extraScales += endScale
        }
        return if (extra.isEmpty()) null else InkEndPreview(points.size, extra, extraScales)
    }

    /**
     * The width of the point the line is taken to when the pen lifts ([InkSmoother.end]): for a pen
     * that [turnsAtOnce], the width its last sample had, which the end was drawn with while the pen
     * was down; for the others, the sample's own ([next]).
     */
    fun liftScale(p: Offset, timeMs: Long, pressure: Float, tiltRad: Float = Float.NaN): Float =
        if ((turnsAtOnce || d.taperEnd <= 0f || travelled < penWidthPt) && lastOut.isFinite()) lastOut else next(p, timeMs, pressure, tiltRad)

    /** Whether this stroke shows the paper through a grain ([PenDials.grain]). */
    val grain: Boolean get() = d.grain

    /** How much this stroke's points are smoothed ([PenDials.smoothing]). */
    val smoothing: Float get() = d.smoothing

    /** The pen's speed on the glass now, dp/s (for tests). */
    val speedDpPerS: Float get() = speed

    companion object {
        /** How quickly the measured speed follows the pen. */
        const val SPEED_TAU_MS = 30f
        /**
         * A pen leaned less than this (about 55°) is held as for writing: the owner's S Pen
         * writes at 41°…50° from upright (0.0.33 log), which must not shade every stroke.
         */
        const val TILT_UPRIGHT_RAD = 0.96f
        /** …and this much more (about 25°, so 80°) as laid on its side. */
        const val TILT_SPAN_RAD = 0.44f
        /** A fully leaned pencil is up to 1 + this times as wide… */
        const val TILT_WIDEN = 2f
        /** …and this much lighter. */
        const val TILT_LIGHTEN = 0.4f
    }
}

/**
 * The width an elliptical nib draws moving at [angle] (radians from its long axis), as a fraction
 * of its long axis; [flat] is how much thinner it is across (0 = round). An ellipse with axes
 * `u`, `v` and semi-axes `a`, `b` swept along direction `d` covers `2·√(a²(u·n)² + b²(v·n)²)` across
 * the normal `n` (the support-point width, as VectorCraft's calligraphic brush, Apache-2.0, sweeps
 * its nib). So a stroke along the long axis is `1 - flat` wide, one across it full width, and the
 * width turns smoothly between, without the kink of a plain `|cos|`.
 */
internal fun nibWidth(angle: Float, flat: Float): Float {
    val b = 1f - flat.coerceIn(0f, 0.95f)
    val s = kotlin.math.sin(angle)
    val c = cos(angle)
    return kotlin.math.sqrt(s * s + b * b * c * c)
}

/** The width fraction at [t] (0 = the tip, 1 = full width) of a tapered end: a smooth ease out. */
internal fun taperFactor(t: Float): Float {
    if (!(t < 1f)) return 1f
    val x = t.coerceAtLeast(0f)
    val eased = 1f - (1f - x) * (1f - x)
    return PEN_TAPER_FLOOR + (1f - PEN_TAPER_FLOOR) * eased
}

/**
 * Draw the end of a finished stroke out to a point (#569): the widths within [lengthPt] of the
 * last point are scaled down smoothly to [PEN_TAPER_FLOOR], so nothing jumps where the taper starts.
 * The end narrows by at most [maxSlope] (scale per point of line; unbounded when not given): where
 * the taper is too short for the width it ends, the tip stays blunter rather than pinching in.
 */
internal fun inkEndTaper(points: List<Offset>, scales: MutableList<Float>, lengthPt: Float, maxSlope: Float = Float.POSITIVE_INFINITY) {
    if (!(lengthPt > 0f) || points.size < 2 || scales.size != points.size) return
    var fromEnd = 0f
    var first = points.lastIndex
    for (i in points.lastIndex downTo 0) {
        if (i < points.lastIndex) fromEnd += (points[i + 1] - points[i]).getDistance()
        if (fromEnd >= lengthPt) break
        scales[i] = scales[i] * taperFactor(fromEnd / lengthPt)
        first = i
    }
    if (!(maxSlope < Float.POSITIVE_INFINITY) || !(maxSlope > 0f)) return
    for (i in maxOf(first, 1)..points.lastIndex) {
        val step = (points[i] - points[i - 1]).getDistance()
        if (step.isFinite()) scales[i] = maxOf(scales[i], scales[i - 1] - maxSlope * step)
    }
}

/**
 * Takes the hand's tremor out of a stroke's points as they come (#569): a One Euro filter (Casiez,
 * Roussel and Vogel, CHI 2012), a low-pass filter whose cut-off rises with the pen's speed. A slow
 * pen, where a wobble shows, is smoothed hard; a fast one hardly at all, so the line does not trail
 * behind the pen. [amount] 0 passes the points through unchanged. Each point is final once given,
 * so the line drawn under the pen is the line saved; on lift the line is taken to the pen's last
 * point ([end]), as PhotoCraft's "catch-up on end" does.
 *
 * The speed is the pen's speed on the glass (dp per second; [dpPerPt] is how many dp one page point
 * takes on screen), because the tremor is the hand's: measured on the page, the same writing was
 * smoothed more, and trailed the pen further, the more the page was zoomed in. While the stroke is
 * drawn the gap between the smoothed line and the pen is filled by a tail to [tip], drawn only.
 */
internal class InkSmoother(amount: Float, dpPerPt: Float = 1f) {
    private val a = amount.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    private val dpPerPt = dpPerPt.takeIf { it.isFinite() && it > 0f } ?: 1f
    /** The cut-off when the pen is still: 30 Hz (barely smoothed) at a little, 2 Hz at the most. */
    private val minCutoffHz = 2f + 28f * (1f - a) * (1f - a)
    private var smoothed: Offset? = null
    private var raw: Offset? = null
    private var velocity = Offset.Zero
    private var lastTime = 0L

    /** Continue from a point already shown at the end of a touch. */
    fun resumeAt(point: Offset) { raw = point; smoothed = point; velocity = Offset.Zero }

    /** The smoothed point for the pen at [p] (page points) at [timeMs]. */
    fun next(p: Offset, timeMs: Long): Offset {
        val prev = smoothed
        // a broken sample keeps the line where it is
        if (!p.x.isFinite() || !p.y.isFinite()) return prev ?: p
        if (a <= 0f || prev == null) {
            raw = p
            smoothed = p
            lastTime = timeMs
            return p
        }
        raw = p
        // samples batched at one time count as 1 ms apart
        val dt = (timeMs - lastTime).coerceAtLeast(1L) / 1000f
        if (timeMs > lastTime) lastTime = timeMs
        // how fast the pen is leaving the line behind, on the glass
        velocity += ((p - prev) * dpPerPt / dt - velocity) * alpha(VELOCITY_CUTOFF_HZ, dt)
        val cutoff = minCutoffHz + BETA * velocity.getDistance()
        val out = prev + (p - prev) * alpha(cutoff, dt)
        smoothed = out
        return out
    }

    /** Where the pen is now (page points): the last point given, smoothed or not; null before the first. */
    val tip: Offset? get() = raw

    /** The pen's last point when the smoothed line stopped short of it, else null. */
    fun end(): Offset? {
        val r = raw ?: return null
        val s = smoothed ?: return null
        return r.takeIf { a > 0f && (r - s).getDistance() > END_SLOP_PT }
    }

    private fun alpha(cutoffHz: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoffHz)
        return 1f / (1f + tau / dt)
    }

    companion object {
        /**
         * How much the cut-off rises per dp/s of speed on the glass. 0.1 is what the first version
         * (0.06 per pt/s on the page) came to with a page at fit-width on a phone (0.6 dp a point).
         */
        const val BETA = 0.1f
        const val VELOCITY_CUTOFF_HZ = 1f
        const val END_SLOP_PT = 0.05f
    }
}

/**
 * How far apart on the glass (dp) the points of a freehand line are kept (#609). An S Pen gives
 * about 550 samples a second, 0.1 to 0.3 dp apart in handwriting, and every point costs a disc and
 * a quadrilateral to draw and about 250 bytes in the saved comment. At this spacing the sheet's
 * word keeps 4 points in 10 and its centre line moves by less than 0.1 dp.
 */
internal const val INK_POINT_SPACING_DP = 0.75f

/** How far (dp on the glass) a sample passed over may lie from the thinned line before it is kept after all: a corner. */
internal const val INK_POINT_CORNER_DP = 0.04f

/** The thinner for a freehand line written with a pen [penWidthPt] wide on a page shown at [dpPerPt]: a point is also kept when the width has changed by 0.1 dp. */
internal fun inkPointThinner(dpPerPt: Float, penWidthPt: Float, spacingDp: Float = INK_POINT_SPACING_DP): InkPointThinner {
    val onGlass = dpPerPt.takeIf { it.isFinite() && it > 0f } ?: 1f
    val width = penWidthPt.takeIf { it.isFinite() && it > 0.01f } ?: 1f
    return InkPointThinner(spacingDp / onGlass, INK_POINT_CORNER_DP / onGlass, 0.1f / onGlass / width)
}

/**
 * Thins a freehand line's points as it grows (#609): a sample becomes a point when it is at least
 * [spacingPt] from the last point kept, when leaving it out would cut a corner by more than
 * [cornerPt], or when the width has changed by `scaleStep` since the last point kept. The pen model still sees every sample (smoothing, speed and the width's slope are
 * worked out sample by sample); only what is stored and drawn is thinned. The last sample not kept
 * waits in [pending], so that on lift the line ends where the pen did.
 */
internal class InkPointThinner(spacingPt: Float, cornerPt: Float = 0f, scaleStep: Float = 0f) {
    private val spacing = spacingPt.takeIf { it.isFinite() && it > 0f } ?: 0f
    private val corner = cornerPt.takeIf { it.isFinite() && it > 0f } ?: Float.POSITIVE_INFINITY
    /** A sample whose width scale has left the last kept point's by this much is kept wherever it is (a pen pressed harder while hardly moving). */
    private val scaleStep = scaleStep.takeIf { it.isFinite() && it > 0f } ?: Float.POSITIVE_INFINITY
    private var last: Offset? = null
    private var lastScale = Float.NaN

    /** Continue thinning after an already recorded prefix without emitting it again. */
    fun seed(point: Offset, scale: Float) { last = point; lastScale = scale; pending = null }

    /** The newest sample when it was not kept: its point, width scale and ink density. */
    var pending: Triple<Offset, Float, Float>? = null
        private set

    /**
     * The sample at [p] with its width [scale] and ink [density]: [emit] is called for each point
     * the line gains (none, this sample, or the one before it when the line turned there).
     */
    fun add(p: Offset, scale: Float, density: Float, emit: (Offset, Float, Float) -> Unit) {
        val l = last
        if (l == null || !p.x.isFinite() || !p.y.isFinite()) {
            pending = null
            last = p.takeIf { it.x.isFinite() && it.y.isFinite() } ?: l
            lastScale = scale
            emit(p, scale, density)
            return
        }
        // the sample passed over last time would be cut off by a straight piece to this one: keep it
        pending?.let { w ->
            if (distanceToSegment(w.first, l, p) > corner) {
                emit(w.first, w.second, w.third)
                last = w.first
                lastScale = w.second
                pending = null
            }
        }
        if ((p - (last ?: l)).getDistance() >= spacing || kotlin.math.abs(scale - lastScale) >= scaleStep) {
            last = p
            lastScale = scale
            pending = null
            emit(p, scale, density)
        } else {
            pending = Triple(p, scale, density)
        }
    }

    /** The waiting sample, to add as the line's last point on lift; none is left waiting after. */
    fun flush(): Triple<Offset, Float, Float>? = pending.also {
        if (it != null) last = it.first
        pending = null
    }

    private fun distanceToSegment(p: Offset, a: Offset, b: Offset): Float {
        val ab = b - a
        val l2 = ab.x * ab.x + ab.y * ab.y
        val t = if (l2 <= 0f) 0f else (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / l2).coerceIn(0f, 1f)
        return (p - (a + ab * t)).getDistance()
    }
}

/** How far (dp on the glass) a lifted line may move when points it does not need are dropped (#894). */
internal const val INK_SIMPLIFY_DP = 0.03f

/** How much (dp on the glass) a lifted line's width may change when points it does not need are dropped (#894). */
internal const val INK_SIMPLIFY_WIDTH_DP = 0.03f

/** How much a pencil's ink density may change when points it does not need are dropped (#894). */
internal const val INK_SIMPLIFY_DENSITY = 0.02f

/**
 * Which points of a lifted line it needs (#894). Spacing (#609) leaves a point every 0.75 dp even
 * where the line runs straight at one width; this keeps only the points that change something.
 *
 * First a Ramer-Douglas-Peucker pass on shape, width and density together: a point is dropped when
 * the straight piece between the points kept around it passes within [posTol] of it, and the width
 * scale and ink density there (read along the line by distance) are within [scaleTol] and
 * [densityTol] of its own. The engine draws a smooth curve through the points it is given
 * (Catmull-Rom, `smooth_segments`), not straight pieces, and that curve swings wide round a corner
 * whose close neighbours were dropped. So, second, every dropped point is measured against that
 * curve through the kept ones, and the worst of each piece is kept again until all are within
 * [posTol] of it. The first and last points are always kept, as is any point that is not a number.
 *
 * papercraft (Alyx-Labs, MIT OR Apache-2.0) thins its committed strokes the same way with a
 * pressure tolerance (`simplify_committed_spine`).
 */
internal fun inkPointsNeeded(points: List<Offset>, scales: List<Float>, densities: List<Float>, posTol: Float, scaleTol: Float, densityTol: Float): BooleanArray {
    val n = points.size
    if (n <= 2 || scales.size != n || !(posTol > 0f) || !(scaleTol > 0f) || !(densityTol > 0f)) return BooleanArray(n) { true }
    val dens = densities.size == n
    // distance along the line, for reading a width between two kept points
    val along = FloatArray(n)
    for (i in 1 until n) along[i] = along[i - 1] + (points[i] - points[i - 1]).getDistance().let { if (it.isFinite()) it else 0f }
    val keep = BooleanArray(n)
    keep[0] = true
    keep[n - 1] = true
    for (i in 0 until n) if (!points[i].x.isFinite() || !points[i].y.isFinite() || !scales[i].isFinite()) keep[i] = true
    fun between(s: Int, e: Int, i: Int): Float {
        val span = along[e] - along[s]
        return if (span > 0f) ((along[i] - along[s]) / span).coerceIn(0f, 1f) else 0f
    }
    fun offValues(s: Int, e: Int, i: Int): Float {
        val u = between(s, e, i)
        val ws = kotlin.math.abs(scales[i] - (scales[s] + (scales[e] - scales[s]) * u)) / scaleTol
        val ds = if (dens) kotlin.math.abs(densities[i] - (densities[s] + (densities[e] - densities[s]) * u)) / densityTol else 0f
        return maxOf(ws, ds)
    }
    // 1: straight pieces
    val stack = ArrayDeque<Long>()
    var start = 0
    for (i in 1 until n) if (keep[i]) { stack.addLast(start.toLong() shl 32 or i.toLong()); start = i }
    while (stack.isNotEmpty()) {
        val span = stack.removeLast()
        val s = (span ushr 32).toInt()
        val e = (span and 0xffffffffL).toInt()
        if (e <= s + 1) continue
        val a = points[s]
        val ab = points[e] - a
        val l2 = ab.x * ab.x + ab.y * ab.y
        var worst = 1f
        var at = -1
        for (i in s + 1 until e) {
            val p = points[i]
            val t = if (l2 <= 0f) 0f else (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / l2).coerceIn(0f, 1f)
            val score = maxOf((p - (a + ab * t)).getDistance() / posTol, offValues(s, e, i))
            if (score > worst) { worst = score; at = i }
        }
        if (at > 0) {
            keep[at] = true
            stack.addLast(s.toLong() shl 32 or at.toLong())
            stack.addLast(at.toLong() shl 32 or e.toLong())
        }
    }
    // 2: the curve the engine draws through the kept points
    val samples = 24
    val curve = FloatArray((samples + 1) * 2)
    repeat(64) {
        val kept = (0 until n).filter { keep[it] }
        var added = false
        for (k in 0 until kept.size - 1) {
            val s = kept[k]
            val e = kept[k + 1]
            val p0 = points[kept[maxOf(k - 1, 0)]]
            val p1 = points[s]
            val p2 = points[e]
            val p3 = points[kept[minOf(k + 2, kept.size - 1)]]
            val c1 = if (kept.size < 3) p1 + (p2 - p1) / 3f else Offset(p1.x + (p2.x - p0.x) / 6f, p1.y + (p2.y - p0.y) / 6f)
            val c2 = if (kept.size < 3) p2 - (p2 - p1) / 3f else Offset(p2.x - (p3.x - p1.x) / 6f, p2.y - (p3.y - p1.y) / 6f)
            for (j in 0..samples) {
                val t = j / samples.toFloat()
                val u = 1f - t
                curve[j * 2] = u * u * u * p1.x + 3f * u * u * t * c1.x + 3f * u * t * t * c2.x + t * t * t * p2.x
                curve[j * 2 + 1] = u * u * u * p1.y + 3f * u * u * t * c1.y + 3f * u * t * t * c2.y + t * t * t * p2.y
            }
            var worst = 1f
            var at = -1
            for (i in s + 1 until e) {
                val off = distanceToPolyline(points[i], curve, samples) / posTol
                if (off > worst) { worst = off; at = i }
            }
            if (at > 0) { keep[at] = true; added = true; continue }
            // A piece with nothing dropped inside can still swing wide or fold back: the curve
            // leaves its ends along tangents set by the kept points beside it, and a long piece
            // next to a short one overshoots. Measured against the curve the engine draws through
            // every point, not the straight pieces between them.
            val before = engineCurve(points, s, e, 8)
            var bulge = 0f
            for (j in 0..samples) bulge = maxOf(bulge, distanceToPolyline(Offset(curve[j * 2], curve[j * 2 + 1]), before, 0, before.lastIndex))
            if (bulge > posTol) {
                // the long piece beside it gets a point about twice this piece's length away, so
                // the pieces grow by about double from here and a few points settle it
                val len = maxOf(along[e] - along[s], 1e-6f)
                val before0 = kept[maxOf(k - 1, 0)]
                if (s - before0 > 1) {
                    var i = s - 1
                    while (i - 1 > before0 && along[s] - along[i] < 2f * len) i--
                    keep[i] = true; added = true
                }
                val after0 = kept[minOf(k + 2, kept.size - 1)]
                if (after0 - e > 1) {
                    var i = e + 1
                    while (i + 1 < after0 && along[i] - along[e] < 2f * len) i++
                    keep[i] = true; added = true
                }
            }
        }
        if (!added) return keep
    }
    return keep
}

/** The engine's curve through all of [points] (`smooth_segments`), from index [from] to [to], [per] samples a piece. */
private fun engineCurve(points: List<Offset>, from: Int, to: Int, per: Int): List<Offset> {
    val out = ArrayList<Offset>((to - from) * per + 1)
    val n = points.size
    for (i in from until to) {
        val p1 = points[i]
        val p2 = points[i + 1]
        if (n < 3) { for (j in 0 until per) out += p1 + (p2 - p1) * (j / per.toFloat()); continue }
        val p0 = points[maxOf(i - 1, 0)]
        val p3 = points[minOf(i + 2, n - 1)]
        val c1 = Offset(p1.x + (p2.x - p0.x) / 6f, p1.y + (p2.y - p0.y) / 6f)
        val c2 = Offset(p2.x - (p3.x - p1.x) / 6f, p2.y - (p3.y - p1.y) / 6f)
        for (j in 0 until per) {
            val t = j / per.toFloat()
            val u = 1f - t
            out += Offset(
                u * u * u * p1.x + 3f * u * u * t * c1.x + 3f * u * t * t * c2.x + t * t * t * p2.x,
                u * u * u * p1.y + 3f * u * u * t * c1.y + 3f * u * t * t * c2.y + t * t * t * p2.y,
            )
        }
    }
    out += points[to]
    return out
}

/** How far [p] lies from the line through [points] from index [from] to [to]. */
private fun distanceToPolyline(p: Offset, points: List<Offset>, from: Int, to: Int): Float {
    var best = (p - points[from]).getDistance()
    for (j in from until to) {
        val a = points[j]
        val d = points[j + 1] - a
        val l2 = d.x * d.x + d.y * d.y
        val t = if (l2 <= 0f) 0f else (((p.x - a.x) * d.x + (p.y - a.y) * d.y) / l2).coerceIn(0f, 1f)
        best = minOf(best, (p - (a + d * t)).getDistance())
    }
    return best
}

/** How far [p] lies from the polyline through the first [segments] + 1 points of [xy] (`x0, y0, x1, y1, …`). */
private fun distanceToPolyline(p: Offset, xy: FloatArray, segments: Int): Float {
    var best = Float.POSITIVE_INFINITY
    for (j in 0 until segments) {
        val ax = xy[j * 2]; val ay = xy[j * 2 + 1]
        val dx = xy[j * 2 + 2] - ax; val dy = xy[j * 2 + 3] - ay
        val l2 = dx * dx + dy * dy
        val t = if (l2 <= 0f) 0f else (((p.x - ax) * dx + (p.y - ay) * dy) / l2).coerceIn(0f, 1f)
        best = minOf(best, hypot(p.x - (ax + dx * t), p.y - (ay + dy * t)))
    }
    return best
}

/**
 * The tail drawn after a growing stroke's last point, in screen pixels (#569): on to the pen
 * ([tip]) when smoothing keeps the line behind it, then on by [ahead] (how far the pen will have
 * moved a frame from now) when that is known. Empty when there is nothing to draw. Drawn only: the
 * next sample replaces it, so the ink reaches the pen without the saved line being any less smooth.
 */
internal fun inkTailPoints(last: Offset, tip: Offset?, ahead: Pair<Float, Float>?): List<Offset> {
    if (!last.x.isFinite() || !last.y.isFinite()) return emptyList()
    val out = ArrayList<Offset>(3)
    out += last
    val pen = tip?.takeIf { it.x.isFinite() && it.y.isFinite() } ?: last
    if (pen != last) out += pen
    if (ahead != null && ahead.first.isFinite() && ahead.second.isFinite() && (ahead.first != 0f || ahead.second != 0f)) {
        out += Offset(pen.x + ahead.first, pen.y + ahead.second)
    }
    return if (out.size < 2) emptyList() else out
}

/**
 * How the pen's pressure (0…1, after the stretch) turns into the pressure the pens use: a smooth
 * curve through (0, 0), three points at 0.25, 0.5 and 0.75 that the owner drags in the Pen lab
 * ([ys]), and (1, 1). A monotone cubic (Fritsch and Carlson, 1980), as PhotoCraft's response
 * curve (Apache-2.0), so a harder press never gives a thinner line and the curve never overshoots.
 */
internal class PressureCurve(ys: List<Float>) {
    /** The three dragged points, kept in 0…1 and rising. */
    val ys: List<Float>
    private val yk: FloatArray
    private val mk: FloatArray

    init {
        var lo = 0f
        val clean = List(3) { i ->
            val y = (ys.getOrNull(i)?.takeIf { it.isFinite() } ?: XS[i + 1]).coerceIn(0f, 1f).coerceAtLeast(lo)
            lo = y
            y
        }
        this.ys = clean
        yk = floatArrayOf(0f, clean[0], clean[1], clean[2], 1f)
        val n = XS.size
        val delta = FloatArray(n - 1) { (yk[it + 1] - yk[it]) / (XS[it + 1] - XS[it]) }
        mk = FloatArray(n) { k ->
            when (k) {
                0 -> delta[0]
                n - 1 -> delta[n - 2]
                else -> if (delta[k - 1] * delta[k] <= 0f) 0f else (delta[k - 1] + delta[k]) / 2f
            }
        }
        for (k in 0 until n - 1) {
            if (delta[k] == 0f) {
                mk[k] = 0f
                mk[k + 1] = 0f
                continue
            }
            val a = mk[k] / delta[k]
            val b = mk[k + 1] / delta[k]
            val h = a * a + b * b
            if (h > 9f) {
                val t = 3f / kotlin.math.sqrt(h)
                mk[k] = t * a * delta[k]
                mk[k + 1] = t * b * delta[k]
            }
        }
    }

    val linear: Boolean get() = ys.indices.all { kotlin.math.abs(ys[it] - XS[it + 1]) < 1e-4f }

    fun map(x: Float): Float {
        if (!x.isFinite()) return 1f
        val v = x.coerceIn(0f, 1f)
        val k = (v * 4f).toInt().coerceAtMost(3)
        val h = XS[k + 1] - XS[k]
        val t = (v - XS[k]) / h
        val t2 = t * t
        val t3 = t2 * t
        val y = (2 * t3 - 3 * t2 + 1) * yk[k] + (t3 - 2 * t2 + t) * h * mk[k] +
            (-2 * t3 + 3 * t2) * yk[k + 1] + (t3 - t2) * h * mk[k + 1]
        return y.coerceIn(0f, 1f)
    }

    override fun equals(other: Any?) = other is PressureCurve && other.ys == ys
    override fun hashCode() = ys.hashCode()

    companion object {
        val XS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        val LINEAR = PressureCurve(listOf(0.25f, 0.5f, 0.75f))
    }
}
