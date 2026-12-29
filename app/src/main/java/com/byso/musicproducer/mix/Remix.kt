package com.byso.musicproducer.mix

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.split.Stem
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Makes a new instrumental out of one or two split songs. Voices are never used.
 * Drum hits are lifted from the songs and played in a new pattern. Bass notes and riffs come from the songs' strongest
 * bars, moved to one speed and key, then chopped and played in a new order. Hits and stops follow the video's moments.
 */
object Remix {
    /** [key] is the note of the relative major, 0..11, so songs in related keys count as matching. */
    class Source(val dir: File, val beat: Beat, val key: Int)

    /** Which song sets the speed, key and groove. */
    enum class Lead { FIRST, SECOND, BOTH }

    class Result(val files: Map<Stem, File>, val beat: Double)

    private val PLAYED = listOf(Stem.GUITAR, Stem.PIANO, Stem.OTHER)

    fun keyOf(name: String): Int {
        val notes = listOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
        val i = notes.indexOf(name.substringBefore(' ')).coerceAtLeast(0)
        return if (name.endsWith("minor")) (i + 3) % 12 else i
    }

    /** Speed the new song plays at, in frames per beat. The video may pull it a little so more moments land on a beat. */
    fun tempo(a: Double, b: Double?, lead: Lead, cues: List<Long>): Double {
        fun tidy(x: Double): Double { var v = x; while (60.0 * RATE / v < 68) v /= 2; while (60.0 * RATE / v > 165) v *= 2; return v }
        val base = tidy(when { b == null || lead == Lead.FIRST -> a; lead == Lead.SECOND -> b; else -> sqrt(a * near(b, a)) })
        if (cues.isEmpty()) return base
        return (-10..10).map { base * (1 + it * 0.005) }.minByOrNull { len ->
            cues.sumOf { abs(it / len - (it / len).roundToLong()) } / cues.size + abs(len / base - 1) * 2
        }!!
    }

    /** [x] doubled or halved until it is as close as it gets to [to]. */
    internal fun near(x: Double, to: Double) = x / 2.0.pow((ln(x / to) / ln(2.0)).roundToInt())

    // ---- What a song offers

    internal class Hit(val pcm: FloatArray)

    internal class Song(val s: Source, val len: Double, val first: Double, val bars: Int, val level: Map<Stem, DoubleArray>) {
        var groove = Array(3) { DoubleArray(16) }
        var kick: Hit? = null; var snare: Hit? = null; var hat: Hit? = null
        /** Instruments worth using, strongest first. */
        val riffs = PLAYED.filter { level.getValue(it).average() > 40 }.sortedByDescending { level.getValue(it).average() }
        fun at(bar: Int) = (first + bar * 4 * len).roundToLong()
    }

