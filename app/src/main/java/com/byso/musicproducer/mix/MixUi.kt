package com.byso.musicproducer.mix

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.data.Song
import com.byso.musicproducer.diag.Diag
import com.byso.musicproducer.split.Stem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Buttons run left to right in this order. */
val PART_ORDER = listOf(Stem.VOCALS, Stem.DRUMS, Stem.BASS, Stem.GUITAR, Stem.PIANO, Stem.OTHER)
val Stem.short get() = if (this == Stem.VOCALS) "Voice" else label

/** Everything the mixer screens show and do. Used on the main thread; slow work runs in [scope]. */
class MixUi(private val ctx: Context, private val scope: CoroutineScope, start: Mix) {
    var mix by mutableStateOf(start); private set
    private val engine = Engine(start, MixStore::stems)
    val player = MixPlayer(ctx, engine)
    var frame by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var sel by mutableStateOf(start.tracks.firstOrNull()?.id)
    private var pick: Int? = null
    var cutMode by mutableStateOf(false)
    var snap by mutableStateOf(true)
    var msg by mutableStateOf("Tap a part to remove it. Hold to hear it alone.")
    var solo by mutableStateOf<Pair<Int, Int>?>(null); private set
    var cut by mutableStateOf<Triple<Int, Long, Long>?>(null); private set
    var snapAt by mutableStateOf<Long?>(null); private set
    /** What is being worked out, and how far along it is. */
    var busy by mutableStateOf<String?>(null); private set
    var progress by mutableFloatStateOf(0f); private set
    var problem by mutableStateOf<String?>(null)
    val peaks = mutableStateMapOf<Int, List<ByteArray>>()

    // ---- What part of the mix is on screen
    var total by mutableLongStateOf(room(start)); private set
    var zoom by mutableFloatStateOf(1f); private set
    var left by mutableLongStateOf(0L); private set
    val span get() = (total / zoom).toLong().coerceAtLeast(1)
    val maxZoom get() = maxOf(8f, total / (4f * RATE))
    private fun room(m: Mix) = maxOf(30L * RATE, m.reach + m.reach / 8)
    fun look(z: Float, l: Long) { zoom = z.coerceIn(1f, maxZoom); left = l.coerceIn(0, (total - span).coerceAtLeast(0)) }
    fun zoomStep() {
        val z = if (zoom >= maxZoom * 0.95f) 1f else minOf(zoom * 2, maxZoom)
        look(z, frame - (total / z / 2).toLong())
        msg = if (z == 1f) "Full view" else "Zoomed in. Slide two fingers to look along."
    }

    // ---- Changes, with undo
    private val future=ArrayDeque<Mix>()
    fun redo(){
        val m=future.removeLastOrNull() ?: run {msg="Nothing to redo";return}
        stopWork();history.addLast(mix);show(m);settle();loadPeaks();msg="Restored"
        sel=m.tracks.lastOrNull()?.id
    }
    /** True while a chosen stretch repeats. */
    var looping by mutableStateOf(false); private set
    fun jump(at:Long, play:Boolean=false) {
        player.repeatRange=null;looping=false
        frame=at.coerceIn(0,mix.end)
        player.seek(frame)
        if(play)player.play()
    }
    fun audition(m:Mix) {
        player.pause();player.engine.mix=m;player.repeatRange=0L until m.end;player.seek(0);player.play()
    }
    fun finishAudition(pos:Long){
        player.pause();player.engine.mix=mix;jump(pos)
    }
    fun loop(a:Long,b:Long){
        if(b-a<Mix.MIN)return
        jump(a);player.repeatRange=a until b;looping=true;player.play()
    }
    val previousVersions get()=history.toList().asReversed()
    private val history = ArrayDeque<Mix>()
    private var saver: Job? = null
    private fun remember() { future.clear(); history.addLast(mix); if (history.size > 40) history.removeFirst() }
    private fun show(m: Mix) { mix = m; engine.mix = m }
    private fun settle() {
        total = room(mix); look(zoom, left)
        val m = mix; saver?.cancel()
        saver = scope.launch(Dispatchers.IO) { delay(300); runCatching { MixStore.save(m) }.onFailure { Diag.problem("Saving the mix", it) } }
    }
    fun change(text: String? = null, f: (Mix) -> Mix) { if(player.repeatRange!=null) jump(frame);remember(); show(f(mix)); remade = null; settle(); loadPeaks(); if (text != null) msg = text }
    fun undo() {
        val m = history.removeLastOrNull() ?: run { msg = "Nothing to undo"; return }
        stopWork(); remade = null; future.addLast(mix);show(m);settle();loadPeaks();msg="Undone";jump(frame)
        if (sel !in m.tracks.map { it.id }) sel = m.tracks.firstOrNull()?.id
    }
    /** For sliders: one undo step for a whole slide. */
    fun begin() = remember()
    fun live(f: (Mix) -> Mix) = show(f(mix))
    fun done() = settle()

