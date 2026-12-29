package com.byso.musicproducer.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.byso.musicproducer.audio.Player
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.data.Song
import com.byso.musicproducer.diag.Diag
import com.byso.musicproducer.mix.Extras
import com.byso.musicproducer.mix.MixExport
import com.byso.musicproducer.mix.MixStore
import com.byso.musicproducer.mix.MixTrack
import com.byso.musicproducer.mix.MixUi
import com.byso.musicproducer.mix.PART_ORDER
import com.byso.musicproducer.mix.Peaks
import com.byso.musicproducer.mix.short
import com.byso.musicproducer.split.SplitService
import com.byso.musicproducer.split.Stem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** Colours from the mixer mock-up. */
private object M {
    val Bg = Color(0xFFEEF3FF); val Ink = Color(0xFF17213F); val Soft = Color(0xFF3B4870)
    val Tray = Color(0xFFDDE5F6); val TrayTop = Color(0xFFBCC9E6); val Lane = Color(0xFFC9D5EE); val Off = Color(0xFFD3DCEF)
    val Pink = Color(0xFFE11D63); val Blue = Color(0xFF1257D6); val Green = Color(0xFF0B7A4B); val Red = Color(0xFFC8143C); val Snap = Color(0xFFFF7A00)
    val Songs = listOf(Color(0xFFFFC62E), Color(0xFF5CC8FF), Color(0xFF6BE3A6), Color(0xFFFF9FC0), Color(0xFFC7B0FF))
    fun part(s: Stem) = when (s) {
        Stem.VOCALS -> Color(0xFFC81E63); Stem.DRUMS -> Color(0xFFC2410C); Stem.BASS -> Color(0xFF6D3BD1)
        Stem.GUITAR -> Color(0xFF0B7A4B); Stem.PIANO -> Color(0xFF1257D6); Stem.OTHER -> Color(0xFF0E6F85)
    }
}

private fun icon(d: String, fill: Boolean = false) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
    val ink = SolidColor(Color.Black)
    if (fill) addPath(addPathNodes(d), fill = ink)
    else addPath(addPathNodes(d), stroke = ink, strokeLineWidth = 2.4f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
}.build()

private object Ic {
    val Note = icon("M9 18V5l11-2v13M3 18a3 3 0 1 0 6 0a3 3 0 1 0 -6 0M14 16a3 3 0 1 0 6 0a3 3 0 1 0 -6 0")
    val Undo = icon("M9 14L4 9l5-5M4 9h11a5 5 0 0 1 0 10h-3")
    val Start = icon("M19 5v14L8 12zM5 5h3v14H5z", true)
    val Play = icon("M7 4v16l13-8z", true)
    val Pause = icon("M6 5h4v14H6zM14 5h4v14h-4z", true)
    val Zoom = icon("M4 10a6 6 0 1 0 12 0a6 6 0 1 0 -12 0M15 15l6 6M7.5 10h5M10 7.5v5")
    val Back = icon("M15 5l-7 7l7 7")
    val Next = icon("M9 5l7 7l-7 7")
    val Move = icon("M12 3v18M3 12h18M9 6l3-3l3 3M9 18l3 3l3-3M6 9l-3 3l3 3M18 9l3 3l-3 3")
    val Cut = icon("M8.5 8L20 19M8.5 16L20 5M6 9a3 3 0 1 0 0-6a3 3 0 0 0 0 6M6 21a3 3 0 1 0 0-6a3 3 0 0 0 0 6")
    val Split = icon("M12 3v18M8 7H3v10h5M16 7h5v10h-5")
    val Snap = icon("M6 3v9a6 6 0 0 0 12 0V3M3 7h6M15 7h6")
}

/** Raised button. [active] fills it with a colour; otherwise it is a light knob. */
@Composable
private fun Knob(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, text: String? = null, active: Color? = null, height: Dp = 48.dp, size: Int = 15, stacked: Boolean = false, state: String? = null) {
    val face = active ?: Color(0xFFF3F6FD); val ink = if (active != null) Color.White else M.Ink
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier.height(height)
            .drawBehind { drawRoundRect(face.darker(if (active != null) 0.68f else 0.8f), Offset(0f, 3.dp.toPx()), this.size, CornerRadius(16.dp.toPx())) }
            .clip(shape).background(Brush.verticalGradient(0f to Color.White.copy(alpha = if (active != null) 0.35f else 1f).over(face), 0.3f to face, 1f to face.darker(0.95f)))
            .semantics { contentDescription = label; role = Role.Button; if (state != null) stateDescription = state; onClick { onClick(); true } }
            .pointerInput(Unit) { }.then(Modifier.tap(onClick)).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (stacked) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (icon != null) Icon(icon, null, Modifier.size(22.dp), tint = ink)
            if (text != null) Text(text, color = ink, fontSize = size.sp, fontWeight = FontWeight.Black, maxLines = 1)
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) Icon(icon, null, Modifier.size(22.dp), tint = ink)
            if (text != null) Text(text, color = ink, fontSize = size.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
        }
    }
}
private fun Color.over(b: Color) = Color(red * alpha + b.red * (1 - alpha), green * alpha + b.green * (1 - alpha), blue * alpha + b.blue * (1 - alpha))

