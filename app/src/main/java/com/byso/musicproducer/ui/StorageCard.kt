package com.byso.musicproducer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.data.Song
import com.byso.musicproducer.mix.MixStore
import com.byso.musicproducer.split.SplitService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Sizes(val total: Long, val free: Long, val mixer: Long, val songs: List<Triple<Song, Long, Long>>)

private fun size(b: Long) = if (b >= 1_000_000_000) "%.1f GB".format(b / 1e9) else "${(b + 500_000) / 1_000_000} MB"

/** What the app keeps on the phone, biggest first, with a way to clear it. */
@Composable
fun StorageCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val songs by Library.songs.collectAsStateWithLifecycle()
    val job by SplitService.job.collectAsStateWithLifecycle()
    var s by remember { mutableStateOf<Sizes?>(null) }
    /** Song, and whether the whole song goes or only its split parts. */
    var ask by remember { mutableStateOf<Pair<Song, Boolean>?>(null) }
    LaunchedEffect(songs) {
        s = withContext(Dispatchers.IO) {
            fun all(f: java.io.File) = f.walk().filter { it.isFile }.sumOf { it.length() }
            val each = songs.map { x -> val split = Library.stemBytes(x.id); Triple(x, split, all(Library.dir(x.id)) - split) }.sortedByDescending { it.second + it.third }
            Sizes(all(ctx.filesDir) + all(ctx.cacheDir), ctx.filesDir.usableSpace, MixStore.bytes(ctx), each)
        }
    }
    Card3D {
        Text("Storage", color = C.Ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        val z = s
        if (z == null) Text("Adding it up...", color = C.Muted, fontSize = 14.sp) else {
            Text("This app is using ${size(z.total)}. Your phone has ${size(z.free)} free.", color = C.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            if (z.free < 1_000_000_000) Text("Your phone is nearly full. Delete split parts you've finished with.", color = C.Coral, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("Split parts take the most space, about 60 MB for each minute of a song. You can always split a song again.", color = C.Muted, fontSize = 14.sp)
            if (z.mixer > 1_000_000) Text("Mixer: ${size(z.mixer)}, for its video and songs with a changed speed or key. It clears what it no longer needs when you open it.", color = C.Muted, fontSize = 14.sp)
            for ((x, split, own) in z.songs) Tray {
                Text(x.title, color = C.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${size(split + own)}" + if (split > 0) "  •  split parts ${size(split)}" else "  •  not split", color = C.Muted, fontSize = 14.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val free = job?.songId != x.id
                    if (split > 0) Btn3D("Delete parts", { ask = x to false }, Modifier.weight(1f), color = C.Blue, height = 44.dp, enabled = free, fontSize = 14)
                    Btn3D("Delete song", { ask = x to true }, Modifier.weight(1f), color = C.Muted, height = 44.dp, enabled = free, fontSize = 14)
                }
            }
        }
    }
    ask?.let { (x, whole) ->
        val used = remember(x) { MixStore.uses(ctx, x.id) }
        AlertDialog(
            onDismissRequest = { ask = null }, title = { Text(if (whole) "Delete this song?" else "Delete the split parts?") },
            text = { Text((if (whole) "\"${x.title}\" and its split parts will be removed from this app. Your original file stays." else "The song stays, and you can split it again later.") + if (used) "\n\nIt's in your current mix, so it will be taken out of the mix too." else "") },
            confirmButton = { TextButton({ ask = null; scope.launch(Dispatchers.IO) { if (whole) Library.remove(x.id) else Library.removeStems(x.id) } }) { Text("Delete") } },
            dismissButton = { TextButton({ ask = null }) { Text("Keep") } },
        )
    }
}