    fun number(t: Int) = mix.tracks.indexOfFirst { it.id == t } + 1

    fun togglePart(t: Int, s: Int) {
        val was = mix.track(t)?.on?.get(s) ?: return
        sel = t
        change("${Stem.entries[s].short} ${if (was) "removed from" else "back in"} Song ${number(t)}") { m -> val k = m.track(t)!!; m.with(k.copy(on = k.on.mapIndexed { i, v -> if (i == s) !v else v })) }
    }
    /** Keeps just one part; again brings them all back. */
    fun only(t: Int, s: Int) {
        val k = mix.track(t) ?: return; val just = k.on.withIndex().all { (i, v) -> v == (i == s) }
        change(if (just) "All parts are back in Song ${number(t)}" else "Only ${Stem.entries[s].short} from Song ${number(t)}") { it.with(k.copy(on = List(6) { i -> just || i == s })) }
    }
    fun hearAlone(p: Pair<Int, Int>?) { solo = p; engine.solo = p; if (p != null) msg = "Only ${Stem.entries[p.second].short} from Song ${number(p.first)}" }

    // ---- Fingers on a track. x is 0..1 across the lane.
    private var grab: MixClip? = null; private var kind = 0; private var from = 0L; private var x0 = 0f; private var left0 = 0L; private var moved = false
    private var lane: Int? = null; private var before: Mix = start
    private fun at(x: Float) = left + (x.coerceIn(0f, 1f) * span).toLong()

    /** [edge] is the width of a trim end and [reach] how close a snap is, both as a share of the lane. */
    fun down(t: Int?, x: Float, edge: Float) {
        from = at(x); x0 = x; left0 = left; moved = false; before = mix; grab = null
        // While it plays, a finger on a track scrolls through the music. Songs are moved and trimmed when it's paused.
        lane = if (player.playing && !cutMode) null else t
        if (lane == null) { if (t != null) { sel = t; msg = "Slide to the spot you want. Pause to move or trim." }; frame = from; player.seek(from); return }
        t!!
        sel = t
        if (cutMode) { cut = Triple(t, from, from); return }
        val mine = mix.clips.filter { it.track == t }; val near = (edge * span / 2).toLong()
        val c = mine.firstOrNull { from in it.x..it.end } ?: mine.firstOrNull { from in it.x - near..it.end + near }
        grab = c; pick = c?.id
        if (c == null) { msg = if (zoom > 1) "Swipe to look along the song" else msg; return }
        val g = minOf((edge * span).toLong(), c.len / 3)
        kind = if (from < c.x + g) -1 else if (from > c.end - g) 1 else 0
        msg = if (kind == 0) "Drag to move. Drag a dark end to trim." else "Trimming the end"
    }
    fun drag(x: Float, reach: Float, slop: Float) {
        val now = at(x)
        if (lane == null) { frame = now; player.seek(now); return }
        cut?.let { cut = Triple(it.first, minOf(from, now), maxOf(from, now)); return }
        val c = grab ?: run { look(zoom, left0 - ((x - x0) * span).toLong()); return }
        if (!moved && abs(x - x0) < slop) return
        if (!moved) { moved = true; remember() }
        val d = now - from; val r = (reach * span).toLong()
        fun hit(p: Long) = if (snap) mix.near(p, c.id, r, frame) else null
        var h: Long?
        val n = when (kind) {
            0 -> { h = hit(c.x + d); var nx = h ?: (c.x + d); if (h == null) { h = hit(c.end + d); if (h != null) nx = h!! - c.len }; c.copy(x = maxOf(0L, nx)) }
            -1 -> { h = hit(c.x + d); mix.trimLeft(c, h ?: (c.x + d)) }
            else -> { h = hit(c.end + d); mix.trimRight(c, h ?: (c.end + d)) }
        }
        if (mix.free(n)) { show(mix.with(n)); snapAt = h; if (h != null) msg = "Snapped" }
    }
    fun up() {
        cut?.let { (t, a, b) ->
            cut = null
            if (b - a < span / 60) msg = "Slide your finger across the part to cut" else change("Cut. Tap Undo to bring it back.") { it.cut(t, a, b) }
        }
        snapAt = null
        if (moved) {
            settle()
            val id = grab?.id
            if (Extras.smartBlend(ctx) && busy == null) mix.crossings().firstOrNull {
                (it.a.id == id || it.b.id == id) && it.b.style != "Off" &&
                !it.a.let { a -> mix.track(a.track)?.title.orEmpty().startsWith("Beat ·") } &&
                !mix.track(it.b.track)?.title.orEmpty().startsWith("Beat ·")
            }?.let { syncCross(it, true) }
        }
        moved = false; grab = null
    }
    /** A second finger landed: put back whatever the first one moved. */
    fun cancel() { cut = null; snapAt = null; if (moved) { history.removeLastOrNull(); show(before) }; moved = false; grab = null; look(zoom, left0) }

