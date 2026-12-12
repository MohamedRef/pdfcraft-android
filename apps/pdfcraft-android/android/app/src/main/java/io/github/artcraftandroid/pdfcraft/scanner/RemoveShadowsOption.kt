package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import android.graphics.Bitmap
import io.github.artcraftandroid.pdfcraft.ui.ScanLab
import io.github.artcraftandroid.pdfcraft.ui.ScanTestStore
import java.io.File
import java.util.UUID
import org.json.JSONObject

/** Read both Remove Shadows settings together for a render. */
internal object RemoveShadowsOption {
    @JvmStatic
    fun apply(context: Context?, image: Bitmap, preview: Boolean) {
        val lab = if (context == null) ScanLab() else BookScanFacts.options(context)
        val reduced = ScanRust.applyRemoveShadows(image, lab.shadowsSoftWhite, lab.shadowsSpeckles)
        if (context == null || !shouldKeep(lab, preview, image.width, image.height)) return
        // A render has no original file attached. Save its decision only, without duplicating the bitmap.
        runCatching {
            val store = ScanTestStore(File(context.filesDir, "scan-tests"))
            val dir = store.newScan("shadows-${UUID.randomUUID()}") ?: return
            try {
                File(dir, "page-01.json").writeText(facts(lab, image.width, image.height, reduced).toString())
            } finally {
                store.finish(dir)
                store.trim(ScanTestStore.MAX_BYTES)
            }
        }
    }

    fun shouldKeep(lab: ScanLab, preview: Boolean, width: Int, height: Int): Boolean =
        lab.keep && lab.shadowsSpeckles && !preview && minOf(width, height) >= 600

    fun facts(lab: ScanLab, width: Int, height: Int, reduced: Long): JSONObject =
        JSONObject().put("operation", "remove_shadows").put("options", lab.json())
            .put("width", width).put("height", height)
            .put("shadows_speckles", lab.shadowsSpeckles).put("speckles_reduced", reduced)

    /** Part of every rendered result's cache key through [ProScanFinishOption.recipe]. */
    @JvmStatic
    fun recipe(context: Context): String = recipe(BookScanFacts.options(context))

    fun recipe(lab: ScanLab): String =
        (if (lab.shadowsSoftWhite) "" else "|shadows-soft-white-off") +
            (if (lab.shadowsSpeckles) "|shadows-speckles-v1" else "")
}
