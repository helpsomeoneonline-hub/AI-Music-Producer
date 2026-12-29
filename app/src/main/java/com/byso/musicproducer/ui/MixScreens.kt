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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.layout.onSizeChanged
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
import androidx.compose.ui.unit.IntOffset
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
internal object M {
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

internal object Ic {
    val Note = icon("M9 18V5l11-2v13M3 18a3 3 0 1 0 6 0a3 3 0 1 0 -6 0M14 16a3 3 0 1 0 6 0a3 3 0 1 0 -6 0")
    val Redo = icon("M15 14l5-5l-5-5M20 9H9a5 5 0 0 0 0 10h3")
    val Menu = icon("M4 7h16M4 12h16M4 17h16")
    val Add = icon("M12 4v16M4 12h16")
    val Sound = icon("M5 4v6M5 14v6M12 4v9M12 17v3M19 4v3M19 11v9M2 12h6M9 15h6M16 9h6")
    val Blend = icon("M3 6c9 0 9 12 18 12M3 18c9 0 9 -12 18 -12")
    val Idea = icon("M9 18h6M10 21h4M8.5 15a6 6 0 1 1 7 0z")
    val Heart = icon("M12 21C5 15 2 12 2 8a5 5 0 0 1 10 -2a5 5 0 0 1 10 2c0 4 -3 7 -10 13z", true)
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
internal fun Knob(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, text: String? = null, active: Color? = null, height: Dp = 48.dp, size: Int = 15, stacked: Boolean = false, state: String? = null) {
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
internal fun Modifier.tap(f: () -> Unit): Modifier { val g by rememberUpdatedState(f); return pointerInput(Unit) { detectTapGestures { g() } } }

@Composable
internal fun Sunk(modifier: Modifier = Modifier, content: @Composable () -> Unit) = Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Brush.verticalGradient(0f to M.TrayTop, 0.1f to M.Tray, 1f to M.Tray)).padding(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) { content() }

@Composable internal fun Label(t: String, size: Int = 15, color: Color = M.Ink) = Text(t, color = color, fontSize = size.sp, fontWeight = FontWeight.ExtraBold)
@Composable internal fun Heading(t: String) = Label(t, 18)
@Composable internal fun MixNote(t: String) = Text(t, color = M.Soft, fontSize = 14.sp, fontWeight = FontWeight.Bold)

internal fun fine(f: Long): String { val t = f * 10 / RATE; return "%d:%02d.%d".format(t / 600, t / 10 % 60, t % 10) }

/** One screen for the whole mix. The full beat maker is the only other page. */
@Composable
fun MixRoot(pad: PaddingValues, clipId: String?, consumed: () -> Unit, leave: (Int, Int) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<MixUi?>(null) }
    var beats by rememberSaveable { mutableStateOf(clipId != null) }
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
    if (beats) BackHandler { beats = false }
    Box(Modifier.fillMaxSize().background(M.Bg)) {
        when {
            u == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { MixNote("Opening your mix...") }
            beats -> Column(Modifier.fillMaxSize().padding(pad)) {
                PageTop("Beat maker") { beats = false }
                Studio(PaddingValues(0.dp), clipId, consumed, u) { beats = false }
            }
            else -> StudioPage(u, pad, { u.player.pause(); beats = true }, leave)
        }
    }
}

internal fun PaddingValues.tight() = PaddingValues(start = 14.dp, end = 14.dp, top = calculateTopPadding() + 8.dp, bottom = calculateBottomPadding() + 12.dp)

/** One finger edits, two fingers zoom. On a track, sliding up or down scrolls the list and a tap calls [onTap]. */
private fun Modifier.fingers(u: MixUi, track: Int?, onTap: () -> Unit = {}) = pointerInput(u, track) {
    val edge = 34.dp.toPx(); val reach = 9.dp.toPx(); val slop = 3.dp.toPx(); val start = 6.dp.toPx()
    awaitEachGesture {
        val first = awaitFirstDown()
        val w = size.width.toFloat().coerceAtLeast(1f)
        var began = track == null; var tapped = false; var scrolls = false
        if (began) { first.consume(); u.down(null, first.position.x / w, edge / w) }
        var pinch = false; var gap = 1f; var zoom = 1f; var spot = 0f
        while (true) {
            val e = awaitPointerEvent(); val on = e.changes.filter { it.pressed }
            if (on.isEmpty()) {
                if (!began && !pinch) { u.down(track, first.position.x / w, edge / w); tapped = true }
                e.changes.forEach { it.consume() }; break
            }
            if (on.size >= 2) {
                val a = on[0].position.x; val b = on[1].position.x; val mid = (a + b) / 2 / w
                if (!pinch) { pinch = true; if (began) u.cancel(); gap = abs(a - b).coerceAtLeast(20f); zoom = u.zoom; spot = u.left + mid * u.span }
                else { val z = (zoom * abs(a - b).coerceAtLeast(20f) / gap).coerceIn(1f, u.maxZoom); u.look(z, (spot - mid * (u.total / z)).toLong()); u.msg = "Zoom ${(u.zoom * 10).roundToInt() / 10f}×" }
            } else if (!pinch) on.firstOrNull { it.id == first.id }?.let {
                if (!began) {
                    val dx = abs(it.position.x - first.position.x); val dy = abs(it.position.y - first.position.y)
                    if (it.isConsumed || (dy > viewConfiguration.touchSlop && dy > dx)) scrolls = true
                    else if (dx >= start && dx >= dy) { began = true; u.down(track, first.position.x / w, edge / w) }
                }
                if (began) u.drag(it.position.x / w, reach / w, slop / w)
            }
            if (scrolls) break
            if (began || pinch) e.changes.forEach { it.consume() }
        }
        if (!pinch && !scrolls) u.up()
        if (tapped) onTap()
    }
}

@Composable
internal fun Ruler(u: MixUi) = Canvas(Modifier.fillMaxWidth().padding(horizontal = 6.dp).height(36.dp).systemGestureExclusion().clipToBounds().semantics { contentDescription = "Timeline" }.fingers(u, null)) {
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

/** One song. The chosen one is taller and shows its name with Remove; its other controls are in the tray. */
@Composable
internal fun Track(u: MixUi, t: MixTrack, i: Int, joins: List<com.byso.musicproducer.mix.Crossing>, blending: Int?, onTap: () -> Unit, onJoin: (com.byso.musicproducer.mix.Crossing) -> Unit) {
    val tapped by rememberUpdatedState(onTap)
    var wide by remember { mutableIntStateOf(0) }
    val on = u.sel == t.id; val color = M.Songs[i % M.Songs.size]
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(M.Tray).border(3.dp, if (on) M.Blue else Color.Transparent, RoundedCornerShape(18.dp)).padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (on) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                modifier = Modifier.height(44.dp).semantics { contentDescription = "Remove track ${i + 1} from mix" },
                contentPadding = PaddingValues(horizontal = 12.dp),
                shape = RoundedCornerShape(14.dp),
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                    containerColor = Color(0xFFFFE4EB), contentColor = Color(0xFFA01439))
            ) { Text("Remove", fontWeight = FontWeight.Bold, fontSize = 14.sp) }
        }
        Box(Modifier.fillMaxWidth().height(if (on) 64.dp else 48.dp).onSizeChanged { wide = it.width }.clip(RoundedCornerShape(12.dp)).background(M.Lane)) {
            val p = u.peaks[t.id]
            // The loudest moment of the whole song sets the scale.
            val top = remember(p) { p?.let { r -> var m = 1; for (k in r[0].indices) { var s = 0; for (q in r) s += q[k].toInt() and 255; if (s > m) m = s }; m } ?: 1 }
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Song ${i + 1}, ${t.title}"; onClick { u.sel = t.id; tapped(); true } }.fingers(u, t.id) { tapped() }) {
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
            if (wide > 0) {
                val head = u.mix.clips.filter { it.track == t.id }.minByOrNull { it.x }
                if (!on && head != null) {
                    val x = ((head.x - u.left).toFloat() / u.span * wide).coerceAtLeast(0f)
                    if (x < wide * 0.8f) Text(t.title, Modifier.offset { IntOffset((x + 15.dp.toPx()).roundToInt(), 3.dp.roundToPx()) }.widthIn(max = 170.dp).background(color, RoundedCornerShape(bottomEnd = 8.dp)).padding(horizontal = 4.dp), color = M.Ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                for (j in joins) {
                    val x = (j.b.x - u.left).toFloat() / u.span * wide
                    if (x >= 0 && x <= wide) Box(
                        // Beside the song's start when there is room, so its trim end stays free.
                        Modifier.offset {
                            val s = 66.dp.toPx(); val e = (j.b.end - u.left).toFloat() / u.span * wide
                            IntOffset((if (x >= s) x - s else if (e + s <= wide) e + 4.dp.toPx() else (x + 28.dp.toPx()).coerceAtMost(wide - s)).roundToInt(), 0)
                        }
                            .align(Alignment.CenterStart).size(62.dp, 44.dp)
                            .clip(RoundedCornerShape(14.dp)).background(if (blending == j.b.id) M.Green else M.Ink)
                            .semantics { contentDescription = "Blend into ${t.title}"; role = Role.Button; onClick { onJoin(j); true } }.tap { onJoin(j) },
                        contentAlignment = Alignment.Center,
                    ) { Text("Blend", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Black) }
                }
            }
        }
    }
}

