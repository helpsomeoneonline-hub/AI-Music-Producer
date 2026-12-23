package com.byso.musicproducer.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Streaming stereo windowed-sinc resampler. */
class Resampler(inRate: Int, outRate: Int, private val emit: (ShortArray, Int) -> Unit) {
    private val step = inRate.toDouble() / outRate
    private val cutoff = minOf(1.0, outRate.toDouble() / inRate) * 0.97
    private val half = if (step > 1) Math.ceil(16 * step).toInt() else 16
    private val taps = half * 2
    private val phases = 512
    private val table = FloatArray((phases + 1) * taps).also { t ->
        for (p in 0..phases) {
            var sum = 0.0
            for (k in 0 until taps) {
                val x = (k - half + 1) - p.toDouble() / phases
                val s = if (x == 0.0) cutoff else sin(PI * x * cutoff) / (PI * x)
                val w = 0.5 + 0.5 * cos(PI * (x / half).coerceIn(-1.0, 1.0))
                t[p * taps + k] = (s * w).toFloat(); sum += s * w
            }
            for (k in 0 until taps) t[p * taps + k] = (t[p * taps + k] / sum).toFloat()
        }
    }

    // Starts with silence so the first output lines up with the first input frame.
    private var buf = FloatArray(1 shl 16)
    private var have = half - 1
    private var pos = (half - 1).toDouble()
    private var out = ShortArray(8192)
    private var inFrames = 0L
    private var outFrames = 0L

    fun push(s: ShortArray, count: Int) {
        val f = count / 2
        inFrames += f
        ensure(f)
        for (i in 0 until f * 2) buf[have * 2 + i] = s[i].toFloat()
        have += f
        run(Long.MAX_VALUE)
    }

    fun finish() {
        val want = Math.round(inFrames / step)
        ensure(taps + 2)
        java.util.Arrays.fill(buf, have * 2, (have + taps + 2) * 2, 0f)
        have += taps + 2
        run(want)
    }

    private fun ensure(f: Int) {
        if ((have + f) * 2 > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, (have + f) * 2))
    }

    private fun run(limit: Long) {
        var n = 0
        while (outFrames < limit) {
            val base = floor(pos).toInt()
            if (base + half >= have) break
            val row = ((pos - base) * phases + 0.5).toInt() * taps
            var l = 0f; var r = 0f
            var j = (base - half + 1) * 2
            for (k in 0 until taps) {
                val c = table[row + k]
                l += buf[j] * c; r += buf[j + 1] * c; j += 2
            }
            if (n + 2 > out.size) { emit(out, n); n = 0 }
            out[n++] = toShort(l); out[n++] = toShort(r)
            outFrames++
            pos += step
        }
        if (n > 0) emit(out, n)
        val drop = (floor(pos).toInt() - half + 1).coerceIn(0, have)
        System.arraycopy(buf, drop * 2, buf, 0, (have - drop) * 2)
        have -= drop; pos -= drop
    }

    private fun toShort(v: Float) = Math.round(v).coerceIn(-32768, 32767).toShort()
}
