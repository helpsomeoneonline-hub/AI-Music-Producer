package com.byso.musicproducer.mix

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.split.Stem
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/** Recorded instruments packed in band.bin (Fluid R3 GM, CC BY 3.0). Made by tools/make_band.py. */
class Band(input: InputStream) {
    class Sound(val midi: Int, val pcm: FloatArray)
    private class Raw(val midi: Int, val n: Int, val data: ByteArray)
    private val raw = HashMap<String, ArrayList<Raw>>()
    private val made = HashMap<String, List<Sound>>()

    init {
        DataInputStream(input.buffered(1 shl 16)).use { d ->
            fun le(n: Int): Int { var v = 0; for (i in 0 until n) v = v or (d.readUnsignedByte() shl (8 * i)); return v }
            val head = ByteArray(4); d.readFully(head); require(String(head) == "BND1") { "The instrument file is damaged" }
            repeat(le(2)) {
                val name = ByteArray(d.readUnsignedByte()); d.readFully(name)
                val midi = d.readUnsignedByte(); val n = le(4); val b = ByteArray((n + 1) / 2); d.readFully(b)
                raw.getOrPut(String(name)) { ArrayList() } += Raw(midi, n, b)
            }
        }
    }

    /** Every recording of one instrument, unpacked when first needed. */
    fun of(name: String): List<Sound> = made.getOrPut(name) {
        raw.getValue(name).map { r ->
            var p = 0; var k = 0
            Sound(r.midi, FloatArray(r.n) { i ->
                val c = (r.data[i / 2].toInt() shr (if (i % 2 == 0) 0 else 4)) and 15; val st = STEP[k]
                var q = st shr 3; if (c and 4 != 0) q += st; if (c and 2 != 0) q += st shr 1; if (c and 1 != 0) q += st shr 2
                p = (if (c and 8 != 0) p - q else p + q).coerceIn(-32768, 32767); k = (k + MOVE[c and 7]).coerceIn(0, 88); p / 32768f
            })
        }.sortedBy { it.midi }
    }
    fun drum(midi: Int) = of("kit").first { it.midi == midi }

    companion object {
        const val HZ = 32000
        private val MOVE = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)
        private val STEP = intArrayOf(7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767)
    }
}

/**
 * Keeps a song's melody and gives it a new sound: the tune is written down as notes and played by another instrument,
 * over new drums, bass and chords that follow the song's own chords and speed.
 */
object Cover {
    /** [home] is the note the instrument sounds best around; [rings] means a note dies away by itself. */
    enum class Lead(val title: String, val sound: String, val home: Int, val rings: Boolean) {
        STEELPAN("Steelpan", "steelpan", 68, true), PIANO("Piano", "piano", 71, true), GUITAR("Guitar", "guitar", 64, true), FLUTE("Flute", "flute", 76, false),
        VIOLIN("Violin", "violin", 71, false), TRUMPET("Trumpet", "trumpet", 67, false), SAX("Sax", "sax", 64, false), MARIMBA("Marimba", "marimba", 72, true),
    }