@Composable
private fun Modifier.tap(f: () -> Unit): Modifier { val g by rememberUpdatedState(f); return pointerInput(Unit) { detectTapGestures { g() } } }

@Composable
private fun Sunk(modifier: Modifier = Modifier, content: @Composable () -> Unit) = Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Brush.verticalGradient(0f to M.TrayTop, 0.1f to M.Tray, 1f to M.Tray)).padding(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) { content() }

@Composable private fun Label(t: String, size: Int = 15, color: Color = M.Ink) = Text(t, color = color, fontSize = size.sp, fontWeight = FontWeight.ExtraBold)
@Composable private fun Heading(t: String) = Label(t, 18)
@Composable private fun Small(t: String) = Text(t, color = M.Soft, fontSize = 14.sp, fontWeight = FontWeight.Bold)

private fun fine(f: Long): String { val t = f * 10 / RATE; return "%d:%02d.%d".format(t / 600, t / 10 % 60, t % 10) }

/** The mixer, its Songs, Adjust and Export pages. */
@Composable
fun MixRoot(pad: PaddingValues, clipId: String?, consumed: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<MixUi?>(null) }
    var page by rememberSaveable { mutableIntStateOf(if (clipId != null) 4 else 0) }
    LaunchedEffect(Unit) {
        val m = withContext(Dispatchers.IO) { MixStore.open(ctx) }
        ui = MixUi(ctx.applicationContext, scope, m).also { it.loadPeaks() }
    }
    DisposableEffect(Unit) { onDispose { ui?.close() } }
    LifecycleStartEffect(Unit) { onStopOrDispose { ui?.player?.pause() } }
    val u = ui
    LaunchedEffect(u) {
        val p = u?.player ?: return@LaunchedEffect
        while (true) {
            delay(if (p.playing) 33 else 100)
            u.playing = p.playing
            if (p.playing) {
                u.frame = p.frame
                if (u.frame < u.left || u.frame > u.left + u.span * 9 / 10) u.look(u.zoom, u.frame - u.span / 5)
            }
        }
    }
    if (page != 0) BackHandler { page = 0 }
    Box(Modifier.fillMaxSize().background(M.Bg)) {
        when {
            u == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Small("Opening your mix...") }
            page == 4 -> Column(Modifier.fillMaxSize().padding(pad)) {
                PageTop("Create a beat") { page = 0 }
                Studio(PaddingValues(0.dp), clipId, consumed, u) { page = 0 }
            }
            page == 1 -> SongsPage(u, pad) { page = 0 }
            page == 2 -> AdjustPage(u, pad) { page = 0 }
            page == 3 -> ExportPage(u, pad, { page = 1 }) { page = 0 }
            else -> MixerPage(u, pad) { u.player.pause(); page = it }
        }
    }
}

private fun PaddingValues.tight() = PaddingValues(start = 14.dp, end = 14.dp, top = calculateTopPadding() + 8.dp, bottom = calculateBottomPadding() + 12.dp)

