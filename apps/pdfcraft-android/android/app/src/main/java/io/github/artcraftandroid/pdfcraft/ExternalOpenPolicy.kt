package io.github.artcraftandroid.pdfcraft

import java.util.Locale

/** Plain Kotlin policy shared by the Activity router and local JVM tests (no Android mocks). */
internal data class IncomingPdfUri(
    val scheme: String?,
    val authority: String?,
    val path: String?,
    /** A `file:` path with `..` and links resolved, when it could be resolved. */
    val canonicalPath: String? = null,
)

/** Whether [path] is [root] itself or inside it (a prefix test that respects path separators). */
internal fun pathWithin(path: String, root: String): Boolean {
    val base = root.trimEnd('/')
    return base.isNotEmpty() && (path == base || path.startsWith("$base/"))
}

/**
 * Only a readable Android provider or local file is a possible external PDF source.
 * A malicious explicit intent must never turn into a remote URL or an arbitrary URI scheme.
 * The PDF engine, not the caller's MIME label, validates the content after copying.
 */
internal fun acceptableExternalPdfUri(action: String?, uri: IncomingPdfUri, privateRoots: List<String> = emptyList()): Boolean {
    if (action !in setOf(
            "android.intent.action.VIEW",
            "android.intent.action.SEND",
            "android.intent.action.SEND_MULTIPLE",
        )
    ) return false
    return when (uri.scheme?.lowercase(Locale.ROOT)) {
        "content" -> !uri.authority.isNullOrBlank()
        // Another app must never make PdfCraft open (and on save, overwrite) its own private
        // files: a file: path inside the app's storage is refused, after resolving `..` and links.
        "file" -> {
            val path = uri.path
            if (path.isNullOrBlank() || !path.startsWith("/")) return false
            // Unresolved, a path must not hide a climb out of a public folder.
            val resolved = uri.canonicalPath ?: path.takeUnless { "/.." in it || "/./" in it } ?: return false
            privateRoots.none { pathWithin(resolved, it) } && privateRoots.none { pathWithin(path, it) }
        }
        else -> false
    }
}

/**
 * Every valid URI, in order: broken or unsupported candidates must not hide later ClipData entries.
 * One named twice (the extras and ClipData repeat each other) counts once (#1326).
 */
internal fun externalPdfCandidates(action: String?, uris: List<IncomingPdfUri>, privateRoots: List<String> = emptyList()): List<Int> =
    uris.indices.filter { acceptableExternalPdfUri(action, uris[it], privateRoots) }.distinctBy { uris[it] }

/** Recreating an Activity must not repeat an open while its retained ViewModel is still active. */
internal fun shouldRouteInitialPdfIntent(
    savedInstanceStatePresent: Boolean,
    hasDocument: Boolean,
    opening: Boolean,
    awaitingPassword: Boolean,
): Boolean =
    !savedInstanceStatePresent || (!hasDocument && !opening && !awaitingPassword)

/** Reject stale provider recovery and preserve unresolved save/discard choices. */
internal fun canProceedWithPdfOpen(
    requestId: Long,
    latestRequestId: Long,
    awaitingSaveChoice: Boolean,
    resolvingSaveChoice: Boolean,
): Boolean = requestId == latestRequestId && !awaitingSaveChoice && !resolvingSaveChoice

/**
 * A second tap on a file that is still opening must not restart it (#439): a newer request
 * makes the running one stale, so its finished work would be thrown away and done again.
 * Only the same file, without a password, from inside the app counts as a repeat.
 */
internal fun isRepeatOpen(openingUri: String?, uri: String, fromOtherApp: Boolean, password: String?): Boolean =
    openingUri != null && openingUri == uri && !fromOtherApp && password == null

/** FDF, as Acrobat registers it. */
internal const val FDF_MIME = "application/vnd.fdf"

/** An incoming file of comments (XFDF or FDF) rather than a PDF to open. */
internal fun isCommentsType(type: String?): Boolean {
    val t = type?.substringBefore(';')?.trim()?.lowercase() ?: return false
    return t == io.github.artcraftandroid.pdfcraft.ui.XFDF_MIME || t == FDF_MIME
}
