package io.github.artcraftandroid.pdfcraft.ui.scan

import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

/**
 * How one scan photo was taken (#294): written to the diagnostics log's `camera` line and into a
 * kept scan's page file (`capture`), so a page that comes out wrong can be traced to its capture.
 */
internal data class ScanCapture(
    /** `in_app`, `phone_app`, `import` or `shared` (#617). */
    val source: String,
    /** The still's size in tenths of a megapixel; 0 when not known (the phone's camera app, an import). */
    val megapixelsTenths: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    /** The exposure compensation index asked for, and the camera's step in thousandths of a stop. */
    val exposureIndex: Int = 0,
    val exposureStepMilli: Int = 0,
    /** Whether the torch was on. */
    val torch: Boolean = false,
    /** Whether the last focus before the shot reported the page in focus. */
    val focused: Boolean = false,
    /** The device's turn when the photo was taken, in degrees (0, 90, 180, 270). */
    val rotation: Int = 0,
    /** From the shutter press to the file written, in milliseconds. */
    val captureMs: Long = 0L,
    /** The live outline at the shutter (#295): whether it was on, showed a page, was steady, the advice shown, and the outline (8 shares of the upright frame). */
    val live: Boolean = false,
    val liveFound: Boolean = false,
    val liveStable: Boolean = false,
    val liveHint: String = "none",
    val previewQuad: FloatArray? = null,
    /** Auto-capture (#296): whether it was on, and whether it took this photo (not the shutter). */
    val autoOn: Boolean = false,
    val autoShot: Boolean = false,
    /** The photo's sharpness (#389), measured after the shot; -1 until measured or when it failed. Its "blurred" is unverified and only recorded. */
    val sharpness: Double = -1.0,
    val sharpnessBlurredUnverified: Boolean = false,
    val sharpnessMs: Long = 0L,
    /** Low-light merge (#297): the burst's facts, or null when one photo was taken. */
    val merge: ScanMergeFacts? = null,
    /**
     * The low-light merge setting when the photo was taken (#426): `auto`, `always` or `off`, and
     * whether the person chose it (false: the default, Off). Null for the phone's camera app and imports.
     */
    val mergeSetting: String? = null,
    val mergeChosen: Boolean = false,
    /**
     * The camera's mode (#457): `single`, `batch` or `book`; null for the phone's camera app and
     * imports. With the testing option "Camera modes and icon bar" off it is `batch` or `book`.
     */
    val mode: String? = null,
    /** The zoom the photo was taken at (#457), 1.0 for none. */
    val zoom: Double = 1.0,
    /** Whether the lines of thirds were over the viewfinder (#457). */
    val grid: Boolean = false,
    val fillPreview: Boolean? = null,
    val quickReview: Boolean? = null,
    /** How the scan began (#617): `camera`, `import`, `shared` or `shortcut` ([ScanStart]). */
    val started: String = ScanStart.Camera.id,
    /**
     * The advice the scene called for when the photo was asked for (#781); [liveHint] is the advice
     * on the screen, which follows it 400 ms late. An automatic photo whose two differ was taken on
     * advice that no longer held.
     */
    val liveWanted: String = "none",
    /** How the photo came about (#781): the focus before it, the capture's own time, the time since the photo before, and where auto-capture was. */
    val shot: ScanShotFacts = ScanShotFacts(),
) {
    /** The photo is a page the merge already straightened: its edges are not searched for again. */
    val straightened: Boolean get() = merge?.merged == true

    /** The facts as diagnostics fields: short lowercase words, booleans and numbers only. */
    fun diag(): Array<Pair<String, Any?>> = arrayOf(
        "source" to source, "mp10" to megapixelsTenths, "width" to width, "height" to height,
        "exposure_index" to exposureIndex, "exposure_step_milli" to exposureStepMilli, "torch" to torch,
        "focused" to focused, "rotation" to rotation, "capture_ms" to captureMs,
        "live" to live, "live_found" to liveFound, "live_stable" to liveStable, "live_hint" to liveHint,
        "auto_on" to autoOn, "auto_shot" to autoShot, "burst" to (merge != null), "merged" to straightened,
        "merge_setting" to (mergeSetting ?: "none"), "merge_chosen" to mergeChosen,
        "mode" to (mode ?: "none"), "zoom" to zoom, "grid" to grid, "started" to started,
        "fill_preview" to (fillPreview ?: "none"), "quick_review" to (quickReview ?: "none"),
        "live_wanted" to liveWanted, "focus_via" to shot.via, "focus_wait_ms" to shot.focusWaitMs, "shot_ms" to shot.shotMs,
        "since_shot_ms" to shot.sinceShotMs, "auto_phase" to shot.autoPhase, "signature_known" to shot.signatureKnown, "capture_guards" to shot.guards,
    )

    /** The facts as JSON, for a kept scan's page file. */
    fun json(): JSONObject = JSONObject()
        .put("source", source).put("mp10", megapixelsTenths).put("width", width).put("height", height)
        .put("exposure_index", exposureIndex).put("exposure_step_milli", exposureStepMilli).put("torch", torch)
        .put("focused", focused).put("rotation", rotation).put("capture_ms", captureMs)
        .put("live", live).put("live_found", liveFound).put("live_stable", liveStable).put("live_hint", liveHint)
        .put("auto_on", autoOn).put("auto_shot", autoShot)
        .put("sharpness", if (sharpness >= 0 && sharpness.isFinite()) Math.round(sharpness * 1000.0) / 1000.0 else JSONObject.NULL)
        .put("sharpness_blurred_unverified", sharpnessBlurredUnverified).put("sharpness_ms", sharpnessMs)
        .put("merge", merge?.json() ?: JSONObject.NULL)
        .put("merge_setting", mergeSetting ?: JSONObject.NULL).put("merge_chosen", mergeChosen)
        .put("mode", mode ?: JSONObject.NULL).put("zoom", zoom).put("grid", grid).put("started", started)
        .put("fill_preview", fillPreview ?: JSONObject.NULL).put("quick_review", quickReview ?: JSONObject.NULL)
        .put("live_wanted", liveWanted).put("focus_via", shot.via).put("focus_wait_ms", shot.focusWaitMs).put("shot_ms", shot.shotMs)
        .put("since_shot_ms", shot.sinceShotMs).put("auto_phase", shot.autoPhase).put("signature_known", shot.signatureKnown).put("capture_guards", shot.guards)
        // a merged page is already cropped by the detector and its photos were deleted (#426): not raw ground truth
        .put("photos_kept", !straightened)
        .put(
            "preview_quad",
            previewQuad?.takeIf { it.size == 8 }?.let { q -> org.json.JSONArray().also { a -> q.forEach { v -> a.put(if (v.isFinite()) Math.round(v * 100000.0) / 100000.0 else 0.0) } } } ?: JSONObject.NULL,
        )
}

/**
 * The captures of the photos in the scan in progress, by the photo's path. Kept in memory only: a
 * scan that Android restores after closing the app keeps its photos, and their page files then
 * say `"capture": null`.
 */
internal object ScanCaptures {
    private val byPath = ConcurrentHashMap<String, ScanCapture>()

    /** How the scan in progress began (#617): stamped on every capture put here. */
    @Volatile var startedFrom: ScanStart = ScanStart.Camera

    fun put(path: String, capture: ScanCapture) {
        byPath[path] = capture.copy(started = startedFrom.id)
        // a scan is a few dozen photos at most; this only stops a very long session from growing
        if (byPath.size > MAX) byPath.keys.firstOrNull()?.let(byPath::remove)
    }

    fun of(path: String): ScanCapture? = byPath[path]

    private const val MAX = 500
}