@Composable
private fun MixerPage(u: MixUi, pad: PaddingValues, go: (Int) -> Unit) {
    Column(Modifier.fillMaxSize().padding(pad.tight()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Knob("Songs", { go(1) }, Modifier.width(48.dp), Ic.Note)
            Text(u.mix.name, Modifier.weight(1f), color = M.Ink, fontSize = 22.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Knob("Undo", { u.undo() }, Modifier.width(48.dp), Ic.Undo)
            Knob("Export", { u.player.pause(); go(3) }, Modifier.width(92.dp), text = "Export", active = M.Blue, size = 16)
        }
        if (u.mix.video != null) androidx.compose.runtime.key(u.mix.video) { VideoPane(u) { go(1) } }
        when {
            u.videoStage.isNotEmpty() -> {
                Text(u.videoStage+" · "+(u.progress*100).toInt()+"% · Stay in Studio", color=M.Ink,fontSize=13.sp)
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            u.mix.videoPending -> Text("Video saved · "+(u.problem ?: "Open Video beat → Rebuild soundtrack"), color=M.Red, fontSize=14.sp,maxLines=3)
            u.recoverable!=null -> Text("Video copy found · Open Video beat to recover it",color=M.Ink,fontSize=14.sp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Knob("Add track", { go(1) }, Modifier.weight(1f), text = "+ Track", size = 14)
            Knob("Make beat", { go(4) }, Modifier.weight(1f), text = "Make beat", active = M.Green, size = 14)
            ProducerControls(u, Modifier.weight(1f)) { go(4) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Knob("Back to start", { u.jump(0); u.look(u.zoom, 0) }, Modifier.width(48.dp), Ic.Start)
            Knob(if (u.playing) "Pause mix" else "Play mix", { if (u.player.playing) u.player.pause() else { u.player.play() } }, Modifier.width(66.dp), if (u.playing) Ic.Pause else Ic.Play, active = M.Pink)
            Text(fine(u.frame), Modifier.weight(1f), color = M.Ink, fontSize = 18.sp, fontWeight = FontWeight.Black, maxLines = 1)
            Knob("Zoom", { u.zoomStep() }, Modifier.width(82.dp), Ic.Zoom, if (u.zoom >= 10) "${u.zoom.roundToInt()}×" else "${(u.zoom * 10).roundToInt() / 10f}×".replace(".0", ""))
            Knob("Adjust", { if (u.sel != null) go(2) else u.msg = "Add a song first" }, Modifier.width(74.dp), text = "Adjust")
        }
        MomentBar(u)
        Ruler(u)
        JoinControls(u)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (u.mix.tracks.isEmpty()) Sunk {
                Label("Start your mix", 18); Small("Add a song, then tap ♥ Like while it plays. Hold ♥ for manual selection. For an ad, choose Video beat.")
                Knob("Add songs", { go(1) }, Modifier.fillMaxWidth(), Ic.Note, "Add songs", M.Pink, 56.dp, 17)
            }
            u.mix.tracks.forEachIndexed { i, t -> androidx.compose.runtime.key(t.id) { Track(u, t, i) } }
        }
        if (u.cutMode) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            fun time(f: Long?) = f?.let { "%d:%05.2f".format(it / RATE / 60, it / RATE.toDouble() % 60) }
            Knob("Start of cut at the line", { u.mark(true) }, Modifier.weight(1f), text = time(u.markA)?.let { "Start $it" } ?: "Start here", active = M.Blue.takeIf { u.markA != null }, size = 13)
            Knob("End of cut at the line", { u.mark(false) }, Modifier.weight(1f), text = time(u.markB)?.let { "End $it" } ?: "End here", active = M.Blue.takeIf { u.markB != null }, size = 13)
            Knob("Cut out between the marks", { u.cutMarked() }, Modifier.weight(1f), text = "Cut it out", active = M.Red.takeIf { u.markA != null && u.markB != null }, size = 13)
        }
        Text(
            u.busy?.let { "$it... ${(u.progress * 100).toInt()}%" } ?: u.problem ?: u.msg, Modifier.fillMaxWidth(),
            color = if (u.busy == null && u.problem != null) M.Red else M.Soft, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2,
        )
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(M.Tray).padding(6.dp, 6.dp, 6.dp, 9.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val w = Modifier.weight(1f)
            @Composable fun tool(name: String, ic: ImageVector, label: String = name, active: Color? = null, state: String? = null, f: () -> Unit) = Knob(label, f, w, ic, name, active, 56.dp, 11, stacked = true, state = state)
            tool("Move", Ic.Move, active = M.Blue.takeIf { !u.cutMode }) { u.cutMode = false; u.clearMarks(); u.msg = "Drag to move. Drag a dark end to trim." }
            tool("Cut", Ic.Cut, active = M.Red.takeIf { u.cutMode }) { u.cutMode = true; u.msg = "Slide across the part to cut, or mark two points at the line" }
            tool("Split", Ic.Split, "Split at the line") { u.split() }
            tool("Snap", Ic.Snap, active = M.Green.takeIf { u.snap }, state = if (u.snap) "On" else "Off") { u.snap = !u.snap; u.msg = if (u.snap) "Snap is on" else "Snap is off" }
            tool("Earlier", Ic.Back, "Nudge earlier") { u.nudge(-1) }
            tool("Later", Ic.Next, "Nudge later") { u.nudge(1) }
        }
    }
}

/** One finger edits, two fingers zoom. */
private fun Modifier.fingers(u: MixUi, track: Int?) = pointerInput(u, track) {
    val edge = 34.dp.toPx(); val reach = 9.dp.toPx(); val slop = 3.dp.toPx()
    awaitEachGesture {
        val first = awaitFirstDown(); first.consume()
        val w = size.width.toFloat().coerceAtLeast(1f)
        u.down(track, first.position.x / w, edge / w)
        var pinch = false; var gap = 1f; var zoom = 1f; var spot = 0f
        while (true) {
            val e = awaitPointerEvent(); val on = e.changes.filter { it.pressed }
            if (on.isEmpty()) { e.changes.forEach { it.consume() }; break }
            if (on.size >= 2) {
                val a = on[0].position.x; val b = on[1].position.x; val mid = (a + b) / 2 / w
                if (!pinch) { pinch = true; u.cancel(); gap = abs(a - b).coerceAtLeast(20f); zoom = u.zoom; spot = u.left + mid * u.span }
                else { val z = (zoom * abs(a - b).coerceAtLeast(20f) / gap).coerceIn(1f, u.maxZoom); u.look(z, (spot - mid * (u.total / z)).toLong()); u.msg = "Zoom ${(u.zoom * 10).roundToInt() / 10f}×" }
            } else if (!pinch) on.firstOrNull { it.id == first.id }?.let { u.drag(it.position.x / w, reach / w, slop / w) }
            e.changes.forEach { it.consume() }
        }
        if (!pinch) u.up()
    }
}

@Composable
private fun Ruler(u: MixUi) = Canvas(Modifier.fillMaxWidth().padding(horizontal = 6.dp).height(36.dp).systemGestureExclusion().clipToBounds().semantics { contentDescription = "Timeline" }.fingers(u, null)) {
    for (cue in u.mix.cues) {
        val mark=(cue-u.left).toFloat()/u.span*size.width
        drawLine(M.Pink,Offset(mark,0f),Offset(mark,size.height),2.dp.toPx())
    }
    val sec = u.span / RATE.toDouble()
    val step = listOf(0.1, 0.5, 1.0, 5.0, 10.0, 30.0, 60.0).firstOrNull { sec / it <= 40 } ?: 120.0
    var k = (u.left / RATE / step).toLong()
    while (k * step <= u.left / RATE.toDouble() + sec) {
        val x = ((k * step - u.left / RATE.toDouble()) / sec * size.width).toFloat()
        drawLine(Color(0xFF5A678C), Offset(x, size.height), Offset(x, size.height * if (k % 5 == 0L) 0.45f else 0.75f), 2.dp.toPx()); k++
    }
    val x = (u.frame - u.left).toFloat() / u.span * size.width
    drawRoundRect(M.Ink, Offset(x - 15.dp.toPx(), 0f), Size(30.dp.toPx(), size.height), CornerRadius(10.dp.toPx()))
}

@Composable
private fun Track(u: MixUi, t: MixTrack, i: Int) {
    val on = u.sel == t.id; val color = M.Songs[i % M.Songs.size]
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(M.Tray).border(3.dp, if (on) M.Blue else Color.Transparent, RoundedCornerShape(18.dp)).padding(6.dp, 6.dp, 6.dp, 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(12.dp).background(color, RoundedCornerShape(6.dp)))
            Text(t.title, Modifier.weight(1f), color = M.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            androidx.compose.material3.TextButton(
                onClick = {
                    u.hearAlone(null)
                    u.remove(t.id)
                    if (u.mix.end == 0L) { u.player.pause(); u.jump(0) }
                    else if (u.frame > u.mix.end) u.jump(u.mix.end)
                },
                modifier = Modifier.height(48.dp).semantics { contentDescription = "Remove track ${i + 1} from mix" },
                contentPadding = PaddingValues(horizontal = 12.dp),
                shape = RoundedCornerShape(14.dp),
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                    containerColor = Color(0xFFFFE4EB), contentColor = Color(0xFFA01439))
            ) { Text("Remove", fontWeight = FontWeight.Bold, fontSize = 14.sp) }
        }
        Box(Modifier.fillMaxWidth().height(if (on) 64.dp else 48.dp).clip(RoundedCornerShape(12.dp)).background(M.Lane)) {
            val p = u.peaks[t.id]
            // The loudest moment of the whole song sets the scale.
            val top = remember(p) { p?.let { r -> var m = 1; for (k in r[0].indices) { var s = 0; for (q in r) s += q[k].toInt() and 255; if (s > m) m = s }; m } ?: 1 }
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Song ${i + 1}, ${t.title}" }.fingers(u, t.id)) {
                val span = u.span; val left = u.left; val w = size.width; val grip = (if (on) 24 else 14).dp.toPx(); val g3 = 3.dp.toPx()
                val solo = u.solo
                val gain = IntArray(6) { s -> if (solo != null) (if (solo.first == t.id && solo.second == s) 100 else 0) else if (t.on[s]) t.vol[s] else 0 }
                for (c in u.mix.clips) if (c.track == t.id) {
                    val x = (c.x - left).toFloat() / span * w; val cw = (c.len.toFloat() / span * w).coerceAtLeast(2f)
                    if (x > w || x + cw < 0) continue
                    drawRoundRect(color, Offset(x, g3), Size(cw, size.height - g3 * 2), CornerRadius(10.dp.toPx()))
                    val gw = minOf(grip, cw / 3)
                    clipRect(maxOf(0f, x + gw), g3, minOf(w, x + cw - gw), size.height - g3) {
                        if (p != null) {
                            val step = 4.dp.toPx(); val per = span.toDouble() / w; val mid = size.height * 0.56f; val h = size.height * 0.36f
                            var q = kotlin.math.floor(maxOf(0f, x) / step) * step
                            while (q < minOf(w, x + cw)) {
                                val a = ((c.off + (left + q * per - c.x)) / Peaks.STEP).toInt(); val b = maxOf(a + 1, a + (step * per / Peaks.STEP).toInt())
                                var m = 0
                                for (k in maxOf(0, a) until minOf(b, p[0].size)) { var s = 0; for (r in 0..5) if (gain[r] > 0) s += (p[r][k].toInt() and 255) * gain[r]; if (s > m) m = s }
                                val v = (m / 100f / top * h).coerceAtLeast(1f)
                                drawLine(M.Ink.copy(alpha = 0.62f), Offset(q, mid - v), Offset(q, mid + v), 2.4.dp.toPx(), StrokeCap.Round); q += step
                            }
                        }
                    }
                    for (e in listOf(x, x + cw - gw)) {
                        drawRoundRect(M.Ink, Offset(e, g3), Size(gw, size.height - g3 * 2), CornerRadius(8.dp.toPx()))
                        drawLine(Color.White, Offset(e + gw / 2, size.height / 2 - 8.dp.toPx()), Offset(e + gw / 2, size.height / 2 + 8.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
                    }
                }
                val beat = u.mix.beat
                if (beat > 0 && beat / span * w > 10.dp.toPx()) {
                    var k = kotlin.math.ceil((left - u.mix.beatAt) / beat)
                    while (u.mix.beatAt + k * beat < left + span) { val x = ((u.mix.beatAt + k * beat - left) / span * w).toFloat(); drawLine(M.Ink.copy(alpha = 0.3f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx()); k++ }
                }
                u.cut?.let { (k, a, b) -> if (k == t.id) drawRect(M.Red.copy(alpha = 0.62f), Offset((a - left).toFloat() / span * w, 0f), Size((b - a).toFloat() / span * w, size.height)) }
                if (on && u.cutMode) {
                    val a = u.markA; val b = u.markB
                    if (a != null && b != null) drawRect(M.Red.copy(alpha = 0.4f), Offset((minOf(a, b) - left).toFloat() / span * w, 0f), Size(abs(b - a).toFloat() / span * w, size.height))
                    for (m in listOfNotNull(a, b)) { val x = (m - left).toFloat() / span * w; drawLine(M.Red, Offset(x, 0f), Offset(x, size.height), 3.dp.toPx()) }
                }
                u.snapAt?.let { val x = (it - left).toFloat() / span * w; drawLine(M.Snap, Offset(x, 0f), Offset(x, size.height), 4.dp.toPx()) }
            }
            // Drawn on its own so the graph isn't redrawn while playing.
            Canvas(Modifier.fillMaxSize()) { val x = (u.frame - u.left).toFloat() / u.span * size.width; if (x in 0f..size.width) drawLine(M.Ink, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx()) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (s in PART_ORDER) {
                val k = s.ordinal; val solo = u.solo; val lit = if (solo != null) solo.first == t.id && solo.second == k else t.on[k]
                Box(
                    Modifier.weight(1f).height(44.dp)
                        .drawBehind { if (lit) drawRoundRect(M.part(s).darker(), Offset(0f, 3.dp.toPx()), size, CornerRadius(12.dp.toPx())) }
                        .clip(RoundedCornerShape(12.dp)).background(if (lit) M.part(s) else M.Off)
                        .semantics { contentDescription = "${s.short}, Song ${i + 1}"; role = Role.Switch; stateDescription = if (t.on[k]) "On" else "Removed"; onClick { u.togglePart(t.id, k); true } }
                        .pointerInput(u, t.id, k) {
                            detectTapGestures(onPress = { tryAwaitRelease(); u.hearAlone(null) }, onLongPress = { u.hearAlone(t.id to k) }, onTap = { u.togglePart(t.id, k) })
                        },
                    contentAlignment = Alignment.Center,
                ) { Text(s.short, color = if (lit) Color.White else Color(0xFF4A5678), fontSize = 12.sp, fontWeight = FontWeight.Black, maxLines = 1, textDecoration = if (lit) null else TextDecoration.LineThrough) }
            }
        }
    }
}

/** The picture follows the mix. Its own sound stays off. */
@Composable
private fun VideoPane(u: MixUi, onAdd: () -> Unit) {
    val file = remember(u.mix.video) { MixStore.video(u.mix) }
    val shape = RoundedCornerShape(20.dp)
    if (file == null) {
        Box(Modifier.fillMaxWidth().height(64.dp).clip(shape).background(Color(0xFF7DD3FC)).tap(onAdd).semantics { contentDescription = "Add a video"; role = Role.Button }, contentAlignment = Alignment.Center) { Label("Add a video to check your mix against") }
        return
    }
    var failed by remember(file) { mutableStateOf(false) }
    var ratio by remember(file) { mutableStateOf(16f / 9f) }
    var mp by remember(file) { mutableStateOf<MediaPlayer?>(null) }
    var ready by remember(file) { mutableStateOf(false) }
    DisposableEffect(file) { onDispose { ready = false; mp?.release(); mp = null } }
    LaunchedEffect(mp, ready) {
        val p = mp ?: return@LaunchedEffect; if (!ready) return@LaunchedEffect
        var shown = -1L
        while (isActive) {
            runCatching {
                val want = u.player.frame * 1000 / RATE; val len = p.duration.toLong()
                if (u.player.playing && want < len) {
                    if (abs(p.currentPosition - want) > 120) p.seekTo(want, MediaPlayer.SEEK_CLOSEST)
                    if (!p.isPlaying) p.start(); shown = -1
                } else {
                    if (p.isPlaying) p.pause()
                    val at = want.coerceAtMost(len); if (abs(at - shown) > 30) { p.seekTo(at, MediaPlayer.SEEK_CLOSEST); shown = at }
                }
            }
            delay(if (u.player.playing) 250 else 90)
        }
    }
    Box(Modifier.fillMaxWidth().height(104.dp).clip(shape).background(M.Ink), contentAlignment = Alignment.Center) {
        AndroidView({ c ->
            TextureView(c).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) {
                        val m = MediaPlayer()
                        try {
                            m.setDataSource(file.path); val surface=Surface(s); try { m.setSurface(surface) } finally {surface.release()}; m.setVolume(0f, 0f)
                            m.setOnVideoSizeChangedListener { _, a, b -> if (a > 0 && b > 0) ratio = a.toFloat() / b }
                            m.setOnPreparedListener { failed=false; ready=true; Diag.note("Video","Preview player ready") }; m.setOnErrorListener { _, a, b -> Diag.note("Video", "The picture stopped ($a, $b)"); ready = false; failed=true;true }
                            m.prepareAsync(); mp = m
                        } catch (e: Exception) { m.release();failed=true; Diag.problem("Showing the video", e) }
                    }
                    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}
                    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { ready = false; mp?.release(); mp = null; return true }
                    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
                }
            }
        }, Modifier.fillMaxHeight().aspectRatio(ratio, matchHeightConstraintsFirst = true))
        if(failed) Text("Preview unavailable. Try an H.264 MP4.",color=Color.White,fontSize=14.sp)
        else if(!ready)Text("Opening picture…",color=Color.White,fontSize=14.sp)
        Text("Video", Modifier.align(Alignment.TopStart).padding(10.dp).background(M.Ink, RoundedCornerShape(10.dp)).padding(10.dp, 4.dp), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PageTop(title: String, back: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Knob("Back to mixer", back, Modifier.width(48.dp), Ic.Back); Text(title, color = M.Ink, fontSize = 24.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun SwitchRow(title: String, note: String, on: Boolean, set: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f)) { Label(title, 17); Small(note) }
    Switch(on, set, Modifier.semantics { contentDescription = title }, colors = SwitchDefaults.colors(checkedTrackColor = M.Green))
}

@Composable
private fun Working(u: MixUi) {
    u.busy?.let { Card3D { Label("$it...", 16); Bar(u.progress, M.Pink); Knob("Stop", { u.stopWork() }, Modifier.width(90.dp), text = "Stop") } }
    if (u.busy == null) u.problem?.let { Card3D { Label(it, 15, M.Red) } }
}

@Composable
private fun SongsPage(u: MixUi, pad: PaddingValues, back: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val songs by Library.songs.collectAsStateWithLifecycle(); val job by SplitService.job.collectAsStateWithLifecycle(); val splitError by SplitService.error.collectAsStateWithLifecycle()
    // Songs picked here join the mix by themselves once they are split.
    var waiting by rememberSaveable { mutableStateOf(listOf<String>()) }
    var toSplit by rememberSaveable { mutableStateOf(listOf<String>()) }
    var smart by remember { mutableStateOf(Extras.smartBlend(ctx)) }
    var hear by remember { mutableStateOf<Pair<Int, Player>?>(null) }
    fun quiet() { hear?.second?.close(); hear = null }
    DisposableEffect(Unit) { onDispose { quiet() } }
    LifecycleStartEffect(Unit) { onStopOrDispose { quiet() } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Library.add(uri) } }
            r.onSuccess { waiting = waiting + it.id; toSplit = toSplit + it.id }
            r.onFailure { Diag.problem("Adding a song", it); toast(ctx, it.message ?: "That file could not be added") }
        }
    }
    val video = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) { u.setVideo(it); back() } }
    val next = toSplit.firstOrNull(); val split = rememberSplitStarter(next ?: "")
    LaunchedEffect(next, job == null) { if (next != null && job == null) { split(0); toSplit = toSplit.drop(1) } }
    LaunchedEffect(songs, u.busy) {
        val s = songs.firstOrNull { it.id in waiting && it.isSplit && !it.isPartial }
        if (s != null && u.busy == null) { waiting = waiting - s.id; u.add(s) }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad.tight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { PageTop("Add a track", back) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Knob("Add song", { pick.launch(arrayOf("audio/*", "video/*")) }, Modifier.weight(1f), Ic.Note, "Add song", M.Pink, 84.dp, 17, stacked = true)
                Knob("Add video", { video.launch(arrayOf("video/*")) }, Modifier.weight(1f), Ic.Play, if (u.mix.video == null) "Add video" else "Change video", M.Blue, 84.dp, 17, stacked = true)
            }
        }
        if (Extras.hum(ctx)) item { HumCard(u) }
        item { Working(u) }
        splitError?.let { item { Card3D { Label(it, 15, M.Red); Knob("OK", { SplitService.clearError() }, Modifier.width(80.dp), text = "OK") } } }
        item {
            Card3D {
                SwitchRow("Smart Blend", if (smart) "On. The app matches, lines up and arranges your songs by itself." else "Off. Songs stack as they are, and you blend them by hand.", smart) { smart = it; Extras.setSmartBlend(ctx, it) }
                if (smart && u.mix.tracks.size > 1) {
                    Small("Pick how they blend. Undo in the mixer puts it back.")
                    MixUi.How.entries.forEach { h -> Knob(h.title, { if (u.busy == null) { quiet(); u.blend(h) } }, Modifier.fillMaxWidth().padding(bottom = 3.dp), text = h.title, active = if (h == MixUi.How.AUTO) M.Green else null, height = 52.dp) }
                } else if (smart) Small("Add a second song to blend.")
            }
        }
        item { Heading("In this mix") }
        item {
            Sunk {
                if (u.mix.tracks.isEmpty()) Small("Nothing yet.")
                u.mix.tracks.forEachIndexed { i, t ->
                    Card3D {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val on = hear?.first == t.id
                            Knob(if (on) "Stop ${t.title}" else "Play ${t.title}", { if (on) quiet() else { quiet(); u.player.pause(); runCatching { hear = t.id to Player(ctx, Stem.entries.map { File(MixStore.stems(t), it.fileName) }).apply { play() } } } }, Modifier.width(48.dp), if (on) Ic.Pause else Ic.Play, active = M.Songs[i % M.Songs.size].darker(0.6f))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("${i + 1}. ${t.title}", color = M.Ink, fontSize = 17.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { PART_ORDER.forEach { s -> Box(Modifier.weight(1f).height(9.dp).clip(RoundedCornerShape(5.dp)).background(if (t.on[s.ordinal]) M.part(s) else M.Off)) } }
                            }
                            Knob("Remove ${t.title}", { quiet(); u.remove(t.id) }, Modifier.width(84.dp), text = "Remove", size = 14)
                        }
                    }
                }
            }
        }
        job?.let { j ->
            item { Heading("Splitting now") }
            item { Card3D { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Label(Library.song(j.songId)?.title ?: "Song", 17); Label("${(j.progress * 100).toInt()}%", 17) }; Bar(j.progress, M.Pink); Small("Each song only needs splitting once. You can leave the app while it works.") } }
        }
        val rest = songs.filter { s -> job?.songId != s.id }
        if (rest.isNotEmpty()) item { Heading("From My Songs") }
        items(rest, key = { it.id }) { s: Song ->
            Card3D {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(s.title, color = M.Ink, fontSize = 16.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Small(clock(s.durationMs) + when { s.isPartial -> "  •  first ${spoken(s.splitMs)} split"; s.isSplit -> "  •  split into 6"; s.id in waiting -> "  •  waiting to split"; else -> "  •  not split yet" })
                    }
                    if (s.isSplit) Knob("Add ${s.title} to mix", { if (u.busy == null) u.add(s) }, Modifier.width(76.dp), text = "Add", active = M.Green)
                    else Knob("Split ${s.title}", { waiting = waiting - s.id + s.id; toSplit = toSplit - s.id + s.id }, Modifier.width(76.dp), text = "Split", active = M.Pink)
                }
            }
        }
    }
}