    // ---- Cutting between two exact points, marked at the line
    var markA by mutableStateOf<Long?>(null); private set
    var markB by mutableStateOf<Long?>(null); private set
    fun mark(start: Boolean) { if (start) markA = frame else markB = frame; msg = if (markA != null && markB != null) "Now tap Cut it out. You can still move either mark." else "Now move the line to where the cut ${if (start) "ends" else "starts"}" }
    fun clearMarks() { markA = null; markB = null }
    fun cutMarked() {
        val t = sel; val a = markA; val b = markB
        if (t == null) { msg = "Add a song first"; return }
        if (a == null || b == null) { msg = "Mark where the cut starts and ends first"; return }
        val lo = minOf(a, b); val hi = maxOf(a, b); val next = mix.cut(t, lo, hi)
        if (hi == lo || next.clips == mix.clips) { msg = "There's nothing of Song ${number(t)} between those marks"; return }
        change("Cut out ${"%.2f".format((hi - lo) / RATE.toDouble())} s of Song ${number(t)}. Tap Undo to bring it back.") { next }; clearMarks()
        frame = lo; player.seek(lo)
    }

    private fun target() = mix.clips.filter { it.track == sel }.let { m -> m.firstOrNull { it.id == pick } ?: m.minByOrNull { it.x } }
    fun nudge(dir: Int) {
        val fine = span < 12L * RATE
        if (cutMode) { // While cutting, these move the line, for an exact mark.
            frame = (frame + dir * (if (fine) RATE / 100 else RATE / 10)).coerceIn(0, total); player.seek(frame); msg = "Line at ${"%d:%05.2f".format(frame / RATE / 60, frame / RATE.toDouble() % 60)}"; return
        }
        val c = target() ?: return
        val n = c.copy(x = c.x + dir * (if (fine) RATE / 100 else RATE / 10))
        if (mix.free(n)) change("Nudged ${if (fine) "0.01" else "0.1"} s ${if (dir < 0) "earlier" else "later"}") { it.with(n) } else msg = "No room to move it that way"
    }
    fun split() { val m = sel?.let { mix.split(it, frame) }; if (m == null) msg = "Put the line over the chosen song first" else change("Split at the line") { m } }

