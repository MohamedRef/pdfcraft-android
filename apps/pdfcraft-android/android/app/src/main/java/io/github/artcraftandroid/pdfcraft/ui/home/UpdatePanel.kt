package io.github.artcraftandroid.pdfcraft.ui.home

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.engine.Diag
import io.github.artcraftandroid.pdfcraft.engine.DiagArea
import io.github.artcraftandroid.pdfcraft.engine.DiagClass
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal const val KNOWN_LIMITS = "Known limits"

internal data class UpdateNoteSection(val title: String, val entries: List<UpdateNote>)

/** One change as plain text, with the parts of it that link to GitHub. */
internal data class UpdateNote(val text: String, val links: List<UpdateNoteLink> = emptyList()) {
    fun annotated(linkColor: Color, onLink: (String) -> Unit): AnnotatedString = buildAnnotatedString {
        append(text)
        for (link in links) {
            addLink(LinkAnnotation.Clickable(link.url, TextLinkStyles(SpanStyle(color = linkColor))) { onLink(link.url) }, link.start, link.end)
        }
    }
}

internal data class UpdateNoteLink(val start: Int, val end: Int, val url: String)

private const val MAX_NOTE = 800
private val NOTE_LINK = Regex("""\[([^]]+)]\(([^)]*)\)|(?<![\w/&])#(\d{1,6})\b""")

/**
 * A note's Markdown as text and links: `[label](url)`, and a bare `#123`, which is one of the app's
 * issues or pull requests (GitHub sends an issue address on to the pull request). Only GitHub
 * addresses stay links; the label of any other shows as text.
 */
internal fun updateNote(markdown: String): UpdateNote {
    val source = markdown.replace("**", "").replace("`", "").trim()
    val text = StringBuilder()
    val links = mutableListOf<UpdateNoteLink>()
    var from = 0
    for (m in NOTE_LINK.findAll(source)) {
        text.append(source, from, m.range.first)
        from = m.range.last + 1
        val number = m.groupValues[3]
        val label = if (number.isEmpty()) m.groupValues[1] else m.value
        val url = if (number.isEmpty()) m.groupValues[2] else "$APP_REPO/issues/$number"
        if (url.startsWith("https://github.com/")) links += UpdateNoteLink(text.length, text.length + label.length, url)
        text.append(label)
    }
    text.append(source, from, source.length)
    return UpdateNote(text.toString().take(MAX_NOTE), links.filter { it.end <= MAX_NOTE })
}

/** A bounded, user-friendly view of the authored release notes, not GitHub's auto-generated PR appendix. */
internal fun updateNoteSections(markdown: String): List<UpdateNoteSection> {
    val groups = linkedMapOf<String, MutableList<UpdateNote>>()
    var current: String? = null
    for (line in markdown.lineSequence()) {
        val heading = line.trim()
        if (heading.startsWith("## ")) {
            val title = heading.removePrefix("## ").trim()
            current = when (title.lowercase(java.util.Locale.ROOT)) {
                "new features", "features" -> "New features"
                "fixes", "bug fixes", "fixes and improvements" -> "Fixes"
                "improvements" -> "Improvements"
                "known limits and testing", "known limitations", "known issues", "important known issues and validation limits" -> KNOWN_LIMITS
                else -> null
            }
            if (current != null) groups.getOrPut(current) { mutableListOf() }
            continue
        }
        val section = current ?: continue
        val content = line.trim()
        if (content.startsWith("- ") && groups.getValue(section).size < 25) {
            val note = updateNote(content.removePrefix("- "))
            if (note.text.isNotBlank()) groups.getValue(section).add(note)
        }
    }
    return groups.map { UpdateNoteSection(it.key, it.value) }.filter { it.entries.isNotEmpty() }
}