/** Records up to a minute, then turns it into notes. The recording itself isn't kept. */
@Composable
private fun HumCard(u: MixUi) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(false) }; var secs by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) { onDispose { on = false } }
    LifecycleStartEffect(Unit) { onStopOrDispose { on = false } }
    fun record() {
        on = true; secs = 0; u.player.pause()
        scope.launch {
            val x = withContext(Dispatchers.IO) { runCatching {
                val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE)
                @Suppress("MissingPermission") val r = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
                try {
                    if (r.state != AudioRecord.STATE_INITIALIZED) throw java.io.IOException("The microphone is busy")
                    val all = ShortArray(RATE * 60); var n = 0; r.startRecording()
                    while (on && n < all.size) { val k = r.read(all, n, minOf(2048, all.size - n)); if (k <= 0) break; n += k; secs = n / RATE }
                    all.copyOf(n)
                } finally { runCatching { r.stop() }; r.release() }
            } }
            on = false
            x.onSuccess { u.hummed(it) }.onFailure { Diag.problem("Recording your hum", it); u.problem = it.message ?: "The microphone didn't work" }
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) record() else toast(ctx, "Humming needs the microphone") }
    Card3D {
        Label("Hum a melody", 17); Small("Hum your own tune and it becomes a keyboard track in the mix. Up to a minute.")
        Knob(if (on) "Stop humming" else "Start humming", {
            if (on) on = false else if (u.busy == null) { if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record() else ask.launch(Manifest.permission.RECORD_AUDIO) }
        }, Modifier.fillMaxWidth(), text = if (on) "Stop  •  $secs s" else "Start humming", active = if (on) M.Red else M.Blue, height = 52.dp)
    }
}

