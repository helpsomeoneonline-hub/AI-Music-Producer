package com.byso.musicproducer.mix

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import java.io.File
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToLong

/** Where a song's beats fall: [length] frames apart, one of them at [first]. */
data class Beat(val length: Double, val first: Double) {
    val bpm get() = 60.0 * RATE / length

    companion object {
        private const val HOP = 220

        /** Sharpens a rough tempo and finds where the beats land. Null when there is no clear pulse. */
        fun find(f: File, roughBpm: Double): Beat? = WavReader(f).use { r ->
            val n = (r.frames / HOP).toInt(); if (n < 400) return null
            val b = ShortArray(HOP * 2); var low = 0.0; var before = 0.0
            // Rise in the low end every 5 ms: kick drums stand out as spikes.
            val rise = FloatArray(n) { i ->
                r.read(i.toLong() * HOP, b, HOP); var e = 0.0
                for (k in 0 until HOP) { low += 0.03 * ((b[k * 2] + b[k * 2 + 1]) / 65536.0 - low); e += low * low }
                val l = ln(1 + 2000 * e / HOP); val d = max(0.0, l - before); before = l; d.toFloat()
            }
            val typical = rise.average(); if (typical < 1e-5) return null
            fun score(len: Double, at: Double): Double { var s = 0.0; var c = 0; var x = at; while (x < n - 1) { val i = x.toInt(); s += max(rise[i], rise[i + 1]); c++; x += len }; return s / max(1, c) }
            var best = 0.0; var bl = 0.0; var ba = 0.0
            val step = 0.02
            for (k in -10..10) {
                val len = 60.0 * RATE / HOP / (roughBpm + k * step)
                var at = 0.0
                while (at < len) { val s = score(len, at); if (s > best) { best = s; bl = len; ba = at }; at += 1.0 }
            }
            if (best < typical * 3) null else Beat(bl * HOP, ba * HOP)
        }

        /** The spot closest to [x] where [mine] lands on the beat of [other], never before zero. */
        fun align(x: Long, mine: Double, other: Double, length: Double): Long {
            val k = Math.round((x + mine - other) / length)
            var at = other + k * length - mine
            while (at < 0) at += length
            return at.roundToLong()
        }
    }
}

/** Joining songs into one. Speeds and keys must already match. */
object Blend {
    /** Who does what when songs play at the same time. Two voices or two basses at once usually fight, so only one song gets each. */
    enum class Share(val title: String) {
        BOTH("Both together, first song leads"), FIRST_VOICE("First song's voice over the other's music"), SECOND_VOICE("Second song's voice over the first's music")
    }

    /** Lays the later songs over the first, starting together. */
    fun onTop(m: Mix, beats: Map<Int, Beat?>, share: Share = Share.BOTH): Mix {
        val first = m.tracks.firstOrNull() ?: return m
        val start = m.clips.filter { it.track == first.id }.minOfOrNull { it.x } ?: return m
        var out = m
        for ((n, t) in m.tracks.drop(1).withIndex()) {
            out = place(out, first.id, t.id, start, beats)
            val now = out.track(t.id)!!
            out = out.with(now.copy(fadeIn = 0, fadeOut = 0, on = List(6) { i ->
                // A third song only adds colour, or it all turns to mud.
                if (n > 0) i != VOICE && i != BASS && i != DRUMS else when (share) { Share.BOTH -> i != VOICE && i != BASS; Share.FIRST_VOICE -> i != VOICE; Share.SECOND_VOICE -> i == VOICE }
            }))
        }
        val lead = out.track(first.id)!!
        return out.with(lead.copy(fadeIn = 0, fadeOut = 0, on = List(6) { i ->
            when (share) { Share.BOTH -> true; Share.FIRST_VOICE -> i == VOICE; Share.SECOND_VOICE -> i != VOICE }
        }))
    }

    /** The app's own choice: the stronger voice over the stronger music. Levels are voice and music for each of the two songs. */
    fun choose(voice1: Double, music1: Double, voice2: Double, music2: Double): Share {
        val sung1 = voice1 > music1 * 0.15; val sung2 = voice2 > music2 * 0.15
        return when {
            sung1 && sung2 -> if (voice2 / music2.coerceAtLeast(1.0) > voice1 / music1.coerceAtLeast(1.0)) Share.SECOND_VOICE else Share.FIRST_VOICE
            sung2 -> Share.SECOND_VOICE
            else -> Share.BOTH
        }
    }

    /** Brings every song to about the loudness of the quietest, so none buries the others. [level] is each song's own loudness. */
    fun balance(m: Mix, level: Map<Int, Double>): Mix {
        val low = level.values.filter { it > 0 }.minOrNull() ?: return m
        return m.copy(tracks = m.tracks.map { t -> val l = level[t.id] ?: 0.0; if (l <= 0) t else t.copy(vol = List(6) { (100 * low / l).toInt().coerceIn(30, 100) }) })
    }

    /** Runs each song into the next: eight beats of overlap while one fades out and the other fades in. */
    fun oneAfterAnother(m: Mix, beats: Map<Int, Beat?>): Mix {
        var out = m
        for ((a, b) in m.tracks.zipWithNext()) {
            val end = out.clips.filter { it.track == a.id }.maxOfOrNull { it.end } ?: continue
            if (out.clips.none { it.track == b.id }) continue
            val over = minOf(((beats[a.id]?.length ?: (RATE / 2.0)) * 8).toLong(), RATE * 5L, end / 2)
            out = place(out, a.id, b.id, end - over, beats)
            val fade = (over * 10 / RATE).toInt()
            out = out.with(out.track(a.id)!!.copy(fadeOut = fade)).let { it.with(it.track(b.id)!!.copy(fadeIn = fade)) }
        }
        return out
    }

    private fun place(m: Mix, a: Int, b: Int, target: Long, beats: Map<Int, Beat?>): Mix {
        val ca = m.clips.filter { it.track == a }.minByOrNull { it.x }!!; val cb = m.clips.filter { it.track == b }.minByOrNull { it.x } ?: return m
        val ba = beats[a]; val bb = beats[b]
        val x = if (ba == null || bb == null) target else Beat.align(target, bb.first - cb.off, ca.x + ba.first - ca.off, ba.length)
        return m.copy(clips = m.clips.map { if (it.track == b) it.copy(x = it.x + x - cb.x) else it })
    }

    private val VOICE = com.byso.musicproducer.split.Stem.VOCALS.ordinal
    private val DRUMS = com.byso.musicproducer.split.Stem.DRUMS.ordinal
    private val BASS = com.byso.musicproducer.split.Stem.BASS.ordinal
}
