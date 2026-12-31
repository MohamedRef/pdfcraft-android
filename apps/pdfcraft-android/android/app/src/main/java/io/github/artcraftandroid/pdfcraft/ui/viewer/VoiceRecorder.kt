package io.github.artcraftandroid.pdfcraft.ui.viewer

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

/** The longest voice comment, and when the recorder warns that the end is near. */
/** 32 MiB of 16 kHz mono 16-bit samples, the engine's Sound limit, is about 17.4 minutes. */
const val VOICE_MAX_MS = 17 * 60 * 1000L
const val VOICE_WARN_MS = 16 * 60 * 1000L

/**
 * Records a voice comment: 16 kHz mono 16-bit PCM from the microphone, with the phone's noise
 * suppression when it has one, into a WAV file. [levels] holds a loudness per 50 ms for the
 * waveform; recording stops by itself at [VOICE_MAX_MS].
 */
class VoiceRecorder(private val file: File, private val scope: CoroutineScope) {
    var recording by mutableStateOf(false)
        private set
    var elapsedMs by mutableLongStateOf(0L)
        private set
    val levels = mutableStateListOf<Float>()
    /** How many recordings ended by themselves because the microphone or the storage failed; what they had is in the file. */
    var failures by mutableIntStateOf(0)
        private set
    private var job: Job? = null

    /** Start recording; false when the microphone can't be opened (permission, busy). */
    @SuppressLint("MissingPermission") // the caller asks for RECORD_AUDIO first
    fun start(): Boolean {
        val rate = 16_000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return false
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, rate / 10 * 2))
        } catch (e: Exception) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        val ns = if (NoiseSuppressor.isAvailable()) runCatching { NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
        try {
            rec.startRecording()
        } catch (e: Exception) {
            ns?.release()
            rec.release()
            return false
        }
        levels.clear()
        elapsedMs = 0L
        recording = true
        job = scope.launch(Dispatchers.IO) {
            val out = RandomAccessFile(file, "rw")
            try {
                out.setLength(0)
                out.write(ByteArray(44)) // the header, filled in when recording stops
                val asked = capturePcm(out, rate, read = { rec.read(it, 0, it.size) }, running = { isActive && recording }) { peak, ms ->
                    withContext(Dispatchers.Main) {
                        levels.add(peak)
                        elapsedMs = ms
                        if (ms >= VOICE_MAX_MS) recording = false
                    }
                }
                if (!asked) {
                    io.github.artcraftandroid.pdfcraft.engine.Diag.event(io.github.artcraftandroid.pdfcraft.engine.DiagArea.Study, "voice_broken", "at_ms" to elapsedMs)
                    withContext(Dispatchers.Main) {
                        recording = false
                        failures++
                    }
                }
            } finally {
                out.close()
                runCatching { rec.stop() }
                ns?.release()
                rec.release()
            }
        }
        return true
    }

    /** Stop recording and wait until the file is complete. */
    suspend fun stop() {
        recording = false
        job?.join()
        job = null
    }

    companion object {
        /** Reads in a row that bring nothing, 20 ms apart, before the microphone counts as gone. */
        private const val EMPTY_READS = 100

        /**
         * Writes what [read] brings (samples read, or an error below 0) after the header of [out],
         * until [running] says to stop, then fills the header in. [heard] gets each part's loudness
         * and the length so far. False when it ended by itself: the microphone was taken away, or
         * the storage is full. What was recorded until then is a whole file either way.
         */
        internal suspend fun capturePcm(
            out: RandomAccessFile, rate: Int, read: (ShortArray) -> Int, running: () -> Boolean, heard: suspend (peak: Float, ms: Long) -> Unit,
        ): Boolean {
            val buf = ShortArray(rate / 20) // 50 ms
            val bytes = ByteArray(buf.size * 2)
            var samples = 0L
            var empty = 0
            var asked = true
            while (running()) {
                val n = read(buf)
                if (n == 0 && ++empty < EMPTY_READS) {
                    delay(20)
                    continue
                }
                if (n <= 0) {
                    asked = false
                    break
                }
                empty = 0
                var peak = 0
                for (i in 0 until n) {
                    val s = buf[i].toInt()
                    bytes[2 * i] = (s and 0xFF).toByte()
                    bytes[2 * i + 1] = (s shr 8 and 0xFF).toByte()
                    peak = maxOf(peak, abs(s))
                }
                try {
                    out.write(bytes, 0, n * 2)
                } catch (_: java.io.IOException) {
                    asked = false
                    break
                }
                samples += n
                heard(peak / 32768f, samples * 1000 / rate)
            }
            writeWavHeader(out, samples * 2, rate)
            return asked
        }

        /** A RIFF/WAVE header for [dataBytes] of 16-bit mono PCM at [rate], at the file's start. */
        fun writeWavHeader(out: RandomAccessFile, dataBytes: Long, rate: Int) {
            val len = dataBytes.coerceAtMost(0xFFFF_FFFFL - 36)
            fun le32(v: Long) = byteArrayOf((v and 0xFF).toByte(), (v shr 8 and 0xFF).toByte(), (v shr 16 and 0xFF).toByte(), (v shr 24 and 0xFF).toByte())
            fun le16(v: Int) = byteArrayOf((v and 0xFF).toByte(), (v shr 8 and 0xFF).toByte())
            out.seek(0)
            out.write("RIFF".toByteArray())
            out.write(le32(len + 36))
            out.write("WAVEfmt ".toByteArray())
            out.write(le32(16))
            out.write(le16(1))
            out.write(le16(1))
            out.write(le32(rate.toLong()))
            out.write(le32(rate * 2L))
            out.write(le16(2))
            out.write(le16(16))
            out.write("data".toByteArray())
            out.write(le32(len))
        }
    }
}

