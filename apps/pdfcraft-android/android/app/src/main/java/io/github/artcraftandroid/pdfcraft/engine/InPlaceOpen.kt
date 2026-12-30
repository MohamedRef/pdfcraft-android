package io.github.artcraftandroid.pdfcraft.engine

import android.os.ParcelFileDescriptor
import java.io.File

/**
 * A PDF another app's provider lends, opened in place (#453): the engine maps the provider's
 * descriptor instead of a copy of the file in the app's storage. [file] is the working file the
 * engine saves to; it does not exist until the first save, and it is deleted when the document
 * closes with its changes written back.
 */
class LentSource(
    /** The provider's descriptor; the engine keeps its own copy, so this is closed after opening. */
    val descriptor: ParcelFileDescriptor,
    /** The file's size when it was opened. */
    val size: Long,
    /** The file's identity, to ask the engine whether it still maps it. */
    val dev: Long,
    val ino: Long,
    /** Where saves go (see the class). */
    val file: File,
)

/**
 * What an in-place document's saves have done to its original (#453). The engine maps the
 * original, so PdfCraft never shrinks or rewrites it while the document is open: an incremental
 * save is appended to it, and a save that rewrote the whole file is written over the original
 * once the document is closed and nothing maps it any more.
 */
class LentState(val dev: Long, val ino: Long, providerLength: Long) {
    /** How long the original is now: as opened, then after each revision appended to it. */
    var providerLength = providerLength
        internal set

    /** Every save since [providerLength] was written appended a revision to what it had. */
    var chainIntact = true
        internal set

    /** A save rewrote the file: it is written over the original once the document has closed. */
    var writeBackAtClose = false
        internal set

    /** Record a save's result: [incremental] as `doc_save` reported it. */
    fun saved(incremental: Boolean) {
        if (!incremental) chainIntact = false
    }

    /**
     * Save a copy goes on in the copy (#724): a save of this visit still waiting for the close
     * would write the working file, which by then holds the edits made for the copy too, over the
     * original as the document closes. The copy has every change, so the original is left as it was
     * opened. Returns whether a write-back was waiting.
     */
    fun dropWriteAtClose(): Boolean = writeBackAtClose.also { writeBackAtClose = false }

    /** The saved revision was appended to the original, which is now [length] bytes long. */
    fun appended(length: Long) {
        providerLength = length
        chainIntact = true
    }
}

/** Why [DocumentFiles.lend] copies a document in instead of opening it in place (the log's `reason`). */
internal object InPlaceReason {
    const val SETTING_OFF = "setting_off"
    const val NOT_CONTENT = "not_content"
    const val PENDING_WRITE_BACK = "pending_write_back"
    const val NO_DESCRIPTOR = "no_descriptor"
    const val ASSET_OFFSET = "asset_offset"
    const val NOT_REGULAR_FILE = "not_regular_file"
    const val EMPTY_OR_UNKNOWN_SIZE = "unknown_size"
    const val TOO_LARGE = "too_large"
    const val ENGINE_REFUSED = "engine_refused"
    /** Lent for one visit (a chat or mail app's "Open with" or Share): copied so Recent can reopen it (#476). */
    const val ONE_VISIT = "one_visit"
}

/** The largest file the engine opens (the same 512 MiB limit as a copied one). */
internal const val MAX_IN_PLACE_BYTES = 512L * 1024 * 1024

/** Whether a file is past what the engine opens, copied or not: by the [size] its provider reports, or by why it was not opened in place. */
internal fun tooLargeToOpen(size: Long?, inPlaceReason: String?): Boolean =
    inPlaceReason == InPlaceReason.TOO_LARGE || (size != null && size > MAX_IN_PLACE_BYTES)

/**
 * Why a document can't be opened in place, or null when it can (#453). [startOffset] and
 * [declaredLength] are the provider's asset bounds; [statSize] and [regular] its descriptor's.
 */
