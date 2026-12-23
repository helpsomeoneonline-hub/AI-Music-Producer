package com.byso.musicproducer.taste

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.split.Stem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Free, on-phone measurements of a song. Plain signal maths, no internet. */
object Measure {
    private const val N = 2048
    private const val HOP = 512
    private const val FPS = RATE / HOP.toDouble()
    private const val SLICE = 0.5 // seconds per slice of the curves
    private val NOTES = listOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
    private val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

    private class Curves(val loud: DoubleArray, val bass: DoubleArray, val bright: DoubleArray, val hits: DoubleArray)

    fun song(wav: File, stemsDir: File?, tapsMs: List<Long>, cancelled: () -> Boolean = { false }): JSONObject {
        WavReader(wav).use { r ->
            val frames = ((r.frames - N) / HOP + 1).toInt().coerceAtLeast(1)
            val secs = r.frames / RATE.toDouble()
            val nSlices = max(1, (secs / SLICE).toInt())
            val sum = Array(4) { DoubleArray(nSlices) }
            val cnt = IntArray(nSlices)
            val flux = DoubleArray(frames)
            val lowFlux = DoubleArray(frames)
            val chroma = DoubleArray(12)
            val fft = Fft(N)
            val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
            val buf = ShortArray(N * 2)
            val mag = FloatArray(N / 2)
            val prev = FloatArray(N / 2)
            val pc = IntArray(N / 2) { k ->
                val f = k * RATE / N.toDouble()
                if (f < 110 || f > 2000) -1 else Math.floorMod((12 * ln(f / 440) / ln(2.0)).roundToInt() + 9, 12)
            }
            for (t in 0 until frames) {
                if (t % 2000 == 0 && cancelled()) throw java.util.concurrent.CancellationException("Stopped")
                val got = r.read(t.toLong() * HOP, buf, N)
                var pow = 0.0
                for (i in 0 until N) {
                    val v = if (i < got) (buf[i * 2] + buf[i * 2 + 1]) / 65536f else 0f
                    fft.re[i] = v * win[i]; fft.im[i] = 0f; pow += v * v
                }
                fft.run()
                var low = 0.0; var all = 1e-12; var cen = 0.0; var fl = 0.0; var lf = 0.0
                for (k in 1 until N / 2) {
                    val p = fft.re[k] * fft.re[k] + fft.im[k] * fft.im[k]
                    val f = k * RATE / N.toDouble()
                    if (f < 150) low += p
                    all += p
                    val m = sqrt(p)
                    cen += m * f; mag[k] = ln(1f + 10f * m)
                    val d = mag[k] - prev[k]; if (d > 0) { fl += d; if (f < 200) lf += d }
                    prev[k] = mag[k]
                    if (pc[k] >= 0) chroma[pc[k]] += m.toDouble()
                }
                flux[t] = if (t == 0) 0.0 else fl
                lowFlux[t] = if (t == 0) 0.0 else lf
                var ms = 1e-9; for (k in 1 until N / 2) ms += sqrt(fft.re[k] * fft.re[k] + fft.im[k] * fft.im[k])
                val s = ((t * HOP + N / 2) / RATE.toDouble() / SLICE).toInt().coerceAtMost(nSlices - 1)
                sum[0][s] += pow / N; sum[1][s] += pow / N * low / all; sum[2][s] += cen / ms; cnt[s]++
            }
            // Onsets: flux peaks that stand clear of their surroundings.
            fun stand(x: DoubleArray) = DoubleArray(frames) { t ->
                var a = 0.0; var c = 0
                for (j in max(0, t - 40)..minOf(frames - 1, t + 40)) { a += x[j]; c++ }
                max(0.0, x[t] - a / c)
            }
            val nov = stand(flux)
            val typical = nov.average()
            for (t in 2 until frames - 2) if (nov[t] > typical * 2.5 && nov[t] >= nov[t - 1] && nov[t] > nov[t + 1] && nov[t] >= nov[t - 2] && nov[t] > nov[t + 2])
                sum[3][((t * HOP) / RATE.toDouble() / SLICE).toInt().coerceAtMost(nSlices - 1)] += 1.0
            fun avg(i: Int) = DoubleArray(nSlices) { sum[i][it] / max(1, cnt[it]) }
            val c = Curves(avg(0), avg(1), avg(2), sum[3])

            val o = JSONObject()
            o.put("seconds", round(secs))
            tempo(nov, stand(lowFlux))?.let { (bpm, strength) -> o.put("tempo_bpm", round(bpm)); o.put("beat_steadiness_0_to_1", round(strength, 2)) }
            o.put("likely_key", key(chroma))
            val total = c.loud.average().coerceAtLeast(1e-12)
            o.put("bass_share_percent", (100 * c.bass.average() / total).roundToInt())
            o.put("brightness_hz", c.bright.average().roundToInt())
            o.put("note_and_drum_hits_per_second", round(c.hits.sum() / secs))
            val sorted = c.loud.map { db(it) }.sorted()
            o.put("loud_to_quiet_range_db", round(sorted[(sorted.size * 0.95).toInt().coerceAtMost(sorted.size - 1)] - sorted[(sorted.size * 0.1).toInt()]))
            val peak = c.loud.maxOrNull()!!
            val first = c.loud.indexOfFirst { it > peak * 0.25 }
            o.put("first_reaches_near_full_energy_at_seconds", if (first < 0) JSONObject.NULL else round(first * SLICE))
            o.put("biggest_energy_jumps", jumps(c.loud))
            // A coarse energy picture: 24 steps from 0 (quiet) to 10 (loudest).
            o.put("energy_shape_0_to_10", JSONArray().also { a ->
                val steps = minOf(24, nSlices)
                for (i in 0 until steps) {
                    val from = i * nSlices / steps; val to = max(from + 1, (i + 1) * nSlices / steps)
                    a.put((10 * sqrt(c.loud.slice(from until to).average() / peak.coerceAtLeast(1e-12))).roundToInt())
                }
            })

            val stems = stemsDir?.takeIf { it.isDirectory }?.let { d -> Stem.entries.filter { File(d, it.fileName).exists() }.associateWith { stemCurve(File(d, it.fileName)) } }.orEmpty()
            if (stems.isNotEmpty()) o.put("instruments", JSONObject().also { j ->
                val top = stems.values.maxOf { it.maxOrNull() ?: 0.0 }
                for ((s, v) in stems) {
                    val on = v.map { it > 1e-5 && it > top * 0.004 }
                    val share = on.count { it }.toDouble() / v.size.coerceAtLeast(1)
                    j.put(s.label.lowercase(), if (share < 0.03) "not clearly present" else JSONObject()
                        .put("enters_at_seconds", round(on.indexOf(true) * SLICE)).put("playing_percent_of_song", (100 * share).roundToInt()))
                }
                j.put("measured_first_seconds", round(stems.values.first().size * SLICE))
            })
            if (tapsMs.isNotEmpty()) o.put("moments_the_listener_tapped", JSONArray().also { a ->
                tapsMs.take(12).forEach { ms -> a.put(around(ms / 1000.0, c, stems)) }
            })
            return o
        }
    }