/** The picture follows the mix. Its own sound stays off. */
@Composable
internal fun VideoPane(u: MixUi, tall: Boolean, onSize: () -> Unit, onAdd: () -> Unit) {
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
    Box(Modifier.fillMaxWidth().height(if (tall) 104.dp else 48.dp).clip(shape).background(M.Ink), contentAlignment = Alignment.Center) {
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
        Box(Modifier.align(Alignment.TopEnd).height(48.dp).tap(onSize).semantics { contentDescription = if (tall) "Shrink the video" else "Make the video bigger"; role = Role.Button; onClick { onSize(); true } }.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            Text(if (tall) "Shrink" else "Bigger", Modifier.background(Color(0xFF33426E), RoundedCornerShape(11.dp)).padding(11.dp, 5.dp), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PageTop(title: String, back: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Knob("Back to my mix", back, Modifier.width(48.dp), Ic.Back); Text(title, color = M.Ink, fontSize = 24.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun SwitchRow(title: String, note: String, on: Boolean, set: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f)) { Label(title, 17); MixNote(note) }
    Switch(on, set, Modifier.semantics { contentDescription = title }, colors = SwitchDefaults.colors(checkedTrackColor = M.Green))
}

@Composable
internal fun Working(u: MixUi) {
    u.busy?.let { Card3D { Label("$it...", 16); Bar(u.progress, M.Pink); Knob("Stop", { u.stopWork() }, Modifier.width(90.dp), text = "Stop") } }
    if (u.busy == null) u.problem?.let { Card3D { Label(it, 15, M.Red) } }
}

/** Records up to a minute, then turns it into notes. The recording itself isn't kept. */
@Composable
internal fun HumTray(u: MixUi) {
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MixNote("Hum your own tune, up to a minute. It becomes a keyboard track.")
        Knob(if (on) "Stop humming" else "Start humming", {
            if (on) on = false else if (u.busy == null) { if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record() else ask.launch(Manifest.permission.RECORD_AUDIO) }
        }, Modifier.fillMaxWidth(), text = if (on) "Stop  •  $secs s" else "Start humming", active = if (on) M.Red else M.Blue, height = 52.dp)
    }
}