    /** Hits by sixteenth note. [bass] pairs are step to semitones above the chord. */
    enum class Style(
        val title: String, internal val kick: IntArray, internal val snare: IntArray, internal val snareSound: Int, internal val hat: IntArray, internal val open: IntArray, internal val extra: Map<Int, IntArray>,
        internal val bass: List<Pair<Int, Int>>, internal val chords: IntArray, internal val hold: Int, internal val keys: String, internal val pad: Boolean, internal val swing: Double = 0.0,
    ) {
        SOCA("Soca", s(0, 4, 8, 12), s(3, 6, 11, 14), 38, s(0, 2, 4, 6, 8, 10, 12, 14), s(2, 6, 10, 14), mapOf(56 to s(0, 3, 6, 8, 11, 14), 70 to s(1, 3, 5, 7, 9, 11, 13, 15)), listOf(0 to 0, 3 to 0, 6 to 7, 8 to 0, 11 to 0, 14 to 7), s(2, 6, 10, 14), 1, "piano", false),
        REGGAE("Reggae", s(8), s(8), 37, s(0, 2, 4, 6, 8, 10, 12, 14), s(14), mapOf(70 to s(4, 12)), listOf(0 to 0, 6 to 0, 8 to 7, 10 to 12, 14 to 7), s(4, 12), 1, "organ", false, 0.12),
        DANCEHALL("Dancehall", s(0, 3, 8, 11), s(6, 14), 38, s(0, 2, 4, 6, 8, 10, 12, 14), s(), mapOf(63 to s(3, 7, 11, 15), 39 to s(14)), listOf(0 to 0, 3 to 0, 6 to 0, 8 to 0, 11 to 7, 14 to 0), s(0, 6, 12), 2, "epiano", false),
        AFRO("Afrobeats", s(0, 7, 8), s(12), 38, s(2, 6, 10, 14), s(), mapOf(37 to s(0, 3, 6, 10, 12), 70 to s(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15), 64 to s(5, 13)), listOf(0 to 0, 3 to 7, 6 to 0, 10 to 0, 12 to 7), s(3, 6, 10), 3, "epiano", false),
        TRAP("Trap", s(0, 7, 10), s(8), 39, s(0, 2, 4, 6, 7, 8, 10, 12, 13, 14, 15), s(), mapOf(), listOf(0 to 0, 7 to 0, 10 to 0), s(0), 14, "epiano", true),
        HOUSE("House", s(0, 4, 8, 12), s(4, 12), 39, s(0, 4, 8, 12), s(2, 6, 10, 14), mapOf(70 to s(1, 3, 5, 7, 9, 11, 13, 15)), listOf(2 to 0, 6 to 0, 10 to 0, 14 to 12), s(0, 3, 6, 10, 13), 2, "piano", true),
        RNB("R&B", s(0, 7, 10), s(4, 12), 38, s(0, 2, 4, 6, 8, 10, 12, 14), s(), mapOf(37 to s(15)), listOf(0 to 0, 7 to 0, 10 to 7), s(0, 10), 7, "epiano", true, 0.14),
        ACOUSTIC("Acoustic", s(), s(), 37, s(), s(), mapOf(70 to s(2, 6, 10, 14), 54 to s(4, 12)), listOf(0 to 0, 8 to 7), s(0, 2, 4, 6, 8, 10, 12, 14), 3, "guitar", true),
    }
    private fun s(vararg x: Int) = x

    /** [fromSinger] is false when the melody had to come from the instruments. */
    class Result(val files: Map<Stem, File>, val frames: Long, val beat: Double, val beatAt: Double, val from: Long, val notes: List<Note>, val fromSinger: Boolean, val chords: List<Int>)

    // ---- Listening

    /** The sung tune. Empty when the voice mostly talks or raps. */
    internal fun sung(f: File, from: Long, frames: Long, key: Int, stop: () -> Boolean): List<Note> {
        val out = ArrayList<Note>(); var loud = 0L
        WavReader(f).use { r ->
            // A piece at a time, each with a little of the next so no note is cut at the join.
            val part = RATE * 20; val over = RATE; val b = ShortArray(8192)
            var at = 0L
            while (at < frames) {
                if (stop()) throw CancellationException("Stopped")
                val n = min((part + over).toLong(), frames - at).toInt(); val x = ShortArray(n); var k = 0
                while (k < n) { val g = r.read(from + at + k, b, min(4096, n - k)); if (g <= 0) break; for (i in 0 until g) x[k + i] = ((b[i * 2] + b[i * 2 + 1]) / 2).toShort(); k += g }
                for (i in 0 until min(n, part) step 441) { var e = 0; for (j in i until min(n, i + 441) step 7) e = max(e, abs(x[j].toInt())); if (e > 1200) loud += 441 }
                Hum.notes(x).forEach { if (it.start < part) out += it.copy(start = it.start + at.toInt()) }
                at += part
            }
        }
        val clean = tidy(out.sortedBy { it.start }, key)
        // Singing holds its notes. Talking slides about, so little of it survives as steady notes.
        val held = clean.filter { it.len > RATE * 0.14 }.sumOf { it.len.toLong() }
        return if (clean.size < 8 || held < loud * 0.38) emptyList() else clean
    }