    internal fun load(s: Source, target: Double, stop: () -> Boolean): Song {
        val len = near(s.beat.length, target)
        val drums = WavReader(File(s.dir, Stem.DRUMS.fileName))
        drums.use { d ->
            var first = s.beat.first; while (first - len >= 0) first -= len
            val cells = ((d.frames - first) / len * 4).toInt()
            if (cells < 32) throw java.io.IOException("One of those songs is too short to use")
            // Low, middle and high loudness of the drums on every sixteenth note.
            val low = DoubleArray(cells); val mid = DoubleArray(cells); val high = DoubleArray(cells); val start = LongArray(cells)
            val lead = (RATE * 0.02).toInt(); val n = min((len / 4).toInt() + lead, RATE / 6); val b = ShortArray(n * 2)
            for (c in 0 until cells) {
                if (c % 200 == 0 && stop()) throw CancellationException("Stopped")
                val from = max(0L, (first + c * len / 4).roundToLong() - lead)
                val got = d.read(from, b, n); var lp = 0.0; var hp = 0.0; var last = 0.0
                val env = DoubleArray(got / 110 + 1)
                for (i in 0 until got) {
                    val x = (b[i * 2] + b[i * 2 + 1]) / 2.0
                    lp += 0.02 * (x - lp); hp = 0.55 * (hp + x - last); last = x
                    low[c] += lp * lp; high[c] += hp * hp; mid[c] += (x - lp) * (x - lp) - hp * hp; env[i / 110] += x * x
                }
                low[c] = sqrt(low[c] / max(1, got)); high[c] = sqrt(high[c] / max(1, got)); mid[c] = sqrt(max(0.0, mid[c]) / max(1, got))
                // Where the hit really starts, so it lands exactly on the new beat.
                var best = 0.0; var bi = lead / 110
                for (i in 1 until env.size) { val r = sqrt(env[i]) - sqrt(env[i - 1]); if (r > best) { best = r; bi = i } }
                start[c] = max(0L, from + (bi - 1) * 110L)
            }
            // The bar starts where the low end is strongest and, more tellingly, where the chords change.
            val kicks = DoubleArray(4) { p -> var t = 0.0; var k = p * 4; while (k < cells) { t += low[k]; k += 16 }; t / ((cells - p * 4) / 16.0) }
            val turns = Cover.turns(s.dir, first, len, cells / 4, stop)
            val phase = (0..3).maxByOrNull { p -> kicks[p] / kicks.maxOrNull()!!.coerceAtLeast(1e-9) + 1.5 * turns[p] / turns.maxOrNull()!!.coerceAtLeast(1e-9) }!!
            first += phase * len
            val shift = phase * 4; val bars = (cells - shift) / 16
            val level = (PLAYED + Stem.BASS + Stem.DRUMS).associateWith { stem ->
                WavReader(File(s.dir, stem.fileName)).use { r ->
                    val per = (4 * len).toInt(); val q = ShortArray(2048)
                    DoubleArray(bars) { bar ->
                        if (stop()) throw CancellationException("Stopped")
                        var e = 0.0; var c = 0
                        for (k in 0 until 12) { val g = r.read((first + bar * 4 * len).toLong() + per * k.toLong() / 12, q, 1024); for (i in 0 until g * 2) e += q[i].toDouble() * q[i]; c += g * 2 }
                        sqrt(e / max(1, c))
                    }
                }
            }
            val song = Song(s, len, first, bars, level)
            fun habit(x: DoubleArray): DoubleArray {
                val h = DoubleArray(16); for (c in shift until shift + bars * 16) { val was = if (c > 0) x[c - 1] else 0.0; h[(c - shift) % 16] += max(0.0, x[c] - was * 0.6) }
                val top = h.maxOrNull()!!.coerceAtLeast(1e-9); return DoubleArray(16) { h[it] / top }
            }
            song.groove = arrayOf(habit(low), habit(mid), habit(high))
            if (level.getValue(Stem.DRUMS).average() > 60) {
                fun take(score: (Int) -> Double, secs: Double): Hit? {
                    val c = (shift until cells).maxByOrNull(score) ?: return null
                    if (score(c) <= 0) return null
                    return Hit(clip(d, start[c], (secs * RATE).toInt()))
                }
                song.kick = take({ c -> low[c] * low[c] / (low[c] + mid[c] * 0.5 + high[c] + 1) }, 0.32)
                song.snare = take({ c -> val m = mid[c] + high[c]; m * m / (m + low[c] * 2.5 + 1) }, 0.30)
                song.hat = take({ c -> val m = high[c]; if (m < 20) 0.0 else m / (low[c] + mid[c] * 1.2 + m * 0.4 + 30) }, 0.10)
            }
            return song
        }
    }

    private fun clip(r: WavReader, from: Long, n: Int): FloatArray {
        val b = ShortArray(n * 2); val got = r.read(max(0L, from), b, n)
        return FloatArray(n * 2) { if (it < got * 2) b[it] / 32768f else 0f }
    }

    /** Four bars of a song at the new speed and key. */
    private class Phrase(val bass: FloatArray, val riff: List<Pair<Stem, FloatArray>>, val step: Double) {
        /** Where bass notes start, in sixteenths. */
        val notes: BooleanArray = BooleanArray(64).also { on ->
            var was = 0.0
            for (c in 0 until 64) { var e = 0.0; val a = (c * step).toInt(); for (i in a until min(bass.size / 2, a + 900)) e += abs(bass[i * 2]); e /= 900; on[c] = c % 16 == 0 || (e > 0.01 && e > was * 1.35); was = e }
        }
    }

