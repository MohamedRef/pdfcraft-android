package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.pdfcraft.R
import io.github.artcraftandroid.pdfcraft.core.CommentInfo
import io.github.artcraftandroid.pdfcraft.text
import io.github.artcraftandroid.pdfcraft.ui.AppViewModel
import io.github.artcraftandroid.pdfcraft.ui.LucideIcons
import io.github.artcraftandroid.pdfcraft.ui.OpenDocument
import io.github.artcraftandroid.pdfcraft.ui.PdfSheet
import io.github.artcraftandroid.pdfcraft.ui.pdfColors
import kotlinx.coroutines.launch
import androidx.compose.material3.minimumInteractiveComponentSize

/** A voice comment to record at [at]. */
class VoicePrompt(val doc: OpenDocument, val at: PagePoint)

/**
 * Record voice comment: recording starts at once, with a timer and a live waveform, and a stop
 * button. After stopping, the recording can be played back before it is posted, recorded again or
 * thrown away. Closing the sheet keeps what was recorded and posts it; only Delete throws it away.
 */
@Composable
fun VoiceSheet(vm: AppViewModel, prompt: VoicePrompt) {
    val c = pdfColors
    val scope = rememberCoroutineScope()
    val file = remember(prompt) { vm.commenting.voiceFile() }
    val recorder = remember(prompt) { VoiceRecorder(file, scope) }
    val player = remember(prompt) { VoicePlayer(scope) }
    var recorded by remember(prompt) { mutableStateOf(false) }
    var warned by remember(prompt) { mutableStateOf(false) }
    var closing by remember(prompt) { mutableStateOf(false) }

    fun begin() {
        recorded = false
        warned = false
        player.release()
        if (!recorder.start()) {
            vm.commenting.voicePrompt = null
            vm.fail(text(R.string.voice_mic_failed))
        }
    }

    fun stop() = scope.launch {
        recorder.stop()
        recorded = player.load(file)
        if (!recorded) vm.tell(text(R.string.voice_nothing_recorded))
    }

    fun close() {
        if (closing) return
        closing = true
        // also just after a stop, before the recording is ready to play
        if (recorder.recording || (!recorded && recorder.elapsedMs > 0)) {
            scope.launch {
                recorder.stop()
                if (recorder.elapsedMs > 0) vm.commenting.postVoice(prompt, file)
                else {
                    file.delete()
                    vm.commenting.voicePrompt = null
                }
            }
        } else if (recorded) {
            player.release()
            vm.commenting.postVoice(prompt, file)
        } else {
            player.release()
            file.delete()
            vm.commenting.voicePrompt = null
        }
    }

    LaunchedEffect(prompt) { begin() }
    // stopped by the time limit
    LaunchedEffect(recorder.recording) {
        if (!recorder.recording && recorder.elapsedMs >= VOICE_MAX_MS && !recorded) stop()
    }
    // stopped by itself: the microphone or the storage failed. What was recorded can be posted.
    LaunchedEffect(recorder.failures) {
        if (recorder.failures == 0 || closing) return@LaunchedEffect
        recorder.stop()
        recorded = recorder.elapsedMs > 0 && player.load(file)
        if (recorded) vm.fail(text(R.string.voice_broken_off))
        else {
            file.delete()
            vm.commenting.voicePrompt = null
            vm.fail(text(R.string.voice_mic_failed))
        }
    }
    LaunchedEffect(recorder.elapsedMs >= VOICE_WARN_MS) {
        if (recorder.elapsedMs >= VOICE_WARN_MS && !warned) {
            warned = true
            vm.tell(text(R.string.voice_limit_warning))
        }
    }
    DisposableEffect(prompt) { onDispose { player.release() } }

    PdfSheet(onDismiss = ::close, dim = true, scrolls = true) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.voice_record_comment), color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(
                onClick = {
                    player.release()
                    vm.commenting.postVoice(prompt, file)
                },
                enabled = recorded,
            ) { Text(stringResource(R.string.common_post), color = if (recorded) c.accent else c.textSecondary, fontWeight = FontWeight.SemiBold) }
        }
        Text(
            when {
                recorder.recording -> stringResource(R.string.voice_recording)
                player.playing -> stringResource(R.string.voice_playing)
                recorded -> stringResource(R.string.voice_listen_first)
                else -> ""
            },
            color = c.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(12.dp))
        if (!recorded) {
            Waveform(recorder.levels, null, c.accent, c.divider, Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(8.dp))
            Text(clock(recorder.elapsedMs), color = c.text, fontSize = 15.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
            Spacer(Modifier.height(12.dp))
            RoundButton(LucideIcons.CircleStop, stringResource(R.string.voice_stop_recording), c.red, Modifier.align(Alignment.CenterHorizontally)) { if (recorder.recording) stop() }
        } else {
            val progress = if (player.durationMs > 0) player.positionMs / player.durationMs.toFloat() else 0f
            val seekLabel = stringResource(R.string.voice_seek)
            val time = "${clock(player.positionMs.toLong())} / ${clock(player.durationMs.toLong())}"
            SeekWaveform(recorder.levels, progress, seekLabel, time, Modifier.padding(horizontal = 20.dp)) { player.seekTo(it) }
            Spacer(Modifier.height(8.dp))
            Text(time, color = c.text, fontSize = 15.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                LabelledButton(LucideIcons.Trash2, stringResource(R.string.common_delete)) {
                    player.release()
                    file.delete()
                    vm.commenting.voicePrompt = null
                }
                RoundButton(if (player.playing) LucideIcons.Pause else LucideIcons.Play, stringResource(if (player.playing) R.string.common_pause else R.string.common_play), c.accent) { player.toggle() }
                LabelledButton(LucideIcons.RotateCcw, stringResource(R.string.voice_record_again)) { begin() }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

/**
 * Bars for the loudness of each 50 ms. While recording ([progress] null) the newest bars that fit;
 * afterwards the whole recording squeezed to the width, the part played so far in [played].
 */
@Composable
internal fun Waveform(levels: List<Float>, progress: Float?, played: Color, rest: Color, modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 56.dp) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        val step = 4.dp.toPx()
        val n = (size.width / step).toInt().coerceAtLeast(1)
        val bars: List<Float> = when {
            progress == null -> levels.takeLast(n)
            levels.size <= n -> levels.toList()
            else -> List(n) { i ->
                val from = i * levels.size / n
                val to = ((i + 1) * levels.size / n).coerceIn(from + 1, levels.size)
                levels.subList(from, to).maxOrNull() ?: 0f
            }
        }
        val mid = size.height / 2
        bars.forEachIndexed { i, v ->
            val h = (Math.sqrt(v.toDouble()).toFloat() * size.height).coerceIn(2.dp.toPx(), size.height)
            val x = i * step + step / 2
            val color = if (progress == null || i < bars.size * progress) played else rest
            drawLine(color, Offset(x, mid - h / 2), Offset(x, mid + h / 2), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

/**
 * A recording's waveform with the part played filled in; a tap or a drag goes to that place.
 * Drawn left to right in every layout direction, so touches are not mirrored.
 */
@Composable
internal fun SeekWaveform(levels: List<Float>, progress: Float, label: String, time: String, modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 56.dp, onSeek: (Float) -> Unit) {
    val c = pdfColors
    val seek by androidx.compose.runtime.rememberUpdatedState(onSeek)
    Waveform(
        levels, progress, c.accent, c.divider,
        modifier
            .pointerInput(Unit) { detectTapGestures { p -> seek(seekFraction(p.x, size.width, rtl = false)) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    seek(seekFraction(change.position.x, size.width, rtl = false))
                }
            }
            .semantics { contentDescription = label }
            .rangeSemantics(progress, 0f..1f, steps = 0, state = time) { seek(it) },
        height,
    )
}

@Composable
private fun RoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(56.dp).clip(CircleShape).background(color).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp)) }
}

@Composable
private fun LabelledButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val c = pdfColors
    Column(
        Modifier.width(88.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp).semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = c.icon, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = c.text, fontSize = 12.sp)
    }
}

