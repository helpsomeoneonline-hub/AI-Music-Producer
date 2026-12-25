package com.byso.musicproducer

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.mix.Beat
import com.byso.musicproducer.mix.Blend
import com.byso.musicproducer.mix.Engine
import com.byso.musicproducer.mix.Hum
import com.byso.musicproducer.mix.Note
import com.byso.musicproducer.mix.Match
import com.byso.musicproducer.mix.Mix
import com.byso.musicproducer.mix.Stretch
import com.byso.musicproducer.split.Stem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class MixTest {
    private val s = RATE.toLong()
    private val two = Mix().add("a", "A", 20 * s).add("b", "B", 20 * s)
    private val dir = Files.createTempDirectory("mix").toFile()

    private fun tone(f: File, hz: Double, secs: Int, amp: Double = 8000.0) = WavWriter(f).use { w ->
        val b = ShortArray(RATE * secs * 2) { i -> (amp * sin(2 * PI * hz * (i / 2) / RATE)).toInt().toShort() }
        w.write(b, b.size)
    }
    private fun stems(name: String, hz: Double, secs: Int, amp: Double = 8000.0) = File(dir, name).apply {
        mkdirs(); Stem.entries.forEach { tone(File(this, it.fileName), if (it == Stem.BASS) hz else hz * 3, secs, if (it == Stem.BASS || it == Stem.DRUMS) amp else 0.0) }
    }
    private fun hz(x: ShortArray): Double { var n = 0; for (i in 1 until x.size / 2) if (x[i * 2 - 2] < 0 && x[i * 2] >= 0) n++; return n * RATE / (x.size / 2.0) }

    @Test fun cutSplitAndTrimKeepTheMusicInPlace() {
        val t = two.tracks[0].id
        val c = two.cut(t, 5 * s, 8 * s).clips.filter { it.track == t }.sortedBy { it.x }
        assertEquals(listOf(0L, 8 * s), c.map { it.x }); assertEquals(8 * s, c[1].off); assertEquals(12 * s, c[1].len)
        assertEquals(1, two.cut(t, -s, 30 * s).clips.size)
        val sp = two.split(t, 6 * s)!!
        assertEquals(3, sp.clips.size); assertEquals(sp.clips.size, sp.clips.map { it.id }.toSet().size)
        assertNull(two.split(t, 25 * s))
        val one = two.clips[0]
        val l = two.trimLeft(one, 4 * s); assertEquals(4 * s, l.off); assertEquals(one.end, l.end)
        assertEquals(0L, two.trimLeft(l, -9 * s).x)
        assertEquals(20 * s, two.trimRight(one, 99 * s).len)
        assertFalse(sp.free(sp.clips[1].copy(x = 3 * s))); assertTrue(two.free(one.copy(x = 3 * s)))
    }

    @Test fun snapsToOtherEndsTheLineAndBeats() {
        val id = two.clips[1].id
        assertEquals(20 * s, two.near(20 * s + 100, id, 500, 7 * s))
        assertEquals(7 * s, two.near(7 * s - 100, id, 500, 7 * s))
        assertNull(two.near(9 * s + 100, id, 500, 7 * s)); assertEquals(9 * s, two.copy(beat = s.toDouble()).near(9 * s + 100, id, 500, 7 * s))
    }

    @Test fun savesAndOpensTheSame() {
        val m = two.cut(1, s, 2 * s).with(two.tracks[0].copy(on = List(6) { it != 1 }, vol = List(6) { 50 + it }, speed = 3.7, key = -2, fadeIn = 12)).copy(video = "v.mp4")
        assertEquals(m, Mix.from(org.json.JSONObject(m.toJson().toString())))
    }

    @Test fun matching() {
        assertEquals(25.0 / 3, Match.speed(120.0, 130.0)!!, 0.01); assertEquals(0.0, Match.speed(70.0, 140.0)!!, 0.01); assertNull(Match.speed(100.0, 140.0))
        assertEquals(2, Match.key("C major", "D major")); assertEquals(0, Match.key("A minor", "C major")); assertEquals(-1, Match.key("C major", "B major"))
    }

    @Test fun retimeNeverOverlaps() {
        val m = two.split(1, 6 * s)!!.retime(1, -10.0, 0, false, Stretch.length(20 * s, -10.0))
        assertTrue(m.clips.all { m.free(it) }); assertTrue(m.clips.all { it.off + it.len <= m.track(it.track)!!.src })
    }

    @Test fun engineRemovesPartsAndSplitsAreSilentEdits() {
        val a = stems("a", 110.0, 20); stems("b", 200.0, 20)
        val d = { t: com.byso.musicproducer.mix.MixTrack -> File(dir, t.songId) }
        fun all(m: Mix, solo: Pair<Int, Int>? = null) = Engine(m, d).use { e ->
            e.solo = solo; val f = FloatArray(2048); FloatArray((3 * s).toInt() / 1024 * 2048).also { o -> for (i in 0 until o.size / 2048) { e.render(2 * s + i * 1024L, f, 1024); f.copyInto(o, i * 2048) } }
        }
        val one = two.drop(two.tracks[1].id)
        val whole = all(one); val cut = all(one.split(1, 3 * s)!!)
        assertTrue("a split changed the sound", whole.indices.all { abs(whole[it] - cut[it]) < 1f })
        val bass = Stem.BASS.ordinal; val t = one.tracks[0]
        val noBass = all(one.with(t.copy(on = List(6) { it != bass })))
        val onlyBass = all(one, 1 to bass)
        assertTrue(whole.indices.all { abs(whole[it] - noBass[it] - onlyBass[it]) < 2f })
        assertEquals(110.0, hz(ShortArray(onlyBass.size) { onlyBass[it].toInt().toShort() }), 1.0)
        val gap = all(one.cut(1, 2 * s, 5 * s)); assertTrue(gap.all { it == 0f })
        stems("a", 110.0, 20, 30000.0); stems("b", 200.0, 20, 30000.0)
        val loud = all(two); assertTrue("crackles", loud.count { abs(it) > 32700f } < loud.size / 200); assertTrue(loud.maxOf { abs(it) } > 25000f)
        assertTrue(a.exists())
    }

    @Test fun stretchChangesSpeedAndKeySeparately() {
        val src = File(dir, "t.wav").also { tone(it, 220.0, 10) }
        for ((speed, key) in listOf(8.0 to 0, -12.5 to 0, 0.0 to 3, 0.0 to -5, 10.0 to 2)) {
            val out = File(dir, "o.wav")
            Stretch.run(listOf(src), listOf(out), speed, key)
            WavReader(out).use { r ->
                assertEquals(Stretch.length(10 * s, speed), r.frames)
                val b = ShortArray((4 * s).toInt() * 2); r.read(2 * s, b, b.size / 2)
                val want = 220 * Math.pow(2.0, key / 12.0)
                assertEquals("speed $speed key $key", want, hz(b), want * 0.006)
                // A steady tone must stay steady: no dips or bumps where slices join.
                val lv = (0 until 190).map { i -> var m = 0; for (j in i * 1764 until i * 1764 + 1764) m = maxOf(m, abs(b[j].toInt())); m }
                assertTrue("uneven $speed $key ${lv.minOrNull()} ${lv.maxOrNull()}", lv.minOrNull()!! > 7000 && lv.maxOrNull()!! < 9000)
            }
        }
    }

    private fun kick(name: String, bpm: Double, first: Double, secs: Int = 60) = File(dir, name).also { f ->
        WavWriter(f).use { w ->
            val beat = 60 / bpm
            val b = ShortArray(RATE * secs * 2) { i -> val t = i / 2 / RATE.toDouble() - first; val u = t % beat; (if (t < 0) 0.0 else 20000 * sin(2 * PI * 60 * u) * Math.exp(-u * 18)).toInt().toShort() }
            w.write(b, b.size)
        }
    }

    @Test fun beatsLineUpAfterABlend() {
        val a = Beat.find(kick("k1.wav", 120.07, 0.3), 120.0)!!; val b = Beat.find(kick("k2.wav", 111.94, 0.17), 112.0)!!
        assertEquals(120.07, a.bpm, 0.03); assertEquals(111.94, b.bpm, 0.03)
        val sp = Match.speed(b.bpm, a.bpm)!!
        val fast = File(dir, "k3.wav"); Stretch.run(listOf(File(dir, "k2.wav")), listOf(fast), sp, 0)
        val c = Beat.find(fast, a.bpm)!!
        val m = Mix().add("a", "A", 60 * s).add("b", "B", Stretch.length(60 * s, sp))
        for (x in listOf(Blend.onTop(m, mapOf(1 to a, 3 to c)), Blend.oneAfterAnother(m, mapOf(1 to a, 3 to c)))) {
            val gap = (x.clips[1].x + c.first - a.first) / a.length
            assertEquals("off the beat", 0.0, gap - Math.round(gap), 0.001)
            // Still together near the end, not just at the start.
            assertTrue("drifts", abs(c.length - a.length) * 100 < RATE * 0.03)
            assertTrue(x.clips.all { x.free(it) })
        }
        val on = Blend.onTop(m, emptyMap()).tracks[1].on
        assertFalse(on[Stem.VOCALS.ordinal]); assertFalse(on[Stem.BASS.ordinal]); assertTrue(on[Stem.DRUMS.ordinal])
        for (sh in Blend.Share.entries) {
            val t = Blend.onTop(m, emptyMap(), sh).tracks
            assertEquals("two voices in $sh", 1, t.count { it.on[Stem.VOCALS.ordinal] }); assertEquals("bass in $sh", 1, t.count { it.on[Stem.BASS.ordinal] })
        }
        assertEquals(1, Blend.onTop(m.add("c", "C", 60 * s), emptyMap(), Blend.Share.SECOND_VOICE).tracks.count { it.on[Stem.VOCALS.ordinal] })
        assertEquals(Blend.Share.SECOND_VOICE, Blend.choose(5.0, 100.0, 60.0, 100.0)); assertEquals(Blend.Share.FIRST_VOICE, Blend.choose(60.0, 100.0, 30.0, 100.0)); assertEquals(Blend.Share.BOTH, Blend.choose(0.0, 100.0, 0.0, 90.0))
        assertEquals(listOf(50, 100), Blend.balance(m, mapOf(1 to 80.0, 3 to 40.0)).tracks.map { it.vol[0] })
        assertNull(Beat.find(File(dir, "quiet.wav").also { tone(it, 100.0, 10, 0.0) }, 120.0))
    }

    @Test fun hummingBecomesNotes() {
        val want = listOf(57, 60, 62, 62, 57, 64); val len = RATE / 2; val rnd = java.util.Random(2)
        for (off in listOf(0.0, 0.35, -0.3)) {
            var ph = 0.0
            val x = ShortArray(len * want.size + RATE / 2) { i ->
                val k = i / len; if (k >= want.size) return@ShortArray (rnd.nextGaussian() * 20).toInt().toShort()
                val u = (i % len) / RATE.toDouble()
                ph += 2 * PI * 440 * Math.pow(2.0, (want[k] + off + 0.15 * sin(2 * PI * 5 * u) - 69) / 12) / RATE
                val g = minOf(1.0, u / 0.03, (0.47 - u).coerceAtLeast(0.0) / 0.03)
                (g * 7000 * (sin(ph) + 0.5 * sin(2 * ph) + 0.3 * sin(3 * ph)) + rnd.nextGaussian() * 60).toInt().toShort()
            }
            assertEquals("hummed $off out of tune", want, Hum.notes(x).map { it.midi })
        }
        assertTrue(Hum.notes(ShortArray(RATE)).isEmpty())
        val p = Hum.play(listOf(Note(69, 0, RATE)), RATE); assertEquals(440.0, hz(p), 3.0)
    }
}