internal fun inPlaceRefusal(
    enabled: Boolean,
    content: Boolean,
    pendingWriteBack: Boolean,
    startOffset: Long,
    declaredLength: Long,
    statSize: Long,
    regular: Boolean,
    lasting: Boolean = true,
): String? = when {
    !enabled -> InPlaceReason.SETTING_OFF
    !content -> InPlaceReason.NOT_CONTENT
    // the owner's rule (#476): a file lent for one visit is copied, whatever its size
    !lasting -> InPlaceReason.ONE_VISIT
    // a failed write-back may have damaged the original: its recovery copy opens instead
    pendingWriteBack -> InPlaceReason.PENDING_WRITE_BACK
    !regular -> InPlaceReason.NOT_REGULAR_FILE
    statSize <= 0 -> InPlaceReason.EMPTY_OR_UNKNOWN_SIZE
    // a part of a larger file (an asset inside a package): the engine maps whole files only
    startOffset != 0L || (declaredLength >= 0 && declaredLength != statSize) -> InPlaceReason.ASSET_OFFSET
    statSize > MAX_IN_PLACE_BYTES -> InPlaceReason.TOO_LARGE
    else -> null
}

/**
 * Whether PdfCraft can reach a document again later without the app that lent it (#476): All
 * files access found its real file at [realPath] in shared storage that no other app owns, or,
 * when its real file is unknown, it took lasting access to it ([persistedRead]). The owner's
 * rule (#656): a file a chat or mail app received is copied whatever the grant, so the path
 * decides when it is known. A file under an app's `Android/media`, `Android/data` or
 * `Android/obb` folder, or a chat app's own top-level folder (`WhatsApp`, `Telegram`), counts as
 * lent for one visit: that app may delete it, so it is copied.
 */
internal fun lastingAccess(persistedRead: Boolean, realPath: String?): Boolean =
    if (realPath != null) !ownedByAnotherApp(realPath) else persistedRead

/** Whether [path] is inside an app's own folder of shared storage (`…/Android/media/<app>/…`, `…/WhatsApp/…`). */
internal fun ownedByAnotherApp(path: String): Boolean =
    APP_OWNED_FOLDER.containsMatchIn(path) || CHAT_APP_FOLDER.containsMatchIn(path)

/** What kind of app sent a document to PdfCraft (the log's `sender`), from its package name (#656). */
internal object SenderKind {
    const val NONE = "none"
    const val SELF = "self"
    const val CHAT_OR_MAIL = "chat_or_mail"
    const val OTHER = "other"
}

/**
 * The kind of app [senderPackage] is ([SenderKind]). [ownPackage] is PdfCraft's own. A chat or
 * mail app's file is copied (the owner's rule, #656); a file manager's opens in place.
 */
internal fun senderKind(senderPackage: String?, ownPackage: String): String {
    val pkg = senderPackage?.trim()?.lowercase().orEmpty()
    return when {
        pkg.isEmpty() -> SenderKind.NONE
        pkg == ownPackage.lowercase() -> SenderKind.SELF
        CHAT_OR_MAIL_PACKAGES.any { pkg == it || pkg.startsWith("$it.") } -> SenderKind.CHAT_OR_MAIL
        else -> SenderKind.OTHER
    }
}

/** Chat and mail apps whose received files PdfCraft copies (#656); a name also covers its `.x` variants. */
private val CHAT_OR_MAIL_PACKAGES = listOf(
    "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.plus", "org.thunderdog.challegram",
    "org.thoughtcrime.securesms", "com.facebook.orca", "com.facebook.mlite", "com.viber.voip", "com.discord",
    "com.slack", "com.microsoft.teams", "im.vector.app", "com.tencent.mm", "jp.naver.line.android",
    "com.imo.android.imoim", "com.google.android.apps.messaging", "com.samsung.android.messaging",
    "com.snapchat.android", "com.instagram.android", "com.google.android.gm", "com.microsoft.office.outlook",
    "com.samsung.android.email.provider", "com.yahoo.mobile.client.android.mail", "ch.protonmail.android",
    "me.proton.android.mail", "com.fsck.k9", "net.thunderbird.android", "eu.faircode.email", "com.android.email",
)

/** The file in a working folder that marks the copy of a file lent for one visit (#476). */
internal const val ONE_VISIT_MARK = ".one_visit"

