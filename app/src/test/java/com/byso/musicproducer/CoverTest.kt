package com.byso.musicproducer

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.mix.Band
import com.byso.musicproducer.mix.Beat
import com.byso.musicproducer.mix.Cover
import com.byso.musicproducer.mix.Remix
import com.byso.musicproducer.split.Stem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

class CoverTest {
    @Test fun keepsTheMelodyAndChordsForEveryInstrumentAndStyle() {
        val d = createTempDirectory("cover").toFile(); val beat = 60 * RATE / 96.0; val bars = 12; val n = (bars * 4 * beat).toInt(); val rnd = java.util.Random(1)
        val chord = listOf(0, 7, 21, 5); val tune = listOf(64, 67, 71, 67, 69, 72, 69, 65)
        fun hz(m: Double) = 440 * 2.0.pow((m - 69) / 12)
        fun part(s: Stem, f: (Int) -> Double) = WavWriter(File(d, s.fileName)).use { w -> val b = ShortArray(n * 2); for (i in 0 until n) { val v = (f(i) * 26000).toInt().toShort(); b[i * 2] = v; b[i * 2 + 1] = v }; w.write(b, b.size) }
        part(Stem.DRUMS) { i -> val c = (i / (beat / 4)).toInt(); val t = (i - c * beat / 4) / RATE; if (c % 8 == 0) 0.9 * sin(2 * PI * 55 * t) * exp(-18 * t) else if (c % 8 == 4) 0.5 * (rnd.nextDouble() * 2 - 1) * exp(-25 * t) else 0.0 }
        part(Stem.BASS) { i -> 0.4 * sin(2 * PI * hz(36.0 + chord[(i / (beat * 4)).toInt() % 4] % 12) * i / RATE) }
        part(Stem.PIANO) { i -> val c = chord[(i / (beat * 4)).toInt() % 4]; listOf(0, if (c > 11) 3 else 4, 7).sumOf { 0.12 * sin(2 * PI * hz(48.0 + c % 12 + it) * i / RATE) } }
        part(Stem.GUITAR) { 0.0 }; part(Stem.OTHER) { 0.0 }
        part(Stem.VOCALS) { i -> val k = (i / (beat * 2)).toInt(); val t = (i - k * beat * 2) / RATE; val g = minOf(1.0, t * 40, maxOf(0.0, (beat * 1.7 / RATE - t) * 20)); val p = 2 * PI * hz(tune[k % 8].toDouble()) * t; g * (0.4 * sin(p) + 0.2 * sin(2 * p) + 0.1 * sin(3 * p)) }
        val band = Band(File("src/main/assets/band.bin").inputStream()); val src = Remix.Source(d, Beat(beat, 0.0), 0)
        Cover.Style.entries.forEachIndexed { i, style ->
            val out = File(d, "o$i").apply { mkdirs() }; val r = Cover.make(src, band, Cover.Lead.entries[i], style, true, null, emptyList(), 5, out)
            assertTrue(r.fromSinger)
            val right = (0 until bars * 2).count { k -> r.notes.any { abs(it.start - k * beat * 2) < RATE * 0.1 && (it.midi - tune[k % 8]) % 12 == 0 } }
            assertTrue("$style melody $right", right >= bars * 2 - 1)
            assertTrue("$style chords ${r.chords}", r.chords.filterIndexed { k, c -> c == chord[k / 2 % 4] }.size >= r.chords.size - 3)
            r.files.values.forEach { f -> WavReader(f).use { assertEquals(n.toLong(), it.frames) } }
            assertTrue(setOf(Stem.OTHER, Stem.BASS, Stem.DRUMS, Stem.VOCALS).all { it in r.files })
        }
    }
}