    private fun phrase(song: Song, bar: Int, target: Double, key: Int, tmp: File, stop: () -> Boolean): Phrase {
        val stems = listOf(Stem.BASS) + song.riffs.take(2)
        val n = (16 * song.len + song.len).toLong(); val from = song.at(bar)
        val cut = stems.map { File(tmp, "in_${it.name}.wav") }; val out = stems.map { File(tmp, "out_${it.name}.wav") }
        try {
            val b = ShortArray(8192)
            stems.forEachIndexed { i, s ->
                WavReader(File(song.s.dir, s.fileName)).use { r -> WavWriter(cut[i]).use { w ->
                    var at = 0L
                    while (at < n) { val g = r.read(from + at, b, min(4096L, n - at).toInt()); if (g <= 0) break; w.write(b, g * 2); at += g }
                    b.fill(0); while (at < n) { val g = min(4096L, n - at).toInt(); w.write(b, g * 2); at += g }
                } }
            }
            var shift = Math.floorMod(key - song.s.key, 12); if (shift > 6) shift -= 12
            val speed = (song.len / target - 1) * 100
            if (abs(speed) < 0.05 && shift == 0) cut.forEachIndexed { i, f -> f.copyTo(out[i], true) } else Stretch.run(cut, out, speed, shift, stop)
            val pcm = out.map { f -> WavReader(f).use { r -> clip(r, 0, (17 * target).toInt()) } }
            return Phrase(pcm[0], stems.drop(1).mapIndexed { i, s -> s to pcm[i + 1] }, target / 4)
        } finally { (cut + out).forEach { it.delete() } }
    }

    // ---- The new song

    private class Event(val pcm: FloatArray, val from: Int, val at: Long, val len: Int, val gain: Float, val fadeIn: Int = 60, val fadeOut: Int = 220)

    /** Orders for the eight half-beats of a bar. Slices stay in their own half, so the chords still make sense. */
    private val ORDERS = listOf(
        intArrayOf(0, 1, 0, 3, 4, 5, 4, 7), intArrayOf(0, 0, 2, 3, 4, 4, 6, 7), intArrayOf(0, 1, 2, 0, 4, 5, 6, 4), intArrayOf(2, 3, 0, 1, 6, 7, 4, 5),
        intArrayOf(0, -1, 0, 1, 4, -1, 4, 5), intArrayOf(0, 1, 1, 3, 4, 6, 5, 7), intArrayOf(0, 2, 1, 2, 4, 6, 5, 6), intArrayOf(0, 1, -1, 1, 4, 5, -1, 7),
    )

