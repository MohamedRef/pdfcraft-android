package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.ui.ScanLab

/** Scanner testing's "Remove Shadows: a softer white where the page was lit" (#1114). */
internal object RemoveShadowsOption {
    @JvmStatic
    fun softWhite(context: Context): Boolean =
        ScanLab.decode(context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("scanLab", null)).shadowsSoftWhite

    /** Part of every rendered result's cache key (through [ProScanFinishOption.recipe]), so turning it over remakes the pages. */
    @JvmStatic
    fun recipe(context: Context): String = if (softWhite(context)) "" else "|shadows-soft-white-off"
}