/** Whether opening in place still keeps a working folder: a one-visit copy whose document is in Recent (#476). */
internal fun keepsOneVisitCopy(inRecent: Boolean, marked: Boolean): Boolean = inRecent && marked

/** How many files a chat or mail app sent stay in Recent with their copies (#881, the owner's choice). */
internal const val MAX_ONE_VISIT_IN_RECENT = 5

/**
 * Of the Recent entries of files a chat or mail app sent ([oneVisit]), those to remove with
 * their copies (#881): all but the [max] most recently opened. Starred ones and those in [keep]
 * (open in the viewer or a tab) are never removed, and starred ones don't count. Nor do those in
 * [edited], whose copy holds changes saved only in PdfCraft (Kept in PdfCraft): deleting it would
 * lose them (#974), so it stays until it is saved to Downloads or elsewhere.
 */
internal fun oneVisitToDrop(oneVisit: List<RecentFile>, keep: Set<String>, max: Int, edited: Set<String> = emptySet()): List<String> =
    oneVisit.filter { !it.starred && it.uri !in edited }.sortedByDescending { it.opened }.drop(max).map { it.uri }.filter { it !in keep }

private val APP_OWNED_FOLDER = Regex("""^/storage/[^/]+(/[0-9]+)?/Android/(media|data|obb)/""")

/** A chat app's own top-level folder in shared storage, kept by older installs (`/storage/emulated/0/WhatsApp/…`). */
private val CHAT_APP_FOLDER = Regex("""^/storage/[^/]+(/[0-9]+)?/(WhatsApp|WhatsApp Business|Telegram)/""", RegexOption.IGNORE_CASE)

/** How often an open in-place document asks whether another app cut its original short (#476). */
internal const val LENT_WATCH_MS = 1000L

/** How a save of an in-place document reaches its original (the log's `mode`). */
internal enum class InPlaceWriteBack { Append, Full, AtClose }

/**
 * How to write [workingLength] saved bytes back to an in-place original (#453): appended when
 * every save since the original was last written added a revision to it ([chainIntact]) and the
 * original still has the [providerLength] bytes it had then ([originalLength]); written over it
 * when the engine no longer maps it ([mapped] false); otherwise once the document has closed.
 */
internal fun inPlaceWriteBack(chainIntact: Boolean, providerLength: Long, originalLength: Long?, workingLength: Long, mapped: Boolean): InPlaceWriteBack = when {
    chainIntact && originalLength == providerLength && workingLength >= providerLength -> InPlaceWriteBack.Append
    !mapped -> InPlaceWriteBack.Full
    else -> InPlaceWriteBack.AtClose
}

/**
 * Where [DocumentFiles.appendWriteBack] compares a saved file with the original it extends (#453):
 * windows of [window] bytes at the start, the end and 14 evenly spaced places of [length] bytes.
 */
internal fun appendCheckOffsets(length: Long, window: Long): List<Long> {
    if (length <= 0) return emptyList()
    val last = (length - window).coerceAtLeast(0)
    return (0..15).map { i -> last * i / 15 }.distinct()
}

/** Why a document may or may not be written where it is ([DocumentFiles.writeAccess], #491). */
internal object WriteAccess {
    const val FILE_WRITABLE = "file_writable"
    const val FILE_NOT_WRITABLE = "file_not_writable"
    const val PROVIDER_READ_ONLY = "provider_read_only"
    const val WRITE_GRANT = "write_grant"
    const val WRITE_PROBE = "write_probe"
    /** Another app changed the original since it was opened: it isn't written over (#1319). */
    const val CHANGED_ELSEWHERE = "changed_elsewhere"
    const val READ_GRANT_ONLY = "read_grant_only"
    const val PROBE_FAILED = "probe_failed"
    /** Its real file is written directly, with All files access ([AllFilesAccess]). */
    const val ALL_FILES = "all_files"
    val WRITABLE = setOf(FILE_WRITABLE, WRITE_GRANT, WRITE_PROBE, ALL_FILES)

    /** A reason that All files access would overcome (not a write that was tried and failed). */
    fun allFilesHelps(reason: String?): Boolean = reason == PROVIDER_READ_ONLY || reason == READ_GRANT_ONLY || reason == PROBE_FAILED
}