    /** Joins wobbles, drops blips, and pulls doubtful short notes into the key. */
    internal fun tidy(notes: List<Note>, key: Int): List<Note> {
        val scale = intArrayOf(0, 2, 4, 5, 7, 9, 11)
        fun inKey(m: Int) = Math.floorMod(m - key, 12) in scale
        var l = notes.map { n -> if (inKey(n.midi) || n.len > RATE / 3) n else { val a = n.midi - 1; val b = n.midi + 1; n.copy(midi = if (inKey(a) && !inKey(b)) a else if (inKey(b) && !inKey(a)) b else a) } }
        repeat(2) {
            val o = ArrayList<Note>()
            for (n in l) {
                val p = o.lastOrNull()
                val gap = if (p == null) Int.MAX_VALUE else n.start - (p.start + p.len)
                if (p != null && gap < RATE / 14 && p.midi == n.midi && gap < RATE / 40) o[o.size - 1] = p.copy(len = n.start + n.len - p.start)
                // A quick slide belongs to the note it leads into.
                else if (p != null && gap < RATE / 14 && p.len < RATE / 9 && abs(p.midi - n.midi) <= 2) o[o.size - 1] = n.copy(start = p.start, len = n.start + n.len - p.start)
                else if (p != null && gap < RATE / 14 && n.len < RATE / 10 && abs(p.midi - n.midi) <= 1) o[o.size - 1] = p.copy(len = n.start + n.len - p.start)
                else o += n
            }
            l = o
        }
        l = l.filter { it.len > RATE / 13 }; if (l.isEmpty()) return l
        // A lone note an octave away from both neighbours is a misreading.
        return l.mapIndexed { i, n ->
            val near = (max(0, i - 3)..min(l.size - 1, i + 3)).map { l[it].midi }.sorted().let { it[it.size / 2] }
            var m = n.midi; while (m - near > 9) m -= 12; while (near - m > 9) m += 12; n.copy(midi = m)
        }
    }

