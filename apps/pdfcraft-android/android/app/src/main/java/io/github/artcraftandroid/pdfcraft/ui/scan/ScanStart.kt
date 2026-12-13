package io.github.artcraftandroid.pdfcraft.ui.scan

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import java.security.MessageDigest

/** The launcher shortcuts' actions (#617), handled by MainActivity. */
internal object ScanShortcuts {
    const val ACTION_NEW_SCAN = "io.github.artcraftandroid.pdfcraft.action.NEW_SCAN"
    const val ACTION_SCAN_PHOTOS = "io.github.artcraftandroid.pdfcraft.action.SCAN_FROM_PHOTOS"
    const val ACTION_OPEN_FILE = "io.github.artcraftandroid.pdfcraft.action.OPEN_FILE"
}

private fun sharesPhotos(action: String?, type: String?): Boolean =
    (action == "android.intent.action.SEND" || action == "android.intent.action.SEND_MULTIPLE") &&
        type?.trim()?.startsWith("image/", ignoreCase = true) == true

/** Only the digest goes in the saved state. Stream and ClipData URIs can differ
 * between otherwise identical intents, and their order determines page order. */
internal class ScanLaunch(val action: String, val images: List<Uri>, intent: Intent) {
    val key: ByteArray = MessageDigest.getInstance("SHA-256").run {
        fun field(value: String?) {
            val bytes = value?.toByteArray()
            update((bytes?.size ?: -1).toString().toByteArray())
            update(0.toByte())
            if (bytes != null) update(bytes)
        }
        field(action)
        field(intent.type)
        field(intent.dataString)
        field(intent.identifier)
        images.forEach { field(it.toString()) }
        digest()
    }

    fun repeats(saved: ByteArray?): Boolean = saved != null && key.contentEquals(saved)
}

/** Use the same ordered image list for identifying the launch and starting the scan. */
internal fun scanLaunch(intent: Intent?): ScanLaunch? {
    val action = intent?.action ?: return null
    when (action) {
        ScanShortcuts.ACTION_NEW_SCAN, ScanShortcuts.ACTION_SCAN_PHOTOS, ScanShortcuts.ACTION_OPEN_FILE ->
            return ScanLaunch(action, emptyList(), intent)
    }
    if (!sharesPhotos(action, intent.type)) return null
    fun single() = runCatching { IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) }.getOrNull()?.let { listOf(it) }
    fun multiple() = runCatching { IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) }.getOrNull()
    // Some senders put a list on SEND or one URI on SEND_MULTIPLE.
    val streams = if (action == Intent.ACTION_SEND) single() ?: multiple() else multiple() ?: single()
    val clip = runCatching {
        intent.clipData?.let { data -> (0 until minOf(data.itemCount, 200)).map { data.getItemAt(it).uri } }
    }.getOrNull().orEmpty()
    val images = scanSharedImages(action, intent.type, streams.orEmpty(), clip) ?: return null
    return ScanLaunch(action, images, intent)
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

