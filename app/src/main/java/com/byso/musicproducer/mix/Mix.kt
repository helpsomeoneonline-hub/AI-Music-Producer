package com.byso.musicproducer.mix

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.split.Stem
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** One piece of a song on the timeline. All times are frames; [off] is where the piece starts inside its song. */
data class MixClip(val id: Int, val track: Int, val x: Long, val len: Long, val off: Long, val afterId: Int = -1, val style: String = "Auto", val family:Int=0, val muted:Int=0) {
    val end get() = x + len
}

/** One song in the mix. [src] is its length after any speed change; [on] and [vol] follow Stem.entries. */
data class MixTrack(
    val id: Int, val songId: String, val title: String, val src: Long,
    val on: List<Boolean> = Stem.entries.map { true }, val vol: List<Int> = Stem.entries.map { 100 },
    val speed: Double = 0.0, val key: Int = 0, val matched: Boolean = false,
    /** Tenths of a second. */
    val fadeIn: Int = 0, val fadeOut: Int = 0, val role:String="", val locked:Boolean=false,
)

data class Mix(
    val name: String = "My mix", val tracks: List<MixTrack> = emptyList(), val clips: List<MixClip> = emptyList(),
    val video: String? = null, val next: Int = 1,
    /** Beat lines, from the first song: frames between beats (0 when unknown) and where one falls. */
    val beat: Double = 0.0, val beatAt: Double = 0.0, val duck:Boolean=true, val cues:List<Long> = emptyList(),
    val videoPending:Boolean=false, val videoFrames:Long=0,
) {
    /** Where the last piece stops, switched off or not. */
    val reach get() = maxOf(if(video!=null) videoFrames else 0L, clips.maxOfOrNull { it.end } ?: 0L)
    /** Where the sound or picture stops. A song with every part off doesn't keep the mix running in silence. */
    val end: Long get() {
        val heard = clips.filter { c -> track(c.track)?.on?.any { it } == true }.maxOfOrNull { it.end } ?: return reach
        return maxOf(if(video!=null) videoFrames else 0L, heard)
    }
    fun track(id: Int) = tracks.firstOrNull { it.id == id }
    fun with(t: MixTrack) = copy(tracks = tracks.map { if (it.id == t.id) t else it })
    fun with(c: MixClip) = copy(clips = clips.map { if (it.id == c.id) c else it })

    fun add(songId: String, title: String, frames: Long) = copy(
        tracks = tracks + MixTrack(next, songId, title, frames), clips = clips + MixClip(next + 1, next, 0, frames, 0), next = next + 2,
    )
    fun drop(track: Int) = copy(tracks = tracks.filter { it.id != track }, clips = clips.filter { it.track != track })

    /** False when a piece would start before zero or sit on another piece of the same song. */
    fun free(c: MixClip) = c.x >= 0 && c.len > 0 && clips.none { it.id != c.id && it.track == c.track && c.x < it.end && c.end > it.x }

    /** Nearest thing to lock to within [reach]: another piece's end, the start, the play line, or a beat line. */
    fun near(x: Long, id: Int, reach: Long, line: Long): Long? {
        val pts = listOf(0L, line) + clips.filter { it.id != id }.flatMap { listOf(it.x, it.end) }
        pts.minByOrNull { abs(it - x) }?.let { if (abs(it - x) < reach) return it }
        if (beat > 0) { val g = (beatAt + Math.round((x - beatAt) / beat) * beat).toLong(); if (abs(g - x) < reach / 3) return g }
        return null
    }

    /** Takes out everything between [a] and [b] on one track. Slivers under [MIN] go too. */
    fun cut(track: Int, a: Long, b: Long): Mix {
        var n = next
        val out = clips.flatMap { c ->
            if (c.track != track || b <= c.x || a >= c.end) listOf(c)
            else listOfNotNull(
                if (a - c.x >= MIN) c.copy(len = a - c.x) else null,
                if (c.end - b >= MIN) c.copy(id = n++, x = b, len = c.end - b, off = c.off + b - c.x) else null,
            )
        }
        return copy(clips = out, next = n)
    }

    fun split(track: Int, at: Long): Mix? {
        val c = clips.firstOrNull { it.track == track && at - it.x >= MIN && it.end - at >= MIN } ?: return null
        val left = c.copy(len = at - c.x)
        return copy(clips = clips.flatMap { if (it.id == c.id) listOf(left, c.copy(id = next, x = at, len = c.end - at, off = c.off + at - c.x)) else listOf(it) }, next = next + 1)
    }

    /** Moves the start of a piece, never past what its song holds. */
    fun trimLeft(c: MixClip, x: Long): MixClip {
        val n = x.coerceIn(maxOf(0L, c.x - c.off), c.end - minOf(MIN, c.len))
        return c.copy(x = n, len = c.end - n, off = c.off + n - c.x)
    }
    fun trimRight(c: MixClip, end: Long): MixClip {
        val src = track(c.track)?.src ?: return c
        return c.copy(len = end.coerceIn(c.x + minOf(MIN, c.len), c.x + src - c.off) - c.x)
    }

    /** New speed or key. The pieces keep their starting points and the same bit of music. */
    fun retime(track: Int, speed: Double, key: Int, matched: Boolean, src: Long): Mix {
        val t = track(track) ?: return this
        val k = src.toDouble() / t.src.coerceAtLeast(1)
        var from = 0L
        val mine = clips.filter { it.track == track }.sortedBy { it.x }.associate { c ->
            val off = (c.off * k).toLong().coerceIn(0, (src - 1).coerceAtLeast(0))
            val len = (c.len * k).toLong().coerceIn(1, src - off)
            // A stretched piece pushes the next one along instead of landing on it.
            val x = maxOf(c.x, from); from = x + len
            c.id to c.copy(x = x, len = len, off = off)
        }
        return with(t.copy(speed = speed, key = key, matched = matched, src = src)).copy(clips = clips.map { mine[it.id] ?: it })
    }

    fun toJson(): JSONObject = JSONObject().put("name", name).put("video", video ?: "").put("videoPending",videoPending).put("videoFrames",videoFrames).put("next", next).put("beat", beat).put("beatAt", beatAt)
        .put("duck",duck).put("cues",JSONArray(cues)).put("tracks", JSONArray().also { a -> tracks.forEach { t ->
            a.put(JSONObject().put("id", t.id).put("song", t.songId).put("title", t.title).put("src", t.src).put("on", JSONArray(t.on)).put("vol", JSONArray(t.vol))
                .put("speed", t.speed).put("key", t.key).put("matched", t.matched).put("fadeIn", t.fadeIn).put("fadeOut", t.fadeOut).put("role",t.role).put("locked",t.locked))
        } })
        .put("clips", JSONArray().also { a -> clips.forEach { c -> a.put(JSONObject().put("id", c.id).put("track", c.track).put("x", c.x).put("len", c.len).put("off", c.off).put("afterId",c.afterId).put("style",c.style).put("family",c.family).put("muted",c.muted)) } })

    companion object {
        /** Shortest piece kept: 0.05 s. */
        const val MIN = RATE / 20L

        fun from(o: JSONObject): Mix {
            val t = o.getJSONArray("tracks"); val c = o.getJSONArray("clips")
            return Mix(
                o.getString("name"),
                (0 until t.length()).map { i ->
                    val j = t.getJSONObject(i); val on = j.getJSONArray("on"); val vol = j.getJSONArray("vol")
                    MixTrack(j.getInt("id"), j.getString("song"), j.getString("title"), j.getLong("src"), (0 until on.length()).map { on.getBoolean(it) },
                        (0 until vol.length()).map { vol.getInt(it) }, j.getDouble("speed"), j.getInt("key"), j.getBoolean("matched"), j.getInt("fadeIn"), j.getInt("fadeOut"),j.optString("role",""),j.optBoolean("locked",false))
                },
                (0 until c.length()).map { i -> val j = c.getJSONObject(i); MixClip(j.getInt("id"), j.getInt("track"), j.getLong("x"), j.getLong("len"), j.getLong("off"),j.optInt("afterId",-1),j.optString("style","Auto"),j.optInt("family"),j.optInt("muted")) },
                o.getString("video").ifBlank { null }, o.getInt("next"), o.getDouble("beat"), o.getDouble("beatAt"),o.optBoolean("duck",true),o.optJSONArray("cues")?.let { arr -> List(arr.length()){arr.getLong(it)} }.orEmpty(),o.optBoolean("videoPending",false),o.optLong("videoFrames",0L),
            )
        }
    }
}

