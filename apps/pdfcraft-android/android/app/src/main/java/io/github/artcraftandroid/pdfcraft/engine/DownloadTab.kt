package io.github.artcraftandroid.pdfcraft.engine

import android.content.ContentResolver
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import java.io.Closeable
import java.io.IOException

/** Limit alias checks to individual public files received through Android's MediaStore. */
internal fun canMatchDownloadTab(uri: Uri, sender: String?): Boolean {
    if (sender == SenderKind.CHAT_OR_MAIL || uri.scheme != ContentResolver.SCHEME_CONTENT ||
        uri.authority != MediaStore.AUTHORITY || uri.query != null || uri.fragment != null
    ) return false
    val path = uri.pathSegments
    return path.size == 3 && (path[0] == "external" || path[0] == "external_primary") &&
        (path[1] == "file" || path[1] == "downloads") && (path[2].toLongOrNull() ?: 0L) > 0L
}

internal fun isDownloadsDocument(uri: Uri): Boolean =
    uri.scheme == ContentResolver.SCHEME_CONTENT && uri.authority == "com.android.providers.downloads.documents" &&
        uri.query == null && uri.fragment == null && uri.pathSegments.size == 2 &&
        uri.pathSegments[0] == "document" && uri.pathSegments[1].isNotEmpty()

/** Valid only for the two concurrently open files. Never persisted or used as a cache key. */
internal data class DownloadIdentity(val device: Long, val inode: Long, val size: Long)

internal fun downloadIdentity(
    regular: Boolean, device: Long, inode: Long, size: Long, offset: Long, declared: Long,
): DownloadIdentity? {
    if (!regular || device <= 0 || inode <= 0 || size <= 0 || offset != 0L) return null
    if (declared != AssetFileDescriptor.UNKNOWN_LENGTH && declared != size) return null
    return DownloadIdentity(device, inode, size)
}

internal fun AssetFileDescriptor.downloadIdentity(): DownloadIdentity? {
    val stat = Os.fstat(parcelFileDescriptor.fileDescriptor)
    return downloadIdentity(OsConstants.S_ISREG(stat.st_mode), stat.st_dev, stat.st_ino, stat.st_size, startOffset, declaredLength)
}

/**
 * Open the saved documents first. On Android 15, opening MediaStore first can give a
 * different device number for the same download. Never ignore a device mismatch.
 * All handles stay open together, so their inode numbers cannot be recycled.
 */
internal fun <T : Closeable> matchingDownloadTab(
    incoming: Uri,
    candidates: List<Uri>,
    open: (Uri) -> T?,
    identify: (T) -> DownloadIdentity?,
): Uri? {
    if (candidates.isEmpty() || candidates.size > 8) return null
    val handles = ArrayList<T>(candidates.size)
    try {
        val saved = candidates.map { uri ->
            val handle = open(uri) ?: return null
            handles.add(handle)
            uri to (identify(handle) ?: return null)
        }
        return open(incoming)?.use { handle ->
            val id = identify(handle) ?: return@use null
            saved.singleOrNull { it.second == id }?.first
        }
    } finally {
        for (handle in handles) {
            try {
                handle.close()
            } catch (_: IOException) {
                // Still close the other descriptors if a provider fails on close.
            }
        }
    }
}
