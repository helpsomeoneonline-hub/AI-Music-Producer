package com.byso.musicproducer.mix

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.audio.WavWriter
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Changes speed and key separately. Short overlapping slices are laid down closer or further apart, each lined up
 * with the one before. All six instruments use the same slices, so they stay locked together.
 */
object Stretch {
    private const val N = 4096
    private const val H = N / 2
    private const val REACH = 1024
    private const val D = 4

    fun length(frames: Long, speed: Double) = (frames / (1 + speed / 100)).roundToLong()

    fun run(src: List<File>, dest: List<File>, speed: Double, key: Int, cancelled: () -> Boolean = { false }, progress: (Float) -> Unit = {}) {
        val pitch = 2.0.pow(key / 12.0)
        val alpha = pitch / (1 + speed / 100)
        val rs = src.map { WavReader(it) }
        val frames = rs.maxOf { it.frames }
        val total = length(frames, speed)
        val ws = dest.map { WavWriter(it) }
        try {
            val outs = ws.map { Shift(it, pitch, total) }
            val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
            val tails = src.map { FloatArray(N) }
            val made = FloatArray(N)
            val buf = ShortArray(N * 2)
            var prev = 0L; var k = 0L
            val span = REACH * 2 + H
            val look = FloatArray(span / D); val goal = FloatArray(H / D)
            val mix = ShortArray(span * 2)
            fun mono(start: Long, n: Int, to: FloatArray) {
                to.fill(0f)
                for (r in rs) {
                    val from = maxOf(0L, start); val skip = (from - start).toInt()
                    val got = r.read(from, mix, n - skip)
                    for (i in 0 until got) { val j = (i + skip) / D; if (j < to.size) to[j] += (mix[i * 2] + mix[i * 2 + 1]).toFloat() }
                }
            }
            while (outs[0].left > 0) {
                if (cancelled()) throw CancellationException("Stopped")
                val want = (k * H / alpha).roundToLong()
                var at = want
                if (k > 0) {
                    mono(prev + H, H, goal); mono(want - REACH, span, look)
                    var best = -1f; var bestAt = REACH / D
                    for (o in 0..(REACH * 2 / D)) {
                        var xy = 0f; var yy = 1f
                        for (i in goal.indices) { val y = look[o + i]; xy += goal[i] * y; yy += y * y }
                        val c = xy / sqrt(yy)
                        if (c > best) { best = c; bestAt = o }
                    }
                    if (best > 0) at = want - REACH + bestAt * D
                }
                at = maxOf(0L, at)
                for (s in rs.indices) {
                    val got = rs[s].read(at, buf, N)
                    java.util.Arrays.fill(buf, got * 2, N * 2, 0)
                    val tail = tails[s]
                    for (i in 0 until H) for (c in 0..1) {
                        val j = i * 2 + c
                        made[j] = tail[j] + buf[j] * (if (k == 0L) 1f else win[i])
                        tail[j] = buf[N + j] * win[H + i]
                    }
                    outs[s].push(made, H)
                }
                prev = at; k++
                if (k % 32 == 0L) progress(1f - outs[0].left.toFloat() / total.coerceAtLeast(1))
            }
        } finally { rs.forEach { it.close() }; ws.forEach { it.close() } }
    }

    /** Reads the stretched sound faster or slower, which moves the key, and stops at exactly [left] frames. */
    private class Shift(private val w: WavWriter, private val step: Double, var left: Long) {
        private var keep = FloatArray(6)   // last three frames of the block before
        private var pos = 3.0              // next frame to make, counted from the start of keep
        private var all = FloatArray(0)
        private var out = ShortArray(0)

        fun push(s: FloatArray, n: Int) {
            if (all.size != (n + 3) * 2) { all = FloatArray((n + 3) * 2); out = ShortArray(((n + 4) / step).toInt() * 2 + 8) }
            keep.copyInto(all); s.copyInto(all, 6, 0, n * 2)
            var m = 0
            while (pos < n + 1 && m < left) {
                val i = pos.toInt(); val f = (pos - i).toFloat()
                for (c in 0..1) {
                    val a = all[(i - 1) * 2 + c]; val b = all[i * 2 + c]; val d = all[(i + 1) * 2 + c]; val e = all[(i + 2) * 2 + c]
                    val v = b + 0.5f * f * (d - a + f * (2 * a - 5 * b + 4 * d - e + f * (3 * (b - d) + e - a)))
                    out[m * 2 + c] = v.toInt().coerceIn(-32768, 32767).toShort()
                }
                m++; pos += step
            }
            w.write(out, m * 2); left -= m
            all.copyInto(keep, 0, n * 2, (n + 3) * 2); pos -= n
        }
    }
}

/** Loudness of one instrument every 20 ms, 0..255, so graphs come from the real sound. */
object Peaks {
    const val STEP = RATE / 50
    fun of(f: File): ByteArray = WavReader(f).use { r ->
        val s = ShortArray(STEP * 2)
        ByteArray(((r.frames + STEP - 1) / STEP).toInt()) { i ->
            val n = r.read(i.toLong() * STEP, s, STEP)
            var m = 0; for (k in 0 until n * 2) m = maxOf(m, kotlin.math.abs(s[k].toInt()))
            minOf(255, m / 128).toByte()
        }
    }
}
