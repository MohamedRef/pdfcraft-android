package io.github.artcraftandroid.pdfcraft.scanner

import android.content.Context
import io.github.artcraftandroid.pdfcraft.ui.viewer.STANDARD_STAMPS
import io.github.artcraftandroid.pdfcraft.ui.viewer.stampLabel

/** Markup's stamps (#860): the viewer's standard stamps as they read, and today's date. */
internal object MarkupStamps {
    @JvmStatic fun labels(): List<String> = STANDARD_STAMPS.map(::stampLabel)

    /** Today's date in the phone's own way of writing it. */
    @JvmStatic fun today(context: Context): String =
        java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, context.resources.configuration.locales[0]).format(java.util.Date())
}
