package com.byso.musicproducer.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.nio.ByteOrder

/** Turns any audio or video file Android can play into a 44.1 kHz stereo WAV. */
object Decoder {
    fun toWav(src: File, dest: File, cancelled: () -> Boolean = { false }) {
        val tmp = File(dest.path + ".part")
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(src.absolutePath)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("No sound found in this file")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0)
            codec.start()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            WavWriter(tmp).use { w ->
                var rs: Resampler? = null
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var idle = 0
                while (true) {
                    if (cancelled()) throw java.util.concurrent.CancellationException("Stopped")
                    if (!inputDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                            } else {
                                codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance()
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (o >= 0) {
                        idle = 0
                        if (info.size > 0) {
                            val b = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                            b.position(info.offset); b.limit(info.offset + info.size)
                            val s = stereo(b, channels, isFloat)
                            if (rate == RATE) w.write(s, s.size)
                            else (rs ?: Resampler(rate, RATE) { a, n -> w.write(a, n) }.also { rs = it }).push(s, s.size)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    } else if (inputDone && ++idle > 500) throw IOException("This file could not be read to the end")
                }
                rs?.finish()
                if (w.frames == 0L) throw IOException("No sound found in this file")
            }
            if (!tmp.renameTo(dest)) throw IOException("Could not save the decoded song")
        } finally {
            tmp.delete()
            runCatching { codec?.stop() }
            codec?.release()
            ex.release()
        }
    }

    private fun stereo(b: java.nio.ByteBuffer, ch: Int, isFloat: Boolean): ShortArray {
        val fb = if (isFloat) b.asFloatBuffer() else null
        val sb = if (isFloat) null else b.asShortBuffer()
        val n = (fb?.remaining() ?: sb!!.remaining()) / ch
        fun at(i: Int): Short =
            if (fb != null) Math.round(fb.get(i) * 32767f).coerceIn(-32768, 32767).toShort() else sb!!.get(i)
        return ShortArray(n * 2) { k -> at((k / 2) * ch + if (ch == 1) 0 else k % 2) }
    }
}
