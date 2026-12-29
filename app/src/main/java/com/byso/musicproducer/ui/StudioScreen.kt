package com.byso.musicproducer.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.data.Song
import com.byso.musicproducer.diag.Diag
import com.byso.musicproducer.mix.Crossing
import com.byso.musicproducer.mix.Extras
import com.byso.musicproducer.mix.MixExport
import com.byso.musicproducer.mix.MixStore
import com.byso.musicproducer.mix.MixTrack
import com.byso.musicproducer.mix.MixUi
import com.byso.musicproducer.mix.Moment
import com.byso.musicproducer.mix.PART_ORDER
import com.byso.musicproducer.mix.coProduce
import com.byso.musicproducer.mix.crossings
import com.byso.musicproducer.mix.paste
import com.byso.musicproducer.mix.short
import com.byso.musicproducer.split.SplitService
import com.byso.musicproducer.split.Stem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private val Purple = Color(0xFF6D3BD1)
private val Yellow = Color(0xFFFFC62E)
private val STYLES = listOf("Soca", "Dancehall", "Reggae", "My taste", "Trap", "Hip-hop", "R&B", "Pop", "House", "Rock", "Country", "Alternative")
private val BLENDS = listOf("Auto", "Smooth", "Beat drop", "Bass swap", "Instrument swap", "DJ blend", "Off")

private class Act(val text: String, val color: Color? = null, val go: () -> Unit)

@Composable
private fun Grid(cols: Int, height: Int, items: List<Act>) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    items.chunked(cols).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) { row.forEach { b -> Knob(b.text, b.go, Modifier.weight(1f), text = b.text, active = b.color, height = height.dp, size = 14) } }
    }
}

@Composable
private fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, color: Color = M.Blue, go: () -> Unit) = Box(
    modifier.height(44.dp).clip(RoundedCornerShape(13.dp)).background(if (on) color else Color(0xFFF3F6FD))
        .semantics { contentDescription = text; role = Role.Button; stateDescription = if (on) "On" else "Off"; onClick { go(); true } }.tap(go).padding(horizontal = 8.dp),
    contentAlignment = Alignment.Center,
) { Text(text, color = if (on) Color.White else M.Ink, fontSize = 14.sp, fontWeight = FontWeight.Black, maxLines = 1) }

/** Tab names share the width by length, so the long ones fit. */
@Composable
private fun Tabs(names: List<String>, now: Int, pick: (Int) -> Unit) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
    names.forEachIndexed { i, n -> Chip(n, i == now, Modifier.weight(n.length + 3f)) { pick(i) } }
}

@Composable
private fun Across(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)

/** Adds songs from the phone or library, and puts them in the mix once they are split, whichever tray is open. */
private class Adder(val waiting: List<String>, val pick: () -> Unit, val split: (Song) -> Unit)

@Composable
private fun rememberAdder(u: MixUi): Adder {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val songs by Library.songs.collectAsStateWithLifecycle(); val job by SplitService.job.collectAsStateWithLifecycle()
    var waiting by rememberSaveable { mutableStateOf(listOf<String>()) }
    var toSplit by rememberSaveable { mutableStateOf(listOf<String>()) }
    var last by rememberSaveable { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            for (uri in uris) {
                u.msg = "Adding your song..."
                val r = withContext(Dispatchers.IO) { runCatching { Library.add(uri) } }
                r.onSuccess { waiting = waiting + it.id; toSplit = toSplit + it.id; u.msg = "${it.title} joins your mix once it's split" }
                r.onFailure { Diag.problem("Adding a song", it); u.msg = it.message ?: "That file could not be added" }
            }
        }
    }
    val next = toSplit.firstOrNull(); val split = rememberSplitStarter(next ?: last)
    LaunchedEffect(next, job == null) { if (next != null && job == null) { last = next; split(0); toSplit = toSplit.drop(1) } }
    LaunchedEffect(songs, u.busy) {
        val s = songs.firstOrNull { it.id in waiting && it.isSplit && !it.isPartial }
        if (s != null && u.busy == null) { waiting = waiting - s.id; u.add(s) }
    }
    return Adder(waiting, { pick.launch(arrayOf("audio/*", "video/*")) }) { s -> waiting = waiting - s.id + s.id; toSplit = toSplit - s.id + s.id; u.msg = "${s.title} joins your mix once it's split" }
}

private fun MixUi.isBeat(j: Crossing) = listOf(j.a, j.b).any { mix.track(it.track)?.title.orEmpty().startsWith("Beat ·") }