    // ---- Songs
    fun loadPeaks() {
        val m = mix
        scope.launch {
            for (t in m.tracks) {
                val p = withContext(Dispatchers.IO) { runCatching { MixStore.peaks(t) }.getOrNull() } ?: continue
                if (mix.track(t.id)?.let { MixStore.stems(it) } == MixStore.stems(t) && peaks[t.id]?.let { a -> a[0].size == p[0].size && a[0].contentEquals(p[0]) && a[1].contentEquals(p[1]) } != true) peaks[t.id] = p
            }
        }
    }
    fun add(s: Song) = work("Adding ${s.title}") {
        val n = MixStore.frames(s.id); val beat = if (mix.tracks.isEmpty()) beatOf(s.id) else null
        withContext(Dispatchers.Main) {
            change("${s.title} is in the mix") { m -> m.add(s.id, s.title, n).let { if (beat != null) it.copy(beat = beat.length, beatAt = beat.first) else it } }
            sel = mix.tracks.last().id
        }
        if (Extras.smartBlend(ctx) && mix.tracks.size > 1 && s.artist != "Made in this app") {
            val last = mix.clips.last()
            val tail = mix.clips.filter { it.track != last.track && mix.track(it.track)?.role.isNullOrBlank() && !mix.track(it.track)?.title.orEmpty().startsWith("Beat ·") }.maxByOrNull { it.end }
            if (tail != null) {
                val overlap = minOf((if (mix.beat > 0) mix.beat * 8 else RATE * 4.0).toLong(),tail.len/2,last.len/2)
                withContext(Dispatchers.Main) { show(mix.with(last.copy(x=tail.end-overlap,afterId=tail.id))); settle() }
                mix.crossings().firstOrNull { it.b.id == last.id }?.let { alignCross(it,true) }
            }
        }
    }
    fun insertBeat(s: Song, bpm: Int) {
        val at = frame.coerceAtLeast(0)
        val frames = MixStore.frames(s.id)
        change("Beat added at the playhead") { m ->
            val added = m.add(s.id,s.title,frames)
            val c = added.clips.last()
            val placed = added.with(c.copy(x=at,style="Off"))
            if (m.tracks.isEmpty()) placed.copy(beat=RATE*60.0/bpm,beatAt=at.toDouble()) else placed
        }
        sel = mix.tracks.last().id
    }
    fun syncCross(pair: Crossing, joinedUndo: Boolean = false) = work("Syncing overlap") { alignCross(pair,joinedUndo) }
    private suspend fun alignCross(pair: Crossing, joinedUndo: Boolean) {
        val snapshot = mix
        val a = snapshot.track(pair.a.track) ?: return
        val b = snapshot.track(pair.b.track) ?: return
        val ba = beatNow(a)
        val bb = beatOf(b.songId)
        val sp = if (ba != null && bb != null) Match.speed(bb.bpm,ba.bpm) else null
        val speed = sp?.let { Math.round(it*100)/100.0 } ?: b.speed
        val key = if (sp == null) b.key else Math.floorMod(Match.key(MixStore.beat(b.songId,stop).second,MixStore.beat(a.songId,stop).second)+a.key+6,12)-6
        val len = MixStore.prepare(b.songId,speed,key,stop) { progress = it }
        var plan = snapshot.retime(b.id,speed,key,sp!=null,len)
        var next = plan.clips.first { it.id == pair.b.id }
        var synced = false
        if (sp != null && ba != null && bb != null) {
            val x = Beat.align(next.x,bb.first/(1+speed/100)-next.off,pair.a.x+ba.first-pair.a.off,ba.length)
            val test = next.copy(x=x)
            if (plan.free(test) && test.x > pair.a.x && test.x < pair.a.end && test.end > pair.a.end) {
                next = test; synced = true
            }
        }
        if (next.end <= pair.a.end) { plan = snapshot; next = pair.b; synced = false }
        val result = plan.with(next.copy(afterId=pair.a.id,style=if (next.style=="Off") "Auto" else next.style))
        withContext(Dispatchers.Main) {
            if (mix !== snapshot) return@withContext
            if (!joinedUndo) remember()
            show(result); settle(); loadPeaks()
            msg = if (synced) "Beats aligned. Preview the transition." else "Crossfade ready. Beat alignment uncertain, preview before saving."
        }
    }
    fun remove(t: Int) { stopWork(); change("Removed. Tap Undo to bring it back.") { it.drop(t) }; if (sel == t) sel = mix.tracks.firstOrNull()?.id }
    fun setVideo(u: Uri) = generateVideo(u,false,false,true)
    var videoStage by mutableStateOf(""); private set
    var recoverable by mutableStateOf(MixStore.recovery); private set
    fun generateVideo(uri:Uri?,music:Boolean,fx:Boolean,keep:Boolean,style:String="Balanced",fresh:Boolean=false,recover:Boolean=false):Job {
        if(videoStage.isNotEmpty())return worker?:Job().apply{complete()}
        player.pause()
        videoStage=if(uri!=null)"Copying video" else "Opening preview"
        val job=work("Video import") {
            var stage="Copying video"
            try {
                Diag.note("Video",if(uri!=null)"File selected, starting copy" else "Opening local copy")
                val fileName=when {
                    recover->recoverable?:error("No recoverable copy. Choose your video.")
                    uri!=null->MixStore.addVideo(uri,stop)
                    else->mix.video?:error("Choose a video first")
                }
                stage="Saving preview"
                val before=mix
                val input=if(fresh) Mix(duck=before.duck) else before
                val attached=if(uri!=null || recover)MixStore.staged(input,fileName) else before
                withContext(Dispatchers.Main) {
                    if(mix!==before) error("Mix changed during import. Your edits are safe. Choose the video again.")
                    if(attached!==before){
                        saver?.cancel()
                        remember();show(attached);total=room(mix);look(zoom,0);jump(0)
                        sel=mix.tracks.lastOrNull()?.id
                        recoverable=MixStore.recovery
                    }
                    videoStage="Saving picture"
                }
                MixStore.save(attached)
                Diag.note("Video","Picture saved to Studio. Starting analysis.")
                stage="Preparing soundtrack"
                val output=Score.video(ctx,input,fileName,music,fx,keep,style,stop){
                    videoStage=when { it<.5f->"Finding motion";it<.9f->"Building audio";else->"Finishing video" }
                    progress=it
                }
                withContext(Dispatchers.Main) {
                    if(mix!==attached) error("Mix edited. Tap Add, Video, then Remake music to use the current mix.")
                    if(attached===before)remember()
                    show(output);settle();loadPeaks()
                    sel=mix.tracks.lastOrNull()?.id
                    jump(0)
                    msg="Video ready · "+output.cues.size+" motion cues. Tap Play."
                }
                MixStore.save(output)
                Diag.note("Video","Complete. "+output.tracks.size+" tracks.")
            } catch(e:java.util.concurrent.CancellationException) {
                Diag.note("Video","Interrupted during "+stage)
                throw e
            } catch(e:Exception) {
                throw java.io.IOException(stage+" · "+(e.message?:"Could not read this file"),e)
            } finally {videoStage=""}
        }
        job.invokeOnCompletion {if(it!=null)videoStage=""}
        return job
    }
    // ---- A new song made from the user's own songs
    var remixSongs by mutableStateOf(listOf<String>())
    var remixLead by mutableStateOf(Remix.Lead.FIRST)
    /** True plays pieces of the songs themselves; false copies only their speed and energy. */
    var remixReal by mutableStateOf(true)
    var remixSecs by mutableStateOf(30)
    /** The last song made, while nothing else has changed since. "Try another" replaces it. */
    var remade by mutableStateOf<Int?>(null); private set

