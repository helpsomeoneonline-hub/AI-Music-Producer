package com.byso.musicproducer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.byso.musicproducer.audio.Player
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.data.Song
import com.byso.musicproducer.split.Job
import com.byso.musicproducer.split.SplitService
import com.byso.musicproducer.split.Stem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

private val ROW_ORDER = listOf(Stem.VOCALS, Stem.DRUMS, Stem.BASS, Stem.GUITAR, Stem.PIANO, Stem.OTHER)

/** Loudness picture: one bar per slice, 0..1. */
private fun peaks(files: List<File>, bars: Int = 160): FloatArray {
    val out = FloatArray(bars)
    for (f in files) WavReader(f).use { r ->
        val s = ShortArray(2048)
        for (b in 0 until bars) {
            var m = 0
            for (k in 0 until 4) {
                val n = r.read(r.frames * (b * 4 + k) / (bars * 4), s, 1024)
                for (i in 0 until n * 2) m = maxOf(m, abs(s[i].toInt()))
            }
            out[b] += m.toFloat()
        }
    }
    val top = out.maxOrNull()?.coerceAtLeast(1f) ?: 1f
    return FloatArray(bars) { out[it] / top }
}

@Composable
fun MixerScreen(song: Song, job: Job?, pad: PaddingValues, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val split = rememberSplitStarter(song.id)
    val error by SplitService.error.collectAsStateWithLifecycle()
    val mine = job?.songId == song.id

    var player by remember { mutableStateOf<Player?>(null) }
    var wave by remember { mutableStateOf(FloatArray(0)) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var pos by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    val vol = remember { mutableStateMapOf<Stem, Float>() }
    val muted = remember { mutableStateMapOf<Stem, Boolean>() }
    val solo = remember { mutableStateMapOf<Stem, Boolean>() }
    var clipLen by remember { mutableIntStateOf(10) }

    fun applyGains() {
        val p = player ?: return
        if (!song.isSplit) return
        val anySolo = solo.values.any { it }
        p.gains = FloatArray(Stem.entries.size) { i ->
            val s = Stem.entries[i]
            if (muted[s] == true || (anySolo && solo[s] != true)) 0f else vol[s] ?: 1f
        }
    }

    // Reload when a split finishes; stay out of the way while one is running on this song.
    LaunchedEffect(song.id, song.splitMs, song.splitTookMs, mine) {
        player?.close(); player = null; loadError = null
        if (mine) return@LaunchedEffect
        try {
            val files = withContext(Dispatchers.IO) {
                if (song.isSplit) Stem.entries.map { File(Library.stemsDir(song.id), it.fileName) } else listOf(Library.decoded(song.id))
            }
            wave = withContext(Dispatchers.IO) { peaks(files) }
            player = Player(ctx, files)
            applyGains()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            com.byso.musicproducer.diag.Diag.problem("Opening a song", e)
            loadError = com.byso.musicproducer.taste.Problem.of(e).let { it.what + "\n" + it.fix }
        }
    }
    DisposableEffect(Unit) { onDispose { player?.close(); player = null } }
    LifecycleStartEffect(Unit) { onStopOrDispose { player?.pause() } }
    LaunchedEffect(player) { val p = player ?: return@LaunchedEffect; while (true) { pos = p.positionMs; playing = p.playing; delay(50) } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad.plusEdges(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Btn3D("Back", onBack, color = C.Muted)
                Column(Modifier.weight(1f)) {
                    Text(song.title, color = C.Ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (song.artist.isNotBlank()) Text(song.artist, color = C.Muted, fontSize = 14.sp, maxLines = 1)
                }
            }
        }
        if (mine) item { JobCard(job!!) }
        (error ?: loadError)?.let { e ->
            item {
                Card3D {
                    Text(e, color = C.Coral, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    if (error != null) Btn3D("OK", { SplitService.clearError() }, color = C.Muted)
                }
            }
        }
        if (song.interrupted && !mine) item {
            Card3D { Text("The last split was cut off. Your phone may have run out of memory. Close other apps, then try the 30 second test.", color = C.Coral, fontSize = 15.sp) }
        }
        val p = player
        if (p == null && !mine && loadError == null) item { Tray { Text("Opening the song...", color = C.Ink) } }
        if (p != null) item {
            Card3D {
                Wave(wave, pos.toFloat() / p.durationMs.coerceAtLeast(1), song.hits.filter { it <= p.durationMs }.map { it.toFloat() / p.durationMs.coerceAtLeast(1) }) {
                    p.seekMs((it * p.durationMs).toLong())
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(clock(pos), color = C.Ink, fontWeight = FontWeight.Bold); Text(clock(p.durationMs), color = C.Muted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Btn3D("-5s", { p.seekMs(p.positionMs - 5000) }, color = C.Blue)
                    Btn3D(if (playing) "Pause" else "Play", { if (p.playing) p.pause() else p.play() }, Modifier.weight(1f), color = C.Green, height = 56.dp, fontSize = 18)
                    Btn3D("+5s", { p.seekMs(p.positionMs + 5000) }, color = C.Blue)
                }
                Btn3D("♥  Like this part", {
                    val t=p.positionMs
                    Library.update(song.id) { it.copy(hits = (it.hits + t).sorted()) }
                    val enabled=Stem.entries.map { muted[it]!=true && (!solo.values.any {v->v} || solo[it]==true) }
                    scope.launch {
                        val ok=withContext(Dispatchers.IO){runCatching{com.byso.musicproducer.mix.saveHit(ctx,song,t,enabled)}.isSuccess}
                        toast(ctx,if(ok)"Saved. In your mix, tap Add, then Liked" else "Marked, but couldn't save audio")
                    }
                },
                    Modifier.fillMaxWidth(), color = C.Coral, height = 60.dp, fontSize = 19)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (song.hits.isEmpty()) "Tap it the moment you feel the song"
                        else "${song.hits.size} marked: " + song.hits.takeLast(6).joinToString(", ") { clock(it) },
                        Modifier.weight(1f), color = C.Muted, fontSize = 14.sp,
                    )
                    if (song.hits.isNotEmpty()) Btn3D("Clear", { Library.update(song.id) { it.copy(hits = emptyList()) } }, color = C.Muted, height = 40.dp, fontSize = 13)
                }
            }
        }
        item(key = "why") { WhyCard(song) { t -> player?.let { it.seekMs(((t - 1).coerceAtLeast(0.0) * 1000).toLong()); it.play() } } }
        if (!mine && (!song.isSplit || song.isPartial)) item {
            Card3D {
                Text(if (song.isPartial) "Split the whole song" else "Split into instruments", color = C.Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (song.isPartial) "The first ${spoken(song.splitMs)} took ${spoken(song.splitTookMs)}. The whole song should take about ${spoken(song.splitTookMs * song.durationMs / song.splitMs.coerceAtLeast(1))}."
                    else "Try 30 seconds first to see how fast your phone is.",
                    color = C.Muted, fontSize = 14.sp,
                )
                val free = job == null
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!song.isPartial) Btn3D("Test 30 sec", { player?.pause(); split(30) }, Modifier.weight(1f), color = C.Blue, enabled = free)
                    Btn3D("Whole song", { player?.pause(); split(0) }, Modifier.weight(1f), color = C.Coral, enabled = free)
                }
                if (!free) Text("Another song is being split. Please wait for it to finish.", color = C.Muted, fontSize = 14.sp)
            }
        }
        if (song.isSplit && p != null) {
            item {
                Tray {
                    Text("Save length", color = C.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(5, 10, 20, 30).forEach { n ->
                            Btn3D("${n}s", { clipLen = n }, Modifier.weight(1f), color = C.Blue, height = 44.dp, raised = clipLen == n)
                        }
                    }
                    Text("Save keeps that much of one instrument, centred on where the song is now.", color = C.Muted, fontSize = 13.sp)
                }
            }
            items(ROW_ORDER, key = { it.name }) { s ->
                StemRow(
                    s, vol[s] ?: 1f, muted[s] == true, solo[s] == true,
                    onVol = { vol[s] = it; applyGains() },
                    onMute = { muted[s] = muted[s] != true; applyGains() },
                    onSolo = { solo[s] = solo[s] != true; applyGains() },
                    onSave = {
                        val at = p.positionMs
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { runCatching { Library.saveClip(song, s, at, clipLen * 1000L) } }
                            toast(ctx, r.fold({ "${s.label} saved to Inspiration" }, { it.message ?: "Could not save" }))
                        }
                    },
                )
            }
            item {
                Card3D {
                    Text("Split took ${spoken(song.splitTookMs)}  •  Uses ${Library.stemBytes(song.id) / 1_000_000} MB", color = C.Muted, fontSize = 14.sp)
                    Btn3D("Delete split instruments to free space", {
                        player?.close(); player = null
                        scope.launch(Dispatchers.IO) { Library.removeStems(song.id) }
                    }, Modifier.fillMaxWidth(), color = C.Muted, enabled = job == null, fontSize = 14)
                }
            }
        }
    }
}