@Composable
private fun AdjustPage(u: MixUi, pad: PaddingValues, back: () -> Unit) {
    val t = u.sel?.let { u.mix.track(it) } ?: return LaunchedEffect(Unit) { back() }
    val n = u.number(t.id)
    // Taps show at once; the sound follows after the song is worked out again.
    var speed by remember(t.id, t.speed) { mutableStateOf(t.speed) }; var key by remember(t.id, t.key) { mutableIntStateOf(t.key) }
    fun sign(v: String, neg: Boolean, zero: Boolean) = if (zero) "0" else if (neg) "−$v" else "+$v"
    fun set(s: Double, k: Int) { speed = s.coerceIn(-20.0, 20.0); key = k.coerceIn(-12, 12); u.retime(t.id, speed, key, false) }
    @Composable fun slide(label: String, v: Int, max: Int, text: String, color: Color, extra: (@Composable () -> Unit)? = null, put: (MixTrack, Int) -> MixTrack) =
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            var sliding by remember { mutableStateOf(false) }
            Box(Modifier.width(66.dp)) { Label(label) }
            Slider(v.toFloat(), { x -> if (!sliding) { sliding = true; u.begin() }; u.live { m -> m.track(t.id)?.let { m.with(put(it, x.roundToInt())) } ?: m } }, Modifier.weight(1f).height(42.dp).semantics { contentDescription = "$label amount" },
                valueRange = 0f..max.toFloat(), onValueChangeFinished = { sliding = false; u.done() }, colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color, inactiveTrackColor = M.Tray))
            Box(Modifier.width(44.dp)) { Label(text) }
            extra?.invoke()
        }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad.tight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { PageTop("Adjust Song $n", back) }
        item { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Knob("Play or pause", { if (u.player.playing) u.player.pause() else u.player.play() }, Modifier.width(66.dp), if (u.playing) Ic.Pause else Ic.Play, active = M.Pink); Box(Modifier.weight(1f)) { Small(t.title) } } }
        item { Working(u) }
        item {
            Card3D {
                Heading("How loud each part is")
                PART_ORDER.forEach { s ->
                    val k = s.ordinal; val alone = t.on.withIndex().all { (i, v) -> v == (i == k) }
                    slide(s.short, if (t.on[k]) t.vol[k] else 0, 100, if (t.on[k]) "${t.vol[k]}" else "Off", M.part(s), extra = { Knob("Only ${s.short}", { u.only(t.id, k) }, Modifier.width(56.dp), text = "Only", active = if (alone) M.part(s) else null, height = 38.dp, size = 13) }) { m, v ->
                        m.copy(vol = m.vol.mapIndexed { i, o -> if (i == k) v else o }, on = m.on.mapIndexed { i, o -> if (i == k) v > 0 else o })
                    }
                }
            }
        }
        item {
            Card3D {
                Heading("Speed and key")
                if (n > 1) Knob("Match to Song 1", { if (u.busy == null) u.match(t.id) }, Modifier.fillMaxWidth(), text = if (t.matched) "Matched to Song 1" else "Match to Song 1", active = M.Green.takeIf { t.matched }, height = 50.dp, size = 16)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    @Composable fun step(name: String, value: String, less: String, more: String, f: (Int) -> Unit) = Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Label(name)
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(M.Tray).padding(5.dp, 5.dp, 5.dp, 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Knob(less, { f(-1) }, Modifier.width(44.dp), text = "−", height = 44.dp, size = 22); Label(value, 16); Knob(more, { f(1) }, Modifier.width(44.dp), text = "+", height = 44.dp, size = 22)
                        }
                    }
                    step("Speed", sign("%.1f".format(abs(speed)).removeSuffix(".0") + "%", speed < 0, speed == 0.0), "Slower", "Faster") { set(speed + it, key) }
                    step("Key", sign("${abs(key)}", key < 0, key == 0), "Lower key", "Higher key") { set(speed, key + it) }
                }
            }
        }
        item {
            Card3D {
                Heading("Fades")
                slide("Fade in", t.fadeIn, 50, "%.1f s".format(t.fadeIn / 10f), M.Pink) { m, v -> m.copy(fadeIn = v) }
                slide("Fade out", t.fadeOut, 50, "%.1f s".format(t.fadeOut / 10f), M.Pink) { m, v -> m.copy(fadeOut = v) }
            }
        }
    }
}