@Composable
internal fun UpdatePanel(showTitle: Boolean = true) {
    val colors = pdfColors
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    // The check and the download outlive this screen: leaving About must not stop a download (#193).
    val appContext = context.applicationContext
    var checking by UpdaterState::checking
    var candidate by UpdaterState::candidate
    var message by UpdaterState::message
    var downloading by UpdaterState::downloading
    var progress by UpdaterState::progress
    var cachedBytes by UpdaterState::cachedBytes
    var verifiedApk by UpdaterState::verifiedApk
    var downloadJob by UpdaterState::downloadJob
    val leave = rememberLeaving()

    if (showTitle) Text(stringResource(R.string.updater_title), color = colors.accent, fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 8.dp))
    Text(
        stringResource(R.string.updater_description),
        color = colors.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
    )
    TextButton(
        enabled = !checking && !downloading,
        modifier = Modifier.padding(horizontal = 12.dp),
        onClick = { UpdaterState.check(appContext) },
    ) { Text(stringResource(if (checking) R.string.updater_checking else R.string.updater_check), color = colors.accent) }

    candidate?.let { update ->
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surface)
                .border(1.dp, colors.divider, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.updater_available), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.accent)
            Text("${update.version} (${update.apkVersionCode})", fontSize = 22.sp,
                fontWeight = FontWeight.Bold, color = colors.text)
            Text(
                stringResource(R.string.updater_build_details, update.channel, update.publishedAt.take(10), readableMegabytes(update.size)),
                fontSize = 12.sp, color = colors.textSecondary,
            )
            val sections = remember(update.notes) { updateNoteSections(update.notes) }
            if (sections.isNotEmpty()) {
                Text(stringResource(R.string.updater_whats_new), fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    color = colors.text, modifier = Modifier.padding(top = 6.dp))
                ReleaseNotes(sections, update.version, leave)
            } else if (update.notes.isNotBlank()) {
                Text(update.notes.take(1000), color = colors.textSecondary, fontSize = 13.sp)
            }
            TextButton(onClick = {
                uriHandler.openUri("$APP_REPO/releases/tag/v${update.version}")
            }) {
                Text(stringResource(R.string.updater_release_details), color = colors.accent)
            }

            if (verifiedApk == null) {
                if (downloading || cachedBytes > 0L) {
                    val fraction = (progress / 100f).coerceIn(0f, 1f)
                    Box(
                        Modifier.fillMaxWidth().height(8.dp)
                            .clip(RoundedCornerShape(8.dp)).background(colors.divider),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(fraction).height(8.dp)
                                .clip(RoundedCornerShape(8.dp)).background(colors.accent),
                        )
                    }
                    Text(
                        stringResource(R.string.updater_progress, progress, readableMegabytes(if (downloading) update.size * progress / 100L else cachedBytes), readableMegabytes(update.size)),
                        color = colors.textSecondary, fontSize = 12.sp,
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    PrimaryButton(
                        enabled = !downloading && !checking,
                        onClick = {
                            UpdaterState.download(appContext)
                        },
                        label = stringResource(if (cachedBytes > 0L) R.string.updater_resume else R.string.updater_download),
                    )
                    if (downloading) {
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { downloadJob?.cancel() }) {
                            Text(stringResource(R.string.updater_pause), color = colors.text)
                        }
                    }
                }
                // A browser uses Android's regular external download path when an ISP/CDN
                // route blocks only the app's own HTTPS client. The URL was verified by
                // parseUpdates against the exact official GitHub release asset.
                TextButton(
                    enabled = !downloading,
                    onClick = {
                        try {
                            uriHandler.openUri(update.downloadUrl)
                        } catch (_: Exception) {
                            message = context.getString(R.string.updater_browser_open_error)
                        }
                    },
                ) {
                    Text(stringResource(R.string.updater_download_browser), color = colors.accent)
                }
                Text(
                    stringResource(R.string.updater_browser_notice),
                    fontSize = 12.sp, color = colors.textSecondary,
                )
            } else {
                Text(stringResource(R.string.updater_apk_ready), color = colors.accent, fontWeight = FontWeight.SemiBold)
                PrimaryButton(label = stringResource(R.string.updater_install), onClick = {
                    try {
                        val launched = openVerifiedApkInstaller(context, verifiedApk!!)
                        UpdaterState.needsInstallPermission = !launched
                        Diag.event(DiagArea.Update, "install", "launched" to launched)
                        message = context.getString(if (launched) R.string.updater_confirm_install else R.string.updater_allow_install)
                    } catch (e: Exception) {
                        Diag.failure(DiagArea.Update, "install", e)
                        message = e.updaterMessage(context, R.string.updater_installer_error)
                    }
                })
                // Android's "Install unknown apps" page for PdfCraft, in one tap (#193)
                if (UpdaterState.needsInstallPermission && !context.packageManager.canRequestPackageInstalls()) {
                    TextButton(onClick = {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${context.packageName}"))
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }) { Text(stringResource(R.string.updater_open_settings), color = colors.accent) }
                }
            }
        }
    }
    message?.let {
        Text(it, fontSize = 13.sp, color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
    }
    Text(stringResource(R.string.updater_install_notice),
        color = colors.textSecondary, fontSize = 12.sp,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
}

internal fun updaterSectionTitle(name: String): Int = when (name) {
    "New features" -> R.string.updater_features
    "Fixes" -> R.string.updater_fixes
    "Improvements" -> R.string.updater_improvements
    KNOWN_LIMITS -> R.string.updater_limits
    else -> R.string.updater_whats_new
}

/**
 * The updater's state and its running check or download, kept for the life of the app process
 * instead of the About screen, so going back or closing Settings never cancels a download and the
 * progress is still there on return.
 */
internal object UpdaterState {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var needsInstallPermission by mutableStateOf(false)

    private fun prefs(context: Context) = context.getSharedPreferences("updater", Context.MODE_PRIVATE)

    private var installedByStore: Boolean? = null

    /** False when F-Droid installed PdfCraft (#1110): F-Droid updates it, so it never checks or downloads. */
    fun enabled(context: Context): Boolean =
        !(installedByStore ?: storeUpdates(installerPackage(context.applicationContext)).also { installedByStore = it })

    /** Whether PdfCraft looks for an update once a day when it opens (#193); on unless turned off. */
    fun autoCheckOn(context: Context) = prefs(context).getBoolean("autoCheck", true)

    fun setAutoCheck(context: Context, on: Boolean) = prefs(context).edit().putBoolean("autoCheck", on).apply()

    /** At most once a day, and only when the switch is on: a quiet check whose only sign is an update found. */
    fun autoCheck(context: Context, now: Long = System.currentTimeMillis()) {
        val app = context.applicationContext
        if (!enabled(app) || !autoCheckOn(app) || candidate != null || !autoCheckDue(prefs(app).getLong("lastCheck", 0L), now)) return
        check(app, quiet = true)
    }

    const val RESULT_CURRENT = "current"

    /** When the last check ran (0 for never) and what it found: [RESULT_CURRENT], "found" or "error" (#463). */
    fun lastCheck(context: Context): Pair<Long, String> {
        val p = prefs(context.applicationContext)
        return p.getLong("lastCheck", 0L) to (p.getString("lastResult", null) ?: "")
    }

    private fun recordResult(context: Context, result: String) = prefs(context).edit().putString("lastResult", result).apply()

    /** Look for a newer release; [quiet] (the daily check) leaves the message alone. */
    fun check(context: Context, quiet: Boolean = false) {
        val app = context.applicationContext
        if (!enabled(app) || checking || downloading) return
        checking = true
        if (!quiet) message = null
        prefs(app).edit().putLong("lastCheck", System.currentTimeMillis()).apply()
        val started = android.os.SystemClock.elapsedRealtime()
        scope.launch {
            try {
                val installed = installedVersionCode(app)
                if (!receivesGitHubApkUpdates(installed)) {
                    Diag.event(DiagArea.Update, "check", "auto" to quiet, "other_build" to true)
                    candidate = null
                    verifiedApk = null
                    if (!quiet) message = app.getString(R.string.updater_other_build)
                    return@launch
                }
                val found = fetchApkUpdates(installed).firstOrNull()
                // a partial download of a superseded release can never finish: removed (#109)
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    runCatching { cleanUpdateFiles(app, installed, keepSha256 = found?.sha256 ?: "") }
                }
                candidate = found
                verifiedApk = null
                cachedBytes = found?.let { apkCachedBytes(app, it) } ?: 0L
                progress = if (found == null) 0 else (cachedBytes * 100L / found.size).toInt()
                recordResult(app, if (found == null) RESULT_CURRENT else "found")
                if (!quiet) message = if (found == null) app.getString(R.string.updater_no_updates) else null
                Diag.event(DiagArea.Update, "check", "auto" to quiet, "found" to (found != null), "cached_bytes" to cachedBytes, "ms" to android.os.SystemClock.elapsedRealtime() - started)
            } catch (e: Exception) {
                Diag.failure(DiagArea.Update, "check", e)
                recordResult(app, "error")
                if (!quiet) message = app.getString(R.string.updater_check_error)
            } finally {
                checking = false
            }
        }
    }

    /** Whether the app is on screen; MainActivity reports pause and resume (#596). */
    private var inForeground = true
    /** The app went to the background while the running download was on. */
    private var leftDuringDownload = false
    /** A download stopped by the background network cut, to resume when the app is back. */
    private var resumeOnReturn = false

    /** MainActivity's onPause and onResume: resumes a download that the background stopped (#596). */
    fun onForeground(context: Context, on: Boolean) {
        inForeground = on
        if (!on) {
            if (downloading) leftDuringDownload = true
            return
        }
        if (resumeOnReturn && !downloading && candidate != null) {
            resumeOnReturn = false
            Diag.event(DiagArea.Update, "download_resume", "auto" to true, "cached_bytes" to cachedBytes)
            download(context)
        }
    }

    /** Download and verify [candidate], continuing from saved bytes. */
    fun download(context: Context) {
        val update = candidate ?: return
        if (downloading) return
        val app = context.applicationContext
        downloading = true
        message = null
        resumeOnReturn = false
        leftDuringDownload = !inForeground
        downloadJob = scope.launch {
            try {
                verifiedApk = downloadAndVerifyApk(app, update) { percent -> progress = percent }
                cachedBytes = update.size
                message = app.getString(R.string.updater_download_verified)
                Diag.event(DiagArea.Update, "download", "outcome" to "verified", "bytes" to update.size)
            } catch (_: CancellationException) {
                Diag.event(DiagArea.Update, "download", "outcome" to "paused", "progress" to progress)
                cachedBytes = apkCachedBytes(app, update)
                progress = (cachedBytes * 100L / update.size).toInt()
                message = app.getString(R.string.updater_paused)
            } catch (e: Exception) {
                val left = leftDuringDownload || !inForeground
                Diag.failure(DiagArea.Update, "download", e)
                cachedBytes = apkCachedBytes(app, update)
                progress = (cachedBytes * 100L / update.size).toInt()
                val resume = apkResumesOnReturn(e, left)
                Diag.event(
                    DiagArea.Update, "download", "outcome" to if (resume) "paused_background" else "failed",
                    "background" to left, "cause" to DiagClass(e.cause ?: e), "progress" to progress,
                )
                if (resume) {
                    message = app.getString(R.string.updater_paused_background)
                    resumeOnReturn = true
                } else {
                    message = e.updaterMessage(app, R.string.updater_interrupted)
                }
            } finally {
                downloading = false
                downloadJob = null
                // back on screen before the failure arrived: resume now rather than on the next return
                if (resumeOnReturn && inForeground) onForeground(app, true)
            }
        }
    }

    var checking by mutableStateOf(false)
    var candidate by mutableStateOf<ApkUpdate?>(null)
    var message by mutableStateOf<String?>(null)
    var downloading by mutableStateOf(false)
    var progress by mutableIntStateOf(0)
    var cachedBytes by mutableLongStateOf(0L)
    var verifiedApk by mutableStateOf<File?>(null)
    var downloadJob by mutableStateOf<Job?>(null)
}

/** The daily check is due when the last one was a day ago or more, or the clock went back. */
internal fun autoCheckDue(lastCheck: Long, now: Long): Boolean =
    now < lastCheck || now - lastCheck >= 24L * 60 * 60 * 1000

/** A settings page's filled button: the one next step (Download update, Install update, Choose a backup folder) (#193). */
@Composable
internal fun PrimaryButton(label: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = pdfColors
    Box(
        modifier.padding(vertical = 4.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
            .background(if (enabled) c.accent else c.divider)
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (enabled) c.onAccent else c.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
}