/** How loud a WAV [file] of 8- or 16-bit samples is over its length (0 to 1), in at most [count] steps; empty for any other. */
internal fun wavLevels(file: File, count: Int = 200): List<Float> = java.io.DataInputStream(file.inputStream().buffered(1 shl 16)).use { input ->
    fun le16() = input.readUnsignedByte() or (input.readUnsignedByte() shl 8)
    fun le32() = le16().toLong() or (le16().toLong() shl 16)
    fun tag() = String(ByteArray(4).also(input::readFully), Charsets.US_ASCII)
    if (tag() != "RIFF") return emptyList()
    le32()
    if (tag() != "WAVE") return emptyList()
    var bits = 0
    while (true) {
        val name = tag()
        val size = le32()
        if (name == "fmt " && size >= 16) {
            if (le16() != 1) return emptyList()
            input.readFully(ByteArray(12))
            bits = le16()
            input.readFully(ByteArray((size - 16).coerceAtMost(4096).toInt()))
        } else if (name == "data") {
            val width = bits / 8
            // the size is what was meant to be written; the file says what was
            val samples = size.coerceAtMost(file.length()) / width.coerceAtLeast(1)
            if (width !in 1..2 || samples == 0L) return emptyList()
            val peaks = FloatArray(samples.coerceAtMost(count.toLong()).toInt())
            try {
                for (i in 0 until samples) {
                    val v = if (width == 2) abs(le16().toShort().toInt()) / 32768f else abs(input.readUnsignedByte() - 128) / 128f
                    val at = (i * peaks.size / samples).toInt()
                    if (v > peaks[at]) peaks[at] = v
                }
            } catch (_: java.io.EOFException) {
                // cut short: what was read is shown
            }
            return peaks.toList()
        } else {
            input.readFully(ByteArray((size + (size and 1)).coerceAtMost(1 shl 20).toInt()))
        }
    }
    @Suppress("UNREACHABLE_CODE") emptyList()
}

/** Plays a recording, with its position for the progress bar. */
class VoicePlayer(private val scope: CoroutineScope) {
    var playing by mutableStateOf(false)
        private set
    var positionMs by mutableIntStateOf(0)
        private set
    var durationMs by mutableIntStateOf(0)
        private set
    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private var loaded: File? = null

    /** Get [file] ready to play (reads its duration); false when it can't be played. */
    fun load(file: File): Boolean {
        release()
        val p = MediaPlayer()
        return try {
            p.setDataSource(file.absolutePath)
            p.prepare()
            p.setOnCompletionListener {
                playing = false
                positionMs = 0
                ticker?.cancel()
            }
            player = p
            loaded = file
            durationMs = p.duration.coerceAtLeast(0)
            positionMs = 0
            true
        } catch (e: Exception) {
            p.release()
            false
        }
    }

    fun toggle() {
        val p = player ?: return
        if (playing) {
            p.pause()
            playing = false
            ticker?.cancel()
        } else {
            p.start()
            playing = true
            ticker = scope.launch {
                while (isActive && playing) {
                    positionMs = runCatching { p.currentPosition }.getOrDefault(positionMs)
                    delay(100)
                }
            }
        }
    }

    fun seekTo(fraction: Float) {
        val p = player ?: return
        val ms = (fraction.coerceIn(0f, 1f) * durationMs).toInt()
        runCatching { p.seekTo(ms) }
        positionMs = ms
    }

    fun release() {
        ticker?.cancel()
        player?.release()
        player = null
        loaded = null
        playing = false
        positionMs = 0
        durationMs = 0
    }
}

/** `m:ss` for a duration. */
fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}
