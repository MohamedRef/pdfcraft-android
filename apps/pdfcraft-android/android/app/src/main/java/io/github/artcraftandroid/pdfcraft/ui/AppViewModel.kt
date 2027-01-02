package io.github.artcraftandroid.pdfcraft.ui

import io.github.artcraftandroid.pdfcraft.ui.scan.SCAN_SHARED_MAX
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewLayout
import io.github.artcraftandroid.pdfcraft.ui.viewer.recognizeText
import io.github.artcraftandroid.pdfcraft.ui.viewer.startCompare
import io.github.artcraftandroid.pdfcraft.ui.viewer.prepareGroupedText
import io.github.artcraftandroid.pdfcraft.ui.viewer.FillElement
import androidx.compose.ui.graphics.asImageBitmap
import io.github.artcraftandroid.pdfcraft.engine.toBitmap
import io.github.artcraftandroid.pdfcraft.engine.review
import io.github.artcraftandroid.pdfcraft.engine.UserBookmark
import io.github.artcraftandroid.pdfcraft.engine.UserBookmarks
import io.github.artcraftandroid.pdfcraft.ui.viewer.NotePrompt
import io.github.artcraftandroid.pdfcraft.ui.viewer.VoicePrompt
import io.github.artcraftandroid.pdfcraft.ui.viewer.ReplyPrompt
import io.github.artcraftandroid.pdfcraft.ui.viewer.StyledTool
import io.github.artcraftandroid.pdfcraft.ui.viewer.TextMarkup
import io.github.artcraftandroid.pdfcraft.ui.viewer.markupArgs
import io.github.artcraftandroid.pdfcraft.ui.viewer.PendingMarkupPreview
import io.github.artcraftandroid.pdfcraft.ui.viewer.TextPrompt
import io.github.artcraftandroid.pdfcraft.ui.viewer.ToolPrefs
import io.github.artcraftandroid.pdfcraft.ui.viewer.engineType
import io.github.artcraftandroid.pdfcraft.ui.viewer.hex
import android.content.ClipData
import android.content.Intent
import androidx.compose.runtime.snapshotFlow
import io.github.artcraftandroid.pdfcraft.ui.viewer.LinkFlash
import io.github.artcraftandroid.pdfcraft.ui.viewer.PagePoint
import io.github.artcraftandroid.pdfcraft.ui.viewer.ReadAloud
import io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerTool
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.artcraftandroid.pdfcraft.canProceedWithPdfOpen
import io.github.artcraftandroid.pdfcraft.PdfcraftApplication
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.plural
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.core.MobileException
import io.github.artcraftandroid.pdfcraft.engine.DocumentFiles
import io.github.artcraftandroid.pdfcraft.engine.cleanShareName
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.engine.Diagnostics
import io.github.artcraftandroid.pdfcraft.engine.EmbeddedBookmarkJson
import io.github.artcraftandroid.pdfcraft.engine.SafBoundedCopy
import io.github.artcraftandroid.pdfcraft.engine.withTemporaryBookmarkSource
import io.github.artcraftandroid.pdfcraft.engine.Engine
import io.github.artcraftandroid.pdfcraft.engine.RecentFile
import io.github.artcraftandroid.pdfcraft.engine.RecentFiles
import io.github.artcraftandroid.pdfcraft.engine.userMessage
import io.github.artcraftandroid.pdfcraft.ui.viewer.PageImages
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BatesExportResult(val name: String, val message: String, val uri: Uri?)

/** How the engine's `begin_open_lent` error starts when it can't use a provider's descriptor (#453). */
internal const val IN_PLACE_REFUSED = "the file could not be read in place"

/** A document waiting for its password before it opens. */
data class PasswordRequest(
    val uri: Uri,
    val file: File,
    /** The file was opened in place (#453): a retry opens the provider's descriptor again. */
    val inPlace: Boolean = false,
    val wrong: Boolean,
    val fromOtherApp: Boolean = false,
    val requestId: Long = 0L,
)

/** Script alerts waiting at once, at most. */
internal const val MAX_SCRIPT_ALERTS = 20

/** The saved-state key of the Add image photo being taken. */
private const val IMAGE_SHOT_STATE = "image_shot"

/**
 * The app's state: the engine, the open document, Home's lists, and the messages. [saved] keeps
 * what must outlive Android closing the app in the background (the scan in progress).
 */
class AppViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    internal val documentAwakePreferences = DocumentAwakePreferences(app)

    fun setDocumentAwake(doc: OpenDocument, enabled: Boolean) {
        doc.keepAwake = enabled
        documentAwakePreferences.set(doc.source?.toString(), enabled)
    }
    internal val application = app as PdfcraftApplication
    val files = DocumentFiles(app)
    val recents = RecentFiles(File(app.filesDir, "recent.json"))
    val notebooks = io.github.artcraftandroid.pdfcraft.engine.Notebooks(File(app.filesDir, "notebooks.json"))
    val notebookTemplates = io.github.artcraftandroid.pdfcraft.engine.NotebookTemplates(File(app.filesDir, "templates"))

    var engine by mutableStateOf<Engine?>(null)
        private set
    var engineProblem by mutableStateOf<String?>(null)
        private set

    /** The document in the viewer, if one is open (the tab in front, see [tabs]). */
    var document by mutableStateOf<OpenDocument?>(null)
        internal set

    /** Other documents open in tabs, and split view (#138 #139). */
    val tabs: TabsController by lazy { TabsController(this) }

    var recentList by mutableStateOf<List<RecentFile>>(emptyList())
        private set

    /** A password asked for a file being printed or compared, not opened. */
    internal var filePassword by mutableStateOf<FilePassword?>(null)

    var passwordRequest by mutableStateOf<PasswordRequest?>(null)
        private set

    /** A document is being opened (a spinner over Home). */
    var opening by mutableStateOf(false)
        private set

    /** The one message at the bottom of the screen and what may replace it (#618). */
    val messageBoard = MessageBoard(android.os.SystemClock::elapsedRealtime, ::logMessage)

    /** The message on screen, for the UI. */
    var message by mutableStateOf<MessageBoard.Shown?>(null)
        private set

    /** System pickers the editing tools ask the activity for (a picture, files, a folder, a place to save). */
    val requests = FileRequests()

    /** Avoid overlapping onPause, close, and manual saves to a single provider URI. */
    internal val saveMutex = Mutex()

    /** Cache a bounded fraction of the actual VM heap, including on large-heap devices. */
    internal val imageBudget = runtimeImageBudget(Runtime.getRuntime().maxMemory())

    init {
        messageBoard.onChange = { message = it }
        // temporary files a crash or a killed process left in the cache (#105)
        viewModelScope.launch(Dispatchers.IO) { sweepCache() }
        // posted, never run inside the constructor: with the engine already loaded, Main.immediate
        // would reach refreshRecents while controllers declared further down are still null (#462)
        viewModelScope.launch(Dispatchers.Main) {
            application.engine.await().onSuccess { engine = it }.onFailure { engineProblem = it.userMessage }
            refreshRecents()
            // versions saved just before the app was closed still go to the backup folder (#1323)
            backups.resumeWaiting()
            // the signers the reader trusts, before any signature is checked
            // (a document opened from another app meanwhile is checked again)
            engine?.let { eng ->
                if (withContext(Dispatchers.IO) { signing.trustedCerts.files().isNotEmpty() }) {
                    runCatching { signing.applyTrust(eng) }
                    document?.let { signing.loadSignatures(eng, it) }
                }
            }
        }
    }

    /** A routine message about the document in front (or the app), shown at once or not at all (#618). */
    fun tell(text: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
        val owner = document
        onMain { messageBoard.raise(text, MessageKind.Notice, actionLabel, action, owner = owner) }
    }

    /** Something failed or was refused: not hidden by a routine message before it could be read (#618). */
    fun fail(text: String) {
        val owner = document
        onMain { messageBoard.raise(text, MessageKind.Error, owner = owner) }
    }

    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** The board and the UI state are the main thread's: a message raised elsewhere is posted there. */
    private fun onMain(block: () -> Unit) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    /**
     * [text] names an edit just made to [doc], with an Undo button. The button undoes that edit
     * only: once [doc] changes again the message goes, so it never undoes a later one (#618). Nor
     * a stroke drawn since and not yet added, which Undo would take back first in Draw (#635).
     */
    fun tellUndoable(message: String, doc: OpenDocument) {
        val generation = doc.info.generation
        val label = text(R.string.common_undo)
        onMain {
            messageBoard.raise(
                message, MessageKind.Notice, label, { undo(doc) }, owner = doc,
                valid = { undoButtonValid(document === doc, doc.info.generation == generation, doc.localUndo?.ownSteps?.invoke() == true) },
            )
        }
    }

    private fun logMessage(line: MessageLog) {
        if (!Diag.enabled()) return
        when (line) {
            is MessageLog.Started -> Diag.event(DiagArea.App, "message_shown", "kind" to line.kind.diag)
            is MessageLog.Ended -> Diag.event(DiagArea.App, "message_ended", "kind" to line.kind.diag, "how" to line.how.diag, "ms" to line.ms, "updates" to line.updates)
            is MessageLog.Dropped -> Diag.event(DiagArea.App, "message_dropped", "kind" to line.kind.diag, "behind" to line.behind.diag)
            is MessageLog.Held -> Diag.event(DiagArea.App, "message_held", "kind" to line.kind.diag)
        }
    }

    /**
     * Recent, keeping at most [MAX_ONE_VISIT_IN_RECENT] files a chat or mail app sent (#881, the
     * owner's choice): the older ones leave Recent and their copies are deleted, so the app's
     * storage doesn't grow. Starred files, and those open ([keep]), stay; so does a copy holding
     * changes saved only in PdfCraft (Kept in PdfCraft, #974), which would otherwise be lost.
     */
    private fun trimOneVisitRecents(keep: Set<String>): List<RecentFile> {
        val all = recents.list()
        var edited = 0
        val drop = runCatching {
            val oneVisit = all.filter { files.isOneVisitCopy(Uri.parse(it.uri)) }
            val kept = oneVisit.mapNotNullTo(HashSet()) { r -> r.uri.takeIf { runCatching { files.hasPendingWriteBack(Uri.parse(it)) }.getOrDefault(true) } }
            edited = kept.size
            io.github.artcraftandroid.pdfcraft.engine.oneVisitToDrop(oneVisit, keep, io.github.artcraftandroid.pdfcraft.engine.MAX_ONE_VISIT_IN_RECENT, kept)
        }.getOrDefault(emptyList())
        if (drop.isEmpty()) return all
        val bytes = drop.sumOf { runCatching { files.discardOneVisitCopy(Uri.parse(it), force = true) }.getOrDefault(0L).coerceAtLeast(0L) }
        recents.remove(drop.toSet())
        Diag.event(DiagArea.Open, "one_visit_trimmed", "files" to drop.size, "bytes" to bytes, "edited_kept" to edited)
        return recents.list()
    }

    /** Recent was read since the app started: before that Home can't say there are no files (#1249). */
    var recentsLoaded by mutableStateOf(false)
        private set
    private var recentsRefresh = 0

    fun refreshRecents() {
        // of several under way only the newest is shown: an older one may still list a file since removed
        val turn = ++recentsRefresh
        viewModelScope.launch {
            // the first time, the names show at once; asking each file's provider can take a while (#1249)
            if (!recentsLoaded) {
                val names = withContext(Dispatchers.IO) { recents.list() }
                if (!recentsLoaded) {
                    recentList = names
                    recentsLoaded = true
                }
            }
            val open = document?.source?.toString()
            val started = android.os.SystemClock.elapsedRealtime()
            // documents open in other tabs keep their access and working copies (#138)
            val tabUris = tabs.sourcesToKeep()
            val hot = tabs.tabs.filter { it.doc != null }.mapTo(HashSet()) { it.key }
            val (list, places, unreachable) = withContext(Dispatchers.IO) {
                val list = trimOneVisitRecents(listOfNotNull(open).toSet() + tabUris).also { list ->
                    val uris = list.map { it.uri }
                    // access to documents that left Recent is given back (#108), before the copies
                    // are pruned, so a document whose grant goes keeps its copy
                    runCatching {
                        val chosen = study.library.load().items.mapTo(HashSet()) { it.uri }
                        list.filter { it.starred }.mapTo(chosen) { it.uri }
                        files.releaseUnusedAccess(uris + tabUris + chosen, open, keepFirst = chosen)
                    }
                    // copies of documents that left Recent go too (#42); opening in place keeps
                    // none but the copies of files lent for one visit still in Recent (#476), and
                    // clears those earlier versions kept (#453)
                    if (settings.openInPlace) {
                        runCatching { files.removeKeptCopies(listOfNotNull(open) + tabUris, uris) }.getOrNull()?.takeIf { it.first > 0 }?.let { (n, bytes) ->
                            Diag.event(DiagArea.Open, "stale_copies_removed", "folders" to n, "bytes" to bytes)
                        }
                    } else {
                        runCatching { files.pruneCopies(uris, open, tabUris) }
                    }
                }
                // each row's thumbnail source lists a folder and its location may ask the package
                // manager: worked out here, never while Home composes (#94)
                val places = list.associate { it.uri to (home.thumbPathFor(it.uri) to home.locationOf(it.uri)) }
                // entries that can no longer open, not listed beside a row of the same name (#712)
                val unreachable = runCatching { files.unreachable(list.map { it.uri }.filter { it != open && it !in hot }) }.getOrDefault(emptySet())
                Triple(list, places, unreachable)
            }
            if (turn != recentsRefresh) return@launch
            home.recentPlaces = places
            home.recentUnreachable = unreachable
            recentList = list
            // #94: the Home list's sources and locations, worked out off the main thread
            Diag.event(DiagArea.Home, "recents", "files" to list.size, "unreachable" to unreachable.size, "ms" to android.os.SystemClock.elapsedRealtime() - started)
        }
    }

    /** Opening is serial: multiple ACTION_VIEW deliveries must not share a working file or engine document. */
    internal val openMutex = Mutex()
    private var lastOpenRequest = 0L
    /** The file the latest open request is for, until that request finishes (#439). */
    private var openingUri: String? = null
    private var openStartedAt = 0L

    /** The latest open request's work. */
    private var openJob: kotlinx.coroutines.Job? = null

    /**
     * Open the files another app shared together, each in its own tab, one after the other (#1326).
     * At most [MAX_SHARED_OPEN]; one that asks for something (a password, a copy) stops the rest.
     * A message says how many opened when not all did. Not [fromOtherApp]: files dropped into this
     * window (#1392), whose closing stays in the app.
     */
    fun openShared(uris: List<Uri>, sender: String?, fromOtherApp: Boolean = true) {
        if (uris.size <= 1) {
            uris.firstOrNull()?.let { open(it, fromOtherApp = fromOtherApp, sender = sender) }
            return
        }
        viewModelScope.launch {
            var asked = 0
            for (uri in uris.take(MAX_SHARED_OPEN)) {
                if (passwordRequest != null || readOnlyPrompt != null || resolvingReadOnly) break
                open(uri, fromOtherApp = fromOtherApp, sender = sender)
                asked++
                // an open may hand over to another (the file is in a tab under another address)
                while (true) {
                    val job = openJob ?: break
                    job.join()
                    if (openJob === job) break
                }
            }
            Diag.event(DiagArea.Open, "shared_several", "files" to uris.size, "opened" to asked)
            if (asked < uris.size) tell(text(R.string.msg_shared_some_opened, asked, uris.size))
        }
    }

    /** Shared gate for initial, native and cached-copy open paths. */
    private fun isCurrentOpenRequest(requestId: Long): Boolean = canProceedWithPdfOpen(
        requestId, lastOpenRequest, readOnlyPrompt != null, resolvingReadOnly,
    )

    /** Fires when a document another app opened is closed: the activity finishes, back to that app. */
    val leave = Channel<Unit>(Channel.CONFLATED)

    /**
     * Open the PDF at [uri] (picked, shared, or from Recent), asking for its password if it has one.
     * [fromOtherApp]: another app opened it, so closing it goes back to that app rather than Home,
     * as the reference does (#47). [sender]: the kind of app that sent it
     * ([io.github.artcraftandroid.pdfcraft.engine.SenderKind]); a chat or mail app's file is
     * copied, never opened in place (#656).
     */
    fun open(uri: Uri, password: String? = null, fromOtherApp: Boolean = false, sender: String? = null) {
        // a file opened from another app comes to the front, not under Settings
        home.settingsOpen = false
        home.showLicences = false
        home.toolOpening(uri, fromOtherApp)
        // The same URI may already be open with unsaved edits. Never re-copy the provider
        // over its live Rust working file before those edits can be saved.
        if (document?.source == uri) {
            if (fromOtherApp) document?.fromOtherApp = true
            return
        }
        // already open in another tab (#138): bring that tab to the front instead
        tabs.tabs.firstOrNull { it.doc != null && it.doc?.source == uri }?.let { tab ->
            if (fromOtherApp) tab.doc?.fromOtherApp = true
            tabs.switchTo(tab) {
                // the tool this file was chosen for (#1248); one still preparing starts it when ready
                val d = document
                if (d != null && d === tab.doc && !d.info.preparing) home.startPendingTool(d)
            }
            return
        }
        // Never replace the document while its unsaved write-back choice is unresolved.
        // Otherwise a rapid second Open with could bypass Save a copy / Discard.
        if (readOnlyPrompt != null || resolvingReadOnly) return
        // the same file is already opening: let that open finish (#439)
        if (io.github.artcraftandroid.pdfcraft.isRepeatOpen(openingUri, uri.toString(), fromOtherApp, password)) return
        val requestId = ++lastOpenRequest
        openingUri = uri.toString()
        // Lock the entire copy/open/replace transaction. A newer external request may arrive
        // while the previous provider streams slowly; only the latest waiting one opens.
        openJob = viewModelScope.launch {
          try {
          openMutex.withLock {
            if (!isCurrentOpenRequest(requestId)) return@withLock
            val eng = engine ?: application.engine.await().getOrNull() ?: run { tell(engineProblem ?: text(R.string.msg_engine_not_started)); return@withLock }
            // An older request can become obsolete while waiting for the native engine.
            if (!isCurrentOpenRequest(requestId)) return@withLock
            if (fromOtherApp && password == null && io.github.artcraftandroid.pdfcraft.engine.canMatchDownloadTab(uri, sender)) {
                val keys = tabs.sources()
                val alias = withContext(Dispatchers.IO) {
                    try {
                        files.downloadTabFor(uri, keys)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A stale grant or inaccessible provider must not block the ordinary open.
                        null
                    }
                }
                if (!isCurrentOpenRequest(requestId)) return@withLock
                if (alias != null && alias.toString() in tabs.sources()) {
                    // The target is a Downloads document, so it cannot re-enter this MediaStore path.
                    open(alias, fromOtherApp = true, sender = sender)
                    return@withLock
                }
            }
            // one file has several addresses (#1320): two documents of it would save over each other
            if (password == null && sender != io.github.artcraftandroid.pdfcraft.engine.SenderKind.CHAT_OR_MAIL) {
                val keys = tabs.sources()
                val same = if (keys.isEmpty()) null else withContext(Dispatchers.IO) { runCatching { files.sameFileAmong(uri, keys) }.getOrNull() }
                if (!isCurrentOpenRequest(requestId)) return@withLock
                if (same != null && same.toString() in tabs.sources()) {
                    Diag.event(DiagArea.Open, "same_file_in_tab", "from" to files.providerKind(uri), "tab" to files.providerKind(same))
                    home.toolFileIs(uri, same)
                    study.pendingFileIs(uri, same)
                    // that address is in the tabs, so it can't come here again
                    open(same, fromOtherApp = fromOtherApp, sender = sender)
                    return@withLock
                }
            }
            openStartedAt = android.os.SystemClock.elapsedRealtime()
            settings.diagDoc = Diag.nextDocNumber()
            // a number per open, never the file's name (#105): the lines after it are about this file
            Diag.event(DiagArea.Open, "open_start", "doc" to settings.diagDoc, "scheme" to uri.scheme, "from_other_app" to fromOtherApp, "has_password" to (password != null), "sender" to (sender ?: "none"))
            // the owner's rule (#656): a file a chat or mail app sent is copied, and stays a copy from Recent
            if (sender == io.github.artcraftandroid.pdfcraft.engine.SenderKind.CHAT_OR_MAIL && uri.scheme == android.content.ContentResolver.SCHEME_CONTENT) {
                withContext(Dispatchers.IO) { files.markOneVisit(uri) }
            }
            opening = true
            var openStage = "provider_copy"
            try {
                val source = openSource(uri)
                // Providers may stream a cloud PDF for seconds. Do not replace a live viewer
                // with that obsolete result when the user has since opened another document.
                if (!isCurrentOpenRequest(requestId)) {
                    source.lent?.descriptor?.let { runCatching { it.close() } }
                    return@withLock
                }
                openStage = "native_open"
                openFile(eng, uri, source, password, fromOtherApp, requestId)
            } catch (e: java.io.FileNotFoundException) {
                io.github.artcraftandroid.pdfcraft.engine.OpenTiming.failure(openStage, e)
                // Moved or deleted since it was opened, or a link a file manager lent that a
                // restart ended (#50; its provider no longer finds it): PdfCraft's own copy opens
                // if it kept one, as below; otherwise it leaves Recent.
                val copy = withContext(Dispatchers.IO) { files.existingCopy(uri) }
                // A newer intent may arrive during a slow provider/cache fallback.
                // Do not resurrect an obsolete document or alter its Recent entry.
                if (!isCurrentOpenRequest(requestId)) return@withLock
                if (copy != null) {
                    openFile(eng, uri, OpenSource(copy), password, fromOtherApp, requestId)
                    ownCopyOpened()
                } else {
                    // a starred file stays, with its star and place: its card may be out, or its cloud offline (#1248)
                    withContext(Dispatchers.IO) {
                        val key = uri.toString()
                        if (recents.list().none { it.uri == key && it.starred }) recents.remove(setOf(key))
                    }
                    refreshRecents()
                    tell(text(R.string.msg_file_moved))
                }
            } catch (e: SecurityException) {
                io.github.artcraftandroid.pdfcraft.engine.OpenTiming.failure(openStage, e)
                // A file another app lent for one visit (Files, Downloads: "Open with"): Android
                // takes that access back later, so Recent can't read it again. PdfCraft's own copy
                // opens instead, read-only (changes are offered as a copy, as for any file it
                // can't write to); the original needs opening again from the app it's in.
                val copy = withContext(Dispatchers.IO) { files.existingCopy(uri) }
                // A newer intent may arrive during a slow provider/cache fallback.
                // Do not resurrect an obsolete document or alter its Recent entry.
                if (!isCurrentOpenRequest(requestId)) return@withLock
                if (copy != null) {
                    openFile(eng, uri, OpenSource(copy), password, fromOtherApp, requestId)
                    ownCopyOpened()
                } else {
                    fail(text(R.string.msg_file_access_lost))
                }
            } catch (e: Exception) {
                io.github.artcraftandroid.pdfcraft.engine.OpenTiming.failure(openStage, e)
                // An obsolete provider error must not interrupt the newer viewer.
                if (isCurrentOpenRequest(requestId)) fail(e.userMessage)
            } finally {
                backToOpenedOver(requestId)
                opening = false
            }
          }
          } finally {
              if (lastOpenRequest == requestId) {
                  openingUri = null
                  dropToolUnlessOpen(uri)
              }
          }
        }
    }

    /** [uri] didn't open, and no password is asked for: the tool it was chosen for goes too (#1248). */
    private fun dropToolUnlessOpen(uri: Uri) {
        if (document?.source != uri && passwordRequest == null) home.pendingTool = null
    }

    /** The document that was in front when the file now opening took its place; it waits in its tab. */
    private var openedOver: OpenDocument? = null

    /**
     * The file asked for by [requestId] did not open (it is damaged, or asks for its password): the
     * document the reader was in comes back instead of Home. A newer request that waits its turn
     * decides for itself. Runs under the open lock.
     */
    private fun backToOpenedOver(requestId: Long) {
        if (!isCurrentOpenRequest(requestId)) return
        val before = openedOver ?: return
        openedOver = null
        if (document != null) return
        val tab = tabs.tabs.firstOrNull { it.doc === before } ?: return
        tabs.front(tab, before)
        Diag.event(DiagArea.Open, "open_failed_back", "doc" to before.diagNumber, "password" to (passwordRequest != null))
    }

    /** The password dialog's answer: try again with [password], or give up (null). */
    fun answerPassword(password: String?) {
        val req = passwordRequest ?: return
        if (req.requestId != lastOpenRequest) {
            passwordRequest = null
            return
        }
        passwordRequest = null
        if (password == null) {
            home.pendingTool = null
            return
        }
        // OK with nothing typed: the field turns red, as a wrong password does
        if (password.isEmpty()) {
            passwordRequest = PasswordRequest(req.uri, req.file, req.inPlace, wrong = true, fromOtherApp = req.fromOtherApp, requestId = req.requestId)
            return
        }
        val eng = engine ?: return
        viewModelScope.launch {
            openMutex.withLock {
                // A newer external intent supersedes the old password dialog.
                if (passwordRequest != null || req.requestId != lastOpenRequest) return@withLock
                openStartedAt = android.os.SystemClock.elapsedRealtime()
                opening = true
                try {
                    val source = if (req.inPlace) openSource(req.uri) else OpenSource(req.file)
                    openFile(eng, req.uri, source, password, req.fromOtherApp, req.requestId)
                } catch (e: Exception) {
                    fail(e.userMessage)
                } finally {
                    backToOpenedOver(req.requestId)
                    opening = false
                    if (req.requestId == lastOpenRequest) dropToolUnlessOpen(req.uri)
                }
            }
        }
    }

    /**
     * What a document opens from (#453): the provider's file in place ([lent]), or a working
     * copy in the app's files ([file], which an in-place document only saves to).
     */
    class OpenSource(val file: File, val lent: io.github.artcraftandroid.pdfcraft.engine.LentSource? = null) {
        val size: Long get() = lent?.size ?: file.length()
    }

    /**
     * [uri] in place when its provider lends a file the engine can map, else copied in as before.
     * The diagnostics log says which, and why a copy was made (#453).
     */
    private suspend fun openSource(uri: Uri): OpenSource = withContext(Dispatchers.IO) {
        files.keepAccess(uri)
        val (lent, reason) = io.github.artcraftandroid.pdfcraft.engine.OpenTiming.measure("provider_open_in_place") {
            files.lend(uri, settings.openInPlace)
        }
        if (lent != null) {
            io.github.artcraftandroid.pdfcraft.engine.OpenTiming.milestone("source_in_place_ready", openStartedAt, bytes = lent.size)
            Diag.event(DiagArea.Open, "open_source", "doc" to settings.diagDoc, "mode" to "in_place", "bytes" to lent.size)
            return@withContext OpenSource(lent.file, lent)
        }
        // said before the whole file is copied in, not after
        if (io.github.artcraftandroid.pdfcraft.engine.tooLargeToOpen(files.size(uri), reason)) throw java.io.IOException(text(R.string.msg_file_too_large))
        val file = io.github.artcraftandroid.pdfcraft.engine.OpenTiming.measure("provider_and_working_copy") { files.workingCopy(uri) }
        // a chat or mail app's file: its copy stays while it is in Recent (#476), up to MAX_ONE_VISIT_IN_RECENT (#881)
        if (reason == io.github.artcraftandroid.pdfcraft.engine.InPlaceReason.ONE_VISIT) files.markOneVisit(uri)
        io.github.artcraftandroid.pdfcraft.engine.OpenTiming.milestone("working_copy_ready", openStartedAt, bytes = file.length())
        Diag.event(DiagArea.Open, "open_source", "doc" to settings.diagDoc, "mode" to "copy", "reason" to reason, "bytes" to file.length())
        OpenSource(file)
    }

    private suspend fun openFile(eng: Engine, uri: Uri, opened: OpenSource, password: String?, fromOtherApp: Boolean, requestId: Long) {
        try {
            openFileFrom(eng, uri, opened, password, fromOtherApp, requestId)
        } catch (e: InPlaceRefused) {
            opened.lent?.descriptor?.let { runCatching { it.close() } }
            Diag.event(DiagArea.Open, "open_source", "doc" to settings.diagDoc, "mode" to "copy", "reason" to io.github.artcraftandroid.pdfcraft.engine.InPlaceReason.ENGINE_REFUSED)
            val copy = io.github.artcraftandroid.pdfcraft.engine.OpenTiming.measure("provider_and_working_copy") { withContext(Dispatchers.IO) { files.workingCopy(uri) } }
            if (isCurrentOpenRequest(requestId)) openFileFrom(eng, uri, OpenSource(copy), password, fromOtherApp, requestId)
        } finally {
            // the engine keeps its own descriptor of an in-place file
            opened.lent?.descriptor?.let { runCatching { it.close() } }
        }
    }

    /**
     * PdfCraft's own copy opened because the original can't be reached. A chat or mail app's
     * file already shows the Save to Downloads notice (#881), so no second message; any other
     * file says so, with Save a copy.
     */
    private fun ownCopyOpened() {
        val doc = document ?: return
        if (doc.onlyInApp) return
        tell(text(R.string.msg_opened_own_copy), text(R.string.common_save_copy)) { document?.let { sharing.saveCopyAs(it) } }
    }

    /** The engine could not open a provider's file in place (#453); it is copied in instead. */
    private class InPlaceRefused(cause: Throwable) : Exception(cause)

    private suspend fun openFileFrom(eng: Engine, uri: Uri, opened: OpenSource, password: String?, fromOtherApp: Boolean, requestId: Long) {
        // Covers password retry and all provider fallback paths too.
        if (!isCurrentOpenRequest(requestId)) return
        val file = opened.file
        val lent = opened.lent
        try {
            document?.let { current ->
                // the document in front stays open in its tab, saved first (#138)
                tabs.stash(eng, current)
                openedOver = current
                io.github.artcraftandroid.pdfcraft.engine.OpenTiming.milestone("previous_document_closed", openStartedAt)
                document = null
            }
            val recent = withContext(Dispatchers.IO) { recents.list().firstOrNull { it.uri == uri.toString() } }
            val progressive = opened.size >= 16L * 1024L * 1024L && recent?.reading != true && home.pendingTool == null
            val info = io.github.artcraftandroid.pdfcraft.engine.OpenTiming.measure("native_open") {
                eng.command {
                    if (lent != null) {
                        // the provider's file itself (#453); saves go to the working file
                        val out = try {
                            beginOpenLent(lent.descriptor.fd, file.absolutePath, password, (recent?.lastPage ?: 0).coerceAtLeast(0).toUInt(), progressive, io.github.artcraftandroid.pdfcraft.engine.OpenTiming.enabled())
                        } catch (e: MobileException.Open) {
                            // the engine could not map or read the descriptor: copy it in instead
                            if (e.message.orEmpty().startsWith(IN_PLACE_REFUSED)) throw InPlaceRefused(e) else throw e
                        }
                        out.timings.forEach { io.github.artcraftandroid.pdfcraft.engine.OpenTiming.duration(it.stage, it.durationMs.toLong()) }
                        out.document
                    } else if (progressive) {
                        val opened = beginOpen(file.absolutePath, password, (recent?.lastPage ?: 0).coerceAtLeast(0).toUInt(), io.github.artcraftandroid.pdfcraft.engine.OpenTiming.enabled())
                        opened.timings.forEach { io.github.artcraftandroid.pdfcraft.engine.OpenTiming.duration(it.stage, it.durationMs.toLong()) }
                        opened.document
                    } else if (io.github.artcraftandroid.pdfcraft.engine.OpenTiming.enabled()) {
                        val opened = openWithTimings(file.absolutePath, password)
                        // These are completed nested/parallel stages, not a sequential timeline.
                        opened.timings.forEach {
                            io.github.artcraftandroid.pdfcraft.engine.OpenTiming.duration(it.stage, it.durationMs.toLong())
                        }
                        opened.document
                    } else {
                        open(file.absolutePath, password)
                    }
                }
            }
            if (!isCurrentOpenRequest(requestId)) {
                eng.command { close(info.id, true) }
                return
            }
            io.github.artcraftandroid.pdfcraft.engine.OpenTiming.milestone(if (info.preparing) "native_reading_ready" else "native_ready", openStartedAt, bytes = opened.size, pages = info.pages.size)
            Diagnostics.memory(if (info.preparing) "native_reading_ready" else "native_ready")
            // This counts editing-parser repairs only; renderer fallback work has its own trace.
            if (!info.preparing && io.github.artcraftandroid.pdfcraft.engine.OpenTiming.enabled()) {
                runCatching { eng.command { repairCount(info.id) } }.getOrNull()
                    ?.let { io.github.artcraftandroid.pdfcraft.engine.OpenTiming.count("native_repairs", it.toLong()) }
            }
            val images = PageImages(eng, info.id, viewModelScope, imageBudget, openedAt = openStartedAt, compact = settings.compactPreviews)
            val source = uri.takeIf { it.scheme == "content" || it.scheme == "file" }
            val doc = OpenDocument(info.id, info, source, file, images, password, eng, viewModelScope)
            doc.keepAwake = documentAwakePreferences.get(source?.toString())
            doc.fromOtherApp = fromOtherApp
            doc.diagNumber = settings.diagDoc
            doc.lent = lent?.let { io.github.artcraftandroid.pdfcraft.engine.LentState(it.dev, it.ino, it.size) }
            watchLent(doc)
            if (source != null) attachInkJournal(doc, source)
            val access = source?.let { withContext(Dispatchers.IO) { files.writeAccess(it) } }
            doc.writable = access == null || access in io.github.artcraftandroid.pdfcraft.engine.WriteAccess.WRITABLE
            if (!doc.writable) doc.readOnlyReason = access
            // a chat or mail app's file is in no folder of the phone: Save to Downloads is offered (#881)
            doc.onlyInApp = lent == null && source != null && withContext(Dispatchers.IO) { files.isOneVisitCopy(source) }
            // said once: Save to Downloads stays in the File menu (#1079)
            doc.onlyInAppNoticeSeenBefore = settings.onlyInAppNoticeSeen
            // why a document can or can't be saved where it is (#491)
            Diag.event(DiagArea.Open, "source_access", "doc" to doc.diagNumber, "access" to access, "writable" to doc.writable, "provider" to source?.let { files.providerKind(it) }, "from_other_app" to fromOtherApp, "only_in_app" to doc.onlyInApp, "only_in_app_notice_seen" to doc.onlyInAppNoticeSeenBefore)
            doc.notWrittenBack = source?.let { withContext(Dispatchers.IO) { files.hasPendingWriteBack(it) } } ?: false
            // what the original holds, so that a save sees another app's changes (#1319); with changes
            // still owed from an earlier visit, what it held when they were made
            if (source != null) withContext(Dispatchers.IO) {
                val now = files.originalPrint(source)
                doc.originalPrint = if (doc.notWrittenBack) files.owedOriginalPrint(source) else now
                if (doc.writable && io.github.artcraftandroid.pdfcraft.engine.originalChanged(doc.originalPrint, now)) {
                    doc.writable = false
                    doc.readOnlyReason = io.github.artcraftandroid.pdfcraft.engine.WriteAccess.CHANGED_ELSEWHERE
                }
            }
            io.github.artcraftandroid.pdfcraft.engine.OpenTiming.milestone("source_access_ready", openStartedAt)
            doc.controller.nightMode = settings.savedNightMode
            doc.controller.darkPaper = source?.let { withContext(Dispatchers.IO) { notebooks.get(it.toString()) } }
                .let { it is io.github.artcraftandroid.pdfcraft.engine.NotebookPage.Builtin && it.template.color == io.github.artcraftandroid.pdfcraft.engine.NotebookColor.Dark }
            // the layout this file was left in, else the one the file asks for, else the app's (#152)
            val remembered = ViewLayout.decode(recent?.layout)
            val fromFile = if (remembered == null && recent?.layout == null && !info.preparing) settings.fileLayout(eng, info.id) else null
            settings.applyLayout(doc, remembered ?: fromFile, if (remembered != null) "remembered" else "file")
            // the tablet's side panel as this file left it (#659); the first time, open where there are pages to list
            io.github.artcraftandroid.pdfcraft.ui.viewer.decodeContentsPanel(recent?.panel).let { kept ->
                val dock = settings.quickToolbar.dockEnabled(getApplication<android.app.Application>().resources.configuration.smallestScreenWidthDp)
                doc.controller.panelOpen = io.github.artcraftandroid.pdfcraft.ui.viewer.panelOpensWithDocument(kept, info.pages.size, dock)
                doc.controller.contentsTab = kept?.second
            }
            // a file left in Reading Mode reopens in it, unless it was opened for a tool
            doc.reader.flow = recent?.flowReading == true
            settings.readingMode = recent?.reading == true && home.pendingTool == null
            document = doc
            tabs.opened(doc, doc.title)
            // a file just opened with its password (#517): one line offers to remove the password
            if (!password.isNullOrEmpty() && home.pendingTool == null) tell(text(R.string.unlock_offer_text), text(R.string.unlock_offer)) { openUnlock(doc) }
            io.github.artcraftandroid.pdfcraft.engine.OpenTiming.milestone("viewer_model_ready", openStartedAt, pages = info.pages.size)
            if (!info.preparing) {
                viewModelScope.launch {
                    doc.images.awaitFirstCanvas()
                    if (doc.pageObjects == null) settings.notePages(doc)
                    if (document === doc) {
                        loadLinks(eng, doc)
                        if (doc.info.signed) signing.announceSignatures(doc)
                        home.startPendingTool(doc)
                    }
                }
            } else {
                completeReadingOpen(eng, doc, requestId, openStartedAt)
            }
            // a link from another PDF names the page to open on (#334)
            val linkPage = linkOpenPage?.takeIf { it.first == uri.toString() }?.second?.takeIf { it in 0 until info.pages.size }
            linkOpenPage = null
            val linkArea = linkOpenArea.takeIf { linkPage != null }
            linkOpenArea = null
            pendingPage = linkPage ?: recent?.lastPage?.takeIf { it in 0 until info.pages.size }
            // a back-link to an area (#379): scroll there and flash it once the pages are laid out
            if (linkPage != null && linkArea != null) viewModelScope.launch {
                doc.images.awaitFirstCanvas()
                if (document === doc) tabs.showArea(doc, linkPage, linkArea)
            }
            pendingSpot = recent?.takeIf { linkPage == null && pendingPage != null && it.lastX >= 0f && it.lastY >= 0f }?.let { Triple(it.lastX, it.lastY, it.lastZoom) }
            withContext(Dispatchers.IO) {
                recents.touch(RecentFile(uri.toString(), info.name, System.currentTimeMillis(), info.pages.size, opened.size, recent?.lastPage ?: 0))
            }
            refreshRecents()
        } catch (e: MobileException.NeedsPassword) {
            passwordRequest = PasswordRequest(uri, file, lent != null, wrong = false, fromOtherApp = fromOtherApp, requestId = requestId)
        } catch (e: MobileException.WrongPassword) {
            passwordRequest = PasswordRequest(uri, file, lent != null, wrong = true, fromOtherApp = fromOtherApp, requestId = requestId)
        } catch (e: MobileException) {
            fail(e.userMessage)
        }
    }

    /**
     * Finish away from the serial command dispatcher, after the first canvas submission. It goes
     * on while [doc] is open in any tab: leaving it for another tab, Home or another file must not
     * leave it in its reading stage for good. A document closed meanwhile is dropped.
     */
    private fun completeReadingOpen(eng: Engine, doc: OpenDocument, requestId: Long, startedAt: Long) {
        viewModelScope.launch {
            try {
                doc.images.awaitFirstCanvas()
                if (!isOpen(doc)) return@launch
                val complete = eng.completeOpen(doc.id)
                if (!isOpen(doc)) return@launch
                complete.timings.forEach { io.github.artcraftandroid.pdfcraft.engine.OpenTiming.duration(it.stage, it.durationMs.toLong()) }
                io.github.artcraftandroid.pdfcraft.engine.OpenTiming.milestone("native_ready", startedAt, pages = complete.document.pages.size)
                doc.update(complete.document)
                settings.notePages(doc)
                Diag.event(DiagArea.Open, "reading_open_completed", "doc" to doc.diagNumber, "front" to (document === doc), "newer_open" to !isCurrentOpenRequest(requestId))
                // links, fields and signatures load for the document in front only
                androidx.compose.runtime.snapshotFlow { document === doc || !isOpen(doc) }.first { it }
                if (document !== doc) return@launch
                loadLinks(eng, doc)
                io.github.artcraftandroid.pdfcraft.engine.OpenTiming.milestone("overlays_ready", startedAt, pages = doc.pageCount)
                Diagnostics.memory("overlays_ready")
                if (io.github.artcraftandroid.pdfcraft.engine.OpenTiming.enabled()) {
                    runCatching { eng.command { repairCount(doc.id) } }.getOrNull()?.let {
                        io.github.artcraftandroid.pdfcraft.engine.OpenTiming.count("native_repairs", it.toLong())
                    }
                }
                if (document !== doc) return@launch
                if (doc.info.signed) signing.announceSignatures(doc)
                // a tool chosen for a newer file is that file's, not this one's
                if (isCurrentOpenRequest(requestId)) home.startPendingTool(doc)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (doc.info.preparing) openMutex.withLock { preparationFailed(eng, doc, e) }
                else if (document === doc) fail(e.userMessage)
            }
        }
    }

    /** Whether [doc] is open: in front, or kept in another tab. */
    private fun isOpen(doc: OpenDocument): Boolean = document === doc || tabs.tabs.any { it.doc === doc }

    /** [doc] can't be prepared: it closes, and a tab behind the front one stays to open it again. */
    private suspend fun preparationFailed(eng: Engine, doc: OpenDocument, e: Exception) {
        if (!isOpen(doc)) return
        val front = document === doc
        Diag.event(DiagArea.Open, "reading_open_failed", "doc" to doc.diagNumber, "front" to front, "error" to e.javaClass.simpleName)
        if (front) {
            fail(e.userMessage)
            closeQuietly(eng, doc)
            document = null
            settings.readingMode = false
            tabs.closed(doc)
        } else {
            tabs.parkFailed(doc)
            closeQuietly(eng, doc)
        }
    }

    override fun onCleared() {
        noteTaking.stopLecture()
        noteTaking.closeLecturePlayback()
        (tabs.tabs.mapNotNull { it.doc } + listOfNotNull(document)).distinct().filter { it.info.preparing }.forEach { doc ->
            doc.closeSecond()
            runCatching { engine?.session?.close(doc.id, true) }
            doc.images.close()
        }
        super.onCleared()
    }

    /** The page to show once the viewer has laid the document out (reopening where the reader left off). */
    var pendingPage: Int?
        get() = document?.pendingPage
        set(value) { document?.pendingPage = value }

    /** With [pendingPage]: the spot (points) at the screen's top-left and the zoom it was left at. */
    var pendingSpot: Triple<Float, Float, Float>?
        get() = document?.pendingSpot
        set(value) { document?.pendingSpot = value }

    /** Intents for the activity to start (share, open a link): the view model has no activity. */
    val intents = Channel<Intent>(Channel.BUFFERED)

    /** Print jobs for the activity. */
    val prints = Channel<PrintJob>(Channel.BUFFERED)

    /** Remove stale temporary files from the cache (#105). */
    private fun sweepCache() {
        runCatching { io.github.artcraftandroid.pdfcraft.engine.CacheCleanup.sweep(getApplication<Application>().cacheDir) }
        // update APKs already installed or superseded (#109)
        runCatching {
            val app = getApplication<Application>()
            io.github.artcraftandroid.pdfcraft.ui.home.cleanUpdateFiles(app, io.github.artcraftandroid.pdfcraft.ui.home.installedVersionCode(app), keepSha256 = null)
        }
    }

    /** A document that couldn't be saved back to where it came from, waiting for Save a copy or Discard. */
    var readOnlyPrompt by mutableStateOf<OpenDocument?>(null)
        internal set

    /** Blocks new external opens while an unresolved Save a copy or Discard is in flight. */
    internal var resolvingReadOnly = false

    /**
     * Leave the viewer: changes are saved first, as the reference does (no prompt).
     * [offerReopen]: its tab was closed, so a message offers it back (#1421).
     */
    fun closeDocument(offerReopen: Boolean = false) {
        noteTaking.closeLecturePlayback()
        val doc = document ?: return
        // Close pressed again while this close is still saving: one save is enough (#440)
        if (closingDoc === doc) return
        editor.commitField(doc)
        study.pauseStudy()
        study.studyDoc = null
        val eng = engine ?: return
        if (doc.controller.tool != ViewerTool.None) leaveTool(doc)
        closingDoc = doc
        viewModelScope.launch {
          try {
            openMutex.withLock {
                if (document !== doc) return@withLock
                // Opening a second document and closing the first must not race native handles.
                if (!saveAndClose(eng, doc)) {
                    readOnlyPrompt = doc
                    return@withLock
                }
                document = null
                settings.readingMode = false
                // going back to the app that sent it leaves no screen to offer it on
                val offer = offerReopen && !TabPolicy.leavesAfterClose(doc.fromOtherApp, tabs.tabs.size - 1)
                val next = tabs.closed(doc, reopen = offer)
                refreshRecents()
                study.indexLibrary()
                withContext(Dispatchers.IO) { sweepCache() }
                afterClose(doc, next)
                if (offer) tabs.offerReopen()
            }
          } finally {
              if (closingDoc === doc) closingDoc = null
          }
        }
    }

    /**
     * Watch [doc]'s original while it is open in place (#476). Another app that cuts it short
     * would have crashed the app; the engine now reads the lost pages as zeros and says so.
     */
    private fun watchLent(doc: OpenDocument) {
        val lent = doc.lent ?: return
        viewModelScope.launch {
            while (document === doc || tabs.tabs.any { it.doc === doc }) {
                kotlinx.coroutines.delay(io.github.artcraftandroid.pdfcraft.engine.LENT_WATCH_MS)
                val changed = runCatching { io.github.artcraftandroid.pdfcraft.core.lentFileChanged(lent.dev.toULong(), lent.ino.toULong()) }.getOrDefault(false)
                if (changed) {
                    lentChanged(doc)
                    return@launch
                }
            }
        }
    }

    /** [doc]'s original was cut short by another app (#476): stop saving it, and offer to open it again. */
    internal fun lentChanged(doc: OpenDocument) {
        if (doc.lentChanged) return
        doc.lentChanged = true
        // the other app's file is not written over at close either
        doc.lent?.writeBackAtClose = false
        Diag.event(DiagArea.Open, "lent_file_changed", "doc" to doc.diagNumber, "front" to (document === doc), "dirty" to doc.info.dirty)
        if (document === doc) tell(text(R.string.lent_file_changed), text(R.string.lent_file_open_again)) { openChangedAgain(doc) }
    }

    /**
     * Why the open [doc] can't be renamed where it is, or null when it can (#912): a file only in
     * PdfCraft (sent from a chat or mail app, #881), one the app may only read, or one another
     * app cut short (#476).
     */
    internal fun renameBlocked(doc: OpenDocument): Int? = when {
        doc.source == null -> R.string.rename_open_no_file
        doc.onlyInApp -> R.string.rename_open_only_in_app
        !doc.writable -> R.string.rename_open_read_only
        doc.lentChanged -> R.string.msg_rename_not_here
        else -> null
    }

    /**
     * Rename the open [doc]'s file to [newName] (#912), as the top bar's name, the ⋮ sheet and
     * File details do: its changes are saved and it closes, the file is renamed with Home's
     * rename ([HomeController.renameSource]), and it opens again where it was. A rename that
     * fails opens the original again and says why.
     */
    fun renameOpen(doc: OpenDocument, newName: String) {
        val eng = engine ?: return
        val src = doc.source ?: return
        renameBlocked(doc)?.let { tell(text(it)); return }
        val name = DocumentFiles.safeName(newName.trim())
        if (name == doc.name) return
        if (doc.controller.tool != ViewerTool.None) leaveTool(doc)
        viewModelScope.launch {
            var closed = false
            openMutex.withLock {
                if (document !== doc || readOnlyPrompt != null || resolvingReadOnly) return@withLock
                noteTaking.closeLecturePlayback()
                study.pauseStudy()
                study.studyDoc = null
                // the time read so far is written under the old name before the record moves to the new one
                study.studySaved()
                // the changes reach the file first: a rename never leaves them behind
                if (!saveAndClose(eng, doc)) {
                    fail(text(R.string.rename_open_save_first))
                    return@withLock
                }
                document = null
                tabs.closed(doc)
                closed = true
            }
            if (!closed) return@launch
            val result = runCatching { home.renameSource(src, doc.name, name) }
            Diag.event(DiagArea.Viewer, "rename_open", "doc" to doc.diagNumber, "renamed" to result.isSuccess)
            refreshRecents()
            open(result.getOrDefault(src), doc.password, doc.fromOtherApp)
            result.onSuccess { tell(text(R.string.msg_renamed, name)) }.onFailure { fail(it.userMessage) }
        }
    }

    /** Close [doc] without saving and open its original again, as it is now (#476). */
    private fun openChangedAgain(doc: OpenDocument) {
        val eng = engine ?: return
        val src = doc.source ?: return
        viewModelScope.launch {
            openMutex.withLock {
                if (document !== doc) return@withLock
                closeQuietly(eng, doc)
                document = null
                tabs.closed(doc)
                refreshRecents()
            }
            open(src, doc.password, doc.fromOtherApp)
        }
    }

    /** The document whose Close is saving now; a repeated Close waits for it (#440). */
    private var closingDoc: OpenDocument? = null

    /** Resolve an unsaved write-back prompt without racing an incoming Open with. */
    fun answerReadOnly(saveCopy: Boolean?) {
        val doc = readOnlyPrompt ?: return
        val answer = when (saveCopy) { true -> "save_copy"; false -> "discard"; null -> "keep_editing" }
        Diag.event(DiagArea.Save, "read_only_answer", "doc" to doc.diagNumber, "answer" to answer, "from_other_app" to doc.fromOtherApp, "tabs" to tabs.tabs.size)
        if (saveCopy == null) {
            readOnlyPrompt = null
            return
        }
        val eng = engine ?: return
        readOnlyPrompt = null
        resolvingReadOnly = true
        if (saveCopy) {
            val closeAfter = {
                // The saved copy finished. Close only after excluding concurrent opens.
                viewModelScope.launch {
                    try {
                        openMutex.withLock {
                            if (document !== doc) return@withLock
                            closeQuietly(eng, doc)
                            forgetOneVisitCopy(doc)
                            document = null
                            val next = tabs.closed(doc)
                            refreshRecents()
                            afterClose(doc, next)
                        }
                    } finally {
                        resolvingReadOnly = false
                    }
                }
                Unit
            }
            // a chat or mail app's file goes to Downloads, then PdfCraft's copy goes (#881)
            if (doc.onlyInApp) sharing.saveToDownloads(doc, then = closeAfter) else sharing.saveCopyAs(doc, then = closeAfter)
        } else {
            viewModelScope.launch {
                try {
                    openMutex.withLock {
                        if (document !== doc) return@withLock
                        // Explicit Discard, never automatic cleanup: preserve file recovery
                        // until the user confirms and the native document has closed.
                        closeQuietly(eng, doc, discarded = true)
                        // a chat or mail app's file: its copy and Recent entry go as it closes (#881)
                        if (forgetOneVisitCopy(doc)) Unit else doc.source?.let { src ->
                            val discarded = withContext(Dispatchers.IO) {
                                runCatching { files.discardWorkingCopy(src) }
                                    .onFailure { fail(it.userMessage) }
                                    .getOrDefault(false)
                            }
                            // The original may be truncated: the edited copy stays for the next open.
                            if (!discarded) tell(text(R.string.discard_kept_recovery))
                        }
                        document = null
                        val next = tabs.closed(doc)
                        refreshRecents()
                        afterClose(doc, next)
                    }
                } finally {
                    resolvingReadOnly = false
                }
            }
        }
    }

    /**
     * After [doc], in front, closed and its tab went: a document another app opened goes back to
     * that app only when it was the last document open (#662); otherwise the next tab comes to
     * the front, as after any other close.
     */
    private fun afterClose(doc: OpenDocument, next: DocTab?) {
        val left = tabs.tabs.size
        if (doc.fromOtherApp) Diag.event(DiagArea.Viewer, "leave", "doc" to doc.diagNumber, "tabs" to left, "finish" to TabPolicy.leavesAfterClose(true, left))
        if (TabPolicy.leavesAfterClose(doc.fromOtherApp, left)) leave.trySend(Unit) else showTab(next)
    }

    /** After the document in front closed: the next tab comes to the front (a parked one opens again). */
    private fun showTab(next: DocTab?) {
        next ?: return
        val d = next.doc
        if (d != null) tabs.front(next, d) else open(Uri.parse(next.key))
    }

    /** [reading] and [pending] are the front document's unless a background tab is closed (#138). */
    internal suspend fun saveAndClose(eng: Engine, doc: OpenDocument, reading: Boolean = settings.readingMode, pending: Int? = pendingPage): Boolean {
        val spot = readingSpot(doc, reading, pending)
        withContext(Dispatchers.IO) { rememberSpot(spot) }
        if (!save(doc, quiet = true, trigger = "close")) return false
        // Recent shows the size the file has now, not the size it had when opened
        withContext(Dispatchers.IO) {
            doc.source?.let { src -> files.size(src)?.let { size -> recents.update(src.toString()) { it.copy(size = size) } } }
        }
        closeQuietly(eng, doc)
        return true
    }

    /**
     * A file a chat or mail app sent that was saved to Downloads, or whose changes were discarded,
     * as it closes (#881): its copy is deleted and it leaves Recent (the Downloads file is listed
     * instead). Returns whether [doc] was such a file.
     */
    internal suspend fun forgetOneVisitCopy(doc: OpenDocument): Boolean {
        val src = doc.source ?: return false
        if (!doc.onlyInApp) return false
        val bytes = withContext(Dispatchers.IO) {
            val removed = runCatching { files.discardOneVisitCopy(src, force = !doc.writable) }.getOrDefault(-1L)
            recents.remove(setOf(src.toString()))
            removed
        }
        Diag.event(DiagArea.Save, "one_visit_forgotten", "doc" to doc.diagNumber, "bytes" to bytes)
        return true
    }

    internal suspend fun closeQuietly(eng: Engine, doc: OpenDocument, discarded: Boolean = false) {
        closeInkJournal(doc, discarded)
        if (discarded) settings.pagesDiscarded(doc)
        doc.closeSecond()
        runCatching { eng.command { close(doc.id, true) } }
        doc.images.close()
        doc.search.clear()
        if (doc.lent != null) {
            // nothing of an in-place document stays in the app's files (#453)
            finishInPlace(eng, doc)
            return
        }
        // the working copy isn't kept when the original can be read again (#42)
        doc.source?.let { src -> withContext(Dispatchers.IO) { runCatching { files.dropCopyIfReachable(src) } } }
    }

    /**
     * Back in the app, perhaps from the system's All files access page (#491): a document that
     * opened read-only because the app that lent it allowed reading only is saved to its
     * original from now on, when the person granted that access meanwhile.
     */
    fun recheckWriteAccess() {
        val granted = io.github.artcraftandroid.pdfcraft.engine.AllFilesAccess.granted()
        if (settings.allFilesAccess != granted) {
            settings.allFilesAccess = granted
            Diag.event(DiagArea.App, "all_files_access", "granted" to granted)
        }
        val doc = document ?: return
        val src = doc.source ?: return
        if (!granted || doc.writable || !io.github.artcraftandroid.pdfcraft.engine.WriteAccess.allFilesHelps(doc.readOnlyReason)) return
        viewModelScope.launch {
            val access = withContext(Dispatchers.IO) { runCatching { files.writeAccess(src) }.getOrNull() }
            if (document !== doc || doc.writable || access !in io.github.artcraftandroid.pdfcraft.engine.WriteAccess.WRITABLE) return@launch
            doc.writable = true
            doc.readOnlyReason = null
            if (readOnlyPrompt === doc) readOnlyPrompt = null
            Diag.event(DiagArea.Open, "source_access", "doc" to doc.diagNumber, "access" to access, "writable" to true, "provider" to files.providerKind(src), "recheck" to true)
            tell(text(R.string.all_files_now_writable), text(R.string.common_save)) { saveNow(doc) }
        }
    }

    /**
     * The app went to the background: save the open document, as the reference does. When the
     * pause is for one of the app's own screens (a picker, the share sheet), the working copy is
     * saved but the original is written when the app is really left or the document closes (#97).
     */
    /** Where [doc] is being read, taken on the main thread, to write to Recent with [rememberSpot]. */
    internal class ReadingSpot(val uri: String, val update: (RecentFile) -> RecentFile)

    /**
     * The page, the spot at the screen's top-left and the zoom of [doc], to reopen there (as the
     * reference does). Null for a document with no source to list in Recent.
     */
    private fun readingSpot(doc: OpenDocument, reading: Boolean, pending: Int?): ReadingSpot? {
        val src = doc.source ?: return null
        val v = doc.viewer
        val spot = if (!reading && pending == null && v.mode == io.github.artcraftandroid.pdfcraft.ui.viewer.PageMode.Continuous) v.screenToPage(androidx.compose.ui.geometry.Offset(0f, v.padTop), nearest = true) else null
        val zoom = v.zoom
        val layout = settings.currentLayout(doc).encode()
        val panel = io.github.artcraftandroid.pdfcraft.ui.viewer.encodeContentsPanel(doc.controller.panelOpen, doc.controller.contentsTab)
        // in Reading Mode the page canvas has no layout: the page read is the pending one
        val page = pending ?: doc.pendingPage ?: spot?.page ?: v.currentPage
        val flow = doc.reader.flow
        return ReadingSpot(src.toString()) {
            it.copy(lastPage = page, reading = reading, flowReading = flow, lastX = spot?.x ?: -1f, lastY = spot?.y ?: -1f, lastZoom = if (spot != null) zoom else 1f, layout = layout, panel = panel)
        }
    }

    private fun rememberSpot(spot: ReadingSpot?) {
        spot ?: return
        recents.update(spot.uri, spot.update)
    }

    /**
     * As the app goes to the background, where each open document is being read goes to Recent
     * (#1078): swiping the app away from recent apps ends the process with no close, and the
     * document would reopen where it was last closed, or on page 1.
     */
    private fun rememberOpenSpots() {
        val front = document
        val spots = buildList {
            front?.let { add(readingSpot(it, settings.readingMode, pendingPage)) }
            for (tab in tabs.tabs) {
                val d = tab.doc ?: continue
                if (d !== front) add(readingSpot(d, tab.reading, null))
            }
        }.filterNotNull()
        if (spots.isEmpty()) return
        Diag.event(DiagArea.Viewer, "spots_remembered", "docs" to spots.size)
        viewModelScope.launch(Dispatchers.IO) { runCatching { spots.forEach(::rememberSpot) } }
    }

    fun onPause(ownScreen: Boolean = false) {
        study.pauseStudy()
        runCatching { rememberOpenSpots() }.onFailure { Diag.event(DiagArea.Viewer, "spots_remembered", "error" to (it.javaClass.simpleName)) }
        val doc = document ?: return
        if (Diag.enabled()) Diag.event(DiagArea.Save, "pause_with_document", "doc" to doc.diagNumber, "dirty" to doc.info.dirty, "not_written_back" to doc.notWrittenBack, "preparing" to doc.info.preparing, "bytes" to doc.file.length())
        if (doc.controller.tool == ViewerTool.Draw) doc.commitTool?.invoke()
        // the text typed in a form field so far is saved too; the field stays open (#1276)
        editor.commitField(doc, close = false)
        viewModelScope.launch {
            // A paused Activity must not save a closed/replaced engine document.
            // Use the same lock as Open with and Close before touching native handles.
            openMutex.withLock {
                if (document === doc && readOnlyPrompt == null && !resolvingReadOnly) {
                    save(doc, trigger = if (ownScreen) "pause_own_screen" else "pause", deferWriteBack = ownScreen)
                }
            }
        }
    }

    /**
     * Save [doc]'s changes: into its working file (incrementally, so earlier signatures stay
     * valid), then back over the file it came from when the app may write there. Returns
     * whether the changes reached the original; [quiet] leaves a failure's message to the caller.
     * [deferWriteBack] saves the working file only and leaves the original for the next save, which
     * a pause that leaves the app or the close makes (#97); the recovery marker stays meanwhile.
     */
    suspend fun save(doc: OpenDocument, quiet: Boolean = false, trigger: String = "other", deferWriteBack: Boolean = false): Boolean = saveMutex.withLock {
        val eng = engine ?: return@withLock false
        // A reading stage has no edits; do not write an incompletely checked source back.
        if (doc.info.preparing) return@withLock true
        // Ink added as the document closes or the app pauses is still being applied: [info]
        // does not show it as changed yet, and a save that went on would close the document
        // with the strokes unsaved (#597).
        awaitPendingEdits(doc, trigger)
        // the strokes the engine has now are in the file once this save succeeds (#680)
        val journalMark = doc.inkJournal?.saveStarted()
        if (!doc.info.dirty && !doc.notWrittenBack) {
            // nothing unsaved in the engine: what it took is in the file already
            journalMark?.let { doc.inkJournal?.saved(it) }
            return@withLock true
        }
        // its original lost pages to another app (#476): a save would carry their zeros
        if (doc.lentChanged) {
            Diag.event(DiagArea.Save, "save", "doc" to doc.diagNumber, "trigger" to trigger, "outcome" to "lent_changed")
            return@withLock true
        }
        // a write that failed may have met something passing (a busy file, a full phone): each later
        // save tries again rather than leaving the document read-only for the whole visit (#1328)
        val retrying = !doc.writable && doc.readOnlyReason == OpenDocument.WRITE_FAILED
        if (retrying) doc.writable = true
        doc.saving = true
        // #97: what each save costs, and what started it (pause, close, an edit, a tool)
        val started = android.os.SystemClock.elapsedRealtime()
        var stage = "mark"
        var outcome = "saved"
        try {
            val src = doc.source
            // Mark before the working copy changes (#103): a process killed between doc_save and
            // the write-back must reopen the saved working copy, not copy the old original over it.
            markBeforeWorkingCopyChanges(doc)
            stage = "doc_save"
            if (doc.info.dirty) {
                doc.backupOwed = true
                val out = Diag.measure(DiagArea.Save, "doc_save", "doc" to doc.diagNumber) {
                    eng.tool("doc_save", mapOf("doc" to doc.id, "save_timings" to true))
                }
                // #595: which part of the engine's save took the time on a large book
                Diag.event(DiagArea.Save, "doc_save_stages", "doc" to doc.diagNumber, *saveStageFields(out))
                // an in-place original takes only appended revisions while it is open (#453)
                doc.lent?.saved(out.optBoolean("incremental", false))
            }
            journalMark?.let { doc.inkJournal?.saved(it) }
            stage = "refresh"
            Diag.measure(DiagArea.Save, "refresh", "doc" to doc.diagNumber) { refresh(doc) }
            // a copy for the backup folder, even when writing back fails (#145)
            stage = "backup"
            // once for each change: a save made again only to reach the original has nothing new (#1322)
            if (doc.backupOwed) {
                Diag.measure(DiagArea.Save, "backup_snapshot", "doc" to doc.diagNumber) { if (backups.snapshotForBackup(eng, doc)) doc.backupOwed = false }
            }
            stage = "write_back"
            if (writeBackWaits(deferWriteBack, src?.scheme, src?.path?.let { File(it).canonicalPath }, doc.file.canonicalPath)) {
                // #97: no whole-file rewrite (or upload) of the original for a picker or the share sheet
                doc.notWrittenBack = true
                outcome = "deferred"
                return@withLock false
            }
            if (src != null && src.scheme == "content") {
                // The marker set above stays until the provider verifiably holds the new bytes.
                if (!doc.writable || doc.holdWriteBack) {
                    doc.notWrittenBack = true
                    outcome = if (doc.writable) "held" else "read_only"
                    return@withLock false
                }
                val lent = doc.lent
                if (lent != null) {
                    if (!writeBackInPlace(eng, doc, src, lent)) {
                        // written over the original once the document has closed (#453)
                        outcome = "at_close"
                        doc.notWrittenBack = false
                        return@withLock true
                    }
                } else {
                    Diag.measure(DiagArea.Save, "write_back", "doc" to doc.diagNumber, "bytes" to doc.file.length(), "target" to "provider") {
                        writeOriginal(doc, src) { files.writeBack(doc.file, src) }
                    }
                }
                doc.wroteOriginal = true
            } else if (src != null && src.scheme == "file") {
                val target = File(requireNotNull(src.path))
                if (target.canonicalPath != doc.file.canonicalPath) {
                    if (doc.holdWriteBack) {
                        doc.notWrittenBack = true
                        outcome = "held"
                        return@withLock false
                    }
                    Diag.measure(DiagArea.Save, "write_back", "doc" to doc.diagNumber, "bytes" to doc.file.length(), "target" to "file") {
                        writeOriginal(doc, src) { doc.file.copyTo(target, overwrite = true) }
                    }
                }
                // a file edited in place: the save above already changed it
                doc.wroteOriginal = true
            }
            doc.notWrittenBack = false
            if (retrying) doc.readOnlyReason = null
            true
        } catch (e: Exception) {
            val changed = e is io.github.artcraftandroid.pdfcraft.engine.ChangedElsewhereException
            outcome = if (changed) "changed_elsewhere" else "failed"
            Diag.failure(DiagArea.Save, stage, e)
            doc.writable = false
            doc.readOnlyReason = if (changed) io.github.artcraftandroid.pdfcraft.engine.WriteAccess.CHANGED_ELSEWHERE else OpenDocument.WRITE_FAILED
            doc.notWrittenBack = true
            // a failure said once isn't said again each time the save is tried again
            if (!quiet && !(retrying && !changed)) fail(e.userMessage)
            false
        } finally {
            doc.saving = false
            Diag.event(DiagArea.Save, "save", "doc" to doc.diagNumber, "trigger" to trigger, "outcome" to outcome, "ms" to android.os.SystemClock.elapsedRealtime() - started)
        }
    }

    /**
     * Wait for the edits still being applied to [doc] (#597): until then [OpenDocument.info] may
     * not show it as changed. Returns whether none is left.
     */
    internal suspend fun awaitPendingEdits(doc: OpenDocument, trigger: String): Boolean {
        if (doc.pendingEdits.value <= 0) return true
        val settled = pendingEditsSettle(doc.pendingEdits, PENDING_EDITS_WAIT_MS)
        Diag.event(DiagArea.Save, "pending_edits_wait", "doc" to doc.diagNumber, "trigger" to trigger, "settled" to settled)
        return settled
    }

    /**
     * Run [write], which writes [doc]'s changes to its original [src], unless another app changed
     * it meanwhile (#1319, [io.github.artcraftandroid.pdfcraft.engine.ChangedElsewhereException]);
     * then remember what the original holds.
     */
    private suspend fun writeOriginal(doc: OpenDocument, src: Uri, write: () -> Unit) = withContext(Dispatchers.IO) {
        val before = doc.originalPrint
        try {
            doc.originalPrint = files.writeOriginal(src, before, write)
        } catch (e: io.github.artcraftandroid.pdfcraft.engine.ChangedElsewhereException) {
            throw e
        } catch (e: Exception) {
            // a write that broke off left the original changed by PdfCraft itself: the next try may go over it
            doc.originalPrint = before?.takeIf { files.originalPrint(src) == it }
            throw e
        }
    }

    /**
     * Write [doc]'s saved working file back to its in-place original [src] (#453). The engine
     * maps that original, so it is only ever appended to while the document is open: a save that
     * rewrote the whole file is written once the document has closed ([finishInPlace]). Returns
     * false when the write-back waits for the close; the recovery marker stays until then.
     */
    private suspend fun writeBackInPlace(eng: Engine, doc: OpenDocument, src: Uri, lent: io.github.artcraftandroid.pdfcraft.engine.LentState): Boolean {
        val working = doc.file.length()
        withContext(Dispatchers.IO) { files.requireUnchanged(src, doc.originalPrint) }
        val original = withContext(Dispatchers.IO) { files.descriptorSize(src) }
        val mapped = runCatching { io.github.artcraftandroid.pdfcraft.core.lentFileInUse(lent.dev.toULong(), lent.ino.toULong()) }.getOrDefault(true)
        var mode = io.github.artcraftandroid.pdfcraft.engine.inPlaceWriteBack(lent.chainIntact, lent.providerLength, original, working, mapped)
        if (mode == io.github.artcraftandroid.pdfcraft.engine.InPlaceWriteBack.Append) {
            val appended = try {
                Diag.measure(DiagArea.Save, "write_back", "doc" to doc.diagNumber, "bytes" to working - lent.providerLength, "target" to "provider", "mode" to "append") {
                    withContext(Dispatchers.IO) {
                        // killed while it writes, the original isn't what the kept print says, by our own hand
                        files.markPendingWriteBack(src, doc.file)
                        files.appendWriteBack(doc.file, src, lent.providerLength)
                    }
                }
            } catch (e: Exception) {
                // the original is cut back to what it had; the changes stay in the working file
                // (with its recovery marker) and are written over the original at close (#491)
                Diag.failure(DiagArea.Save, "write_back_append", e)
                lent.saved(incremental = false)
                val before = doc.originalPrint
                doc.originalPrint = withContext(Dispatchers.IO) { before?.takeIf { files.originalPrint(src) == it } }
                false
            }
            if (appended) {
                lent.appended(working)
                doc.originalPrint = withContext(Dispatchers.IO) {
                    files.clearPendingWriteBack(src)
                    files.originalPrint(src)
                }
                return true
            }
            // still owed: what the original holds is kept with the changes again
            markBeforeWorkingCopyChanges(doc)
            // the provider offered no read-write descriptor, or the original changed meanwhile
            mode = if (mapped) io.github.artcraftandroid.pdfcraft.engine.InPlaceWriteBack.AtClose else io.github.artcraftandroid.pdfcraft.engine.InPlaceWriteBack.Full
        }
        if (mode == io.github.artcraftandroid.pdfcraft.engine.InPlaceWriteBack.Full) {
            Diag.measure(DiagArea.Save, "write_back", "doc" to doc.diagNumber, "bytes" to working, "target" to "provider", "mode" to "full") {
                writeOriginal(doc, src) { files.writeBack(doc.file, src) }
            }
            lent.appended(working)
            return true
        }
        lent.writeBackAtClose = true
        Diag.event(DiagArea.Save, "write_back_at_close", "doc" to doc.diagNumber, "bytes" to working, "chain_intact" to lent.chainIntact, "original_matches" to (original == lent.providerLength))
        return false
    }

    /**
     * After an in-place document closed (#453): write a save that rewrote the whole file over the
     * original, once the engine no longer maps it, then remove the working file. A write-back that
     * can't be made keeps its marker and working file, which the next open offers (#101-#103).
     */
    private suspend fun finishInPlace(eng: Engine, doc: OpenDocument) {
        val lent = doc.lent ?: return
        val src = doc.source ?: return
        if (lent.writeBackAtClose) {
            var mapped = true
            // a render still drawing from the original lets it go within moments
            for (i in 0 until 60) {
                mapped = runCatching { io.github.artcraftandroid.pdfcraft.core.lentFileInUse(lent.dev.toULong(), lent.ino.toULong()) }.getOrDefault(true)
                if (!mapped) break
                kotlinx.coroutines.delay(50)
            }
            if (mapped) {
                Diag.event(DiagArea.Save, "write_back_at_close", "doc" to doc.diagNumber, "outcome" to "still_mapped")
                tell(text(R.string.in_place_write_back_waiting))
                return
            }
            val wrote = runCatching {
                Diag.measure(DiagArea.Save, "write_back", "doc" to doc.diagNumber, "bytes" to doc.file.length(), "target" to "provider", "mode" to "at_close") {
                    writeOriginal(doc, src) { files.writeBack(doc.file, src) }
                }
            }.onFailure { Diag.failure(DiagArea.Save, "write_back_at_close", it) }
            wrote.exceptionOrNull()?.let {
                // another app's changes stay in the file, and PdfCraft's in its copy (#1319)
                if (it is io.github.artcraftandroid.pdfcraft.engine.ChangedElsewhereException) fail(text(R.string.msg_changed_elsewhere_reopen, doc.name))
                else tell(text(R.string.in_place_write_back_waiting))
                return
            }
            lent.writeBackAtClose = false
        }
        val freed = withContext(Dispatchers.IO) { runCatching { files.deleteWorkingFiles(src) }.getOrDefault(0L) }
        Diag.event(DiagArea.Save, "working_copy_deleted", "doc" to doc.diagNumber, "bytes" to freed)
    }

    /**
     * [doc]'s file as last saved, for a tool that reads it (share, print, a protected copy, a
     * backup). A document opened in place (#453) has none before its first save: its original
     * is copied to the working file then (and removed when it closes), and the log says so.
     */
    internal suspend fun savedFile(doc: OpenDocument, reason: String): File {
        val src = doc.source
        if (doc.lent == null || src == null || doc.file.isFile) return doc.file
        val started = android.os.SystemClock.elapsedRealtime()
        withContext(Dispatchers.IO) { files.materialize(src, doc.file) }
        Diag.event(DiagArea.Open, "working_copy_made", "doc" to doc.diagNumber, "reason" to reason, "bytes" to doc.file.length(), "ms" to android.os.SystemClock.elapsedRealtime() - started)
        return doc.file
    }

    /**
     * The top bar's save state tapped, or ⋮ → File → Save ([trigger] `save_menu` in the log): save
     * now, or Save a copy when the original can't be written (#190).
     */
    fun saveNow(doc: OpenDocument, trigger: String = "save_now") {
        if (doc.saving) return
        // a chat or mail app's file goes to Downloads, the place it can be kept (#881)
        if (doc.onlyInApp && !doc.writable) {
            sharing.saveToDownloads(doc)
            return
        }
        // a save that failed is tried once more first (#1328)
        val failedBefore = !doc.writable && doc.readOnlyReason == OpenDocument.WRITE_FAILED
        if (!doc.writable && doc.source != null && !failedBefore) {
            sharing.saveCopyAs(doc)
            return
        }
        // the drafts count as unsaved (#930): hand them to the engine so this save has them; save() waits for them (#597)
        if (doc.controller.tool == io.github.artcraftandroid.pdfcraft.ui.viewer.ViewerTool.Draw) doc.commitTool?.invoke()
        viewModelScope.launch {
            openMutex.withLock {
                if (document !== doc || readOnlyPrompt != null || resolvingReadOnly) return@withLock
                if (save(doc, trigger = trigger)) tell(text(R.string.save_state_saved))
                else if (failedBefore && doc.source != null) sharing.saveCopyAs(doc)
            }
        }
    }

    /**
     * Persist the write-back marker for [doc]'s source before its working copy is changed, so a
     * reopen after a crash keeps the changed copy (#103). Nothing to protect when the working
     * copy is the document's own file.
     */
    internal suspend fun markBeforeWorkingCopyChanges(doc: OpenDocument) {
        val src = doc.source ?: return
        val separate = when (src.scheme) {
            "content" -> true
            "file" -> File(requireNotNull(src.path)).canonicalPath != doc.file.canonicalPath
            else -> false
        }
        if (separate) withContext(Dispatchers.IO) { files.markPendingWriteBack(src, doc.file, doc.originalPrint) }
    }

    /** Read the document's state from the engine again (after an edit, undo or save). */
    suspend fun refresh(doc: OpenDocument, touchedPage: Int? = null) {
        val eng = engine ?: return
        val info = runCatching { eng.command { document(doc.id) } }.getOrNull() ?: return
        val changed = info.generation != doc.info.generation
        // until this edit the file had these pages
        if (changed && !doc.info.dirty && !doc.notWrittenBack) doc.filePageObjects = doc.pageObjects
        doc.update(info, touchedPage)
        if (changed && touchedPage == null) settings.followPages(doc)
        // an Undo button that would now undo a later edit goes (#618)
        if (changed) messageBoard.ownerChanged(doc)
        if (changed) loadLinks(eng, doc)
    }

    private suspend fun loadLinks(eng: Engine, doc: OpenDocument) {
        if (document !== doc || doc.info.preparing) return
        val generation = doc.info.generation
        loadVisibleLinks(doc, doc.viewer.visiblePages())
        // Keep global field navigation complete, but only after the first page is available.
        loadAllWidgets(doc)
        if (document !== doc || generation != doc.info.generation) return
        io.github.artcraftandroid.pdfcraft.engine.OpenTiming.measure("signatures") { signing.loadSignatures(eng, doc) }
    }

    suspend fun loadAllWidgets(doc: OpenDocument) {
        if (document !== doc || doc.info.preparing || doc.widgetsComplete) return
        val eng = engine ?: return
        val generation = doc.info.generation
        val result = try { eng.command { widgets(doc.id) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { return }
        if (document !== doc || generation != doc.info.generation) return
        doc.widgets = result
        doc.widgetsComplete = true
    }

    private suspend fun loadVisibleOverlays(doc: OpenDocument, visible: IntRange) {
        if (document !== doc || doc.info.preparing) return
        val eng = engine ?: return
        val generation = doc.info.generation
        while (document === doc && generation == doc.info.generation) {
            val missing = missingVisibleLinkPages(visible, doc.pageCount, doc.overlayPagesLoaded)
            if (missing.isEmpty()) return
            val result = io.github.artcraftandroid.pdfcraft.engine.OpenTiming.measure("visible_overlays") {
                eng.command { pageOverlays(doc.id, missing.map { it.toUInt() }) }
            }
            if (document !== doc || generation != doc.info.generation || result.generation != generation) return
            val pages = result.pages.toSet()
            if (!doc.commentsComplete) doc.comments = (doc.comments.filter { it.page !in pages } + result.comments).sortedWith(compareBy({ it.page }, { it.index }))
            if (!doc.widgetsComplete) doc.widgets = doc.widgets.filter { it.page !in pages } + result.widgets
            doc.overlayPagesLoaded.addAll(missing)
            kotlinx.coroutines.yield()
        }
    }

    /** Resolve only the displayed PDF pages' links without blocking the opening screen. */
    suspend fun loadVisibleLinks(doc: OpenDocument, visible: IntRange) {
        if (document !== doc || doc.info.preparing) return
        val eng = engine ?: return
        val generation = doc.info.generation
        try { loadVisibleOverlays(doc, visible) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return }
        while (document === doc && doc.info.generation == generation) {
            val missing = missingVisibleLinkPages(visible, doc.pageCount, doc.linkPagesLoaded)
            if (missing.isEmpty()) return
            val result = try {
                io.github.artcraftandroid.pdfcraft.engine.OpenTiming.measure("visible_links") {
                    eng.command { missing.associateWith { p -> links(doc.id, p.toUInt()) } }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) { return }
            // the page's 3D models come with its links: both are tap targets (#1161)
            val models = try {
                eng.command { missing.associateWith { p -> runCatching { models3d(doc.id, p.toUInt()) }.getOrDefault(emptyList()) } }.filterValues { it.isNotEmpty() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) { emptyMap() }
            if (document !== doc || doc.info.generation != generation) return
            if (models.isNotEmpty()) doc.models3d = doc.models3d + models
            doc.links = doc.links + result
            doc.linkPagesLoaded.addAll(result.keys)
            kotlinx.coroutines.yield()
        }
    }

    /**
     * Run engine tool [name] on [doc] (its `doc` argument is filled in), then refresh. [onDone]
     * gets the result; a refusal is told in a snackbar, and [onRefused] can then give back what
     * was typed.
     */
    fun runTool(doc: OpenDocument, name: String, args: Map<String, Any?> = emptyMap(), onSettled: (() -> Unit)? = null, onRefused: (() -> Unit)? = null, onDone: (JSONObject) -> Unit = {}) {
        val eng = engine ?: return
        val pending = PendingEdit(doc)
        viewModelScope.launch {
            try {
                val start = System.nanoTime()
                val r = eng.tool(name, args + ("doc" to doc.id))
                if (name == "comment_add") study.studyNote(doc)
                if (name == "comment_add") noteTaking.lectureNoted(doc)
                refresh(doc, io.github.artcraftandroid.pdfcraft.ui.viewer.pageTouchedBy(name, args))
                pending.done()
                // organize (#165): each page edit with the pages it touched and the time to the redrawn view
                if (name.startsWith("page_") && Diag.enabled()) {
                    Diag.event(DiagArea.Pages, "page_edit", "doc" to doc.diagNumber, "tool" to name, "pages" to ((args["pages"] as? List<*>)?.size ?: -1),
                        "page_count" to doc.pageCount, "ms" to (System.nanoTime() - start) / 1_000_000)
                }
                onDone(r)
            } catch (e: MobileException) {
                fail(e.userMessage)
                onRefused?.invoke()
            } finally {
                pending.done()
                onSettled?.invoke()
            }
        }
    }

    /**
     * [runTool] waited for (#787): engine tool [name] on [doc], and the view refreshed, before this
     * returns. A refusal is thrown to the caller, who then knows the edit was not made; once the
     * tool has answered the edit is made, so a refresh that fails is logged and not thrown.
     */
    internal suspend fun toolNow(eng: Engine, doc: OpenDocument, name: String, args: Map<String, Any?> = emptyMap()): JSONObject {
        val pending = PendingEdit(doc)
        try {
            val start = System.nanoTime()
            val r = eng.tool(name, args + ("doc" to doc.id))
            try {
                refresh(doc, io.github.artcraftandroid.pdfcraft.ui.viewer.pageTouchedBy(name, args))
            } catch (e: Exception) {
                Diag.failure(DiagArea.Pages, "refresh", e)
            }
            if (name.startsWith("page_") && Diag.enabled()) {
                Diag.event(DiagArea.Pages, "page_edit", "doc" to doc.diagNumber, "tool" to name, "pages" to ((args["pages"] as? List<*>)?.size ?: -1),
                    "page_count" to doc.pageCount, "ms" to (System.nanoTime() - start) / 1_000_000)
            }
            return r
        } finally {
            pending.done()
        }
    }

    /**
     * Apply [groups] of same-kind edits in submission order with one refresh. Pressure-aware ink
     * may create several PDF annotations, so one refresh per short segment would stall the viewer.
     * Each group is all or nothing (see [Engine.toolBatch]); [onSettled] gets how many groups the
     * document accepted, after the refresh, so the caller keeps the rest (#73). No engine: none.
     * [written] says for ink when each of its annotations was written, group by group.
     */
    internal fun runToolBatch(doc: OpenDocument, name: String, groups: List<List<Map<String, Any?>>>, written: List<List<io.github.artcraftandroid.pdfcraft.ui.viewer.WrittenInk>> = emptyList(), onSettled: (applied: Int) -> Unit = {}) {
        if (groups.isEmpty()) return onSettled(0)
        val eng = engine ?: return onSettled(0)
        val all = groups.flatten()
        val pending = PendingEdit(doc)
        viewModelScope.launch {
            var applied = 0
            try {
                // Keep all adjacent pressure widths contiguous on the engine's serial queue.
                applied = if (name == "comment_add") {
                    // one engine call, one rebuild of the view for all of them (#595)
                    eng.commentAddSteps(doc.id, groups)
                } else {
                    eng.toolBatch(name, groups.map { group -> group.map { it + ("doc" to doc.id) } })
                }
            } catch (e: io.github.artcraftandroid.pdfcraft.engine.ToolBatchException) {
                applied = e.applied
                fail(e.cause.userMessage)
            } catch (e: MobileException) {
                fail(e.userMessage)
            } finally {
                // A partially accepted batch must be visible even if a later group is refused.
                try {
                    refresh(doc, io.github.artcraftandroid.pdfcraft.ui.viewer.pageTouchedByBatch(name, all))
                    if (name == "comment_add" && applied > 0) noteTaking.lectureWritten(doc, written.take(applied).flatten())
                } finally {
                    pending.done()
                    onSettled(applied)
                }
            }
        }
    }

    /** Undo: inside a tool that keeps its own history (Draw) only that; else the document's last edit, named in a message. */
    fun undo(doc: OpenDocument) {
        doc.localUndo?.let { it.undo(); return }
        undoDocument(doc, announce = true)
    }

    fun redo(doc: OpenDocument) {
        doc.localUndo?.let { it.redo(); return }
        redoDocument(doc, announce = true)
    }

    /**
     * Undo the document's last edit; [announce] names it in a message. The Draw tool undoes its
     * own saved ink quietly, but names an edit made before Draw, so it is never lost unseen (#78).
     */
    fun undoDocument(doc: OpenDocument, announce: Boolean) {
        if (doc.info.undoLabel == null) return
        // the bar by a new markup names it by its place among the page's comments: after an undo
        // that place may be another comment's (#650)
        commenting.markupFollowUp = null
        editor.forgetFormatting()
        stepDocument(doc, "edit_undo", { doc.info.undoLabel }) { now -> if (announce) step(doc, text(R.string.msg_undone, now)) }
    }

    fun redoDocument(doc: OpenDocument, announce: Boolean) {
        if (doc.info.redoLabel == null) return
        commenting.markupFollowUp = null
        editor.forgetFormatting()
        stepDocument(doc, "edit_redo", { doc.info.redoLabel }) { now -> if (announce) step(doc, text(R.string.msg_redone, now)) }
    }

    /**
     * One Undo or Redo of [doc]'s steps (#945), once the one before has finished and only while the
     * history still has a step ([label] is null at its end). Taps faster than the engine used to
     * send undos past the end: 29 refused `edit_undo` in a row in the owner's 2026.11.34 log.
     */
    private fun stepDocument(doc: OpenDocument, name: String, label: () -> String?, done: (String) -> Unit) {
        val eng = engine ?: return
        viewModelScope.launch {
            doc.stepLock.withLock {
                val now = label() ?: return@withLock
                // the crash journal can't tell what the step changes of the strokes it keeps (#703)
                doc.inkJournal?.documentStepped()
                try {
                    toolNow(eng, doc, name)
                    done(now)
                } catch (e: MobileException) {
                    fail(e.userMessage)
                }
            }
        }
    }

    /** Undo/Redo: one message for a run of them, updated in place, gone soon after the last (#618). */
    private fun step(doc: OpenDocument, message: String) {
        onMain { messageBoard.raise(message, MessageKind.Step, owner = doc) }
    }

    /**
     * The journal of [doc]'s strokes not saved yet (#680), in the app's no-backup files under a
     * name made from [source]. Strokes it still holds from a visit the app did not end (a crash,
     * a killed app, the phone switched off) are added back as ink once the document can be edited,
     * when its pages are the ones they were drawn on.
     */
    private fun attachInkJournal(doc: OpenDocument, source: Uri) {
        if (!settings.toolPrefs.penTuning.inkJournal) return
        val app = getApplication<Application>()
        val file = io.github.artcraftandroid.pdfcraft.ui.viewer.InkJournalFile(
            File(File(app.noBackupFilesDir, "ink_journal"), io.github.artcraftandroid.pdfcraft.ui.viewer.inkJournalName(source.toString())),
            io.github.artcraftandroid.pdfcraft.ui.viewer.inkJournalFingerprint(doc.viewer.pages),
        )
        // one write at a time, in order, off the main thread
        val writer = Dispatchers.IO.limitedParallelism(1)
        val journal = io.github.artcraftandroid.pdfcraft.ui.viewer.InkJournal(file) { block -> viewModelScope.launch(writer) { block() } }
        val state = io.github.artcraftandroid.pdfcraft.ui.viewer.DocInkJournal(journal, doc.ink)
        doc.inkJournal = state
        // each gesture's end (a stroke, an erase, a lasso edit, Undo, Redo) and each hand-over to the engine
        state.watcher = viewModelScope.launch {
            androidx.compose.runtime.snapshotFlow { listOf(doc.ink.edits.size, doc.ink.undone.size, doc.ink.saving.size, doc.ink.strokes.size) }
                .collectLatest {
                    delay(io.github.artcraftandroid.pdfcraft.ui.viewer.INK_JOURNAL_SYNC_MS)
                    if (doc.inkJournal === state) state.sync()
                }
        }
        viewModelScope.launch {
            androidx.compose.runtime.snapshotFlow { doc.info.preparing }.first { !it }
            if (doc.inkJournal !== state) return@launch
            val started = android.os.SystemClock.elapsedRealtime()
            val found = withContext(writer) { journal.read() }
            val points = found.strokes.sumOf { it.points.size }
            fun log(outcome: String, applied: Int = 0) = Diag.event(
                DiagArea.Ink, "ink_journal", "doc" to doc.diagNumber, "outcome" to outcome, "strokes" to found.strokes.size, "points" to points,
                "records" to found.records, "torn" to found.torn, "touched" to found.touched, "bytes" to found.bytes, "applied" to applied,
                "ms" to android.os.SystemClock.elapsedRealtime() - started,
            )
            if (doc.inkJournal !== state) return@launch
            if (found.outcome != "read" || found.strokes.isEmpty()) {
                if (found.outcome != "none") {
                    log(found.outcome)
                    journal.delete()
                }
                state.restoring = false
                state.sync()
                return@launch
            }
            if (!doc.info.allowsAnnotation) {
                // kept for a visit that may add ink; this one writes none
                log("not_allowed")
                doc.inkJournal = null
                return@launch
            }
            val restored = found.strokes.map { s -> io.github.artcraftandroid.pdfcraft.ui.viewer.InkJournalItem(Any(), listOf("restored")) { s } }
            state.adoptRestored(restored, found.touched, found.torn)
            val lines = io.github.artcraftandroid.pdfcraft.ui.viewer.inkSaveStrokeGroups(found.strokes)
            val groups = lines.map { line -> io.github.artcraftandroid.pdfcraft.ui.viewer.inkSaveCommands(line) { argb -> androidx.compose.ui.graphics.Color(argb).hex() } }
            runToolBatch(doc, "comment_add", groups) { applied ->
                // a dashed line is one group of many strokes (#682)
                val done = lines.take(applied).sumOf { it.size }
                // strokes the engine refuses stay drafts, as Draw's own do (#73)
                val refused = found.strokes.drop(done)
                if (refused.isNotEmpty()) {
                    state.refused(restored.drop(done))
                    val drafts = refused.map { s ->
                        io.github.artcraftandroid.pdfcraft.ui.viewer.InkStroke(s.page, s.appearance, s.pressureSensitive).also {
                            it.points.addAll(s.points)
                            it.scales.addAll(s.scales)
                            it.densities.addAll(s.densities)
                            it.group = s.group
                        }
                    }
                    doc.ink.giveBack(drafts)
                }
                log("restored", done)
                state.restoring = false
                state.sync()
                // changes made to them after they were drawn may be missing (#703)
                val message = if (found.touched) R.string.msg_ink_restored_changed else R.string.msg_ink_restored
                if (document === doc) tell(text(message, found.strokes.size))
            }
        }
    }

    /** [doc] closes: its journal goes, unless strokes are still unsaved (they come back next time) and not [discarded]. */
    private fun closeInkJournal(doc: OpenDocument, discarded: Boolean) {
        val state = doc.inkJournal ?: return
        doc.inkJournal = null
        val unsaved = state.unsaved
        state.closed(discarded)
        val j = state.journal
        if (j.writes > 0 || unsaved > 0) Diag.event(
            DiagArea.Ink, "ink_journal_closed", "doc" to doc.diagNumber, "writes" to j.writes, "failures" to j.failures,
            "slowest_write_ms" to j.slowestWriteMs, "bytes_written" to j.bytesWritten, "unsaved" to unsaved, "discarded" to discarded,
        )
    }

    /** [count] Draw strokes the document refused stay drafts (#73); say where, once Draw is left. */
    fun inkKept(doc: OpenDocument, count: Int) {
        if (count > 0 && document === doc && doc.controller.tool != ViewerTool.Draw) tell(text(R.string.msg_ink_kept))
    }

    /** Switch the viewer to [tool], unless the document forbids what it does. */
    fun enterTool(doc: OpenDocument, tool: ViewerTool) {
        val ctl = doc.controller
        if (ctl.tool == tool) {
            leaveTool(doc)
            return
        }
        // as the reference: no tool works on reflowed text; say so and stay in Reading Mode
        if (settings.readingMode && tool != ViewerTool.None) {
            settings.readingModeBlocked = tool
            return
        }
        val info = doc.info
        val blocked = when (tool) {
            ViewerTool.Comment, ViewerTool.Markup, ViewerTool.Draw, ViewerTool.Text, ViewerTool.Measure -> !info.allowsAnnotation
            ViewerTool.FillSign -> !info.allowsFormFilling && !info.allowsAnnotation
            ViewerTool.Edit -> info.readOnlyReason != null || !info.allowsAssembly && info.encrypted
            ViewerTool.None -> false
        }
        if (blocked) {
            tell(info.readOnlyReason ?: text(R.string.msg_tool_blocked_security))
            return
        }
        if (ctl.tool != ViewerTool.None) leaveTool(doc)
        doc.selection.clear()
        // annotating with the annotations hidden would hide what is being made: show them again
        if (tool in setOf(ViewerTool.Comment, ViewerTool.Markup, ViewerTool.Draw, ViewerTool.Text) && doc.info.commentsHidden) settings.setCommentsHidden(doc, false)
        ctl.switchTool(tool)
        if (tool == ViewerTool.Draw && settings.toolPrefs.snapToShape && settings.toolPrefs.takeSnapHint()) tell(text(R.string.msg_snap_to_shape_on))
        // no name dialog before the first mark (#202): the comment box offers "Comment as" instead
    }

    /** Asking for the name comments are signed with. */
    var authorPrompt by mutableStateOf(false)

    /** The first-run tips are showing (the first document, or Help ▸ Tips) (#202). */
    var tipsOpen by mutableStateOf(false)

    /** Leave the active tool: whatever it holds (ink being drawn) is added first. */
    fun leaveTool(doc: OpenDocument) {
        // what is typed in a field is kept, and the field is left with the tool (#1418)
        editor.commitField(doc)
        doc.commitTool?.invoke()
        doc.commitTool = null
        if (doc.controller.tool == ViewerTool.Edit) {
            editor.commitInlineEdit(doc)
            editor.editSelection = null
            editor.editImage = null
            editor.imageEdit.crop = null
            if (editor.objectSelect.doc === doc) {
                editor.objectSelect.doc = null
                editor.objectSelect.objects = emptyList()
                editor.objectSelect.selected = emptySet()
            }
            editor.editMode = io.github.artcraftandroid.pdfcraft.ui.viewer.EditMode.Select
        }
        if (signing.certPlacing === doc) signing.certPlacing = null
        if (linksAndMeasure.measure?.doc === doc) linksAndMeasure.measure = null
        doc.controller.tool = ViewerTool.None
    }

    /**
     * A tap at [at]: follow the link there, if any (a page of this document straight away, a
     * web address after asking). Returns whether there was one.
     */
    fun tapLink(doc: OpenDocument, at: PagePoint?): Boolean {
        if (at == null) return false
        followLink(doc, at.page, linkAt(doc, at) ?: return false)
        return true
    }

    /** Go where [link], on page [on], leads: see [tapLink]. */
    internal fun followLink(doc: OpenDocument, on: Int, link: io.github.artcraftandroid.pdfcraft.core.LinkInfo) {
        doc.linkFlash = LinkFlash(on, link.rect.toFloatArray())
        viewModelScope.launch {
            delay(300)
            doc.linkFlash = null
        }
        val page = link.page
        val uri = link.uri
        val file = link.file
        when {
            file != null -> openLinkedFile(doc, file, link.filePage.toInt(), link.fileRect)
            page != null -> if (doc.reader.showing) doc.reader.follow(page.toInt(), link.top) else {
                doc.controller.rememberJump(doc.viewer)
                doc.viewer.goToPage(page.toInt(), link.top)
            }
            uri != null -> {
                val parsed = Uri.parse(uri)
                when (parsed.scheme?.lowercase()) {
                    "mailto", "tel" -> intents.trySend(Intent(Intent.ACTION_VIEW, parsed))
                    else -> sharing.linkPrompt = uri
                }
            }
        }
    }

    private fun linkAt(doc: OpenDocument, at: PagePoint) = doc.links[at.page]?.firstOrNull { l ->
        l.rect.size == 4 && at.x in l.rect[0]..l.rect[2] && at.y in l.rect[1]..l.rect[3]
    }

    /** Holding a link to another place of this document shows that place small, over the page (#1389). */
    fun peekLink(doc: OpenDocument, at: PagePoint): Boolean {
        val link = linkAt(doc, at)?.takeIf { it.file == null } ?: return false
        val page = link.page?.toInt()?.takeIf { it in 0 until doc.pageCount } ?: return false
        doc.controller.linkPeek = io.github.artcraftandroid.pdfcraft.ui.viewer.LinkPeek(page, link.top)
        return true
    }

    /** The page a link from another PDF asked for, kept until that file ([first], its URI) opens (#334). */
    private var linkOpenPage: Pair<String, Int>? = null

    /** With [linkOpenPage]: the area of that page a back-link fits (#379), shown once the file opens. */
    private var linkOpenArea: List<Float>? = null

    /**
     * PDFs a link can go to: the Library's files and the recent ones (not [exclude]), by their
     * names. Reads small files: call off the main thread.
     */
    fun linkableFiles(exclude: Uri?): List<io.github.artcraftandroid.pdfcraft.ui.viewer.LinkableFile> =
        (study.library.load().items.map { io.github.artcraftandroid.pdfcraft.ui.viewer.LinkableFile(it.uri, it.name) } +
            recents.list().map { io.github.artcraftandroid.pdfcraft.ui.viewer.LinkableFile(it.uri, it.name) })
            .distinctBy { it.uri }
            .filter { it.uri != exclude?.toString() && io.github.artcraftandroid.pdfcraft.ui.viewer.linkFileName(it.name) != null }

    /** Follow a link to page [page] (0-based) of the PDF named [file]: found by name among [linkableFiles]. */
    fun openLinkedFile(doc: OpenDocument, file: String, page: Int, area: List<Float>? = null) {
        viewModelScope.launch {
            val target = withContext(Dispatchers.IO) { io.github.artcraftandroid.pdfcraft.ui.viewer.linkedFileFor(file, linkableFiles(doc.source)) }
            io.github.artcraftandroid.pdfcraft.ui.viewer.MarkupDiag.linkFollow(doc, found = target != null, page = page)
            if (target == null) {
                tell(text(R.string.link_file_missing, io.github.artcraftandroid.pdfcraft.ui.viewer.linkFileBaseName(file)))
                return@launch
            }
            // open in the other pane or another tab (#139 back-links): go there, nothing reopens
            if (tabs.followLink(target.uri, page, area)) return@launch
            linkOpenPage = target.uri to page
            linkOpenArea = area
            open(Uri.parse(target.uri))
        }
    }

    // ---- Link authoring, Measure: see LinkMeasureController ----

    val linksAndMeasure = LinkMeasureController(this)

    // ---- Opening links: see SharingController ----

    val sharing = SharingController(this)

    // ---- Tools' remembered, View settings: see SettingsController ----

    val settings = SettingsController(this)

    // ---- Reading the document ---------------------------------------------------------------

    suspend fun outline(doc: OpenDocument) = engine?.let { e -> runCatching { e.command { outline(doc.id) } }.getOrNull() }.orEmpty()

    suspend fun attachments(doc: OpenDocument) = engine?.let { e -> runCatching { e.command { attachments(doc.id) } }.getOrNull() }.orEmpty()

    suspend fun comments(doc: OpenDocument): List<io.github.artcraftandroid.pdfcraft.core.CommentInfo>? {
        if (document !== doc || doc.info.preparing) return null
        if (doc.commentsComplete) return doc.comments
        val generation = doc.info.generation
        val eng = engine ?: return null
        val result = try { eng.command { comments(doc.id) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { if (document === doc) fail(e.userMessage); return null }
        if (document !== doc || generation != doc.info.generation) return null
        doc.comments = result
        doc.commentsComplete = true
        return result
    }

    /** Open an embedded file: a PDF in the viewer, anything else in another app. */
    fun openAttachment(doc: OpenDocument, name: String) {
        val eng = engine ?: return
        viewModelScope.launch {
            try {
                val list = eng.command { attachments(doc.id) }
                val index = list.indexOfFirst { it.name == name }.takeIf { it >= 0 } ?: return@launch
                val dir = File(getApplication<Application>().cacheDir, "attachments/${System.nanoTime()}").apply { mkdirs() }
                val out = File(dir, name.cleanShareName().ifBlank { "attachment" })
                eng.command { saveAttachment(doc.id, index.toUInt(), out.absolutePath) }
                if (out.name.lowercase().endsWith(".pdf")) {
                    open(Uri.fromFile(out))
                } else {
                    val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(out.extension.lowercase())
                    if (io.github.artcraftandroid.pdfcraft.ui.viewer.installableAttachment(out.name, type)) {
                        // An app package inside a PDF is never handed to the installer.
                        dir.deleteRecursively()
                        fail(text(R.string.attachment_install_refused, out.name))
                        return@launch
                    }
                    val uri = try {
                        withContext(Dispatchers.IO) { files.shareableExport(out, out.name) }
                    } finally {
                        // the other app reads the share copy; the extracted file is not needed (#105)
                        withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
                    }
                    intents.trySend(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                }
            } catch (e: Exception) {
                fail(e.userMessage)
            }
        }
    }

    // ---- Comments, voice comments, selecting a comment, review and sharing: see CommentsController ----

    val commenting = CommentsController(this)

    /** Drawings and stamps kept for every file: see SavedMarksController. */
    val savedMarks = SavedMarksController(this)

    // ---- Tool screens (, Tool screens, continued, Remove hidden: see ToolsController ----

    val tools = ToolsController(this)

    // ---- Scan and scanned-page cleanup: stay here with the scanner work ----------------------
    /** Open the scanner: the camera, or with [photos] the photo picker straight away (#617). */
    internal fun startScan(photos: Boolean = false) {
        Diag.event(DiagArea.Scan, "scan_start", "picker" to photos)
        home.showScanner()
        val intent = Intent(getApplication<Application>(), io.github.artcraftandroid.pdfcraft.scanner.ScanActivity::class.java)
        intent.putExtra(io.github.artcraftandroid.pdfcraft.scanner.ScanActivity.EXTRA_INSERT, insertScanAt != null)
        intent.action = if (photos) io.github.artcraftandroid.pdfcraft.scanner.ScanActivity.ACTION_PHOTOS else io.github.artcraftandroid.pdfcraft.scanner.ScanActivity.ACTION_CAMERA
        intents.trySend(intent)
    }

    /** Open saved scan [id] in the scanner, at [page] (from 0) when there is one (#1230). */
    internal fun openScan(id: Long, page: Int?) {
        val scanner = io.github.artcraftandroid.pdfcraft.scanner.ScanActivity::class.java
        val intent = Intent(getApplication<Application>(), scanner)
            .setAction(io.github.artcraftandroid.pdfcraft.scanner.ScanActivity.ACTION_EDIT_DRAFT)
            .putExtra(io.github.artcraftandroid.pdfcraft.scanner.ScanActivity.EXTRA_DOCUMENT_ID, id)
        if (page != null) intent.putExtra(io.github.artcraftandroid.pdfcraft.scanner.ScanActivity.EXTRA_PAGE_INDEX, page)
        intents.trySend(intent)
    }

    internal fun openScanLibrary() {
        if (document != null) tabs.openAnother()
        home.showScanner()
    }

    internal fun onScanWorkspaceClosed(uri: Uri?, inserting: Boolean) {
        // opened by the viewer's Edit as scan: its pages go back over the PDF's (#877)
        if (viewerScanEdit.closed(uri)) return
        val target = insertScanAt
        insertScanAt = null
        if (uri == null) return
        if (!inserting) {
            open(uri)
            return
        }
        if (target == null || (document !== target.first && tabs.tabs.none { it.doc === target.first })) {
            fail(text(R.string.scan_insert_closed))
            return
        }
        insertPdfPages(target.first, target.second, uri)
    }

    /** Pictures shared from another app (#617): a scan with them as its pages, in the order shared. */
    fun startScanShared(uris: List<Uri>) {
        Diag.event(DiagArea.Scan, "scan_start", "from" to "shared", "shared" to uris.size)
        if (uris.size > SCAN_SHARED_MAX) tell(text(R.string.scan_shared_first, SCAN_SHARED_MAX))
        if (uris.isEmpty()) return
        val items = ArrayList(uris.take(SCAN_SHARED_MAX))
        val intent = Intent(getApplication<Application>(), io.github.artcraftandroid.pdfcraft.scanner.ScanActivity::class.java)
        intent.type = "image/*"
        if (items.size == 1) {
            intent.action = Intent.ACTION_SEND
            intent.putExtra(Intent.EXTRA_STREAM, items.first())
        } else {
            intent.action = Intent.ACTION_SEND_MULTIPLE
            intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, items)
        }
        intents.trySend(intent)
    }

    /**
     * Native 0.19.0 scanned-page cleanup. Bounded UI page scope, explicit confirm,
     * and no new provider-path writes: native edits the already-open working PDF.
     */
    internal fun enhanceScannedPages(doc: OpenDocument, plan: io.github.artcraftandroid.pdfcraft.ui.viewer.ScanEnhancePlan) {
        if (document !== doc || tools.busy != null || !doc.writable || doc.info.signed ||
            doc.info.readOnlyReason != null || doc.pageCount == 0 ||
            !io.github.artcraftandroid.pdfcraft.ui.viewer.validScanEnhancePlan(plan, doc.pageCount)) {
            fail(text(R.string.scan_enhance_unavailable))
            return
        }
        val eng = engine ?: return
        val generation = doc.info.generation
        viewModelScope.launch {
            if (document !== doc || tools.busy != null || doc.info.generation != generation) return@launch
            tools.busy = text(R.string.scan_enhance_busy)
            try {
                // image by image, with Cancel between them (#646): the engine puts the cleaned
                // images in place only at the end, so a stopped run changes nothing
                val result = watchedTool(eng, doc, "scan_enhance", "page_enhance_scan", mapOf(
                    "doc" to doc.id,
                    "pages" to plan.pages,
                    "level" to plan.level,
                    "edge_shadows" to plan.edgeShadows,
                    "despeckle" to plan.despeckle,
                ), text(R.string.busy_cancel_scan_enhance), ::scanEnhanceLine, pages = plan.pages.size) ?: return@launch
                refresh(doc)
                if (document !== doc) return@launch
                val done = result.optJSONArray("pages_cleaned")?.length() ?: 0
                if (done > 0) {
                    tools.success = SuccessBanner(text(R.string.scan_enhance_finished, done)) { undo(doc) }
                } else {
                    tell(text(R.string.scan_enhance_no_changes))
                }
            } catch (e: MobileException) {
                if (document === doc) fail(e.userMessage)
            } finally {
                tools.busy = null
            }
        }
    }

    // ---- Fill & Sign, Digital signatures: see SigningController ----

    val signing = SigningController(this)

    // ---- Edit PDF, Forms, Form auto-suggestions: see EditController ----

    val editor = EditController(this)

    // ---- Tool jobs: each runs on the phone and saves its result into Downloads ---------------

    /** File pickers for the activity: what the files are for, the types, and whether several may be picked. */
    val filePicks = Channel<FilePickKind>(Channel.BUFFERED)

    /** The Add image photo: the activity has the camera app write it into this file. */
    val cameraShots = Channel<File>(Channel.BUFFERED)

    /** The files gathered for Combine, in order. */
    val combineFiles = androidx.compose.runtime.mutableStateListOf<PickedFile>()

    // A batch owns only fresh cache files and new Downloads rows; source URIs are read-only.
    val batesFiles = androidx.compose.runtime.mutableStateListOf<PickedFile>()
    val batesPicks = Channel<Unit>(Channel.BUFFERED)
    var batesRunning by mutableStateOf(false)
        internal set
    var batesSelectionLoading by mutableStateOf(false)
        internal set
    var batesStatus by mutableStateOf("")
        internal set
    var batesResults by mutableStateOf<List<BatesExportResult>>(emptyList())
        internal set
    internal var batesEpoch = 0L
    internal var batesPendingPick: Long? = null
    internal var batesTask: kotlinx.coroutines.Job? = null

    /** The Add image photo being taken by the camera app; kept in the saved state while the camera is in front (#38). */
    internal var shotFile: File? = saved.get<android.os.Bundle>(IMAGE_SHOT_STATE)?.getString(IMAGE_SHOT_STATE)?.let(::File)

    init {
        saved.setSavedStateProvider(IMAGE_SHOT_STATE) {
            android.os.Bundle().apply { putString(IMAGE_SHOT_STATE, shotFile?.path) }
        }
    }

    /** The camera app came back from the Add image photo: [ok] when it took it. */
    internal fun onImagePhoto(ok: Boolean) {
        val f = shotFile ?: return
        shotFile = null
        editor.imageShot = false
        // after Android closed the app, the document the picture was for isn't open any more
        if (!ok || !f.isFile || f.length() == 0L || editor.imageFor == null) {
            f.delete()
            editor.imageFor = null
            editor.imageAt = null
            return
        }
        // turned upright as the camera meant it (the page keeps no orientation tag), then placed
        viewModelScope.launch {
            val upright = withContext(Dispatchers.IO) {
                runCatching {
                    val bmp = android.graphics.BitmapFactory.decodeFile(f.absolutePath)?.let { rotateForExif(f, it) } ?: return@runCatching f
                    val out = File(f.parentFile, "upright-${f.name}")
                    out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
                    out
                }.getOrDefault(f)
            }
            editor.addImage(Uri.fromFile(upright))
        }
    }

    private fun rotateForExif(f: File, bmp: android.graphics.Bitmap): android.graphics.Bitmap {
        val deg = runCatching {
            when (androidx.exifinterface.media.ExifInterface(f.absolutePath).getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)) {
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (deg == 0f) return bmp
        val m = android.graphics.Matrix().apply { postRotate(deg) }
        return android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    /** Scan's pages go into this document at this (1-based) position instead of a new PDF. */
    var insertScanAt: Pair<OpenDocument, Int>? = null
    private var insertFileAt: Pair<OpenDocument, Int>? = null

    fun pickFiles(kind: FilePickKind) {
        filePicks.trySend(kind)
    }

    /** Files picked for [kind]. */
    fun onFilesPicked(kind: FilePickKind, uris: List<Uri>) {
        if (uris.isEmpty()) {
            // no file was chosen for the tool either (#1248)
            if (kind == FilePickKind.Open) home.pendingTool = null
            return
        }
        when (kind) {
            FilePickKind.Combine -> viewModelScope.launch {
                val picked = withContext(Dispatchers.IO) { uris.map { u -> PickedFile(u, files.displayNameRaw(u), files.size(u)) } }
                combineFiles.addAll(picked.filter { p -> combineFiles.none { it.uri == p.uri } })
                if (tools.toolScreen !is ToolScreen.Combine) tools.toolScreen = ToolScreen.Combine(null)
            }
            FilePickKind.Create -> tools.createFrom(uris)
            FilePickKind.Insert -> {
                val (doc, at) = insertFileAt ?: return
                insertFileAt = null
                insertPdfPages(doc, at, uris.first())
            }
            FilePickKind.Open -> open(uris.first())
            FilePickKind.MarkImage -> viewModelScope.launch {
                val f = withContext(Dispatchers.IO) { runCatching { copyInForEngine(uris.first()) }.getOrNull() }
                if (f == null) { fail(text(R.string.msg_that_file_unreadable)); return@launch }
                docTools.clearMarkImage()
                docTools.markImage = f
            }
            FilePickKind.Attach -> {
                val doc = docTools.attachTo ?: return
                docTools.attachTo = null
                viewModelScope.launch {
                    val uri = uris.first()
                    val f = withContext(Dispatchers.IO) { runCatching { copyIn(uri) }.getOrNull() }
                    if (f == null) fail(text(R.string.msg_that_file_unreadable))
                    else docTools.attachPrompt = AttachPrompt(doc, f, f.name)
                }
            }
            FilePickKind.Replace -> {
                val (doc, pages) = docTools.replaceTarget ?: return
                docTools.replaceTarget = null
                viewModelScope.launch {
                    val f = withContext(Dispatchers.IO) { runCatching { copyIn(uris.first()) }.getOrNull() }
                    if (f == null) fail(text(R.string.msg_that_file_unreadable))
                    else docTools.replacePrompt = ReplacePrompt(doc, pages, f)
                }
            }
            FilePickKind.Library -> study.onLibraryPicked(uris)
            FilePickKind.DigitalId -> viewModelScope.launch {
                val uri = uris.first()
                val picked = withContext(Dispatchers.IO) { runCatching { copyIn(uri) }.getOrNull() }
                if (picked == null) fail(text(R.string.msg_that_file_unreadable))
                else signing.idImport = io.github.artcraftandroid.pdfcraft.ui.viewer.IdImport(picked, picked.name, wrong = false)
            }
        }
    }

    private fun insertPdfPages(doc: OpenDocument, at: Int, uri: Uri) {
        viewModelScope.launch {
            val file = try {
                withContext(Dispatchers.IO) { copyIn(uri) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(text(R.string.msg_that_file_unreadable))
                return@launch
            }
            // a file with a password is asked for it, and its pages come from a copy without one
            val eng = engine
            val pages = try {
                if (eng == null || !withContext(Dispatchers.IO) { mayBeEncrypted(file) }) file else unlockedPages(eng, file)
            } catch (e: MobileException) {
                fail(e.userMessage)
                null
            }
            if (pages == null) {
                dropPicked(listOf(file))
                return@launch
            }
            runTool(doc, "page_insert_file", mapOf("path" to pages.absolutePath, "at" to at), onSettled = {
                // the copy without a password must not stay behind either
                dropPicked(listOf(file, pages).distinct())
            })
        }
    }

    fun pickInsertFile(doc: OpenDocument, at: Int) {
        insertFileAt = doc to at
        pickFiles(FilePickKind.Insert)
    }

    /** Delete picked copies made by [copyIn] (each in its own folder). */
    internal fun dropPicked(picked: List<File>) {
        viewModelScope.launch(NonCancellable + Dispatchers.IO) { picked.forEach { it.parentFile?.deleteRecursively() } }
    }

    /** A copy of a picked file in the app's cache, under its own name. */
    internal fun copyIn(uri: Uri): File {
        val dir = File(getApplication<Application>().cacheDir, "picked/${System.nanoTime()}").apply { mkdirs() }
        val out = File(dir, files.displayNameRaw(uri))
        try {
            files.copyToRead(uri, out)
        } catch (e: Exception) {
            dir.deleteRecursively()
            // named, since it may be one of several; a full phone keeps its own words
            if (e is SecurityException || e is java.io.FileNotFoundException) throw java.io.IOException(text(R.string.msg_named_file_unreadable, out.name), e)
            throw e
        }
        return out
    }

    /** [copyIn] for a file the engine makes pages from: a HEIC, WebP or AVIF picture is converted first (#1277). */
    internal fun copyInForEngine(uri: Uri): File {
        val file = copyIn(uri)
        try {
            return io.github.artcraftandroid.pdfcraft.engine.Pictures.forEngine(file)
        } catch (e: Exception) {
            file.parentFile?.deleteRecursively()
            throw java.io.IOException(text(R.string.msg_named_file_unreadable, file.name), e)
        }
    }

    /** [uri] as it is now when it is open here with changes its file doesn't have yet, else null (#1277). */
    private suspend fun openedCopy(uri: Uri): File? {
        val eng = engine ?: return null
        val doc = (listOfNotNull(document) + tabs.tabs.mapNotNull { it.doc }).firstOrNull { (it.source ?: Uri.fromFile(it.file)) == uri } ?: return null
        if (!doc.info.dirty && !doc.notWrittenBack && doc.pendingEdits.value <= 0) return null
        kotlinx.coroutines.withTimeoutOrNull(PENDING_EDITS_WAIT_MS) { doc.pendingEdits.first { it <= 0 } }
        val out = withContext(Dispatchers.IO) {
            val dir = File(getApplication<Application>().cacheDir, "picked/${System.nanoTime()}").apply { mkdirs() }
            File(dir, files.displayNameRaw(uri))
        }
        saveMutex.withLock { eng.tool("doc_save", mapOf("doc" to doc.id, "path" to out.absolutePath, "copy" to true)) }
        return out
    }

    /**
     * Run [block] with the busy dialog showing [message]; failures are told in a snackbar. The
     * dialog shows the time that has passed after a few seconds (#614); [fileBytes], the size of
     * the file a job without a count works on, adds a line saying a large file takes a while.
     */
    internal fun job(message: String, fileBytes: Long = 0L, block: suspend (Engine) -> Unit) {
        val eng = engine ?: return
        viewModelScope.launch {
            tools.busy = message
            tools.busyNote = busyLargeFileNote(fileBytes)
            try {
                block(eng)
            } catch (e: Exception) {
                fail(e.userMessage)
            } finally {
                tools.busy = null
                tools.busyProgress = null
                tools.busyCancel = null
                tools.busyCancelNote = null
                tools.busyCancelLabel = null
            }
        }
    }

    /**
     * Offer Cancel in the busy dialog (#614) for a job that can stop between pages or files;
     * [note] says what Cancel keeps. The loop reads [JobStop.asked] before each step.
     */
    internal fun offerCancel(note: String, onAsked: () -> Unit = {}): JobStop {
        val stop = JobStop()
        tools.busyCancel = { stop.asked = true; onAsked() }
        tools.busyCancelNote = note
        return stop
    }

    /** The job reached a step it cannot stop in: Cancel goes (#614). */
    internal fun withdrawCancel() {
        tools.busyCancel = null
        tools.busyCancelNote = null
    }

    /** Copy the picked [uris] in, counting "file n of m" in the busy dialog, and stopping when [stop] is asked (#614). */
    internal suspend fun copyInCounted(uris: List<Uri>, copies: MutableList<File>, stop: JobStop): List<String>? {
        val paths = mutableListOf<String>()
        for ((i, u) in uris.withIndex()) {
            if (stop.asked) return null
            tools.busyProgress = i to uris.size
            val copy = openedCopy(u) ?: withContext(Dispatchers.IO) { copyInForEngine(u) }
            copies += copy
            paths += copy.absolutePath
        }
        tools.busyProgress = uris.size to uris.size
        return paths
    }

    /** [job] on [doc]'s file: its size for the busy dialog's note (#614). */
    internal fun docJob(doc: OpenDocument, message: String, block: suspend (Engine) -> Unit) = job(message, doc.info.fileSize.toLong(), block)

    /** Put [file] into Downloads as [name] and say so, with Open. */
    internal suspend fun deliver(file: File, name: String, mime: String = "application/pdf", lead: String? = null) {
        val bytes = file.length()
        val uri = try {
            Diag.measure(DiagArea.Pages, "save_to_downloads", "bytes" to bytes, "pdf" to (mime == "application/pdf")) {
                withContext(Dispatchers.IO) { files.saveToDownloads(file, name, mime).also { file.delete() } }
            }
        } catch (e: Exception) {
            Diag.failure(DiagArea.Pages, "save_to_downloads", e)
            throw e
        }
        val size = withContext(Dispatchers.IO) { files.size(uri) }
        val saved = (size?.let { text(R.string.msg_saved_downloads_size, name, io.github.artcraftandroid.pdfcraft.ui.viewer.formatSize(it)) } ?: text(R.string.msg_saved_downloads, name))
            .let { if (lead != null) "$lead $it" else it }
        if (mime == "application/pdf") tell(saved, text(R.string.common_open)) { open(uri) }
        else tell(saved, text(R.string.common_open)) {
            intents.trySend(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
        }
    }

    internal fun tempFile(ext: String) = File(getApplication<Application>().cacheDir, "out-${System.nanoTime()}.$ext")

    /** Compress ▸ Advanced, as last used (remembered). */
    var compressOptions by mutableStateOf(loadCompressOptions())
        internal set

    private fun loadCompressOptions(): CompressOptions = CompressOptions(
        enabled = settings.appPrefs.getBoolean("compress.advanced", false),
        targetMb = settings.appPrefs.getFloat("compress.targetMb", 0f).toDouble().takeIf { it > 0 },
        ppi = settings.appPrefs.getInt("compress.ppi", 150),
        quality = settings.appPrefs.getInt("compress.quality", 60),
        mobile = settings.appPrefs.getBoolean("compress.mobile", false),
        removeInvalidLinks = settings.appPrefs.getBoolean("compress.removeInvalidLinks", true),
        discardFormActions = settings.appPrefs.getBoolean("compress.discardFormActions", false),
        discardTags = settings.appPrefs.getBoolean("compress.discardTags", false),
        discardAlternateImages = settings.appPrefs.getBoolean("compress.discardAlternateImages", true),
    )

    /**
     * Run engine tool [name] on [doc] with a [io.github.artcraftandroid.pdfcraft.core.ToolJob]
     * (#634): the busy dialog says what [line] makes of each step the tool reports, with a bar for
     * the whole run, and offers Cancel with [cancelNote]. Returns the tool's result, or null when
     * the person stopped it; the tool then wrote nothing and changed no document. Any other
     * failure is thrown, as from [Engine.tool]. Logs `job_end` with [job], how it ended
     * (`finished`, `stopped`, `failed`), its time, the file's size and its page count, and where a
     * stopped run was. With no [doc] (Combine), [bytes] and [pages] say what the job worked on.
     * [run] calls the tool with the job; by default it is [Engine.tool], and a job that checks the
     * document in the same command as the tool (Contents from headings, #652) calls it itself.
     */
    internal suspend fun watchedTool(
        eng: Engine,
        doc: OpenDocument?,
        job: String,
        name: String,
        args: Map<String, Any?>,
        cancelNote: String,
        line: (stage: String, done: Int, total: Int) -> JobLine?,
        bytes: Long = doc?.info?.fileSize?.toLong() ?: 0L,
        pages: Int = doc?.pageCount ?: 0,
        run: suspend (io.github.artcraftandroid.pdfcraft.core.ToolJob) -> JSONObject = { eng.tool(name, args, it) },
    ): JSONObject? {
        val work = io.github.artcraftandroid.pdfcraft.core.ToolJob()
        val stop = offerCancel(cancelNote) { work.cancel() }
        val own = tools.busy
        val watching = viewModelScope.launch {
            while (true) {
                val p = work.progress()
                if (p.steps > 0uL) {
                    val l = line(p.stage, p.done.toInt(), p.total.toInt())
                    tools.busy = l?.let { io.github.artcraftandroid.pdfcraft.text(it.res, *it.args.toTypedArray()) } ?: own
                    tools.busyProgress = p.percent.toInt() to 100
                }
                kotlinx.coroutines.delay(JOB_WATCH_MS)
            }
        }
        val started = System.nanoTime()
        fun end(outcome: String) {
            val p = work.progress()
            jobEnd(job, doc, outcome, started, bytes, pages, p.stage, p.done.toInt(), p.total.toInt(), p.percent.toInt())
        }
        return try {
            run(work).also { end("finished") }
        } catch (e: MobileException) {
            if (!stop.asked) {
                end("failed")
                throw e
            }
            end("stopped")
            null
        } finally {
            watching.cancel()
            withdrawCancel()
            tools.busyProgress = null
        }
    }

    /**
     * The `job_end` log line (#634): [job], how it ended (`finished`, `stopped`, `failed`), the
     * time since [started] (System.nanoTime), the file's [bytes] and [pages], and the last step.
     * Never a file name.
     */
    internal fun jobEnd(job: String, doc: OpenDocument?, outcome: String, started: Long, bytes: Long, pages: Int,
                        stage: String, done: Int, total: Int, percent: Int) {
        Diag.event(DiagArea.Pages, "job_end", "job" to job, "doc" to (doc?.diagNumber ?: -1), "outcome" to outcome,
            "ms" to (System.nanoTime() - started) / 1_000_000, "bytes" to bytes, "pages" to pages,
            "stage" to stage, "done" to done, "total" to total, "percent" to percent)
    }


    // ---- Flashcards, Library, Study sessions, Study digest, Notebooks: see StudyController ----

    val study = StudyController(this)

    // ---- Organize:, Layers, attachments, Document properties: see DocumentToolsController ----

    val docTools = DocumentToolsController(this)

    /** Unlock PDF (#517). */
    internal val unlock = UnlockState()

    // ---- Home, Files: see HomeController ----

    val home = HomeController(this)

    // ---- Note margins, Handwriting to text, Lecture recording: see NoteTakingController ----

    val noteTaking = NoteTakingController(this)

    // ---- Backups (#145) and version history: see BackupController ----

    val backups = BackupController(this)

    // ---- Scanned documents' folders and optional sync (#1069): see ScanShelfController ----

    val scanShelf = ScanShelfController(this)

    // ---- The scanner's testing options and scans kept for testing (#288): see ScanLabController ----

    internal val scanLab = ScanLabController(this)

    // ---- A PDF's pages edited again in the scanner from the viewer (#877): see ViewerScanEdit ----

    internal val viewerScanEdit = ViewerScanEdit(this)
}

/** The most files Create PDF converts at once. */
internal const val MAX_CREATE_FILES = 50

/** A green banner saying a job worked, with the way to undo it. */
class SuccessBanner(val text: String, val undo: (() -> Unit)?)

/** Recognize text waiting for its pages: [page] is the one in view (0-based). */

/** A file for the activity to print; [deleteWhenDone]: a temporary copy (an unlocked one) the job deletes (#105). */
data class PrintJob(val file: File, val name: String, val deleteWhenDone: Boolean)

/** XFDF, as Acrobat registers it: what shared comment files are sent as. */
const val XFDF_MIME = "application/vnd.adobe.xfdf"

/** The largest XFDF or FDF file imported (a PDF to take comments from may be larger). */
internal const val MAX_COMMENT_FILE_BYTES = 64L * 1024 * 1024

/** What Export notes writes. */
enum class DigestFormat(@androidx.annotation.StringRes val label: Int) {
    Markdown(R.string.digest_markdown),
    MarkdownImages(R.string.digest_markdown_images),
    Csv(R.string.digest_csv),
    Pdf(R.string.digest_pdf),
}

/** Files past this size are not copied for the library index. */
internal const val MAX_INDEX_BYTES = 300L * 1024 * 1024

/** Indexing stops once the search index takes this much of the phone (#1230). */
internal const val MAX_INDEX_TOTAL_BYTES = 500L * 1024 * 1024

/** A flashcard being written: its deck (document URI), page, sides, and its id when editing one. */
/** A document offered for Study once (#560): a study tool ([reason]) was used on it and it had no category. */
data class StudySuggestion(val uri: String, val name: String, val reason: String, val docNumber: Int)

data class CardDraft(val deck: String, val deckName: String, val page: Int, val front: String, val back: String, val id: String?)

/** A review session: the cards still due in it, in order, and how many were reviewed. */
class ReviewSession(val deck: String?, val deckName: String) {
    val queue = androidx.compose.runtime.mutableStateListOf<io.github.artcraftandroid.pdfcraft.engine.Flashcard>()
    var all by mutableStateOf<List<io.github.artcraftandroid.pdfcraft.engine.Flashcard>>(emptyList())
    var reviewed by mutableStateOf(0)

    /** The cards answered in this session: one comes back only from the queue, not because a slow write still shows it due. */
    val rated = HashSet<String>()
}

/** Where a note margin goes. */
enum class MarginSide { Right, Bottom, Both }

/**
 * Whether a save leaves the original for a later save (#97): only when asked to, and only when
 * there is an original apart from the working file to write (a provider document, or another file).
 */
internal fun writeBackWaits(deferWriteBack: Boolean, scheme: String?, sourcePath: String?, workingPath: String): Boolean =
    deferWriteBack && (scheme == "content" || (scheme == "file" && sourcePath != null && sourcePath != workingPath))

/** How many files shared together open at once (#1326): as many as Recent keeps of a chat app's files. */
private const val MAX_SHARED_OPEN = io.github.artcraftandroid.pdfcraft.engine.MAX_ONE_VISIT_IN_RECENT

/** Longest a save waits for edits still being applied (#597). */
private const val PENDING_EDITS_WAIT_MS = 15_000L

/** Wait until no edit of [pending] is on its way, at most [timeoutMs]; whether none is. */
internal suspend fun pendingEditsSettle(pending: kotlinx.coroutines.flow.StateFlow<Int>, timeoutMs: Long): Boolean =
    kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { pending.first { it <= 0 } } != null

/** One edit on its way to [doc]'s engine (#597): counted from now until [done], once. */
internal class PendingEdit(private val doc: OpenDocument) {
    private var open = true

    init {
        doc.pendingEdits.update { it + 1 }
    }

    fun done() {
        if (!open) return
        open = false
        doc.pendingEdits.update { it - 1 }
    }
}

/**
 * The engine's save stages (#595) as log fields, in the order they ran: `build_ms`, `check_open_ms`,
 * `check_pages_ms`, `write_ms`, `reopen_ms` and `refresh_ms` (stage names are code constants).
 */
internal fun saveStageFields(out: JSONObject): Array<Pair<String, Any?>> {
    val stages = out.optJSONArray("save_timings") ?: return emptyArray()
    return Array(stages.length()) { i ->
        val stage = stages.optJSONObject(i)
        (stage?.optString("stage").orEmpty().removePrefix("save_") + "_ms") to stage?.optLong("duration_ms")
    }
}