    fun remix() {
        val picks = remixSongs.mapNotNull { Library.song(it) }.take(2)
        if (picks.isEmpty() || busy != null) return
        player.pause(); val lead = if (picks.size == 2) remixLead else Remix.Lead.FIRST; val old = remade; val real = remixReal; val start = mix
        work("Making your new song") {
            val seed = kotlin.random.Random.nextInt(1, Int.MAX_VALUE)
            val sources = picks.map { s ->
                val (bpm, key) = MixStore.beat(s.id, stop)
                // With no clear pulse, a steady guess still gives something playable.
                Remix.Source(Library.stemsDir(s.id), beatOf(s.id) ?: Beat(60.0 * RATE / (bpm ?: 100.0), 0.0), Remix.keyOf(key))
            }
            val video = start.video != null && start.videoFrames > 0
            val cues = if (video) start.cues else emptyList()
            val beat = Remix.tempo(sources[0].beat.length, sources.getOrNull(1)?.beat?.length, lead, cues)
            // Without a video, end on a whole bar.
            val frames = if (video) start.videoFrames else (Math.round(remixSecs * RATE / (beat * 4)).coerceAtLeast(1) * beat * 4).toLong()
            val name = (if (real) "Remix · " else "Same feel · ") + picks.joinToString(" + ") { it.title.substringBefore(" (").take(24) }
            val song = if (real) {
                val tmp = java.io.File(ctx.cacheDir, "remix").apply { deleteRecursively(); mkdirs() }
                try { Library.addRendered(name, Remix.make(sources, lead, frames, cues, seed, tmp, stop) { progress = it }.files, frames) } finally { tmp.deleteRecursively() }
            } else {
                val feel = Score.feel(ctx, start)
                Score.make(ctx, name, frames, feel.copy(bpm = Math.round(60.0 * RATE / beat).toInt(), seed = seed), cues, "Score", stop)
            }
            val at = if (video) 0L else start.clips.filter { it.track == old }.minOfOrNull { it.x } ?: frame
            placeMade(start, old, picks.map { it.id }, song, frames, at, beat, at.toDouble(), Stem.entries.toSet(), "Your new song is in")
        }
    }

