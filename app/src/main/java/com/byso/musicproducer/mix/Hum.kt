package com.byso.musicproducer.mix

import com.byso.musicproducer.audio.RATE
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** One hummed note. [midi] 60 is middle C; times are frames. */
data class Note(val midi: Int, val start: Int, val len: Int)

/** Turns humming into clean notes, on the phone. */
object Hum {
    private const val D = 4
    private const val R = RATE / D
    private const val WIN = 512
    private const val HOP = 128

    /** [x] is mono at 44.1 kHz. */
    fun notes(x: ShortArray): List<Note> {
        val n = x.size / D
        val s = FloatArray(n) { i -> var v = 0f; for (k in 0 until D) v += x[i * D + k]; v / (D * 32768f) }
        val lo = R / 1000; val hi = R / 75
        val count = (n - WIN - hi) / HOP; if (count < 8) return emptyList()
        val loud = FloatArray(count); val pitch = FloatArray(count)
        val d = FloatArray(hi + 2)
        for (t in 0 until count) {
            val o = t * HOP; var e = 0f; for (i in 0 until WIN) e += s[o + i] * s[o + i]
            loud[t] = sqrt(e / WIN)
            // YIN: the shift at which the wave best repeats itself is one cycle of the note.
            var run = 0f; var found = -1
            for (l in 1..hi + 1) {
                var q = 0f; for (i in 0 until WIN) { val v = s[o + i] - s[o + i + l.coerceAtMost(hi)]; q += v * v }
                run += q; d[l] = if (run > 0) q * l / run else 1f
            }
            var l = lo
            while (l <= hi) { if (d[l] < 0.15f) { while (l < hi && d[l + 1] < d[l]) l++; found = l; break }; l++ }
            if (found > 0) {
                val a = d[found - 1]; val b = d[found]; val c = d[found + 1]; val den = a - 2 * b + c
                val off = if (abs(den) > 1e-9f) (0.5f * (a - c) / den).coerceIn(-0.5f, 0.5f) else 0f
                pitch[t] = (69 + 12 * ln(R / (found + off) / 440f) / ln(2f))
            }
        }
        val gate = maxOf(0.004f, (loud.maxOrNull() ?: 0f) * 0.12f)
        for (t in 0 until count) if (loud[t] < gate) pitch[t] = 0f
        // People rarely hum in perfect tune, so find how sharp or flat they are overall first.
        val voiced = pitch.filter { it > 0 }; if (voiced.size < 8) return emptyList()
        val shift = kotlin.math.atan2(voiced.sumOf { sin(2 * PI * it) }, voiced.sumOf { kotlin.math.cos(2 * PI * it) }) / (2 * PI)
        val near = IntArray(count) { t ->
            val w = (maxOf(0, t - 4)..minOf(count - 1, t + 4)).map { pitch[it] }.sorted()
            val m = w[w.size / 2]; if (pitch[t] <= 0f || m <= 0f) 0 else (m - shift).roundToInt()
        }
        val out = ArrayList<Note>(); var from = 0
        for (t in 1..count) {
            val dip = t < count && t - from > 8 && near[t] != 0 && t + 3 < count && loud[t] < loud[t - 4] * 0.5f && loud[t + 3] > loud[t] * 1.5f
            if (t == count || near[t] != near[from] || dip) {
                if (near[from] != 0 && (t - from) * HOP * D > RATE / 12) out += Note(near[from], from * HOP * D, (t - from) * HOP * D)
                from = t
            }
        }
        return out
    }

    /** Plays the notes with a soft, plucked keyboard sound. Interleaved stereo. */
    fun play(notes: List<Note>, frames: Int): ShortArray {
        val f = FloatArray(frames)
        for (k in notes) {
            val hz = 440 * 2.0.pow((k.midi - 69) / 12.0); val tail = RATE / 8
            for (i in 0 until k.len + tail) {
                val at = k.start + i; if (at >= frames) break
                val t = i / RATE.toDouble()
                var g = minOf(1.0, i / 200.0) * (0.35 + 0.65 * exp(-3 * t)); if (i > k.len) g *= 1 - (i - k.len) / tail.toDouble()
                val p = 2 * PI * hz * t
                f[at] += (g * (0.6 * sin(p) + 0.25 * sin(2 * p) * exp(-4 * t) + 0.12 * sin(3 * p) * exp(-7 * t))).toFloat()
            }
        }
        return ShortArray(frames * 2) { (f[it / 2] * 16000).toInt().coerceIn(-32768, 32767).toShort() }
    }
}