/** Works out the speed (percent) and key (half steps) that make one song fit another. */
object Match {
    private val NOTES = listOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")

    /** Null when no speed within 20% fits, even counting half and double time. */
    fun speed(bpm: Double, target: Double): Double? =
        listOf(0.5, 1.0, 2.0).map { (target * it / bpm - 1) * 100 }.minByOrNull { abs(it) }?.takeIf { abs(it) <= 20 }

    /** Minor keys are compared with the major key that shares their notes. */
    fun key(from: String, to: String): Int {
        fun major(k: String) = NOTES.indexOf(k.substringBefore(' ')) + if (k.endsWith("minor")) 3 else 0
        val d = Math.floorMod(major(to) - major(from), 12)
        return if (d > 6) d - 12 else d
    }
}


data class Crossing(val a: MixClip, val b: MixClip) {
    val length get() = a.end - b.x
    fun curve(stem: Stem): Pair<Double, Double> {
        val center = when (b.style) {
            "Beat drop" -> 0.5
            "Bass swap" -> if (stem == Stem.BASS) 0.5 else -1.0
            "Instrument swap" -> 0.16 + stem.ordinal * 0.13
            "DJ blend" -> when (stem) { Stem.DRUMS -> 0.2; Stem.VOCALS -> 0.72; Stem.BASS -> 0.5; else -> -1.0 }
            "Auto" -> if (stem == Stem.BASS || stem == Stem.VOCALS) 0.5 else -1.0
            else -> -1.0
        }
        if (center < 0) return 0.0 to 1.0
        val half = if (b.style == "Beat drop") 0.012 else 0.10
        return (center-half) to (center+half)
    }
}
fun Mix.crossings(): List<Crossing> = clips.filter { track(it.track)?.role.isNullOrBlank() && it.family==0 }.mapNotNull { b ->
    clips.filter { a -> a.family==0 && track(a.track)?.role.isNullOrBlank() && a.track != b.track && a.x < b.x && b.x < a.end && a.end < b.end }
        .maxByOrNull { if (it.id == b.afterId) Long.MAX_VALUE else it.end }?.let { Crossing(it,b) }
}


