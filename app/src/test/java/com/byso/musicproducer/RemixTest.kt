package com.byso.musicproducer

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.mix.Beat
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
import kotlin.math.sin

class RemixTest {
    private val tmp = createTempDirectory("remix").toFile()

    /** No voice file is written at all: reading it would fail the test. */
    private fun song(name: String, bpm: Double, hz: Double): Remix.Source {
        val d = File(tmp, name).apply { mkdirs() }; val beat = 60 * RATE / bpm; val n = (beat * 64).toInt(); val rnd = java.util.Random(1)
        fun part(s: Stem, f: (Int, Double) -> Double) = WavWriter(File(d, s.fileName)).use { w ->
            val b = ShortArray(n * 2); for (i in 0 until n) { val c = (i / (beat / 4)).toInt(); val v = (f(c, (i - c * beat / 4) / RATE) * 25000).toInt().toShort(); b[i * 2] = v; b[i * 2 + 1] = v }; w.write(b, b.size)
        }
        part(Stem.DRUMS) { c, t -> when (c % 8) { 0 -> 0.9 * sin(2 * PI * 55 * t) * exp(-18 * t); 4 -> 0.6 * (rnd.nextDouble() * 2 - 1) * exp(-25 * t); else -> 0.1 * (rnd.nextDouble() * 2 - 1) * exp(-90 * t) } }
        part(Stem.BASS) { c, t -> 0.5 * sin(2 * PI * hz * (t + (c % 4) * beat / 4 / RATE)) }
        part(Stem.PIANO) { c, t -> 0.4 * sin(2 * PI * hz * 4 * (1 + c % 3 * 0.25) * t) * exp(-6 * t) }
        part(Stem.GUITAR) { _, _ -> 0.0 }; part(Stem.OTHER) { _, _ -> 0.0 }
        return Remix.Source(d, Beat(beat, 0.0), 0)
    }

    @Test fun makesASongThatFitsTheVideoAndHitsItsMoments() {
        val a = song("a", 94.0, 55.0); val b = song("b", 126.0, 65.4)
        val cues = listOf(3L, 7L, 12L).map { it * RATE + 5000 }; val frames = 17L * RATE + 321
        for (lead in Remix.Lead.entries) {
            val out = File(tmp, "out_$lead").apply { mkdirs() }; val r = Remix.make(listOf(a, b), lead, frames, cues, 7, out)
            assertEquals(setOf(Stem.DRUMS, Stem.BASS, Stem.PIANO), r.files.keys)
            r.files.values.forEach { f -> WavReader(f).use { assertEquals(frames, it.frames) } }
            val bpm = 60 * RATE / r.beat
            assertTrue("$lead $bpm", when (lead) { Remix.Lead.FIRST -> bpm in 88.0..100.0; Remix.Lead.SECOND -> bpm in 118.0..134.0; else -> bpm in 100.0..118.0 })
            WavReader(r.files.getValue(Stem.DRUMS)).use { d ->
                for (c in cues) {
                    fun loud(at: Long): Double { val s = ShortArray(3000); d.read(at, s, 1500); return s.sumOf { abs(it.toInt()).toDouble() } / s.size }
                    assertTrue("no hit at $c", loud(c) > 1500 && loud(c) > loud(c - 2200) * 2)
                }
            }
            assertEquals("leftover files", r.files.size, out.list()!!.size)
        }
    }

    @Test fun aSwitchedOffSongDoesNotKeepTheMixRunning() {
        val m = com.byso.musicproducer.mix.Mix().add("long", "Long", 1000L).add("new", "New", 300L); assertEquals(1000L, m.end)
        val off = m.with(m.tracks[0].copy(on = List(6) { false })); assertEquals(300L, off.end); assertEquals(1000L, off.reach)
        assertEquals(1000L, off.with(off.tracks[1].copy(on = List(6) { false })).end)
    }

    @Test fun oneSongWorksAndEachTakeIsDifferent() {
        val a = song("c", 100.0, 55.0); val takes = (1..6).map { seed -> File(tmp, "t$seed").apply { mkdirs() }.let { Remix.make(listOf(a), Remix.Lead.FIRST, 10L * RATE, emptyList(), seed, it).files.getValue(Stem.DRUMS).readBytes().contentHashCode() } }
        assertTrue("only ${takes.toSet().size} different", takes.toSet().size >= 4); assertEquals(0, Remix.keyOf("A minor")); assertEquals(7, Remix.keyOf("G major"))
    }
}