    fun make(songs: List<Source>, lead: Lead, frames: Long, cues: List<Long>, seed: Int, tmp: File, stop: () -> Boolean = { false }, progress: (Float) -> Unit = {}): Result {
        require(songs.size in 1..2 && frames > 0)
        val rng = Random(seed)
        val beat = tempo(songs[0].beat.length, songs.getOrNull(1)?.beat?.length, if (songs.size == 1) Lead.FIRST else lead, cues)
        val all = songs.mapIndexed { i, s -> load(s, beat, stop).also { progress(0.05f + 0.2f * (i + 1)) } }
        val boss = if (songs.size == 2 && lead == Lead.SECOND) all[1] else all[0]
        val other = all.firstOrNull { it !== boss }
        val step = beat / 4; val bar = beat * 4; val bars = max(1, kotlin.math.ceil(frames / bar).toInt())

        // Two phrases that take turns: both from one song, or one from each.
        fun best(s: Song, skip: Int? = null): Int {
            val last = max(0, s.bars - 4)
            val strength = { b: Int -> (b until min(s.bars, b + 4)).minOf { i -> s.riffs.sumOf { r -> s.level.getValue(r)[i] } * 1.0 + s.level.getValue(Stem.BASS)[i] } }
            val order = (0..last).filter { skip == null || abs(it - skip) >= 4 }.ifEmpty { listOf(0) }.sortedByDescending(strength)
            val good = ArrayList<Int>(); for (b in order) { if (good.none { abs(it - b) < 4 }) good += b; if (good.size == 6) break }
            return good[rng.nextInt(good.size)]
        }
        val one = best(boss)
        val a = phrase(boss, one, beat, boss.s.key, tmp, stop); progress(0.55f)
        val b = if (other != null) phrase(other, best(other), beat, boss.s.key, tmp, stop) else if (boss.bars >= 8) phrase(boss, best(boss, one), beat, boss.s.key, tmp, stop) else a
        progress(0.75f)

        // Drum sounds. With two songs, each brings some of the kit.
        val kits = if (rng.nextBoolean()) all else all.reversed()
        val kick = kits.firstNotNullOfOrNull { it.kick }; val snare = kits.reversed().firstNotNullOfOrNull { it.snare }; val hat = kits.firstNotNullOfOrNull { it.hat }
        val groove = Array(3) { g -> DoubleArray(16) { i -> if (other != null && lead == Lead.BOTH) (boss.groove[g][i] + other.groove[g][i]) / 2 else boss.groove[g][i] } }
        fun pattern(): Array<BooleanArray> {
            fun roll(g: Int, need: Double, wild: Double) = BooleanArray(16) { groove[g][it] + (rng.nextDouble() - 0.5) * wild > need }
            val k = roll(0, 0.55, 0.5); k[0] = true; if (k.count { it } < 2) k[if (rng.nextBoolean()) 8 else 10] = true
            // One or two extra kicks between the beats keep every take different.
            repeat(1 + rng.nextInt(2)) { k[intArrayOf(3, 6, 7, 10, 11, 14)[rng.nextInt(6)]] = true }
            val s = roll(1, 0.72, 0.3); if (s.count { it } !in 1..5) { s.fill(false); s[4] = true; s[12] = true }
            val h = roll(2, 0.4, 0.5); for (i in 0 until 16 step if (h.count { it } < 4) 2 else 4) h[i] = true
            return arrayOf(k, s, h)
        }
        val main = pattern(); val turn = pattern().also { it[1] = main[1] }
        val riffA = ORDERS[rng.nextInt(ORDERS.size)]; val riffB = ORDERS[rng.nextInt(ORDERS.size)]

        // Video moments: a hit on each, and a short stop just before the ones with room around them.
        val marks = cues.filter { it in 0 until frames }.sorted()
        val stops = ArrayList<Long>(); for (c in marks) if (c > bar && (stops.isEmpty() || c - stops.last() > bar * 1.5)) stops += c
        val intro = if (frames < bar * 3) 0L else marks.firstOrNull { it in (beat * 2).toLong()..(bar * 2.2).toLong() } ?: bar.toLong()
        val breakBar = if (bars >= 8) (bars * 0.6).toInt() else -1
        fun quiet(p: Long) = stops.any { p >= it - beat * 0.9 && p < it - beat * 0.05 }
        fun marked(p: Long) = marks.any { abs(it - p) < RATE * 0.09 }

        val lanes = LinkedHashMap<Stem, MutableList<Event>>()
        fun put(s: Stem, e: Event) { if (e.at < frames && e.len > 0) lanes.getOrPut(s) { ArrayList() } += e }
        fun hit(h: Hit?, at: Long, gain: Float) { if (h != null) put(Stem.DRUMS, Event(h.pcm, 0, at, h.pcm.size / 2, gain, 20, h.pcm.size / 6)) }

        for (n in 0 until bars) {
            val t0 = n * bar; val second = (n / 4) % 2 == 1; val ph = if (second) b else a; val q = n % 4; val base = q * 16
            val pat = if (q == 3) turn else main; val rest = n == breakBar
            for (i in 0 until 16) {
                val at = (t0 + i * step).roundToLong(); val before = at < intro
                if (!quiet(at)) {
                    if (pat[2][i] && !marked(at)) hit(hat, at, if (i % 4 == 0) 0.55f else 0.38f)
                    if (!before && !rest && !marked(at)) {
                        if (pat[0][i]) hit(kick, at, 1f)
                        if (pat[1][i]) hit(snare, at, 0.85f)
                        if (q == 3 && n % 8 == 7 && i >= 13) hit(snare, at, 0.35f + 0.12f * (i - 12))
                    }
                }
            }
            // Bass: the song's own notes from this bar, played with the new kick.
            if ((t0 + bar) > intro) {
                val on = (0 until 16).filter { pat[0][it] || (it % 4 == 2 && main[2][it] && groove[0][it] > 0.25) }.ifEmpty { listOf(0) }
                on.forEachIndexed { k, i ->
                    val at = (t0 + i * step).roundToLong()
                    if (at >= intro - 10 && !quiet(at)) {
                        var note = i; while (note > 0 && !ph.notes[base + note]) note--
                        val end = on.getOrElse(k + 1) { 16 }
                        put(Stem.BASS, Event(ph.bass, ((base + note) * step).toInt(), at, min(((end - i) * step * 0.96).toInt(), (step * 6).toInt()), 1f, 130, 500))
                    }
                }
            }
            val order = if (second) riffB else riffA
            ph.riff.forEachIndexed { r, (stem, pcm) ->
                // The second instrument joins once the song has opened up.
                if (r == 0 || (n >= 2 && !rest)) {
                    var i = 0
                    while (i < 8) {
                        val from = if (q == 3 && i >= 6) i else order[i]
                        var run = 1; while (i + run < 8 && (if (q == 3 && i + run >= 6) i + run else order[i + run]) == from + run && from >= 0) run++
                        val at = (t0 + i * 2 * step).roundToLong()
                        if (from >= 0) put(stem, Event(pcm, ((base + from * 2) * step).toInt(), at, (run * 2 * step).toInt() + 200, 1f, 130, 330))
                        i += run
                    }
                }
            }
        }
        for (c in marks) { hit(kick, c, 1.1f); hit(snare, c, 0.95f) }
        val files = LinkedHashMap<Stem, File>()
        try {
            val peak = mapOf(Stem.DRUMS to 0.62f, Stem.BASS to 0.42f)
            val lead1 = a.riff.firstOrNull()?.first
            lanes.entries.forEachIndexed { i, (stem, ev) ->
                val f = File(tmp, "remix_${stem.name}.wav"); files[stem] = f
                write(f, ev.sortedBy { it.at }, frames, peak[stem] ?: if (stem == lead1) 0.40f else 0.28f, if (stem == Stem.DRUMS || stem == Stem.BASS) null else { p -> if (quiet(p)) 0.12f else 1f }, stop)
                progress(0.75f + 0.25f * (i + 1) / lanes.size)
            }
            if (files.isEmpty()) throw java.io.IOException("Those songs have no instruments the app can use")
            return Result(files, beat)
        } catch (e: Throwable) { files.values.forEach { it.delete() }; throw e }
    }

