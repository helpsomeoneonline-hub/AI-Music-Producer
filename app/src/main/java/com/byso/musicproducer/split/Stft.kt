package com.byso.musicproducer.split

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The exact sound-to-spectrum step Demucs was trained with (4096 window, 1024 hop), and its reverse. */
class Stft(private val length: Int) {
    companion object { const val N = 4096; const val HOP = 1024; const val BINS = 2048; private const val PAD = 1536 }

    val frames = (length + HOP - 1) / HOP
    private val padded = frames * HOP + 2 * PAD
    private val centered = padded + N
    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    private val scale = 1f / sqrt(N.toFloat())
    private val cosT = FloatArray(N / 2) { cos(2 * PI * it / N).toFloat() }
    private val sinT = FloatArray(N / 2) { -sin(2 * PI * it / N).toFloat() }
    private val rev = IntArray(N) { Integer.reverse(it) ushr (32 - 12) }
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val left = FloatArray(centered)
    private val right = FloatArray(centered)

    // Overlapping windows add up to this; dividing by it undoes the windowing.
    private val norm = FloatArray(centered).also { w ->
        for (f in 0 until frames + 4) for (i in 0 until N) w[f * HOP + i] += window[i] * window[i]
    }

    /** [mix] is left then right. Writes channel, bin, frame, (re, im). */
    fun forward(mix: FloatArray, out: FloatArray) {
        pad(mix, 0, left); pad(mix, length, right)
        for (t in 0 until frames) {
            val o = (t + 2) * HOP
            // Two real channels share one complex transform.
            for (i in 0 until N) { re[i] = left[o + i] * window[i]; im[i] = right[o + i] * window[i] }
            fft()
            for (k in 0 until BINS) {
                val m = (N - k) and (N - 1)
                val a = (k * frames + t) * 2
                val b = a + BINS * frames * 2
                out[a] = (re[k] + re[m]) * 0.5f * scale
                out[a + 1] = (im[k] - im[m]) * 0.5f * scale
                out[b] = (im[k] + im[m]) * 0.5f * scale
                out[b + 1] = (re[m] - re[k]) * 0.5f * scale
            }
        }
    }

    /** Adds one stem's stereo sound to [dst]. [src] at [off] holds Lre, Lim, Rre, Rim planes of bin x frame. */
    fun inverseAdd(src: FloatArray, off: Int, dst: FloatArray, dstOff: Int) {
        left.fill(0f); right.fill(0f)
        val plane = BINS * frames
        val g = scale // sqrt(N) from the normalised transform over N from the inverse
        for (t in 0 until frames) {
            re.fill(0f); im.fill(0f)
            for (k in 0 until BINS) {
                val p = off + k * frames + t
                val lr = src[p]; val rr = src[p + 2 * plane]
                val li = if (k == 0) 0f else src[p + plane]
                val ri = if (k == 0) 0f else src[p + 3 * plane]
                // Conjugate in, conjugate out turns the forward transform into the inverse.
                re[k] = lr - ri; im[k] = -(li + rr)
                if (k > 0) { re[N - k] = lr + ri; im[N - k] = -(rr - li) }
            }
            fft()
            val o = (t + 2) * HOP
            for (i in 0 until N) { left[o + i] += re[i] * window[i]; right[o + i] -= im[i] * window[i] }
        }
        val s = N / 2 + PAD
        for (i in 0 until length) {
            val w = g / norm[s + i]
            dst[dstOff + i] += left[s + i] * w
            dst[dstOff + length + i] += right[s + i] * w
        }
    }

    private fun pad(x: FloatArray, off: Int, out: FloatArray) {
        val c = N / 2
        for (i in 0 until padded) {
            var j = i - PAD
            if (j < 0) j = -j else if (j >= length) j = 2 * (length - 1) - j
            out[c + i] = x[off + j]
        }
        for (i in 1..c) { out[c - i] = out[c + i]; out[c + padded - 1 + i] = out[c + padded - 1 - i] }
    }

    private fun fft() {
        for (i in 0 until N) { val j = rev[i]; if (j > i) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
        var size = 2
        while (size <= N) {
            val h = size / 2; val step = N / size
            var i = 0
            while (i < N) {
                var k = 0
                for (a in i until i + h) {
                    val b = a + h
                    val c = cosT[k]; val s = sinT[k]
                    val xr = re[b] * c - im[b] * s; val xi = re[b] * s + im[b] * c
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                    k += step
                }
                i += size
            }
            size *= 2
        }
    }
}
