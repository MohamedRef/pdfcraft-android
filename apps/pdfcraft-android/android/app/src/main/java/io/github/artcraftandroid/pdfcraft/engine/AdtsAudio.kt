package io.github.artcraftandroid.pdfcraft.engine

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer

/**
 * AAC sound as a run of frames, each with its own header (ADTS). A lecture is recorded this way
 * (#1282): unlike an MPEG-4 file, whose index is written only when recording stops, everything
 * recorded before the app was closed can still be read.
 */
internal object AdtsAudio {
    private val RATES = intArrayOf(96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050, 16_000, 12_000, 11_025, 8_000, 7_350)

    /** What the frames hold: the AAC profile (2 is LC), the place of the sample rate in the standard's list, and the channels. */
    data class Format(val profile: Int, val rateIndex: Int, val channels: Int) {
        val rate: Int get() = RATES[rateIndex]

        /** The two bytes a decoder is set up with (AudioSpecificConfig). */
        fun config(): ByteArray = byteArrayOf((profile shl 3 or (rateIndex shr 1)).toByte(), ((rateIndex and 1 shl 7) or (channels shl 3)).toByte())
    }

    /** Samples in one frame. */
    const val FRAME = 1024

    /**
     * Read [input]'s frames in order, each given to [each] without its header. Stops at the end or
     * at a frame cut short, which is left out. The format and the number of frames, or null
     * when there is none.
     */
    fun read(input: InputStream, each: (format: Format, frame: ByteArray) -> Unit): Pair<Format, Long>? {
        val head = ByteArray(7)
        var format: Format? = null
        var frames = 0L
        while (input.fill(head)) {
            fun at(i: Int) = head[i].toInt() and 0xFF
            if (at(0) != 0xFF || at(1) and 0xF6 != 0xF0) break
            val rateIndex = at(2) shr 2 and 0xF
            if (rateIndex >= RATES.size) break
            val found = Format((at(2) shr 6) + 1, rateIndex, (at(2) and 1 shl 2) or (at(3) shr 6))
            val checksum = if (at(1) and 1 == 0) 2 else 0
            val length = (at(3) and 3 shl 11) or (at(4) shl 3) or (at(5) shr 5)
            val body = length - head.size - checksum
            if (body <= 0 || !input.fill(ByteArray(checksum))) break
            val frame = ByteArray(body)
            if (!input.fill(frame)) break
            each(format ?: found.also { format = it }, frame)
            frames++
        }
        return format?.let { it to frames }
    }

    private fun InputStream.fill(into: ByteArray): Boolean = try {
        var at = 0
        while (at < into.size) {
            val n = read(into, at, into.size - at)
            if (n < 0) throw EOFException()
            at += n
        }
        true
    } catch (e: EOFException) {
        false
    }

    /** How long [frames] frames of [format] last. */
    fun lengthMs(format: Format, frames: Long): Long = frames * FRAME * 1000 / format.rate

    /** Put the sound of [adts] into an MPEG-4 file at [out], as it is (nothing is encoded again). Its length in milliseconds; null when there is no sound in it. */
    fun toMp4(adts: File, out: File): Long? {
        var muxer: MediaMuxer? = null
        var track = 0
        var at = 0L
        val info = MediaCodec.BufferInfo()
        try {
            val read = BufferedInputStream(adts.inputStream(), 1 shl 16).use { input ->
                read(input) { format, frame ->
                    val to = muxer ?: MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { m ->
                        muxer = m
                        val media = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, format.rate, format.channels)
                        media.setInteger(MediaFormat.KEY_AAC_PROFILE, format.profile)
                        media.setByteBuffer("csd-0", ByteBuffer.wrap(format.config()))
                        track = m.addTrack(media)
                        m.start()
                    }
                    info.set(0, frame.size, at * FRAME * 1_000_000 / format.rate, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    to.writeSampleData(track, ByteBuffer.wrap(frame), info)
                    at++
                }
            } ?: return null
            muxer?.stop()
            return lengthMs(read.first, read.second)
        } finally {
            runCatching { muxer?.release() }
        }
    }
}
