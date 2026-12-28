package com.byso.musicproducer.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.byso.musicproducer.audio.Player
import com.byso.musicproducer.data.Clip
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.data.Song
import com.byso.musicproducer.split.ModelStore
import com.byso.musicproducer.split.SplitService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { AppTheme { Root() } }
    }
}

@Composable
private fun Root() {
    var beatClip by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(1) }
    var library by rememberSaveable { mutableIntStateOf(0) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var diag by rememberSaveable { mutableStateOf(false) }
    val songs by Library.songs.collectAsStateWithLifecycle()
    val job by SplitService.job.collectAsStateWithLifecycle()
    val song = songs.firstOrNull { it.id == open }
    if (song != null) BackHandler { open = null } else if (tab != 1) BackHandler { if (library == 2) library = 0 else tab = 1 }

    Scaffold(
        containerColor = C.Bg, contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (song == null) NavigationBar(containerColor = C.White) {
                listOf("Library" to Icons.Filled.PlayArrow, "Studio" to Icons.Filled.Create, "My Taste" to Icons.Filled.Star).forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i; diag = false }, icon = { Icon(icon, null) }, label = { Text(if (label == "Inspiration") "Clips" else label, fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = C.White, indicatorColor = C.Coral, selectedTextColor = C.Coral,
                            unselectedIconColor = C.Muted, unselectedTextColor = C.Muted,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().background(C.Bg), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 840.dp).fillMaxSize()) {
                when {
                    song != null -> MixerScreen(song, job, pad, onBack = { open = null })
                    tab == 1 -> MixRoot(pad, beatClip) { beatClip = null }
                    tab == 2 -> TasteScreen(pad)
                    else -> Column(Modifier.fillMaxSize().padding(pad)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            listOf("Songs","Clips","Settings").forEachIndexed { i, title ->
                                TextButton(onClick = { library = i; diag = false }) {
                                    Text(title, color = if (library == i) C.Coral else C.Ink, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        val inner = PaddingValues(0.dp)
                        when {
                            library == 0 -> SongsScreen(songs, inner) { open = it }
                            library == 1 -> InspirationScreen(inner) { beatClip = it; tab = 1 }
                            diag -> { BackHandler { diag = false }; DiagScreen(inner) { diag = false } }
                            else -> SettingsScreen(inner) { diag = true }
                        }
                    }
                }
            }
            // Keeps scrolled text from running under the clock and battery icons.
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(C.Bg))
        }
    }
}

fun PaddingValues.plusEdges() = PaddingValues(
    start = 18.dp, end = 18.dp, top = calculateTopPadding() + 16.dp, bottom = calculateBottomPadding() + 20.dp,
)

@Composable
private fun SongsScreen(songs: List<Song>, pad: PaddingValues, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var adding by remember { mutableIntStateOf(0) }
    val job by SplitService.job.collectAsStateWithLifecycle()
    var del by remember { mutableStateOf<Song?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        adding += uris.size
        scope.launch {
            for (u in uris) {
                val err = withContext(Dispatchers.IO) { runCatching { Library.add(u) }.exceptionOrNull() }
                if (err != null) { com.byso.musicproducer.diag.Diag.problem("Adding a song", err); toast(ctx, (err.message ?: "That file could not be added") + ". See Diagnostics in Settings.") }
                adding--
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad.plusEdges(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Title("My Songs", "Add songs you like, then split them into instruments") }
        item {
            Btn3D(if (adding > 0) "Adding $adding..." else "+  Add songs", { pick.launch(arrayOf("audio/*", "video/*")) },
                Modifier.fillMaxWidth(), height = 58.dp, enabled = adding == 0, fontSize = 18)
        }
        if (songs.isEmpty()) item {
            Tray { Text("Nothing here yet. Pick music or video files saved on your phone.", color = C.Ink, fontSize = 15.sp) }
        }
        items(songs, key = { it.id }) { s ->
            Card3D {
                Column {
                    Text(s.title, color = C.Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val state = when {
                        job?.songId == s.id -> "Splitting now"
                        s.isPartial -> "First ${spoken(s.splitMs)} split"
                        s.isSplit -> "Split into 6"
                        else -> "Not split yet"
                    }
                    Text(listOf(s.artist, clock(s.durationMs), state).filter { it.isNotBlank() }.joinToString("  •  "), color = C.Muted, fontSize = 14.sp)
                }
                RateRow(s)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Btn3D("Open", { onOpen(s.id) }, Modifier.weight(1f), color = C.Blue)
                    Btn3D("Delete", { del = s }, color = C.Muted, enabled = job?.songId != s.id)
                }
            }
        }
    }
    del?.let { s ->
        AlertDialog(
            onDismissRequest = { del = null }, title = { Text("Delete this song?") },
            text = { Text("\"${s.title}\" and its split instruments will be removed from this app. Your original file and your saved Inspiration parts stay.") },
            confirmButton = { TextButton({ del = null; scope.launch(Dispatchers.IO) { Library.remove(s.id) } }) { Text("Delete") } },
            dismissButton = { TextButton({ del = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun InspirationScreen(pad: PaddingValues, makeBeat: (String) -> Unit) {
    val clips by Library.clips.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var now by remember { mutableStateOf<Pair<String, Player>?>(null) }
    var del by remember { mutableStateOf<Clip?>(null) }
    fun stop() { now?.second?.close(); now = null }
    DisposableEffect(Unit) { onDispose { stop() } }
    LifecycleStartEffect(Unit) { onStopOrDispose { stop() } }
    LaunchedEffect(now) { val p = now?.second ?: return@LaunchedEffect; delay(300); while (p.playing) delay(100); stop() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad.plusEdges(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Title("Clips", "Play a clip or build a beat with it") }
        if (clips.isEmpty()) item {
            Tray { Text("Nothing saved yet. Open a split song and tap Save next to an instrument you love.", color = C.Ink, fontSize = 15.sp) }
        }
        items(clips, key = { it.id }) { c ->
            Card3D {
                Column {
                    Text(c.stem.label, color = c.stem.color, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                    Text("${c.songTitle}  •  ${clock(c.startMs)} to ${clock(c.startMs + c.lengthMs)}", color = C.Muted, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val on = now?.first == c.id
                    Btn3D(if (on) "Stop" else "Play", {
                        if (on) stop() else { stop(); now = c.id to Player(ctx, listOf(Library.clipFile(c.id))).apply { play() } }
                    }, Modifier.weight(1f), color = c.stem.color)
                    Btn3D("To Music folder", {
                        scope.launch {
                            val e = withContext(Dispatchers.IO) { runCatching { Library.exportToMusic(Library.clipFile(c.id), "${c.songTitle} ${c.stem.label} ${c.startMs / 1000}s") }.exceptionOrNull() }
                            toast(ctx, e?.message ?: "Saved in Music / AI Music Producer")
                        }
                    }, color = C.Blue, fontSize = 14)
                    Btn3D("Delete", { del = c }, color = C.Muted, fontSize = 14)
                }
                Row {
                    Btn3D("Make a beat", { stop(); makeBeat(c.id) }, Modifier.fillMaxWidth(), color = C.Coral)
                }
            }
        }
    }
    del?.let { c ->
        AlertDialog(
            onDismissRequest = { del = null }, title = { Text("Delete this part?") },
            text = { Text("Saved beats and layers using this clip will lose its sound. Export them first if you need a copy.") },
            confirmButton = { TextButton({ if (now?.first == c.id) stop(); Library.removeClip(c.id); del = null }) { Text("Delete") } },
            dismissButton = { TextButton({ del = null }) { Text("Keep") } },
        )
    }
}

/** Starts a split, asking for notifications first so progress can be shown. */
@Composable
fun rememberSplitStarter(songId: String): (Int) -> Unit {
    val ctx = LocalContext.current
    var secs by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { SplitService.start(ctx, songId, secs) }
    fun go() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        else SplitService.start(ctx, songId, secs)
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, title = { Text("Download the AI model?") },
        text = { Text("Splitting needs a one-time 57 MB download. After that it works offline. Use Wi-Fi if you can.") },
        confirmButton = { TextButton({ confirm = false; go() }) { Text("Download") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Not now") } },
    )
    return { s -> secs = s; if (ModelStore.ready(ctx)) go() else confirm = true }
}