/** A voice comment's player in its panel: play/pause, a bar to seek, and the time. */
@Composable
fun VoiceCommentPlayer(vm: AppViewModel, doc: OpenDocument, comment: CommentInfo) {
    val c = pdfColors
    val scope = rememberCoroutineScope()
    val player = remember(comment.page, comment.index) { VoicePlayer(scope) }
    var ready by remember(comment.page, comment.index) { mutableStateOf<Boolean?>(null) }
    var levels by remember(comment.page, comment.index) { mutableStateOf<List<Float>>(emptyList()) }
    LaunchedEffect(comment.page, comment.index, doc.info.generation) {
        val f = vm.commenting.voiceRecording(doc, comment)
        levels = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { f?.let { runCatching { wavLevels(it) }.getOrNull() }.orEmpty() }
        ready = f != null && player.load(f)
        // the player keeps the file open once loaded; the decoded copy needn't stay on disk (#105)
        f?.delete()
    }
    DisposableEffect(comment.page, comment.index) { onDispose { player.release() } }
    val playLabel = stringResource(if (player.playing) R.string.common_pause else R.string.voice_play_audio)
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (ready == false) {
            Text(stringResource(R.string.voice_cannot_play), color = c.textSecondary, fontSize = 14.sp)
            return@Row
        }
        Box(
            Modifier.minimumInteractiveComponentSize().size(40.dp).clip(CircleShape).background(c.accent).clickable(enabled = ready == true, role = Role.Button) { player.toggle() }
                .semantics { contentDescription = playLabel },
            contentAlignment = Alignment.Center,
        ) { Icon(if (player.playing) LucideIcons.Pause else LucideIcons.Play, null, tint = c.onAccent, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.width(12.dp))
        val progress = if (player.durationMs > 0) player.positionMs / player.durationMs.toFloat() else 0f
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val seekLabel = stringResource(R.string.voice_seek)
        val time = "${clock(player.positionMs.toLong())} / ${clock(player.durationMs.toLong())}"
        if (levels.isNotEmpty()) SeekWaveform(levels, progress, seekLabel, time, Modifier.weight(1f), height = 48.dp) { player.seekTo(it) }
        // The fill grows from the start (the right edge in Arabic), so a tap is mirrored there to match.
        // 48 dp tall for a comfortable touch target; the drawn bar stays 4 dp.
        else Box(
            Modifier.weight(1f).height(48.dp)
                .pointerInput(rtl) { detectTapGestures { p -> player.seekTo(seekFraction(p.x, size.width, rtl)) } }
                .semantics { contentDescription = seekLabel }
                .rangeSemantics(progress, 0f..1f, steps = 0, state = time) { player.seekTo(it) },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(c.divider))
            Box(Modifier.fillMaxWidth(progress).height(4.dp).clip(CircleShape).background(c.accent))
        }
        Spacer(Modifier.width(12.dp))
        Text(time, color = c.textSecondary, fontSize = 13.sp)
    }
}

/** The microphone was refused before: why it is needed, and a way to the app's settings. */
@Composable
fun MicRationaleDialog(vm: AppViewModel) {
    io.github.artcraftandroid.pdfcraft.ui.PdfDialog(
        onDismiss = { vm.commenting.dismissMicRationale(false) }, title = stringResource(R.string.voice_mic_title),
        confirm = stringResource(R.string.voice_open_settings), onConfirm = { vm.commenting.dismissMicRationale(true) },
        dismiss = stringResource(R.string.voice_not_now), onDismissButton = { vm.commenting.dismissMicRationale(false) },
    ) { Text(stringResource(R.string.voice_mic_rationale), color = io.github.artcraftandroid.pdfcraft.ui.pdfColors.text, fontSize = 14.sp) }
}