    /** Puts a finished song in the mix. It takes the place of [old], and the songs it came from go quiet. */
    private suspend fun placeMade(start: Mix, old: Int?, from: List<String>, song: Song, frames: Long, at: Long, beat: Double, beatAt: Double, parts: Set<Stem>, text: String) = withContext(Dispatchers.Main) {
        if (mix !== start) throw java.io.IOException("Your mix changed while the song was being made. Tap Make it again.")
        val video = start.video != null && start.videoFrames > 0
        change { m ->
            var out = m.tracks.filter { it.id == old || (video && it.role == "music") }.fold(m) { a, t -> a.drop(t.id) }
            out = out.copy(tracks = out.tracks.map { if (it.songId in from) it.copy(on = List(6) { false }) else it })
            out = out.add(song.id, song.title, frames); val t = out.tracks.last()
            val talk = out.tracks.any { it.role == "original" && it.on.any { on -> on } }
            out.with(t.copy(role = "music", on = Stem.entries.map { it in parts }, vol = List(6) { if (talk) 60 else 85 })).with(out.clips.last().copy(x = at, style = "Off"))
                .copy(beat = beat, beatAt = beatAt)
        }
        sel = mix.tracks.last().id; remade = sel
        msg = text + (if (start.tracks.any { it.songId in from }) ". The original is switched off" else "")
        jump(at)
        // Long originals would leave the new song as a sliver, so bring it up close.
        look(total / (frames * 1.1f), at)
    }

    // ---- The same melody with a new sound
    /** 0 mixes songs into a new one, 1 keeps one song's melody. "Try another" repeats whichever was last. */
    var makeKind by mutableStateOf(0)
    var coverSong by mutableStateOf<String?>(null)
    var coverLead by mutableStateOf(Cover.Lead.STEELPAN)
    var coverStyle by mutableStateOf(Cover.Style.SOCA)
    var coverSinger by mutableStateOf(true)
    /** Zero is the whole song. */
    var coverSecs by mutableStateOf(0)

    fun makeSong() = if (makeKind == 1) cover() else remix()

