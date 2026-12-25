package com.byso.musicproducer.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteOrder

/** Shrinks a WAV to an M4A: small and mono for a listening AI, or stereo for saving a mix. */
object Encoder {
    fun toM4a(wav: File, dest: File, maxSeconds: Int, channels: Int = 1, bitRate: Int = 96_000): Double {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val mux = MediaMuxer(dest.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); codec.start()
            WavReader(wav).use { r ->
                val total = minOf(r.frames, maxSeconds.toLong() * RATE)
                val s = ShortArray(4096)
                val info = MediaCodec.BufferInfo()
                var at = 0L; var track = -1; var inDone = false
                while (true) {
                    if (!inDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val b = codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()); b.clear()
                            val n = r.read(at, s, minOf(2048L, total - at, b.capacity() / (2L * channels)).toInt())
                            val us = at * 1_000_000 / RATE
                            if (n <= 0) { codec.queueInputBuffer(i, 0, 0, us, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                            else {
                                val sb = b.asShortBuffer()
                                if (channels == 2) sb.put(s, 0, n * 2) else for (k in 0 until n) sb.put(((s[k * 2] + s[k * 2 + 1]) / 2).toShort())
                                codec.queueInputBuffer(i, 0, n * 2 * channels, us, 0); at += n
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(codec.outputFormat); mux.start(); started = true }
                    else if (o >= 0) {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) mux.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
                return total / RATE.toDouble()
            }
        } finally {
            runCatching { codec.stop() }; codec.release()
            if (started) runCatching { mux.stop() }
            mux.release()
        }
    }
}