/** Everything on one screen: the mix stays put, and the five big buttons open their controls right under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StudioPage(u: MixUi, pad: PaddingValues, beatMaker: () -> Unit, leave: (Int, Int) -> Unit) {
    var tool by rememberSaveable { mutableStateOf(if (u.mix.tracks.isEmpty()) "add" else "sound") }
    var addTab by rememberSaveable { mutableIntStateOf(0) }
    var sheet by rememberSaveable { mutableStateOf("") }
    var tall by rememberSaveable { mutableStateOf(true) }
    var join by remember { mutableStateOf<Int?>(null) }
    val ctx = LocalContext.current
    val adder = rememberAdder(u)
    val moments = rememberMoments(u)
    val coach = rememberCoach(u) { tool = "add"; addTab = 1 }
    val job by SplitService.job.collectAsStateWithLifecycle(); val splitError by SplitService.error.collectAsStateWithLifecycle()
    fun use(t: String) { if (t != "cut") { u.cutMode = false; u.clearMarks() }; tool = t }
    fun scroll(k: Int) { use("add"); addTab = k }

    val joins = remember(u.mix) { u.mix.crossings() }
    val pair = joins.firstOrNull { it.b.id == join } ?: joins.firstOrNull { u.frame in it.b.x..it.a.end } ?: joins.firstOrNull { it.b.track == u.sel || it.a.track == u.sel } ?: joins.firstOrNull()
    val chosen = u.sel?.let { u.mix.track(it) }

    if (sheet != "") BackHandler { sheet = "" }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(pad).padding(12.dp, 6.dp, 12.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Knob("Menu", { sheet = "menu" }, Modifier.width(46.dp), Ic.Menu, height = 46.dp)
                Text(u.mix.name, Modifier.weight(1f), color = M.Ink, fontSize = 20.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Knob("Undo", { u.undo() }, Modifier.width(46.dp), Ic.Undo, height = 46.dp)
                Knob("Redo", { u.redo() }, Modifier.width(46.dp), Ic.Redo, height = 46.dp)
                Knob("Save", { u.player.pause(); sheet = "save" }, Modifier.width(76.dp), text = "Save", active = M.Blue, height = 46.dp, size = 16)
            }
            if (u.mix.video != null) key(u.mix.video) { VideoPane(u, tall, { tall = !tall }) { scroll(4) } }
            if (u.videoStage.isEmpty() && (u.mix.videoPending || u.recoverable != null))
                Knob("Finish the video", { moments.open("video") }, Modifier.fillMaxWidth(), text = if (u.mix.videoPending) "Video saved. Tap to finish its soundtrack" else "A video copy was found. Tap to get it back", active = M.Red, height = 44.dp, size = 14)
            Ruler(u)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (u.mix.tracks.isEmpty()) Sunk { Label("Start your mix", 18); MixNote("Add a song or make a beat below. Then tap it, and its controls open right here.") }
                u.mix.tracks.forEachIndexed { i, t ->
                    key(t.id) {
                        Track(u, t, i, joins.filter { it.b.track == t.id && !u.isBeat(it) }, if (tool == "blend") pair?.b?.id else null,
                            { if (tool != "cut") use("sound") }) { join = it.b.id; u.sel = it.b.track; use("blend"); u.msg = "Pick how they blend, then tap Hear it" }
                    }
                }
                val splitting = job?.let { "Splitting ${Library.song(it.songId)?.title ?: "a song"}  ·  ${(it.progress * 100).toInt()}%" }
                Box(
                    Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(16.dp)).border(2.dp, Color(0xFF7485B3), RoundedCornerShape(16.dp))
                        .semantics { role = Role.Button; onClick { scroll(0); true } }.tap { scroll(0) }.padding(horizontal = 12.dp), contentAlignment = Alignment.Center,
                ) { Text(splitting ?: "+ Add a song, beat or hum", color = Color(0xFF33426E), fontSize = 15.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            // One line that says what is happening, with a way to stop it.
            Row(Modifier.fillMaxWidth().heightIn(min = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val pct = "${(u.progress * 100).toInt()}%"
                val bad = u.busy == null && (splitError != null || u.problem != null)
                Text(
                    if (u.videoStage.isNotEmpty()) "${u.videoStage}  ·  $pct" else u.busy?.let { "$it  ·  $pct" } ?: splitError ?: u.problem ?: u.msg,
                    Modifier.weight(1f), color = if (bad) M.Red else M.Soft, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (u.busy != null) Knob("Stop", { u.stopWork() }, Modifier.width(66.dp), text = "Stop", height = 40.dp, size = 14)
                else if (splitError != null) Knob("OK", { SplitService.clearError() }, Modifier.width(56.dp), text = "OK", height = 40.dp, size = 14)
                else if (u.problem != null) Knob("OK", { u.problem = null }, Modifier.width(56.dp), text = "OK", height = 40.dp, size = 14)
                else if (u.remade != null) Knob("Try another", { u.makeSong() }, Modifier.width(112.dp), text = "Try another", active = M.Green, height = 40.dp, size = 14)
                else if (u.looping) Knob("Stop loop", { u.jump(u.frame) }, Modifier.width(96.dp), text = "Stop loop", active = M.Green, height = 40.dp, size = 14)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Knob("Back to start", { u.jump(0); u.look(u.zoom, 0) }, Modifier.width(46.dp), Ic.Start, height = 52.dp)
                Knob(if (u.playing) "Pause mix" else "Play mix", { if (u.player.playing) u.player.pause() else u.player.play() }, Modifier.width(70.dp), if (u.playing) Ic.Pause else Ic.Play, active = M.Pink, height = 52.dp)
                Text(fine(u.frame), Modifier.weight(1f), color = M.Ink, fontSize = 16.sp, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false, textAlign = TextAlign.Center)
                Knob("Zoom", { u.zoomStep() }, Modifier.width(62.dp), Ic.Zoom, if (u.zoom >= 10) "${u.zoom.roundToInt()}×" else if (u.zoom >= 1.95f) "${u.zoom.roundToInt()}×" else "${(u.zoom * 10).roundToInt() / 10f}×".replace(".0", ""), height = 52.dp, size = 13)
                Row(
                    Modifier.height(52.dp).drawBehind { drawRoundRect(Yellow.darker(), Offset(0f, 3.dp.toPx()), size, CornerRadius(16.dp.toPx())) }
                        .clip(RoundedCornerShape(16.dp)).background(Yellow)
                        .combinedClickable(onClickLabel = "Like this part", onLongClickLabel = "Choose the exact part", onLongClick = { moments.like(true) }) { moments.like(false) }.padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) { Icon(Ic.Heart, null, Modifier.size(20.dp), tint = M.Red); Text("Like", color = M.Ink, fontSize = 15.sp, fontWeight = FontWeight.Black) }
            }
            if (tool != "") Sunk(Modifier.height(174.dp)) {
                when (tool) {
                    "add" -> AddTray(u, addTab, { addTab = it }, adder, moments, beatMaker) { u.player.pause(); sheet = "remix" }
                    "sound" -> if (chosen == null) NoSong { scroll(0) } else SoundTray(u, chosen)
                    "cut" -> if (chosen == null) NoSong { scroll(0) } else CutTray(u, chosen)
                    "blend" -> BlendTray(u, pair)
                    "ideas" -> {
                        MixNote("Your producer")
                        Grid(3, 58, listOf(
                            Act("Talk to it", M.Pink) { coach.talk() }, Act("What does it need?") { coach.ask() }, Act("Coach: ${coach.label}") { coach.open() },
                            Act("Add a high point") { idea(u) { u.coProduce(ctx, "Peak") } }, Act("Add a drum fill") { idea(u) { u.coProduce(ctx, "Fill") } },
                            Act("Drums out, 2 seconds") { idea(u) { u.coProduce(ctx, "remove drums") } },
                        ))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                @Composable fun dock(id: String, name: String, ic: androidx.compose.ui.graphics.vector.ImageVector, color: Color) =
                    Knob(name, { if (tool == id) { use(""); u.msg = "Tap a button to bring the controls back" } else { use(id); hint(u, id)?.let { u.msg = it } } }, Modifier.weight(1f), ic, name, color.takeIf { tool == id }, 60.dp, 13, stacked = true, state = if (tool == id) "Open" else "Closed")
                dock("add", "Add", Ic.Add, M.Pink); dock("sound", "Sound", Ic.Sound, M.Blue); dock("cut", "Cut", Ic.Cut, M.Red); dock("blend", "Blend", Ic.Blend, M.Green); dock("ideas", "Ideas", Ic.Idea, Purple)
            }
        }
        if (sheet != "") {
            Box(Modifier.fillMaxSize().background(Color(0x7317213F)).pointerInput(Unit) { detectTapGestures { sheet = "" } }.semantics { contentDescription = "Tap outside to close" })
            Column(
                Modifier.align(Alignment.BottomCenter).padding(pad).padding(12.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(M.Bg)
                    .pointerInput(Unit) { detectTapGestures { } }.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (sheet == "remix") RemixSheet(u) { sheet = ""; use("sound"); u.makeSong() } else if (sheet == "save") SaveSheet(u) { sheet = ""; scroll(4) } else {
                    Label("More", 21)
                    fun go(t: Int, l: Int) { u.player.pause(); sheet = ""; leave(t, l) }
                    Choice("My songs", "Split, delete, and Like or Not for me") { go(0, 0) }
                    Choice("My Taste", "Why you like what you like") { go(2, 0) }
                    Choice("Saved clips", "Single instruments you kept from songs") { go(0, 1) }
                    Choice("Beat maker, all controls", "Steps, piano roll, sounds and saved beats") { sheet = ""; beatMaker() }
                    Choice("Settings", "Keys, storage and Diagnostics") { go(0, 2) }
                }
                Knob("Close", { sheet = "" }, Modifier.fillMaxWidth(), text = "Back to my mix", height = 52.dp, size = 16)
            }
        }
    }
}

private fun hint(u: MixUi, id: String) = when (id) {
    "add" -> "What do you want to add?"
    "sound" -> u.sel?.let { u.mix.track(it) }?.let { "Tap a part to turn it off. Hold to hear it alone." }
    "cut" -> "Drag a song to move it. Drag a dark end to trim."
    "blend" -> if (u.mix.crossings().isEmpty()) "Drag one song over the end of another to blend them" else "Pick how they blend, then tap Hear it"
    else -> "Tell it what you want, or tap one"
}

private fun idea(u: MixUi, go: () -> Unit) { if (u.mix.end == 0L) u.msg = "Add a song or beat first" else go() }

@Composable
private fun NoSong(add: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { MixNote("Add a song or a beat first."); Knob("Add something", add, Modifier.fillMaxWidth(), Ic.Add, "Add something", M.Pink, 56.dp, 16) }

@Composable
private fun Choice(title: String, note: String, on: Boolean = false, go: () -> Unit) = Column(
    Modifier.fillMaxWidth().drawBehind { drawRoundRect((if (on) M.Blue else Color(0xFFF3F6FD)).darker(0.8f), Offset(0f, 3.dp.toPx()), size, CornerRadius(16.dp.toPx())) }
        .clip(RoundedCornerShape(16.dp)).background(if (on) M.Blue else Color(0xFFF9FBFF))
        .semantics { role = Role.Button; stateDescription = if (on) "Chosen" else ""; onClick { go(); true } }.tap(go).padding(15.dp, 8.dp),
) {
    Text(title, color = if (on) Color.White else M.Ink, fontSize = 17.sp, fontWeight = FontWeight.Black)
    Text(note, color = if (on) Color.White else M.Soft, fontSize = 14.sp, fontWeight = FontWeight.Bold)
}

/** One or two songs in, one new instrumental out. */
@Composable
private fun RemixSheet(u: MixUi, make: () -> Unit) {
    val songs by Library.songs.collectAsStateWithLifecycle()
    val list = songs.filter { it.isSplit && it.artist != "Made in this app" }
    val picks = u.remixSongs.filter { id -> list.any { it.id == id } }
    LaunchedEffect(Unit) {
        // Start with the song already in the mix.
        if (picks.isEmpty()) u.remixSongs = u.mix.tracks.map { it.songId }.filter { id -> list.any { it.id == id } }.distinct().take(1)
    }
    Tabs(listOf("Mix my songs", "Same melody"), u.makeKind) { u.makeKind = it }
    if (u.makeKind == 1) { CoverPicks(u, list, make); return }
    MixNote("Pick one or two songs. The app uses their instruments and leaves the voices out.")
    if (list.isEmpty()) MixNote("No songs are ready yet. Add one from your phone first. It has to be split before it can be used.")
    Column(Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        list.forEach { s ->
            key(s.id) {
                val n = picks.indexOf(s.id)
                Choice((if (n >= 0) "${n + 1}.  " else "") + s.title, clock(s.durationMs), n >= 0) {
                    u.remixSongs = if (n >= 0) picks - s.id else (picks + s.id).takeLast(2)
                }
            }
        }
    }
    if (picks.size == 2) {
        Label("Which song leads?", 16)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Song 1", u.remixLead == com.byso.musicproducer.mix.Remix.Lead.FIRST, Modifier.weight(1f)) { u.remixLead = com.byso.musicproducer.mix.Remix.Lead.FIRST }
            Chip("Both", u.remixLead == com.byso.musicproducer.mix.Remix.Lead.BOTH, Modifier.weight(1f)) { u.remixLead = com.byso.musicproducer.mix.Remix.Lead.BOTH }
            Chip("Song 2", u.remixLead == com.byso.musicproducer.mix.Remix.Lead.SECOND, Modifier.weight(1f)) { u.remixLead = com.byso.musicproducer.mix.Remix.Lead.SECOND }
        }
        MixNote("The leader sets the speed, key and groove. " + if (u.remixReal) "Both songs lend their instruments." else "")
    }
    Label("Sounds", 16)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("Real sounds", u.remixReal, Modifier.weight(1f)) { u.remixReal = true }
        Chip("Same feel", !u.remixReal, Modifier.weight(1f)) { u.remixReal = false }
    }
    MixNote(if (u.remixReal) "Plays real pieces of your songs. Ads that use them can be muted or taken down." else "Copies only the speed. New notes, with the app's own sounds. Safer for ads.")
    if (u.mix.video != null && u.mix.videoFrames > 0) MixNote("It will run ${u.mix.videoFrames / RATE} seconds, to match your video" + if (u.mix.cues.isNotEmpty()) " and its ${u.mix.cues.size} big moments." else ".")
    else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(15, 30, 60).forEach { s -> Chip("$s seconds", u.remixSecs == s, Modifier.weight(1f)) { u.remixSecs = s } } }
    Knob("Make it", { if (picks.isNotEmpty()) make() }, Modifier.fillMaxWidth(), text = if (picks.isEmpty()) "Pick a song first" else "Make it", active = M.Pink.takeIf { picks.isNotEmpty() }, height = 58.dp, size = 18)
}