    private fun cover() {
        val pick = coverSong?.let { Library.song(it) } ?: return
        if (busy != null) return
        player.pause(); val old = remade; val start = mix
        work("Giving the melody a new sound") {
            val seed = kotlin.random.Random.nextInt(1, Int.MAX_VALUE)
            val (bpm, key) = MixStore.beat(pick.id, stop)
            val src = Remix.Source(Library.stemsDir(pick.id), beatOf(pick.id) ?: Beat(60.0 * RATE / (bpm ?: 100.0), 0.0), Remix.keyOf(key))
            val video = start.video != null && start.videoFrames > 0
            val length = if (video) start.videoFrames else if (coverSecs == 0) null else coverSecs * RATE.toLong()
            val tmp = java.io.File(ctx.cacheDir, "cover").apply { deleteRecursively(); mkdirs() }
            try {
                val r = Cover.make(src, Band(ctx.assets.open("band.bin")), coverLead, coverStyle, coverSinger, length, if (video) start.cues else emptyList(), seed, tmp, stop) { progress = it }
                val song = Library.addRendered("${coverLead.title} · ${pick.title.substringBefore(" (").take(30)} · ${coverStyle.title}", r.files, r.frames)
                // A whole song lands exactly on its original, so parts of the two can be swapped freely.
                val twin = start.tracks.firstOrNull { it.songId == pick.id && it.speed == 0.0 }?.let { t -> start.clips.filter { it.track == t.id }.minByOrNull { it.x } }?.let { it.x - it.off }
                val at = if (video) 0L else if (length == null) twin?.takeIf { it >= 0 } ?: 0L else start.clips.filter { it.track == old }.minOfOrNull { it.x } ?: frame
                val note = if (coverSinger && !r.fromSinger) "No clear singing, so it follows the instruments" else "Done. The ${coverLead.title.lowercase()} is on Other" + (if (r.fromSinger) ". Tap Voice for the singer" else "")
                placeMade(start, old, listOf(pick.id), song, r.frames, at, r.beat, at + r.beatAt, Stem.entries.toSet() - Stem.VOCALS, note)
            } finally { tmp.deleteRecursively() }
        }
    }
    fun hummed(x: ShortArray) = work("Turning your humming into notes") {
        val notes = Hum.notes(x)
        if (notes.isEmpty()) throw java.io.IOException("I couldn't hear a clear tune. Hum louder and closer to the phone.")
        val s = Library.addMade("My hum " + java.text.SimpleDateFormat("d MMM h:mm a", java.util.Locale.US).format(java.util.Date()), Hum.play(notes, x.size + RATE / 4), Stem.PIANO)
        val n = MixStore.frames(s.id)
        withContext(Dispatchers.Main) { change("Your hum is in the mix: ${notes.size} notes") { it.add(s.id, s.title, n) }; sel = mix.tracks.last().id }
    }

    /** Changes speed and key, after a short wait so several taps count as one. */
    fun retime(t: Int, speed: Double, key: Int, matched: Boolean) = work("Changing Song ${number(t)}", wait = 700) { retimeNow(t, speed, key, matched, 0f, 1f) }
    private suspend fun retimeNow(t: Int, speed: Double, key: Int, matched: Boolean, a: Float, b: Float) {
        val k = mix.track(t) ?: return
        val n = MixStore.prepare(k.songId, speed, key, stop) { progress = a + (b - a) * it }
        withContext(Dispatchers.Main) { change("Song ${number(t)} changed") { it.retime(t, speed, key, matched, n) } }
    }
    fun match(t: Int) = work("Matching Song ${number(t)} to Song 1") { matchNow(t, 0f, 1f) }

    private suspend fun beatOf(song: String): Beat? = MixStore.beat(song, stop).first?.let { bpm ->
        val d = Library.stemsDir(song)
        // Drums give the clearest beat; without them, listen to everything else in turn.
        listOf(Stem.DRUMS, Stem.BASS, Stem.PIANO, Stem.GUITAR, Stem.OTHER).firstNotNullOfOrNull { Beat.find(java.io.File(d, it.fileName), bpm) }
    }
    /** The song's beats after any speed change. */
    private suspend fun beatNow(t: MixTrack) = beatOf(t.songId)?.let { val k = 1 + t.speed / 100; Beat(it.length / k, it.first / k) }

    private suspend fun matchNow(t: Int, a: Float, b: Float): String? {
        val first = mix.tracks.first(); val k = mix.track(t) ?: return null
        val b1 = beatNow(first); val b2 = beatOf(k.songId)
        val sp = if (b1 != null && b2 != null) Match.speed(b2.bpm, b1.bpm) else null
        val key = (Match.key(MixStore.beat(k.songId, stop).second, MixStore.beat(first.songId, stop).second) + first.key).let { if (it > 6) it - 12 else if (it < -6) it + 12 else it }
        // Two decimals name the saved copy, so the speed is kept to that.
        val speed = Math.round((sp ?: 0.0) * 100) / 100.0
        retimeNow(t, speed, key, true, a, b)
        val note = if (b1 == null || b2 == null) "I couldn't find a steady beat, so only the key was matched." else if (sp == null) "Their speeds are too far apart, so only the key was matched." else null
        withContext(Dispatchers.Main) { msg = note ?: "Matched to Song 1" }
        return note
    }

    /** Matches every song to the first, lines the beats up and joins them. One Undo puts it all back. */
    fun blend(how: How) = work("Blending your songs") { blendNow(how) }
    enum class How(val title: String) { AUTO("Let the app choose"), BOTH(Blend.Share.BOTH.title), FIRST(Blend.Share.FIRST_VOICE.title), SECOND(Blend.Share.SECOND_VOICE.title), NEXT("One song runs into the next") }
    private suspend fun blendNow(how: How) {
        if (mix.tracks.size < 2 || mix.tracks.any { t -> mix.clips.none { it.track == t.id } }) throw java.io.IOException("Blending needs at least two songs with something left in them")
        val was = mix; val steps = history.size; var note: String? = null
        try {
            val rest = mix.tracks.drop(1)
            rest.forEachIndexed { i, t -> note = matchNow(t.id, i.toFloat() / rest.size, (i + 1f) / rest.size) ?: note }
            val beats = mix.tracks.associate { it.id to beatNow(it) }
            val level = mix.tracks.associate { t -> t.id to loud(MixStore.peaks(t)) }
            val share = when (how) {
                How.NEXT -> null; How.BOTH -> Blend.Share.BOTH; How.FIRST -> Blend.Share.FIRST_VOICE; How.SECOND -> Blend.Share.SECOND_VOICE
                How.AUTO -> { val p = mix.tracks.take(2).map { MixStore.peaks(it) }; val v = Stem.VOCALS.ordinal
                    Blend.choose(loud(listOf(p[0][v])), loud(p[0].filterIndexed { i, _ -> i != v }), loud(listOf(p[1][v])), loud(p[1].filterIndexed { i, _ -> i != v })) }
            }
            withContext(Dispatchers.Main) {
                val even = Blend.balance(mix, level)
                val b = beats[mix.tracks.first().id]
                val out = (if (share == null) Blend.oneAfterAnother(even, beats) else Blend.onTop(even, beats, share)).let { if (b != null) it.copy(beat = b.length, beatAt = it.clips.filter { c -> c.track == it.tracks[0].id }.minByOrNull { c -> c.x }!!.let { c -> c.x - c.off } + b.first) else it }
                while (history.size > steps) history.removeLast()
                history.addLast(was); show(out); settle(); loadPeaks(); look(1f, 0); frame = 0; player.seek(0)
                msg = note ?: "Blended: ${(share?.title ?: how.title).lowercase()}. Press Play."
            }
        } catch (e: Throwable) {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) { while (history.size > steps) history.removeLast(); show(was); settle(); loadPeaks() }
            throw e
        }
    }
    private fun loud(p: List<ByteArray>): Double {
        val a = p[0].indices.map { i -> p.sumOf { it[i].toInt() and 255 } }.sorted()
        return if (a.isEmpty()) 0.0 else a[(a.size * 0.8).toInt().coerceAtMost(a.size - 1)].toDouble()
    }

