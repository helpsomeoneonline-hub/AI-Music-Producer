package com.byso.musicproducer.mix

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.split.Stem
import java.io.Closeable
import java.io.File
import kotlin.math.abs

/** Adds the pieces of a mix together. The mix can change while it plays. Use from one thread. */
class Engine(@Volatile var mix: Mix, private val dir: (MixTrack) -> File) : Closeable {
    /** Track id and Stem.entries index heard alone, or null. */
    @Volatile var solo: Pair<Int, Int>? = null
    private val open = HashMap<String, WavReader?>()
    private val gains = HashMap<Int, Float>()
    private var src = ShortArray(0)
    private var limit = -1f

    private fun reader(t: MixTrack, s: Int): WavReader? {
        val f = File(dir(t), Stem.entries[s].fileName)
        return open.getOrPut(f.path) { if (f.exists()) WavReader(f) else null }
    }

    private fun wanted(t: MixTrack, s: Int): Float {
        val o = solo
        val on = if (o != null) o.first == t.id && o.second == s else t.on[s]
        return if (on) t.vol[s] / 100f else 0f
    }

    /** Fills [out] with [n] stereo frames from [at]. [only] picks one kept part, for saving parts separately. */
    fun render(at: Long, out: FloatArray, n: Int, only: Pair<Int, Int>? = null) {
        val m = mix
        java.util.Arrays.fill(out, 0, n * 2, 0f)
        if (src.size < n * 2) src = ShortArray(n * 2)
        for (t in m.tracks) {
            val mine = m.clips.filter { it.track == t.id }.sortedBy { it.x }
            if (mine.isEmpty()) continue
            for (s in Stem.entries.indices) {
                if (only != null && only != t.id to s) continue
                val slot = t.id * 8 + s
                val g1 = wanted(t, s); val g0 = gains[slot] ?: g1
                gains[slot] = g1
                if (g0 == 0f && g1 == 0f) continue
                val r = reader(t, s) ?: continue
                for ((i, c) in mine.withIndex()) {
                    val a = maxOf(at, c.x); val b = minOf(at + n, c.end)
                    if (b <= a) continue
                    val got = r.read(c.off + a - c.x, src, (b - a).toInt())
                    // A tiny fade stops clicks at cuts, but a plain split must stay seamless.
                    val before = mine.getOrNull(i - 1); val after = mine.getOrNull(i + 1)
                    val fin = if (i == 0) maxOf(EDGE, t.fadeIn * RATE / 10L) else if (joined(before, c)) 0L else EDGE
                    val fout = if (after == null) maxOf(EDGE, t.fadeOut * RATE / 10L) else if (joined(c, after)) 0L else EDGE
                    val o = (a - at).toInt()
                    for (k in 0 until got) {
                        var g = g0 + (g1 - g0) * (o + k) / n
                        val into = a + k - c.x; val left = c.end - a - k
                        if (into < fin) g *= into.toFloat() / fin
                        if (left < fout) g *= left.toFloat() / fout
                        out[(o + k) * 2] += src[k * 2] * g; out[(o + k) * 2 + 1] += src[k * 2 + 1] * g
                    }
                }
            }
        }
        // Several songs together can get too loud; turn down smoothly instead of crackling.
        var peak = 0f
        for (i in 0 until n * 2) peak = maxOf(peak, abs(out[i]))
        val need = if (peak > TOP) TOP / peak else 1f
        if (limit < 0) limit = need
        val to = if (need < limit) need else minOf(need, limit + 0.01f)
        for (i in 0 until n) {
            val g = if (to < limit) minOf(limit + (to - limit) * i / 64f, limit).coerceAtLeast(to) else limit + (to - limit) * i / n
            out[i * 2] = (out[i * 2] * g).coerceIn(-32768f, 32767f); out[i * 2 + 1] = (out[i * 2 + 1] * g).coerceIn(-32768f, 32767f)
        }
        limit = to
    }

    private fun joined(a: MixClip?, b: MixClip) = a != null && a.end == b.x && a.off + a.len == b.off

    override fun close() { open.values.forEach { it?.close() }; open.clear() }

    companion object {
        private const val EDGE = RATE / 200L
        private const val TOP = 32000f
        fun toShorts(f: FloatArray, s: ShortArray, n: Int) { for (i in 0 until n * 2) s[i] = f[i].toInt().coerceIn(-32768, 32767).toShort() }
    }
}
