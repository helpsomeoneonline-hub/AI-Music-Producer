package com.byso.musicproducer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import java.io.File
import kotlin.concurrent.thread

/** Plays several same-length WAVs locked together, each with its own live volume. */
class Player(ctx: Context, files: List<File>) {
    private val readers = files.map { WavReader(it) }
    val frames = readers.maxOf { it.frames }
    @Volatile var gains = FloatArray(files.size) { 1f }
    @Volatile var playing = false; private set
    @Volatile private var closed = false
    @Volatile private var seekTo = -1L
    @Volatile private var heard = 0L

    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener { if (it <= AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause() }.build()

    private val worker = thread(name = "player") { loop() }

    val positionMs get() = (if (seekTo >= 0) seekTo else heard) * 1000 / RATE
    val durationMs get() = frames * 1000 / RATE

    fun play() {
        if (closed || am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        if (heard >= frames - RATE / 10) seekTo = 0
        playing = true
    }
    fun pause() { playing = false }
    fun seekMs(ms: Long) { seekTo = (ms * RATE / 1000).coerceIn(0, frames) }
    fun close() { closed = true; playing = false; am.abandonAudioFocusRequest(focus); worker.join(1000) }

    private fun loop() {
        val fmt = AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(min * 2, 32768)).build()
        val block = 1024
        val src = ShortArray(block * 2)
        val mix = FloatArray(block * 2)
        val out = ShortArray(block * 2)
        val cur = gains.copyOf()
        var written = 0L // next frame to read
        var base = 0L    // song frame where the track's own counter is zero
        var running = false
        try {
            while (!closed) {
                val s = seekTo
                if (s >= 0) {
                    track.pause(); track.flush(); running = false
                    written = s; base = s; heard = s; seekTo = -1
                }
                if (!playing) {
                    if (running) {
                        // Drop what is queued so play resumes exactly where the ear stopped.
                        track.pause(); track.flush(); running = false
                        written = heard; base = heard
                    }
                    Thread.sleep(15); continue
                }
                if (!running) { track.play(); running = true }
                if (written < frames) {
                    mix.fill(0f)
                    val g = gains
                    var got = 0
                    for (t in readers.indices) {
                        val n = readers[t].read(written, src, block)
                        got = maxOf(got, n)
                        val d = (g[t] - cur[t]) / block
                        var v = cur[t]
                        for (i in 0 until n) { v += d; mix[i * 2] += src[i * 2] * v; mix[i * 2 + 1] += src[i * 2 + 1] * v }
                        cur[t] = g[t]
                    }
                    for (i in 0 until got * 2) out[i] = mix[i].toInt().coerceIn(-32768, 32767).toShort()
                    track.write(out, 0, got * 2)
                    written += got
                } else {
                    // Silence pushes the last notes out of Android's buffer.
                    out.fill(0); track.write(out, 0, block * 2)
                }
                val head = track.playbackHeadPosition.toLong() and 0xffffffffL
                heard = minOf(base + head, frames)
                if (written >= frames && heard >= frames - 64) {
                    playing = false; heard = frames
                }
            }
        } catch (_: InterruptedException) {
        } finally {
            playing = false
            track.release()
            readers.forEach { it.close() }
        }
    }
}