    // ---- One slow job at a time
    private var worker: Job? = null
    private var stop: () -> Boolean = { false }
    fun stopWork() { worker?.cancel() }
    fun work(what: String, wait: Long = 0, f: suspend () -> Unit): Job {
        val old = worker; old?.cancel()
        return scope.launch(Dispatchers.Default) {
            old?.join()
            val me = this; stop = { !me.isActive }
            withContext(Dispatchers.Main) { busy = what; progress = 0f; problem = null }
            try { if (wait > 0) delay(wait); f() } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                Diag.problem(what, e); withContext(Dispatchers.Main) { problem = e.message ?: "That didn't work. See Diagnostics in Settings." }
            } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) { busy = null } }
        }.also { worker = it }
    }
    fun export(kind: MixExport.Kind, name: String, done: (String) -> Unit) = work("Saving") {
        if(kind==MixExport.Kind.VIDEO && mix.videoPending)error("Finish the soundtrack in Add, Video, before exporting.")
        val to = MixExport.run(kind, name, mix, stop) { progress = it }
        withContext(Dispatchers.Main) { live { it.copy(name = name) }; settle(); done(to) }
    }
    fun close() { stopWork();saver?.cancel();player.close();runCatching {MixStore.save(mix)}.onFailure { Diag.problem("Closing the mix",it) } }
}