/** One song's melody, played by another instrument over new music. */
@Composable
private fun CoverPicks(u: MixUi, list: List<Song>, make: () -> Unit) {
    LaunchedEffect(Unit) { if (list.none { it.id == u.coverSong }) u.coverSong = u.mix.tracks.map { it.songId }.firstOrNull { id -> list.any { it.id == id } } ?: list.firstOrNull()?.id }
    MixNote(if (list.isEmpty()) "No songs are ready yet. Add one from your phone first. It has to be split before it can be used." else "Keeps the song's tune and chords. Everything else is new.")
    Across { list.sortedByDescending { it.id == u.coverSong }.forEach { s -> key(s.id) { Box(Modifier.width(190.dp).padding(bottom = 3.dp)) { Choice(s.title.take(34).let { if (it.length > 20) it.take(19) + "…" else it }, clock(s.durationMs), s.id == u.coverSong) { u.coverSong = s.id } } } } }
    @Composable fun <T> choose(items: List<T>, now: T, name: (T) -> String, color: Color, set: (T) -> Unit) = items.chunked(4).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { row.forEach { x -> Chip(name(x), x == now, Modifier.weight(name(x).length + 4f), color) { set(x) } } } }
    Label("Who plays the melody?", 16)
    choose(com.byso.musicproducer.mix.Cover.Lead.entries, u.coverLead, { it.title }, M.Pink) { u.coverLead = it }
    Label("Music behind it", 16)
    choose(com.byso.musicproducer.mix.Cover.Style.entries, u.coverStyle, { it.title }, M.Green) { u.coverStyle = it }
    Label("Take the tune from", 16)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Chip("The singer", u.coverSinger, Modifier.weight(1f)) { u.coverSinger = true }; Chip("The instruments", !u.coverSinger, Modifier.weight(1f)) { u.coverSinger = false } }
    if (u.mix.video != null && u.mix.videoFrames > 0) MixNote("Uses the most tuneful ${u.mix.videoFrames / RATE} seconds, to match your video.")
    else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(30 to "30 seconds", 60 to "60 seconds", 0 to "Whole song").forEach { (n, t) -> Chip(t, u.coverSecs == n, Modifier.weight(1f)) { u.coverSecs = n } } }
    val ready = list.any { it.id == u.coverSong }
    Knob("Make it", { if (ready) make() }, Modifier.fillMaxWidth(), text = if (ready) "Make it" else "Add a song first", active = M.Pink.takeIf { ready }, height = 56.dp, size = 18)
    MixNote("The tune still belongs to its writer, so an ad can still be flagged.")
}

