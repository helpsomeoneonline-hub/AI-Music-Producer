package com.byso.musicproducer

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.Resampler
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.split.OnnxStemModel
import com.byso.musicproducer.split.Separator
import com.byso.musicproducer.split.Stem
import com.byso.musicproducer.split.StemModel
import com.byso.musicproducer.split.Stft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class SeparatorTest {
    private val dir = Files.createTempDirectory("stems").toFile()

    private fun wav(name: String, frames: Int, f: (Int) -> Double) = File(dir, name).also { file ->
        WavWriter(file).use { w ->
            val s = ShortArray(frames * 2)
            for (i in 0 until frames) { val v = (f(i) * 32767).toInt().coerceIn(-32768, 32767).toShort(); s[i * 2] = v; s[i * 2 + 1] = v }
            w.write(s, s.size)
        }
    }

    private fun load(f: File): ShortArray = WavReader(f).use { r ->
        ShortArray((r.frames * 2).toInt()).also { r.read(0, it, r.frames.toInt()) }
    }

    /** Passes 1/6 of the mix to every stem, so joins must be perfectly smooth. */
    private class Fake(override val segment: Int) : StemModel {
        override fun run(mix: FloatArray): FloatArray {
            val o = FloatArray(6 * mix.size)
            for (s in 0 until 6) for (i in mix.indices) o[s * mix.size + i] = mix[i] / 6
            return o
        }
        override fun close() {}
    }

    @Test fun joinsAreSeamlessAtEveryLength() {
        for (n in listOf(1, 500, 1000, 1001, 1899, 1900, 1901, 1950, 7777)) {
            val mix = wav("m$n.wav", n) { 0.6 * sin(it * 0.05) }
            val out = File(dir, "o$n")
            Separator.separate(mix, out, Fake(1000))
            val a = load(mix)
            for (s in Stem.entries) {
                val b = load(File(out, s.fileName))
                assertEquals("length $n", a.size, b.size)
                for (i in a.indices) assertTrue("n=$n i=$i", abs(a[i] / 6.0 - b[i]) <= 1.5)
            }
        }
    }

    @Test fun resamplerKeepsPitchLevelAndLength() {
        for (rate in listOf(48000, 32000, 22050, 96000)) {
            val got = ArrayList<Short>()
            val r = Resampler(rate, RATE) { s, n -> for (i in 0 until n) got.add(s[i]) }
            var i = 0
            while (i < rate) {
                val n = minOf(1000, rate - i)
                val s = ShortArray(n * 2) { k -> (12000 * sin(2 * PI * 440 * (i + k / 2) / rate)).toInt().toShort() }
                r.push(s, s.size); i += n
            }
            r.finish()
            assertTrue("$rate len ${got.size / 2}", abs(got.size / 2 - RATE) <= 1)
            for (k in 200 until RATE - 200)
                assertTrue("$rate @$k", abs(got[k * 2] - 12000 * sin(2 * PI * 440 * k / RATE)) < 40)
        }
    }

    @Test fun spectrumRoundTripGivesTheSoundBack() {
        val n = 171_990
        val rnd = Random(3)
        // No content at the very top frequency, which Demucs drops by design.
        val x = FloatArray(n * 2) { i -> (0.4 * sin((i % n) * 0.07) + 0.2 * sin((i % n) * (if (i < n) 0.31 else 1.1))).toFloat() }
        val st = Stft(n)
        val spec = FloatArray(2 * Stft.BINS * st.frames * 2)
        st.forward(x, spec)
        val planes = FloatArray(spec.size)
        val p = Stft.BINS * st.frames
        for (c in 0..1) for (i in 0 until p) { planes[c * 2 * p + i] = spec[(c * p + i) * 2]; planes[(c * 2 + 1) * p + i] = spec[(c * p + i) * 2 + 1] }
        val y = FloatArray(n * 2)
        st.inverseAdd(planes, 0, y, 0)
        // The outer frames are dropped by design too, so check away from the ends.
        for (c in 0..1) for (k in 0 until 2000) { val i = c * n + 4096 + rnd.nextInt(n - 8192); assertEquals("ch $c at $i", x[i], y[i], 0.002f) }
    }

    /** The real AI model on a made-up song: drums + bass line + chords. Needs MODEL_FILE. */
    @Test fun realModelSplitsASong() {
        val path = System.getenv("MODEL_FILE")
        assumeTrue("MODEL_FILE not set", !path.isNullOrBlank())
        val n = RATE * 16
        val rnd = Random(1)
        val beat = RATE / 2
        val noise = DoubleArray(n) { rnd.nextDouble(-1.0, 1.0) }
        val drums = { i: Int ->
            val t = (i % beat) / RATE.toDouble()
            val snare = if ((i / beat) % 2 == 1) 0.35 * noise[i] * exp(-t * 25) else 0.0
            0.5 * sin(2 * PI * 50 * t + 6 * (1 - exp(-t * 40))) * exp(-t * 12) + snare +
                0.12 * noise[i] * exp(-((i % (beat / 2)) / RATE.toDouble()) * 90)
        }
        val notes = doubleArrayOf(55.0, 65.4, 73.4, 49.0)
        val bass = { i: Int ->
            val f = notes[(i / (beat * 2)) % 4]; val t = i / RATE.toDouble()
            0.25 * (sin(2 * PI * f * t) + 0.5 * sin(4 * PI * f * t) + 0.25 * sin(6 * PI * f * t))
        }
        val mix = wav("song.wav", n) { drums(it) + bass(it) }
        val out = File(dir, "real")
        val t0 = System.currentTimeMillis()
        OnnxStemModel(File(path!!), 4).use { m ->
            println("model load ${System.currentTimeMillis() - t0} ms")
            val t1 = System.currentTimeMillis()
            Separator.separate(mix, out, m)
            println("split 16 s in ${System.currentTimeMillis() - t1} ms")
        }
        File("/proc/self/status").readLines().filter { it.startsWith("VmHWM") }.forEach { println("peak memory $it") }
        val m = load(mix)
        val stems = Stem.entries.associateWith { load(File(out, it.fileName)) }
        fun rms(a: ShortArray) = sqrt(a.sumOf { it.toDouble() * it } / a.size)
        stems.forEach { (s, a) -> println("${s.label}: ${rms(a).toInt()}") }
        // Stems must add back up to the song.
        var err = 0.0; var pow = 0.0
        for (i in m.indices) { val s = stems.values.sumOf { it[i].toInt() }; err += (s - m[i]).toDouble().let { it * it }; pow += m[i].toDouble() * m[i] }
        println("rebuild error ${sqrt(err / pow)}")
        assertTrue("rebuild error", sqrt(err / pow) < 0.1)
        // And land in the right place.
        fun corr(a: ShortArray, f: (Int) -> Double): Double {
            var xy = 0.0; var xx = 0.0; var yy = 0.0
            for (i in 0 until n) { val x = a[i * 2].toDouble(); val y = f(i); xy += x * y; xx += x * x; yy += y * y }
            return xy / sqrt(xx * yy + 1e-9)
        }
        val d = corr(stems[Stem.DRUMS]!!, drums); val b = corr(stems[Stem.BASS]!!, bass)
        println("drums match $d, bass match $b")
        assertTrue("drums $d", d > 0.85); assertTrue("bass $b", b > 0.85)
    }
}
