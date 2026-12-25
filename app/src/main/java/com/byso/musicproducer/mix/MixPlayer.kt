package com.byso.musicproducer.mix

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.diag.Diag
import kotlin.concurrent.thread

/** Plays a mix live, so every edit is heard straight away. */
class MixPlayer(ctx: Context, val engine: Engine) {
    @Volatile var playing = false; private set
    @Volatile private var closed = false
    @Volatile private var seekTo = -1L
    @Volatile private var heard = 0L
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener { if (it <= AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause() }.build()
    private val worker = thread(name = "mix player") { loop() }

    val frame get() = if (seekTo >= 0) seekTo else heard

    fun play() {
        if (closed || engine.mix.end == 0L || am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        if (frame >= engine.mix.end - RATE / 10) seekTo = 0
        playing = true
    }
    fun pause() { playing = false }
    fun seek(f: Long) { seekTo = f.coerceAtLeast(0) }
    fun close() { closed = true; playing = false; am.abandonAudioFocusRequest(focus); worker.join(1000) }

    private fun loop() {
        val fmt = AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt).setBufferSizeInBytes(maxOf(min * 2, 32768)).build()
        val block = 1024
        val mix = FloatArray(block * 2); val out = ShortArray(block * 2)
        var written = 0L; var base = 0L; var running = false
        try {
            while (!closed) {
                val s = seekTo
                if (s >= 0) { track.pause(); track.flush(); running = false; written = s; base = s; heard = s; seekTo = -1 }
                if (!playing) {
                    if (running) { track.pause(); track.flush(); running = false; written = heard; base = heard }
                    Thread.sleep(15); continue
                }
                if (!running) { track.play(); running = true }
                engine.render(written, mix, block); Engine.toShorts(mix, out, block)
                track.write(out, 0, block * 2); written += block
                heard = base + (track.playbackHeadPosition.toLong() and 0xffffffffL)
                if (heard >= engine.mix.end) { playing = false; heard = engine.mix.end }
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) { Diag.problem("Playing the mix", e)
        } finally { playing = false; track.release(); engine.close() }
    }
}