@Composable
private fun SaveSheet(u: MixUi, addVideo: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(u.mix.name) }
    var kind by rememberSaveable { mutableStateOf(if (u.mix.video != null) MixExport.Kind.VIDEO else MixExport.Kind.M4A) }
    var saved by remember { mutableStateOf<String?>(null) }
    Label("Save your mix", 21)
    OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth().semantics { contentDescription = "Name" }, singleLine = true, shape = RoundedCornerShape(16.dp))
    MixExport.Kind.entries.forEach { k -> Choice(k.title, if (k == MixExport.Kind.VIDEO && u.mix.video == null) "Add a video first" else k.note, k == kind) { kind = k; saved = null } }
    Working(u)
    saved?.let { Label(it, 16, M.Green) }
    val need = kind == MixExport.Kind.VIDEO && u.mix.video == null
    Knob(kind.action, { if (need) addVideo() else if (u.busy == null) { saved = null; u.export(kind, name) { saved = it } } }, Modifier.fillMaxWidth(), text = if (need) "Add a video" else kind.action, active = M.Pink, height = 58.dp, size = 18)
    MixNote("Keep the app open until it says saved.")
}

@Composable
private fun AddTray(u: MixUi, tab: Int, set: (Int) -> Unit, adder: Adder, moments: Moments, beatMaker: () -> Unit, remix: () -> Unit) {
    val ctx = LocalContext.current
    Tabs(listOf("Songs", "Beat", "Hum", "Liked", "Video"), tab, set)
    when (tab) {
        0 -> {
            val songs by Library.songs.collectAsStateWithLifecycle(); val job by SplitService.job.collectAsStateWithLifecycle()
            Across {
                Knob("Pick from my phone", adder.pick, Modifier.width(108.dp), text = "Pick from my phone", active = M.Pink, height = 102.dp)
                Knob("Make a song from my songs", remix, Modifier.width(118.dp), text = "Make a new song from mine", active = M.Green, height = 102.dp)
                // Your own songs first, then sounds the app made.
                songs.sortedBy { it.artist == "Made in this app" }.forEach { s ->
                    key(s.id) {
                        val working = job?.songId == s.id; val queued = s.id in adder.waiting
                        Card(s.title, clock(s.durationMs) + if (s.isPartial) ", part split" else "", if (working) "Splitting ${((job?.progress ?: 0f) * 100).toInt()}%" else if (queued) "Waiting..." else if (s.isSplit) "+ Add" else "+ Split and add", "Add ${s.title} to mix") {
                            if (working || queued) u.msg = "It joins your mix once it's split" else if (s.isSplit) { if (u.busy == null) u.add(s) else u.msg = "One moment, still working" } else adder.split(s)
                        }
                    }
                }
            }
        }
        1 -> BeatTray(u, beatMaker, remix)
        2 -> if (Extras.hum(ctx)) HumTray(u) else MixNote("Humming is switched off in Settings.")
        3 -> {
            var list by remember { mutableStateOf(emptyList<Moment>()) }
            LaunchedEffect(moments.revision) { list = withContext(Dispatchers.IO) { Moment.all(ctx) } }
            Across {
                Knob("All liked parts and loops", { moments.open("list") }, Modifier.width(108.dp), text = "Edit, loops and versions", active = M.Blue, height = 102.dp, size = 14)
                if (list.isEmpty()) Box(Modifier.width(210.dp).height(102.dp), contentAlignment = Alignment.CenterStart) { MixNote("Tap Like while a song plays. The part you liked is kept here.") }
                list.forEach { m ->
                    key(m.key) {
                        Card(m.name, "%.1f sec".format(m.length / RATE.toDouble()), "+ Add at the line", "Add ${m.name} to mix") {
                            val part = m.part()
                            if (part.clips.isEmpty() || part.tracks.any { !File(MixStore.stems(it), Stem.VOCALS.fileName).exists() }) u.msg = "The song this came from was deleted"
                            else { val at = u.frame; u.change("Added at the line") { it.paste(part, at, 1) }; u.sel = u.mix.tracks.lastOrNull()?.id }
                        }
                    }
                }
            }
        }
        else -> {
            var keep by rememberSaveable { mutableStateOf(true) }; var music by rememberSaveable { mutableStateOf(u.mix.tracks.isEmpty()) }; var fx by rememberSaveable { mutableStateOf(false) }
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) u.generateVideo(it, music, fx, keep, "Balanced", u.mix.video == null && u.mix.tracks.isEmpty()) }
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Knob("Pick a video", { pick.launch(arrayOf("video/*")) }, Modifier.weight(1f), text = if (u.mix.video == null) "Pick a video" else "Change video", active = M.Pink, height = 50.dp, size = 14)
                if (u.mix.video != null) {
                    Knob("Remake its music", { if (u.busy == null) u.generateVideo(null, music, fx, keep) }, Modifier.weight(1f), text = "Remake sound", active = M.Blue, height = 50.dp, size = 14)
                    Knob("Take the video off", {
                        u.stopWork(); u.change("Video taken off. Undo brings it back.") { m -> m.tracks.filter { it.role in listOf("original", "music", "effects") }.fold(m) { a, t -> a.drop(t.id) }.copy(video = null, videoPending = false, videoFrames = 0, cues = emptyList()) }
                        if (u.mix.track(u.sel ?: -1) == null) u.sel = u.mix.tracks.firstOrNull()?.id
                    }, Modifier.weight(0.8f), text = "Take off", height = 50.dp, size = 14)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Chip("Its sound", keep, Modifier.weight(1.1f), M.Green) { keep = !keep }; Chip("Music", music, Modifier.weight(0.8f), M.Green) { music = !music }
                Chip("Whooshes", fx, Modifier.weight(1.2f), M.Green) { fx = !fx }; Chip("More", false, Modifier.weight(0.8f)) { moments.open("video") }
            }
        }
    }
}