    /** Lays the pieces down in small blocks, so long videos don't fill the phone's memory. */
    private fun write(f: File, ev: List<Event>, frames: Long, peak: Float, duck: ((Long) -> Float)?, stop: () -> Boolean) {
        val n = 4096; val mix = FloatArray(n * 2); val out = ShortArray(n * 2)
        // Loudness of a typical strong moment, so quiet and loud songs come out alike.
        val loud = ev.take(200).map { e -> var m = 0f; var i = e.from * 2; val end = min(e.pcm.size, (e.from + e.len) * 2); while (i < end) { m = max(m, abs(e.pcm[i]) * e.gain); i += 7 }; m }.sorted()
        val gain = peak / (loud.getOrElse((loud.size * 0.8).toInt()) { 1f }).coerceAtLeast(0.02f)
        var next = 0; val live = ArrayList<Event>(); var at = 0L; var level = 1f
        WavWriter(f).use { w ->
            while (at < frames) {
                if (stop()) throw CancellationException("Stopped")
                val c = min(n.toLong(), frames - at).toInt(); mix.fill(0f)
                while (next < ev.size && ev[next].at < at + c) live += ev[next++]
                val it = live.iterator()
                while (it.hasNext()) {
                    val e = it.next(); val a = max(0L, e.at - at).toInt(); val z = min(c.toLong(), e.at + e.len - at).toInt()
                    for (i in a until z) {
                        val k = (at + i - e.at).toInt(); val j = (e.from + k) * 2; if (j + 1 >= e.pcm.size) break
                        val g = e.gain * min(1f, min((k + 1f) / e.fadeIn, (e.len - k).toFloat() / e.fadeOut))
                        mix[i * 2] += e.pcm[j] * g; mix[i * 2 + 1] += e.pcm[j + 1] * g
                    }
                    if (e.at + e.len <= at + c) it.remove()
                }
                for (i in 0 until c) {
                    val p = at + i; if (duck != null) level += (duck(p) - level) * 0.004f
                    val end = min(1f, (frames - p) / (RATE * 0.25f)) * level
                    for (s in 0..1) out[i * 2 + s] = (tanh(mix[i * 2 + s] * gain * end * 1.1f) / 1.1f * 32000).toInt().coerceIn(-32000, 32000).toShort()
                }
                w.write(out, c * 2); at += c
            }
        }
    }
}