@Composable
private fun ExportPage(u: MixUi, pad: PaddingValues, songs: () -> Unit, back: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(u.mix.name) }
    var kind by rememberSaveable { mutableStateOf(if (u.mix.video != null) MixExport.Kind.VIDEO else MixExport.Kind.M4A) }
    var saved by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad.tight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageTop("Export", back) }
        item { Heading("Name"); OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth().padding(top = 8.dp).semantics { contentDescription = "Name" }, singleLine = true, shape = RoundedCornerShape(16.dp)) }
        item { Heading("Save as") }
        item {
            Sunk {
                MixExport.Kind.entries.forEach { k ->
                    val on = k == kind
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (on) M.Blue else Color(0xFFF3F6FD)).tap { kind = k; saved = null }.semantics { role = Role.RadioButton; stateDescription = if (on) "Chosen" else "Not chosen"; onClick { kind = k; true } }.padding(18.dp, 14.dp)) {
                        Text(k.title, color = if (on) Color.White else M.Ink, fontSize = 18.sp, fontWeight = FontWeight.Black)
                        Text(if (k == MixExport.Kind.VIDEO && u.mix.video == null) "Add a video on the Songs page first" else k.note, color = if (on) Color.White else M.Soft, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        item { Working(u); saved?.let { Card3D { Label(it, 16, M.Green) } } }
        item {
            val need = kind == MixExport.Kind.VIDEO && u.mix.video == null
            Knob(kind.action, { if (need) songs() else if (u.busy == null) { saved = null; u.player.pause(); u.export(kind, name) { saved = it } } }, Modifier.fillMaxWidth(), text = if (need) "Add a video" else kind.action, active = M.Pink, height = 64.dp, size = 20)
        }
        item { Small("Keep the app open until it says saved.") }
    }
}