@Composable
private fun Card(title: String, note: String, action: String, label: String, go: () -> Unit) = Column(
    Modifier.width(136.dp).height(102.dp).drawBehind { drawRoundRect(Color(0xFFC2CCE4), Offset(0f, 3.dp.toPx()), size, CornerRadius(16.dp.toPx())) }
        .clip(RoundedCornerShape(16.dp)).background(Color(0xFFF9FBFF)).semantics { contentDescription = label; role = Role.Button; onClick { go(); true } }.tap(go).padding(11.dp, 8.dp),
    verticalArrangement = Arrangement.SpaceBetween,
) {
    Text(title, color = M.Ink, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Column { Text(note, color = M.Soft, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1); Text(action, color = M.Green, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Black, maxLines = 1) }
}

@Composable
private fun BeatTray(u: MixUi, beatMaker: () -> Unit, remix: () -> Unit) {
    val q = remember { QuickBeat() }
    var style by rememberSaveable { mutableStateOf("Soca") }
    // The song and the new beat shouldn't play over each other.
    LaunchedEffect(u.playing) { if (u.playing) q.run("stopLoop()") }
    Across { Chip("From my songs", true, Modifier.width(134.dp), M.Green, remix); STYLES.forEach { s -> Chip(s, s == style, Modifier.width((26 + s.length * 9).dp), Color(0xFFC2410C)) { style = s; q.made = false } }; Chip("All controls", false, Modifier.width(118.dp), go = beatMaker) }
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Knob("Make a beat", {
            if (q.ready) {
                u.player.pause(); q.made = true; u.msg = "Playing your beat. Use it or try another."
                q.run("mode='free';\$('genre').value=${org.json.JSONObject.quote(style)};chooseStyle();make(false)")
            }
        }, Modifier.weight(1.3f), text = if (!q.ready) "Getting ready..." else if (q.made) "Try another" else "Make a beat", active = M.Pink, height = 54.dp, size = 16)
        Knob("Use this beat", {
            if (q.made) { u.msg = "Adding your beat..."; q.run("placeBeat(wav(),Math.max(1,Math.min(4,Math.floor(47/(size()*15/song.bpm)))),song.bpm)") } else u.msg = "Make a beat first"
        }, Modifier.weight(1f), text = "Use this beat", active = M.Green.takeIf { q.made }, height = 54.dp, size = 16)
    }
    LaunchedEffect(q.note) { if (q.note.startsWith("Could not") || q.note.startsWith("Playback")) u.msg = q.note }
    Studio(PaddingValues(0.dp), null, {}, u, q) { q.made = false; u.msg = "Beat added at the line" }
}