    private fun round(v: Double, places: Int = 1) = (v * 10.0.pow(places)).roundToInt() / 10.0.pow(places)
    private fun db(p: Double) = 10 * log10(p + 1e-10)
    private fun mean(a: DoubleArray, from: Int, to: Int): Double {
        val f = from.coerceIn(0, a.size); val t = to.coerceIn(f, a.size)
        return if (t == f) 0.0 else (f until t).sumOf { a[it] } / (t - f)
    }

    /** What changed around a tap. People react a beat late, so "before" ends 1 s ahead of it. */
    private fun around(sec: Double, c: Curves, stems: Map<Stem, DoubleArray>): JSONObject {
        val i = (sec / SLICE).toInt()
        fun change(a: DoubleArray) = round(db(mean(a, i - 1, i + 5)) - db(mean(a, i - 8, i - 2)))
        val o = JSONObject().put("at_seconds", round(sec))
        if (i >= 4) {
            o.put("loudness_change_db", change(c.loud)).put("bass_change_db", change(c.bass))
                .put("brightness_change_percent", (100 * (mean(c.bright, i - 1, i + 5) / mean(c.bright, i - 8, i - 2).coerceAtLeast(1.0) - 1)).roundToInt())
            val came = JSONArray(); val left = JSONArray()
            for ((s, v) in stems) if (i < v.size) { val d = change(v); if (d > 8 && mean(v, i - 1, i + 5) > 1e-5) came.put(s.label.lowercase()) else if (d < -8 && mean(v, i - 8, i - 2) > 1e-5) left.put(s.label.lowercase()) }
            if (stems.isNotEmpty()) o.put("instruments_that_came_in", came).put("instruments_that_dropped_out", left)
        } else o.put("note", "right at the start of the song")
        return o
    }