@Composable
private fun JobCard(job: Job) = Card3D {
    Text(job.step, color = C.Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    Bar(job.progress)
    Text(
        "${(job.progress * 100).toInt()}%" + if (job.leftMs > 0) "  •  about ${spoken(job.leftMs)} left" else "",
        color = C.Muted, fontSize = 14.sp,
    )
    Text("You can leave the app. It keeps working in the background.", color = C.Muted, fontSize = 14.sp)
    Btn3D("Stop", { SplitService.cancel() }, color = C.Muted)
}

@Composable
private fun StemRow(
    s: Stem, vol: Float, muted: Boolean, solo: Boolean,
    onVol: (Float) -> Unit, onMute: () -> Unit, onSolo: () -> Unit, onSave: () -> Unit,
) = Card3D {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(s.label, Modifier.weight(1f), color = s.color, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        Text("${(vol * 100).toInt()}%", color = C.Muted, fontSize = 14.sp)
    }
    Slider(
        vol, onVol, Modifier.semantics { contentDescription = "${s.label} volume" }, valueRange = 0f..1.5f,
        colors = SliderDefaults.colors(thumbColor = s.color, activeTrackColor = s.color, inactiveTrackColor = C.Tray),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Btn3D("Solo", onSolo, Modifier.weight(1f), color = s.color, height = 44.dp, raised = !solo)
        Btn3D(if (muted) "Muted" else "Mute", onMute, Modifier.weight(1f), color = C.Muted, height = 44.dp, raised = !muted)
        Btn3D("Save", onSave, Modifier.weight(1f), color = C.Coral, height = 44.dp)
    }
}

@Composable
private fun Wave(w: FloatArray, at: Float, hits: List<Float>, onSeek: (Float) -> Unit) {
    Tray {
        Canvas(
            Modifier.fillMaxWidth().height(84.dp).semantics { contentDescription = "Song position" }
                .pointerInput(Unit) { detectTapGestures { onSeek((it.x / size.width).coerceIn(0f, 1f)) } }
                .pointerInput(Unit) { detectHorizontalDragGestures { c, _ -> onSeek((c.position.x / size.width).coerceIn(0f, 1f)) } },
        ) {
            if (w.isEmpty()) return@Canvas
            val step = size.width / w.size
            for (i in w.indices) {
                val h = (w[i] * size.height * 0.9f).coerceAtLeast(3f)
                val x = (i + 0.5f) * step
                drawLine(if (i / w.size.toFloat() <= at) C.Orange else C.Blue.copy(alpha = 0.45f), Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2), step * 0.6f, StrokeCap.Round)
            }
            hits.forEach { drawLine(C.Coral, Offset(it * size.width, 0f), Offset(it * size.width, size.height), 3.dp.toPx()) }
            val x = at.coerceIn(0f, 1f) * size.width
            drawLine(C.Ink, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
        }
    }
}