@Composable
private fun SoundTray(u: MixUi, t: MixTrack) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var part by rememberSaveable { mutableStateOf(Stem.DRUMS) }
    Tabs(listOf("Parts", "Speed & key", "Fades"), tab) { tab = it }
    @Composable fun slide(label: String, v: Int, max: Int, text: String, color: Color, extra: (@Composable () -> Unit)? = null, put: (MixTrack, Int) -> MixTrack) =
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            var sliding by remember { mutableStateOf(false) }
            Box(Modifier.width(70.dp)) { Label(label) }
            Slider(v.toFloat(), { x -> if (!sliding) { sliding = true; u.begin() }; u.live { m -> m.track(t.id)?.let { m.with(put(it, x.roundToInt())) } ?: m } }, Modifier.weight(1f).height(44.dp).semantics { contentDescription = "$label amount" },
                valueRange = 0f..max.toFloat(), onValueChangeFinished = { sliding = false; u.done() }, colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color, inactiveTrackColor = M.TrayTop))
            Box(Modifier.width(44.dp)) { Label(text) }
            extra?.invoke()
        }
    when (tab) {
        0 -> {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (s in PART_ORDER) {
                    val k = s.ordinal; val solo = u.solo; val lit = if (solo != null) solo.first == t.id && solo.second == k else t.on[k]
                    Box(
                        Modifier.weight(1f).height(48.dp)
                            .drawBehind { if (lit) drawRoundRect(M.part(s).darker(), Offset(0f, 3.dp.toPx()), size, CornerRadius(12.dp.toPx())) }
                            .clip(RoundedCornerShape(12.dp)).background(if (lit) M.part(s) else Color(0xFFC3CEE6)).border(3.dp, if (part == s) M.Ink else Color.Transparent, RoundedCornerShape(12.dp))
                            .semantics { contentDescription = "${s.short} part"; role = Role.Switch; stateDescription = if (t.on[k]) "On" else "Removed"; onClick { part = s; u.togglePart(t.id, k); true } }
                            .pointerInput(u, t.id, k) { detectTapGestures(onPress = { tryAwaitRelease(); u.hearAlone(null) }, onLongPress = { part = s; u.hearAlone(t.id to k) }, onTap = { part = s; u.togglePart(t.id, k) }) },
                        contentAlignment = Alignment.Center,
                    ) { Text(s.short, color = if (lit) Color.White else Color(0xFF3B4870), fontSize = 13.sp, fontWeight = FontWeight.Black, maxLines = 1, textDecoration = if (lit) null else TextDecoration.LineThrough) }
                }
            }
            val k = part.ordinal; val alone = t.on.withIndex().all { (i, v) -> v == (i == k) }
            slide(part.short, if (t.on[k]) t.vol[k] else 0, 100, if (t.on[k]) "${t.vol[k]}" else "Off", M.part(part), extra = { Knob("Only ${part.short}", { u.only(t.id, k) }, Modifier.width(58.dp), text = if (alone) "All" else "Only", active = if (alone) M.part(part) else null, height = 44.dp, size = 14) }) { m, v ->
                m.copy(vol = m.vol.mapIndexed { i, o -> if (i == k) v else o }, on = m.on.mapIndexed { i, o -> if (i == k) v > 0 else o })
            }
        }
        1 -> {
            // Taps show at once; the sound follows after the song is worked out again.
            var speed by remember(t.id, t.speed) { mutableStateOf(t.speed) }; var tone by remember(t.id, t.key) { mutableIntStateOf(t.key) }
            fun sign(v: String, neg: Boolean, zero: Boolean) = if (zero) "0" else if (neg) "−$v" else "+$v"
            fun set(s: Double, k: Int) { speed = s.coerceIn(-20.0, 20.0); tone = k.coerceIn(-12, 12); u.retime(t.id, speed, tone, false) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                @Composable fun step(name: String, value: String, less: String, more: String, f: (Int) -> Unit) = Row(Modifier.weight(1f), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Knob(less, { f(-1) }, Modifier.width(48.dp), text = "−", size = 22)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(name, color = M.Soft, fontSize = 13.sp, fontWeight = FontWeight.Bold); Label(value, 16) }
                    Knob(more, { f(1) }, Modifier.width(48.dp), text = "+", size = 22)
                }
                step("Speed", sign("%.1f".format(abs(speed)).removeSuffix(".0") + "%", speed < 0, speed == 0.0), "Slower", "Faster") { set(speed + it, tone) }
                step("Key", sign("${abs(tone)}", tone < 0, tone == 0), "Lower key", "Higher key") { set(speed, tone + it) }
            }
            if (u.number(t.id) > 1) Knob("Match to Song 1", { if (u.busy == null) u.match(t.id) }, Modifier.fillMaxWidth(), text = (if (t.matched) "Matched to " else "Match to ") + u.mix.tracks.first().title.take(22), active = M.Green, height = 48.dp, size = 15)
            else Knob("Back to normal", { set(0.0, 0) }, Modifier.fillMaxWidth(), text = "Back to normal", height = 48.dp, size = 15)
        }
        else -> {
            slide("Fade in", t.fadeIn, 50, "%.1f s".format(t.fadeIn / 10f), M.Pink) { m, v -> m.copy(fadeIn = v) }
            slide("Fade out", t.fadeOut, 50, "%.1f s".format(t.fadeOut / 10f), M.Pink) { m, v -> m.copy(fadeOut = v) }
        }
    }
}