    private class Fft(val n: Int) {
        val re = FloatArray(n); val im = FloatArray(n); private val bits = Integer.numberOfTrailingZeros(n)
        private val c = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }; private val s = FloatArray(n / 2) { -sin(2 * PI * it / n).toFloat() }
        val win = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / n)).toFloat() }
        fun run() {
            for (i in 0 until n) { val j = Integer.reverse(i) ushr (32 - bits); if (j > i) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
            var size = 2
            while (size <= n) {
                val h = size / 2; val step = n / size; var i = 0
                while (i < n) { var k = 0; for (a in i until i + h) { val b = a + h; val xr = re[b] * c[k] - im[b] * s[k]; val xi = re[b] * s[k] + im[b] * c[k]; re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi; k += step }; i += size }
                size *= 2
            }
        }
        /** Strength of each note 24..107 with [n] frames from [at], averaged by [d] first. */
        fun notes(rs: List<WavReader>, at: Long, d: Int, buf: ShortArray): FloatArray {
            re.fill(0f); im.fill(0f)
            for (r in rs) { val skip = if (at < 0) (-at / d).toInt() + 1 else 0; if (skip >= n) continue; val g = r.read(at + skip.toLong() * d, buf, (n - skip) * d); for (i in 0 until g / d) { var v = 0f; for (k in 0 until d) v += buf[(i * d + k) * 2] + buf[(i * d + k) * 2 + 1]; re[i + skip] += v / (d * 65536f) } }
            for (i in 0 until n) re[i] *= win[i]
            run(); val hz = RATE.toDouble() / d / n
            return FloatArray(84) { m -> val f = 440 * 2.0.pow((m + 24 - 69) / 12.0); val a = (f * 0.978 / hz).toInt(); val b = (f * 1.022 / hz).toInt() + 1; var t = 0f; for (k in a..min(b, n / 2 - 1)) t = max(t, re[k] * re[k] + im[k] * im[k]); sqrt(t) }
        }
    }

    /** The top line of the strongest instrument, when nobody sings. */
    internal fun played(f: File, from: Long, frames: Long, step: Double, grid: Double, key: Int, stop: () -> Boolean): List<Note> {
        val cells = ((frames - grid) / step).toInt(); if (cells < 8) return emptyList()
        val fft = Fft(2048); val buf = ShortArray(2048 * 2 * 4); val lo = 57; val hi = 88; val w = hi - lo + 1
        val sal = Array(cells) { FloatArray(w) }; val power = FloatArray(cells)
        WavReader(f).use { r ->
            for (c in 0 until cells) {
                if (c % 100 == 0 && stop()) throw CancellationException("Stopped")
                val e = fft.notes(listOf(r), from + (grid + c * step).toLong() - 400, 4, buf)
                for (m in lo..hi) { val i = m - 24; var v = e[i]; if (i + 12 < 84) v += 0.5f * e[i + 12]; if (i + 19 < 84) v += 0.3f * e[i + 19]; if (i >= 12) v -= 0.45f * e[i - 12]; sal[c][m - lo] = max(0f, v) * (1 + (m - lo) * 0.018f); power[c] += e[i] }
            }
        }
        val gate = power.sorted()[(cells * 0.9).toInt().coerceAtMost(cells - 1)] * 0.12f
        val scale = intArrayOf(0, 2, 4, 5, 7, 9, 11); val cost = Array(cells) { FloatArray(w) }; val back = Array(cells) { IntArray(w) }
        for (c in 0 until cells) { val top = sal[c].maxOrNull()!!.coerceAtLeast(1e-6f); for (i in 0 until w) { val own = sal[c][i] / top - (if (Math.floorMod(i + lo - key, 12) in scale) 0f else 0.15f)
            if (c == 0) cost[c][i] = own else { var b = -1e9f; for (j in 0 until w) { val v = cost[c - 1][j] - min(0.55f, abs(i - j) * 0.035f); if (v > b) { b = v; back[c][i] = j } }; cost[c][i] = b + own } } }
        val path = IntArray(cells); path[cells - 1] = cost[cells - 1].indices.maxByOrNull { cost[cells - 1][it] }!!; for (c in cells - 1 downTo 1) path[c - 1] = back[c][path[c]]
        val out = ArrayList<Note>()
        for (c in 0 until cells) {
            if (power[c] < gate) continue
            val m = path[c] + lo; val a = (grid + c * step).toInt(); val p = out.lastOrNull(); val again = c > 0 && sal[c][path[c]] > sal[c - 1][path[c]] * 1.6f
            if (p != null && p.midi == m && !again && a - (p.start + p.len) < step * 0.3) out[out.size - 1] = p.copy(len = (a + step - p.start).toInt()) else out += Note(m, max(0, a), step.toInt())
        }
        return out
    }

    /** How much the harmony changes on each of the four beats, on average. */
    internal fun turns(dir: File, first: Double, len: Double, beats: Int, stop: () -> Boolean): DoubleArray {
        val rs = listOf(Stem.GUITAR, Stem.PIANO, Stem.OTHER).map { WavReader(File(dir, it.fileName)) }; val bass = WavReader(File(dir, Stem.BASS.fileName))
        try {
            val fft = Fft(2048); val buf = ShortArray(2048 * 2 * 4); val sum = DoubleArray(4); val n = IntArray(4); var was: DoubleArray? = null
            for (b in 0 until min(beats, 480)) {
                if (stop()) throw CancellationException("Stopped")
                val at = (first + b * len + len * 0.1).toLong(); val v = DoubleArray(24)
                fft.notes(listOf(bass), at, 4, buf).forEachIndexed { i, x -> if (i < 36) v[i % 12] += x.toDouble() }; fft.notes(rs, at, 4, buf).forEachIndexed { i, x -> if (i in 24..64) v[12 + i % 12] += x.toDouble() }
                for (h in 0..1) { val t = sqrt((0..11).sumOf { v[h * 12 + it] * v[h * 12 + it] }).coerceAtLeast(1e-6); for (i in 0..11) v[h * 12 + i] /= t }
                was?.let { w -> sum[b % 4] += 2 - v.indices.sumOf { v[it] * w[it] }; n[b % 4]++ }; was = v
            }
            return DoubleArray(4) { sum[it] / max(1, n[it]) }
        } finally { rs.forEach { it.close() }; bass.close() }
    }

    /** One chord for each half bar: 0..11 major, 12..23 minor. */
    internal fun chords(dir: File, from: Long, grid: Double, half: Double, count: Int, key: Int, stop: () -> Boolean): List<Int> {
        val rs = listOf(Stem.GUITAR, Stem.PIANO, Stem.OTHER).map { WavReader(File(dir, it.fileName)) }; val bass = WavReader(File(dir, Stem.BASS.fileName))
        try {
            val fft = Fft(4096); val buf = ShortArray(4096 * 2 * 4); val scale = intArrayOf(0, 2, 4, 5, 7, 9, 11)
            val fit = Array(count) { c ->
                if (stop()) throw CancellationException("Stopped")
                val hi = DoubleArray(12); val low = DoubleArray(12)
                for (k in 0..2) { val at = from + (grid + c * half + (half - 16384).coerceAtLeast(0.0) * k / 2).toLong()
                    fft.notes(rs, at, 4, buf).forEachIndexed { i, v -> if (i in 24..64) hi[(i + 24) % 12] += v.toDouble() }; fft.notes(listOf(bass), at, 4, buf).forEachIndexed { i, v -> if (i in 4..32) low[(i + 24) % 12] += v.toDouble() * (if (k == 0) 1.5 else 1.0) } }
                val h = hi.sum().coerceAtLeast(1e-9); val l = low.sum().coerceAtLeast(1e-9); val some = hi.sum() > 1e-4 || low.sum() > 1e-4
                DoubleArray(24) { q -> val root = q % 12; val third = (root + if (q < 12) 4 else 3) % 12; val fifth = (root + 7) % 12
                    if (!some) 0.0 else (hi[root] + hi[third] * 1.1 + hi[fifth] * 0.8) / h + 0.75 * low[root] / l + 0.12 * low[fifth] / l + (if (listOf(root, third, fifth).all { Math.floorMod(it - key, 12) in scale }) 0.10 else 0.0) }
            }
            val best = Array(count) { DoubleArray(24) }; val back = Array(count) { IntArray(24) }
            for (c in 0 until count) for (q in 0 until 24) { if (c == 0) best[c][q] = fit[c][q] else { val p = (0 until 24).maxByOrNull { best[c - 1][it] - (if (it == q) 0.0 else if (c % 2 == 0) 0.05 else 0.13) }!!; back[c][q] = p; best[c][q] = best[c - 1][p] - (if (p == q) 0.0 else if (c % 2 == 0) 0.05 else 0.13) + fit[c][q] } }
            val out = IntArray(count); if (count > 0) out[count - 1] = best[count - 1].indices.maxByOrNull { best[count - 1][it] }!!
            for (c in count - 1 downTo 1) out[c - 1] = back[c][out[c]]
            return out.toList()
        } finally { rs.forEach { it.close() }; bass.close() }
    }

    // ---- Playing

    private class Voice(val s: Band.Sound, val rate: Double, val at: Long, val len: Int, val gain: Float, val pan: Float, val fade: Int)

    /**
     * [length] null keeps the whole song. Otherwise the stretch with the most melody is used.
     * [cues] are moments in a video that get a crash and a kick.
     */
    fun make(src: Remix.Source, band: Band, lead: Lead, style: Style, singer: Boolean, length: Long?, cues: List<Long>, seed: Int, tmp: File, stop: () -> Boolean = { false }, progress: (Float) -> Unit = {}): Result {
        val rng = Random(seed)
        var target = src.beat.length; while (60.0 * RATE / target < 70) target /= 2; while (60.0 * RATE / target > 160) target *= 2
        val song = Remix.load(src, target, stop); val len = song.len; val step = len / 4; val bar = len * 4; progress(0.15f)
        val all = WavReader(File(src.dir, Stem.DRUMS.fileName)).use { it.frames }
        val strongest = song.riffs.firstOrNull() ?: Stem.OTHER
        fun top(from: Long, n: Long, g: Double) = played(File(src.dir, strongest.fileName), from, n, step, g, src.key, stop)

        val voice = File(src.dir, Stem.VOCALS.fileName)
        var fromSinger = singer; var tune = if (singer) sung(voice, 0, all, src.key, stop) else emptyList(); progress(0.45f)
        if (tune.isEmpty()) { fromSinger = false; val g = song.first % step; tune = top(0, all, g) }
        if (tune.size < 4 && !singer) { tune = sung(voice, 0, all, src.key, stop); fromSinger = tune.isNotEmpty() }
        if (tune.size < 4) throw java.io.IOException("I couldn't find a clear melody in that song")
        progress(0.55f)

        // Which stretch to use.
        val frames = length ?: all
        val from = if (length == null || length >= all) 0L else {
            val bars = ((all - length) / bar).toInt()
            (0..max(0, bars)).map { (song.first + it * bar).roundToLong().coerceAtLeast(0) }.maxByOrNull { a -> tune.sumOf { n -> (min(a + length, n.start.toLong() + n.len) - max(a, n.start.toLong())).coerceAtLeast(0) } - a * 0.002 }!!
        }
        val grid = run { var g = (song.first - from) % bar; if (g > 0) g -= bar; g } // the bar line at or before the start
        var notes = tune.filter { it.start >= from - RATE / 20 && it.start < from + frames - RATE / 10 }.map { it.copy(start = max(0L, it.start - from).toInt()) }
        if (notes.isEmpty()) throw java.io.IOException("I couldn't find a clear melody in that part of the song")
        // Lean onto the beat without losing the singer's feel.
        notes = notes.map { n -> val near = grid + ((n.start - grid) / step).roundToLong() * step; val d = near - n.start; if (abs(d) < step * 0.45) n.copy(start = max(0, (n.start + d * 0.65).toInt())) else n }
        val mid = notes.sortedBy { it.midi }.let { it[it.size / 2].midi }; val up = ((lead.home - mid) / 12.0).roundToInt() * 12
        val count = kotlin.math.ceil((frames - grid) / (bar / 2)).toInt()
        val chord = chords(src.dir, from, grid, bar / 2, count, src.key, stop); progress(0.65f)

        val lanes = LinkedHashMap<Stem, ArrayList<Voice>>()
        fun play(lane: Stem, sound: String, midi: Int, at: Double, dur: Double, gain: Float, pan: Float = 0f, fade: Int = RATE / 12) {
            if (at < -RATE / 50 || at >= frames) return
            val s = band.of(sound).minByOrNull { abs(it.midi - midi) }!!
            lanes.getOrPut(lane) { ArrayList() } += Voice(s, 2.0.pow((midi - s.midi) / 12.0) * Band.HZ / RATE, max(0L, at.roundToLong()), dur.toInt().coerceAtLeast(200), gain, pan, fade)
        }
        fun drum(m: Int, at: Double, gain: Float, pan: Float = 0f) { if (at < -RATE / 50 || at >= frames) return; val s = band.drum(m)
            // The kit was recorded with a soft kick and very soft cymbals.
            val even = when (m) { 36 -> 1.9f; 42 -> 2.6f; 46 -> 1.6f; else -> 1f }
            lanes.getOrPut(Stem.DRUMS) { ArrayList() } += Voice(s, Band.HZ.toDouble() / RATE, max(0L, at.roundToLong()), (s.pcm.size * RATE.toLong() / Band.HZ).toInt(), gain * even, pan, 400)
        }

        // The melody.
        notes.forEachIndexed { i, n ->
            val m = n.midi + up; val next = notes.getOrNull(i + 1)?.start ?: Int.MAX_VALUE
            val strong = if (((n.start - grid) / len).let { abs(it - it.roundToLong()) } < 0.08) 1f else 0.88f
            if ((lead == Lead.STEELPAN || lead == Lead.MARIMBA) && n.len > len * 1.4) {
                // Pan and marimba players roll the long notes.
                var k = 0; while (k * step / 2 < n.len) { play(Stem.OTHER, lead.sound, m, n.start + k * step / 2, step, if (k == 0) strong else 0.5f + 0.06f * (k % 3)); k++ }
            } else play(Stem.OTHER, lead.sound, m, n.start.toDouble(), min(n.len * (if (lead.rings) 1.35 else 1.02), (next - n.start) * 1.02 + 300), strong, fade = if (lead.rings) RATE / 10 else RATE / 18)
        }

        // The band. Small choices from [seed] make every take its own.
        val ghost = List(16) { rng.nextDouble() < 0.12 }; val alt = rng.nextInt(3); val shape = rng.nextInt(3)
        val keys = if (style.keys == "guitar" && lead == Lead.GUITAR) "piano" else if (style.keys == "piano" && lead == Lead.PIANO) "epiano" else style.keys
        val lane = if (keys == "guitar") Stem.GUITAR else Stem.PIANO
        val bars = kotlin.math.ceil((frames - grid) / bar).toInt(); val intro = if (bars > 6) 1 + rng.nextInt(2) else 0
        for (b in 0 until bars) {
            if (stop()) throw CancellationException("Stopped")
            val t0 = grid + b * bar; fun t(i: Int) = t0 + (i + (if (i % 2 == 1) style.swing * 2 else 0.0)) * step
            val fill = b % 8 == 7 && style.snare.isNotEmpty(); val full = b >= intro; val rest = bars > 12 && b % 16 == 15 - alt
            if (full && b > 0 && (b - intro) % 8 == 0 && style.kick.isNotEmpty()) drum(49, t0, 0.5f, 0.3f)
            for (i in 0 until 16) {
                if (i in style.hat) drum(42, t(i), if (i % 4 == 0) 0.42f else 0.3f, 0.25f)
                if (i in style.open && full) drum(46, t(i), 0.26f, 0.25f)
                style.extra.forEach { (m, at) -> if (i in at) drum(m, t(i), if (m == 70) 0.28f + 0.1f * (i % 4 / 2) else 0.34f, if (m == 56 || m == 63) -0.35f else 0.4f) }
                if (full && !rest) {
                    if (i in style.kick) drum(36, t(i), if (i == 0) 1f else 0.88f)
                    if (i in style.snare && !(fill && i > 11)) drum(style.snareSound, t(i), if (style == Style.SOCA) 0.62f else 0.78f, -0.05f)
                    if (ghost[i] && i !in style.kick && i % 2 == 1 && style.kick.isNotEmpty()) drum(style.snareSound, t(i), 0.16f)
                    if (fill && i > 11) drum(38, t(i), 0.45f + 0.12f * (i - 12))
                }
            }
            for (h in 0..1) {
                val c = chord.getOrNull(b * 2 + h) ?: continue; val root = c % 12; val minor = c >= 12; val low = if (root < 4) 36 + root else 24 + root
                if (full) style.bass.filterIndexed { k, _ -> k == 0 || (k + alt) % 5 != 4 || bars < 4 }.filter { it.first / 8 == h }.forEach { (i, add) ->
                    val later = style.bass.firstOrNull { it.first > i }?.first ?: 16
                    play(Stem.BASS, "bass", low + (if (add == 12 && low > 38) 0 else add), t(i), (later - i) * step * (if (style == Style.TRAP) 1.0 else 0.82), 0.95f, fade = RATE / 30)
                }
                // Keep the three notes in one hand position, so changes sound smooth.
                val tones = listOf(root, (root + if (minor) 3 else 4) % 12, (root + 7) % 12).map { p -> var m = 48 + p; while (m < 55 + shape * 2) m += 12; m }.sorted()
                if (style == Style.ACOUSTIC) { val order = listOf(intArrayOf(0, 1, 2, 1), intArrayOf(0, 2, 1, 2), intArrayOf(2, 1, 0, 1))[shape]; for (k in 0..3) play(lane, keys, tones[order[k]] - (if (k == 0) 12 else 0), t(h * 8 + k * 2), step * 5, if (k == 0) 0.62f else 0.48f, -0.25f) }
                else style.chords.filter { it / 8 == h }.forEach { i -> tones.forEachIndexed { k, m -> play(lane, keys, m, t(i) + k * 60, style.hold * step * 0.95, 0.36f, -0.25f, RATE / 25) } }
                if (style.pad && b >= intro) tones.forEach { play(lane, "strings", it, t0 + h * 8 * step, 8.3 * step, 0.17f, 0.2f, RATE / 5) }
            }
        }
        for (c in cues) if (c in 0 until frames) { drum(36, c.toDouble(), 1f); drum(49, c.toDouble(), 0.6f, -0.2f) }

        val files = LinkedHashMap<Stem, File>()
        try {
            val peak = mapOf(Stem.DRUMS to 0.75f, Stem.BASS to 0.46f, Stem.OTHER to 0.55f)
            lanes.entries.forEachIndexed { i, (stem, v) ->
                val f = File(tmp, "cover_${stem.name}.wav"); files[stem] = f
                write(f, v.sortedBy { it.at }, frames, (peak[stem] ?: 0.58f), if (stem == Stem.OTHER) (len * 0.75).toInt() else 0, if (stem == Stem.OTHER) 0.24f else 0f, stop)
                progress(0.65f + 0.3f * (i + 1) / lanes.size)
            }
            // The singer comes along on the Voice button, switched off until wanted.
            val f = File(tmp, "cover_VOCALS.wav"); files[Stem.VOCALS] = f
            WavReader(voice).use { r -> WavWriter(f).use { w -> val b = ShortArray(8192); var at = 0L
                while (at < frames) { val n = min(4096L, frames - at).toInt(); b.fill(0); r.read(from + at, b, n); w.write(b, n * 2); at += n } } }
            return Result(files, frames, len, grid + bar, from, notes, fromSinger, chord)
        } catch (e: Throwable) { files.values.forEach { it.delete() }; throw e }
    }

    /** Mixes notes in small blocks. [echo] frames later each side answers the other, [wet] as loud. */
    private fun write(f: File, v: List<Voice>, frames: Long, peak: Float, echo: Int, wet: Float, stop: () -> Boolean) {
        val n = 4096; val mix = FloatArray(n * 2); val out = ShortArray(n * 2); val ring = FloatArray(max(1, echo) * 2); var ri = 0
        val gain = peak / 0.62f; var next = 0; val live = ArrayList<Voice>(); var at = 0L
        WavWriter(f).use { w ->
            while (at < frames) {
                if (stop()) throw CancellationException("Stopped")
                val c = min(n.toLong(), frames - at).toInt(); mix.fill(0f)
                while (next < v.size && v[next].at < at + c) live += v[next++]
                val it = live.iterator()
                while (it.hasNext()) {
                    val e = it.next(); val a = max(0L, e.at - at).toInt(); val z = min(c.toLong(), e.at + e.len + e.fade - at).toInt(); val pcm = e.s.pcm
                    val lg = e.gain * min(1f, 1 - e.pan); val rg = e.gain * min(1f, 1 + e.pan); var done = false
                    for (i in a until z) {
                        val k = at + i - e.at; val p = k * e.rate; val j = p.toInt(); if (j + 1 >= pcm.size) { done = true; break }
                        val x = pcm[j] + (pcm[j + 1] - pcm[j]) * (p - j).toFloat(); val g = min(1f, (k + 1) / 40f) * (if (k > e.len) 1 - (k - e.len) / e.fade.toFloat() else 1f)
                        mix[i * 2] += x * g * lg; mix[i * 2 + 1] += x * g * rg
                    }
                    if (done || e.at + e.len + e.fade <= at + c) it.remove()
                }
                for (i in 0 until c) {
                    var l = mix[i * 2]; var r = mix[i * 2 + 1]
                    if (echo > 0) { val x = ring[ri * 2]; val y = ring[ri * 2 + 1]; ring[ri * 2] = l * 0.8f + y * 0.35f; ring[ri * 2 + 1] = r * 0.5f + x * 0.35f; ri = (ri + 1) % echo; l += x * wet; r += y * wet }
                    val end = min(1f, (frames - at - i) / (RATE * 0.35f))
                    out[i * 2] = (tanh(l * gain) * end * 32000).toInt().toShort(); out[i * 2 + 1] = (tanh(r * gain) * end * 32000).toInt().toShort()
                }
                w.write(out, c * 2); at += c
            }
        }
    }
}