    private fun jumps(loud: DoubleArray): JSONArray {
        val d = DoubleArray(loud.size) { i -> if (i < 4 || i > loud.size - 4) 0.0 else db(mean(loud, i, i + 6)) - db(mean(loud, i - 6, i)) }
        val taken = ArrayList<Int>()
        for (i in d.indices.sortedByDescending { abs(d[it]) }) {
            if (abs(d[i]) < 3 || taken.size == 6) break
            if (taken.none { abs(it - i) < 12 }) taken += i
        }
        return JSONArray().also { a -> taken.sorted().forEach { a.put(JSONObject().put("at_seconds", round(it * SLICE)).put("change_db", round(d[it]))) } }
    }

    private fun tempo(nov: DoubleArray, low: DoubleArray): Pair<Double, Double>? {
        if (nov.size < FPS * 6) return null
        fun ac(lag: Int, x: DoubleArray = nov): Double { var s = 0.0; for (i in 0 until x.size - lag) s += x[i] * x[i + lag]; return s / (x.size - lag) }
        val zero = ac(0); if (zero <= 0) return null
        val lo = (FPS * 60 / 190).toInt(); val hi = (FPS * 60 / 60).toInt()
        // The low drum says where the beat is; hats alone can point at the wrong pulse.
        val zeroLow = ac(0, low)
        val a = DoubleArray(hi + 2) { if (it < lo - 1) 0.0 else ac(it) / zero + (if (zeroLow > 0) ac(it, low) / zeroLow else 0.0) }
        // Most music sits near 110 BPM; this settles half-time / double-time ties.
        val best = (lo..hi).maxByOrNull { l -> val bpm = 60 * FPS / l; a[l] * exp(-0.5 * (ln(bpm / 110) / ln(2.0) / 0.8).pow(2)) } ?: return null
        // Measuring over four beats gives a much finer reading.
        val q = (best * 4 - 6..best * 4 + 6).filter { it < nov.size / 2 }
        val lag = if (q.isEmpty()) best.toDouble() else {
            val v = q.map { ac(it) }; val m = v.indices.maxByOrNull { v[it] }!!
            val off = if (m in 1 until v.size - 1) { val den = v[m - 1] - 2 * v[m] + v[m + 1]; if (den != 0.0) 0.5 * (v[m - 1] - v[m + 1]) / den else 0.0 } else 0.0
            (q[m] + off) / 4
        }
        return 60 * FPS / lag to (ac(best) / zero).coerceIn(0.0, 1.0)
    }

    private fun key(ch: DoubleArray): String {
        fun corr(p: DoubleArray, r: Int): Double {
            val mx = ch.average(); val mp = p.average(); var xy = 0.0; var xx = 1e-12; var yy = 0.0
            for (i in 0..11) { val x = ch[(i + r) % 12] - mx; val y = p[i] - mp; xy += x * y; xx += x * x; yy += y * y }
            return xy / sqrt(xx * yy)
        }
        val (r, minor) = (0..23).map { it % 12 to (it >= 12) }.maxByOrNull { (r, m) -> corr(if (m) MINOR else MAJOR, r) }!!
        return NOTES[r] + if (minor) " minor" else " major"
    }

    private fun stemCurve(f: File): DoubleArray = WavReader(f).use { r ->
        val len = (RATE * SLICE).toInt()
        val b = ShortArray(len * 2)
        DoubleArray((r.frames / len).toInt()) { i ->
            val n = r.read(i.toLong() * len, b, len)
            var s = 0.0; for (k in 0 until n * 2) { val v = b[k] / 32768.0; s += v * v }
            s / (n * 2).coerceAtLeast(1)
        }
    }

    private class Fft(val n: Int) {
        val re = FloatArray(n); val im = FloatArray(n)
        private val bits = Integer.numberOfTrailingZeros(n)
        private val c = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
        private val s = FloatArray(n / 2) { -sin(2 * PI * it / n).toFloat() }
        fun run() {
            for (i in 0 until n) { val j = Integer.reverse(i) ushr (32 - bits); if (j > i) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
            var size = 2
            while (size <= n) {
                val h = size / 2; val step = n / size; var i = 0
                while (i < n) {
                    var k = 0
                    for (a in i until i + h) {
                        val b = a + h
                        val xr = re[b] * c[k] - im[b] * s[k]; val xi = re[b] * s[k] + im[b] * c[k]
                        re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi; k += step
                    }
                    i += size
                }
                size *= 2
            }
        }
    }
}