@Composable
private fun CutTray(u: MixUi, t: MixTrack) {
    fun time(f: Long) = "%d:%05.2f".format(f / RATE / 60, f / RATE.toDouble() % 60)
    if (!u.cutMode) {
        Text("Working on ${t.title}", color = M.Soft, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Grid(3, 58, listOf(
            Act("Split here") { u.split() }, Act("Cut a piece out", M.Red) { u.cutMode = true; u.msg = "Slide a finger across the piece, or mark its start and end" }, Act("Remove song") { u.hearAlone(null); u.remove(t.id); if (u.mix.end == 0L) { u.player.pause(); u.jump(0) } else if (u.frame > u.mix.end) u.jump(u.mix.end) },
            Act("Earlier") { u.nudge(-1) }, Act(if (u.snap) "Snap is on" else "Snap is off", M.Green.takeIf { u.snap }) { u.snap = !u.snap }, Act("Later") { u.nudge(1) },
        ))
    } else {
        MixNote("Put the line where the piece starts, then ends")
        Grid(3, 58, listOf(
            Act(u.markA?.let { "Start ${time(it)}" } ?: "Start here", M.Blue.takeIf { u.markA != null }) { u.mark(true) }, Act(u.markB?.let { "End ${time(it)}" } ?: "End here", M.Blue.takeIf { u.markB != null }) { u.mark(false) }, Act("Cut it out", M.Red.takeIf { u.markA != null && u.markB != null }) { u.cutMarked() },
            Act("Line back") { u.nudge(-1) }, Act("Done cutting") { u.cutMode = false; u.clearMarks(); u.msg = "Drag a song to move it. Drag a dark end to trim." }, Act("Line forward") { u.nudge(1) },
        ))
    }
}

@Composable
private fun BlendTray(u: MixUi, pair: Crossing?) {
    val ctx = LocalContext.current
    var whole by rememberSaveable { mutableStateOf(false) }
    if (pair == null || whole) {
        Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pair != null) Knob("Back to this join", { whole = false }, Modifier.fillMaxWidth(), Ic.Back, "Back to this join", height = 44.dp, size = 14)
            var smart by remember { mutableStateOf(Extras.smartBlend(ctx)) }
            SwitchRow("Smart Blend", if (smart) "On. Songs line up by themselves." else "Off. You blend by hand.", smart) { smart = it; Extras.setSmartBlend(ctx, it) }
            if (u.mix.tracks.size > 1) MixUi.How.entries.forEach { h -> Knob(h.title, { if (u.busy == null) u.blend(h) }, Modifier.fillMaxWidth(), text = h.title, active = if (h == MixUi.How.AUTO) M.Green else null, height = 48.dp, size = 14) }
            else MixNote("Add a second song to blend.")
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(u.mix.track(pair.a.track)?.title.orEmpty() + " into " + u.mix.track(pair.b.track)?.title.orEmpty(), Modifier.weight(1f), color = M.Soft, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Knob("Line up beats", { if (u.busy == null) u.syncCross(pair) }, Modifier.width(106.dp), text = "Line up beats", active = M.Blue, height = 44.dp, size = 13)
        Knob("Whole mix", { whole = true }, Modifier.width(88.dp), text = "Whole mix", height = 44.dp, size = 13)
    }
    val linked = pair.b.afterId == pair.a.id || pair.b.style == "Off"
    Grid(4, 48, BLENDS.map { n ->
        val name = if (n == "Off") "Play both" else n
        Act(name, M.Green.takeIf { linked && pair.b.style == n }) { u.change("$name. Tap Hear it.") { it.with(pair.b.copy(afterId = pair.a.id, style = n)) } }
    } + Act("Hear it", M.Pink) {
        u.jump((pair.b.x - 2L * RATE).coerceAtLeast(0), true)
    })
}
