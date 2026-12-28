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
    @Volatile var level = 0f
    @Volatile var low = 0f
    @Volatile var reduction = 1f
    private var filter = 0f
    private var lastMix: Mix? = null
    private var joins = emptyList<Crossing>()
    private var envelope=0f
    private var bed=FloatArray(0)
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
        if (lastMix !== m) {
            joins = m.crossings().filter { it.b.afterId == it.a.id && it.b.style != "Off" }
            lastMix = m
        }
        java.util.Arrays.fill(out, 0, n * 2, 0f)
        if (src.size < n * 2) src = ShortArray(n * 2)
        val duck = m.duck && only==null && m.tracks.any {it.role=="original" || it.role=="speech"} && m.tracks.any {it.role=="music"}
        if(duck){
            if(bed.size<n*2) bed=FloatArray(n*2)
            java.util.Arrays.fill(bed,0,n*2,0f)
        }
        val voice = if(duck) FloatArray(n*2) else out
        for (t in m.tracks) {
            val dest=when {
                !duck -> out
                t.role=="music" -> bed
                t.role=="original" || t.role=="speech" -> voice
                else -> out
            }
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
                    if (b <= a || (c.muted and (1 shl s))!=0) continue
                    val got = r.read(c.off + a - c.x, src, (b - a).toInt())
                    // A tiny fade stops clicks at cuts, but a plain split must stay seamless.
                    val before = mine.getOrNull(i - 1); val after = mine.getOrNull(i + 1)
                    val fin = if (i == 0) maxOf(EDGE, t.fadeIn * RATE / 10L) else if (joined(before, c)) 0L else EDGE
                    val fout = if (after == null) maxOf(EDGE, t.fadeOut * RATE / 10L) else if (joined(c, after)) 0L else EDGE
                    val outgoing = joins.firstOrNull { it.a.id == c.id && it.b.x < b }
                    val incoming = joins.firstOrNull { it.b.id == c.id && it.a.end > a }
                    val ci = incoming?.curve(Stem.entries[s])
                    val co = outgoing?.curve(Stem.entries[s])
                    val o = (a - at).toInt()
                    for (k in 0 until got) {
                        var g = g0 + (g1 - g0) * (o + k) / n
                        val into = a + k - c.x; val left = c.end - a - k
                        if (incoming != null && ci != null) {
                            val f = ((into.toDouble()/incoming.length-ci.first)/(ci.second-ci.first)).coerceIn(0.0,1.0)
                            g *= kotlin.math.sqrt(f).toFloat()
                        }
                        if (outgoing != null && co != null) {
                            val f = (((a+k-outgoing.b.x).toDouble()/outgoing.length-co.first)/(co.second-co.first)).coerceIn(0.0,1.0)
                            g *= kotlin.math.sqrt(1.0-f).toFloat()
                        }
                        if (into < fin) g *= into.toFloat() / fin
                        if (left < fout) g *= left.toFloat() / fout
                        dest[(o + k) * 2] += src[k * 2] * g; dest[(o + k) * 2 + 1] += src[k * 2 + 1] * g
                    }
                }
            }
        }
        if (duck) for(i in 0 until n*2 step 2) {
            val amp=maxOf(abs(voice[i]),abs(voice[i+1]))/32768f
            envelope+=(amp-envelope)*(if(amp>envelope) .004f else .00011f)
            val gain=1f-.68f*((envelope-.018f)*9f).coerceIn(0f,1f)
            out[i]+=voice[i]+bed[i]*gain
            out[i+1]+=voice[i+1]+bed[i+1]*gain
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
        var power = 0.0
        var bass = 0.0
        for (i in 0 until n) {
            val v = (out[2*i]+out[2*i+1])/65536f
            filter += .021f * (v-filter)
            power += v*v
            bass += filter*filter
        }
        if (n > 0) {
            level = level*.9f + .1f*kotlin.math.sqrt(power/n).toFloat()
            low = low*.9f + .1f*(bass/(power+1e-12)).toFloat()
            reduction = to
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


