package io.github.artcraftandroid.pdfcraft.ui.scan

/** The launcher shortcuts' actions (#617), handled by MainActivity. */
internal object ScanShortcuts {
    const val ACTION_NEW_SCAN = "io.github.artcraftandroid.pdfcraft.action.NEW_SCAN"
    const val ACTION_SCAN_PHOTOS = "io.github.artcraftandroid.pdfcraft.action.SCAN_FROM_PHOTOS"
    const val ACTION_OPEN_FILE = "io.github.artcraftandroid.pdfcraft.action.OPEN_FILE"
}

private fun sharesPhotos(action: String?, type: String?): Boolean =
    (action == "android.intent.action.SEND" || action == "android.intent.action.SEND_MULTIPLE") &&
        type?.trim()?.startsWith("image/", ignoreCase = true) == true

/** Only for onCreate. A new intent is always a fresh request, even with the same pictures. */
internal fun replayingScanLaunch(restoring: Boolean, action: String?, type: String?): Boolean =
    restoring && when (action) {
        ScanShortcuts.ACTION_NEW_SCAN, ScanShortcuts.ACTION_SCAN_PHOTOS, ScanShortcuts.ACTION_OPEN_FILE -> true
        else -> sharesPhotos(action, type)
    }

/** At most this many shared pictures start one scan; more are left out and the person is told. */
internal const val SCAN_SHARED_MAX = 100

/**
 * The pictures another app shared to start a scan (#617), in the order shared: [streams] (the
 * `EXTRA_STREAM` items) first, then [clip] items not already among them. Null when the intent is
 * not a share of pictures ([action] is not SEND or SEND_MULTIPLE, or [type] is not `image/…`), so a
 * shared PDF still opens as a document. Generic so the rule is tested without Android's Uri.
 */
internal fun <T : Any> scanSharedImages(action: String?, type: String?, streams: List<T?>, clip: List<T?>): List<T>? {
    if (!sharesPhotos(action, type)) return null
    return (streams.filterNotNull() + clip.filterNotNull()).distinct()
}

