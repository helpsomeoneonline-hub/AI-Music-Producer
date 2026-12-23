package com.byso.musicproducer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.data.Song
import com.byso.musicproducer.taste.Ai
import com.byso.musicproducer.taste.Keys
import com.byso.musicproducer.taste.Taste
import com.byso.musicproducer.taste.Trait
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun cents(d: Double) = "${Math.ceil(d * 100).toInt().coerceAtLeast(1)}¢ US"

@Composable
fun RateRow(song: Song) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    fun set(v: Int) = Library.update(song.id) { it.copy(rating = if (it.rating == v) 0 else v) }
    // The chosen one is raised and coloured; the other sits flat in the tray.
    Btn3D(if (song.rating == 1) "I like it ✓" else "I like it", { set(1) }, Modifier.weight(1f), color = C.Green, height = 46.dp, raised = song.rating == 1)
    Btn3D(if (song.rating == -1) "Not for me ✓" else "Not for me", { set(-1) }, Modifier.weight(1f), color = C.Muted, height = 46.dp, raised = song.rating == -1)
}

@Composable
private fun Body(t: String) = Text(t, color = C.Ink, fontSize = 15.sp, lineHeight = 21.sp)
@Composable
private fun Small(t: String) = Text(t, color = C.Muted, fontSize = 14.sp)
@Composable
private fun Head(t: String) = Text(t, color = C.Ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)

@Composable
private fun CostDialog(ai: Ai, what: String, cost: Pair<Double, Double>, onNo: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onNo, title = { Text("Ask ${ai.label}?") },
    text = { Text("$what\n\nAbout ${cents(cost.first)}, and never more than about ${cents(cost.second)}, charged to your ${ai.company} account.") },
    confirmButton = { TextButton(onYes) { Text("Send") } }, dismissButton = { TextButton(onNo) { Text("Cancel") } },
)

@Composable
fun WhyCard(song: Song, playAt: (Double) -> Unit) {
    val ctx = LocalContext.current
    val busy by Taste.busy.collectAsStateWithLifecycle()
    val error by Taste.error.collectAsStateWithLifecycle()
    val why = Taste.whys.collectAsStateWithLifecycle().value[song.id]
    var ask by remember { mutableStateOf(false) }
    val ai = Keys.chosen(ctx)
    val title = when (song.rating) { 1 -> "Why I like it"; -1 -> "Why it's not for me"; else -> "What stands out" }
    Card3D {
        Head(title)
        RateRow(song)
        val b = busy
        when {
            b?.songId == song.id -> {
                Body(b.step + "...")
                Small("This can take a minute or two. Keep the app open.")
                Btn3D("Stop", { Taste.stop() }, color = C.Muted)
            }
            why == null -> {
                Small(when {
                    !Keys.has(ctx, ai) -> "Add your ${ai.company} key in Settings first."
                    song.rating == 0 -> "Say if you like it first, so the AI explains the right thing."
                    song.hits.isEmpty() -> "Tip: tap THIS PART HITS! while it plays. That tells the AI the most."
                    else -> "Ready. ${song.hits.size} moments marked."
                })
                Btn3D("Tell me why", { ask = true }, Modifier.fillMaxWidth(), height = 56.dp, fontSize = 18, enabled = b == null && Keys.has(ctx, ai))
            }
        }
        error?.let { Text(it, color = C.Coral, fontSize = 15.sp, fontWeight = FontWeight.Bold); Btn3D("OK", { Taste.clearError() }, color = C.Muted, height = 44.dp) }
        if (why != null && b?.songId != song.id) {
            Text(why.headline, color = C.Coral, fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold)
            why.match?.let { Body("Fits your taste: $it%"); Bar(it / 100f, C.Green) }
            if (why.hook.isNotBlank()) Tray {
                Text("What grabs you first" + (why.hookAt?.let { "  •  ${clock((it * 1000).toLong())}" } ?: ""), color = C.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Body(why.hook)
                why.hookAt?.let { t -> Btn3D("Play it", { playAt(t) }, color = C.Green, height = 44.dp) }
            }
            why.reasons.forEachIndexed { i, r ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${i + 1}. ${r.title}", color = C.Blue, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Body(r.text)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        r.atSec?.let { t -> Btn3D("Play ${clock((t * 1000).toLong())}", { playAt(t) }, color = C.Green, height = 42.dp, fontSize = 14) }
                        Btn3D("Right", { Taste.mark(song.id, i, if (r.mark == 1) 0 else 1) }, color = C.Blue, height = 42.dp, fontSize = 14, raised = r.mark == 1)
                        Btn3D("Wrong", { Taste.mark(song.id, i, if (r.mark == -1) 0 else -1) }, color = C.Muted, height = 42.dp, fontSize = 14, raised = r.mark == -1)
                    }
                }
            }
            if (why.recipe.isNotEmpty()) Tray {
                Text("The recipe", color = C.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                why.recipe.forEach { Body("•  $it") }
            }
            Small("${why.ai}  •  ${why.confidence} confidence  •  cost about ${cents(why.cost)}")
            if (why.rating != song.rating) Small("You changed your rating since this was written. Ask again to update it.")
            Btn3D("Ask again", { ask = true }, color = C.Blue, height = 46.dp, enabled = b == null && Keys.has(ctx, ai))
        }
        if (b != null && b.songId != song.id) Small("The AI is busy with something else. Please wait.")
    }
    if (ask) CostDialog(ai, "This sends the song's audio and its measurements to ${ai.company}.", Taste.songCost(ai, song), { ask = false }) { ask = false; Taste.analyze(song.id) }
}

@Composable
fun TasteScreen(pad: PaddingValues) {
    val ctx = LocalContext.current
    val songs by Library.songs.collectAsStateWithLifecycle()
    val busy by Taste.busy.collectAsStateWithLifecycle()
    val error by Taste.error.collectAsStateWithLifecycle()
    val p by Taste.profile.collectAsStateWithLifecycle()
    var ask by remember { mutableStateOf(false) }
    val ai = Keys.chosen(ctx)
    val likes = songs.count { it.rating > 0 }; val nots = songs.count { it.rating < 0 }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad.plusEdges(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Title("My Taste", "What the songs you like have in common") }
        item {
            Card3D {
                Head("$likes liked  •  $nots not for me")
                Small(when {
                    likes < 3 -> "Mark at least 3 songs you like to begin. 10 liked and 10 not makes it much sharper."
                    nots < 3 -> "Add some songs you don't like too. Without them the AI can't tell your taste from what every song does."
                    likes < 10 || nots < 10 -> "Good start. 10 of each makes it much sharper."
                    else -> "Plenty to work with."
                })
                val b = busy
                if (b != null && b.songId == null) {
                    Body(b.step + "..."); Small("Keep the app open.")
                    Btn3D("Stop", { Taste.stop() }, color = C.Muted)
                } else Btn3D(if (p == null) "Find my taste" else "Update my taste", { ask = true }, Modifier.fillMaxWidth(), height = 56.dp, fontSize = 18, enabled = b == null && likes >= 3 && Keys.has(ctx, ai))
                if (!Keys.has(ctx, ai)) Small("Add your ${ai.company} key in Settings first.")
                error?.let { Text(it, color = C.Coral, fontSize = 15.sp, fontWeight = FontWeight.Bold); Btn3D("OK", { Taste.clearError() }, color = C.Muted, height = 44.dp) }
            }
        }
        p?.let { x ->
            item { Card3D { Text(x.headline, color = C.Coral, fontSize = 20.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold) } }
            if (x.instant.isNotBlank()) item { Card3D { Head("Why you like a song instantly"); Body(x.instant) } }
            item { Traits("What you love", x.loves) }
            if (x.avoids.isNotEmpty()) item { Traits("What turns you off", x.avoids) }
            if (x.next.isNotBlank()) item { Card3D { Head("Try this next"); Body(x.next) } }
            item { Small("${x.ai}  •  ${x.confidence} confidence  •  from ${x.liked} liked and ${x.disliked} not  •  cost about ${cents(x.cost)}") }
        }
    }
    if (ask) CostDialog(ai, "The phone measures your ${likes + nots} rated songs, then sends only the numbers and your notes to ${ai.company}. No audio is sent.", Taste.profileCost(ai, likes + nots), { ask = false }) { ask = false; Taste.buildProfile() }
}

@Composable
private fun Traits(title: String, l: List<Trait>) = Card3D {
    Head(title)
    l.forEach { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(it.title, color = C.Blue, fontSize = 16.sp, fontWeight = FontWeight.Bold); Body(it.text) } }
}

@Composable
fun SettingsScreen(pad: PaddingValues) {
    val ctx = LocalContext.current
    var chosen by remember { mutableStateOf(Keys.chosen(ctx)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad.plusEdges(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Title("Settings", "Your AI keys stay on this phone, locked") }
        item {
            Tray {
                Text("Which AI listens to your songs?", color = C.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Ai.entries.forEach { a -> Btn3D(a.label, { Keys.choose(ctx, a); chosen = a }, Modifier.weight(1f), color = C.Coral, raised = chosen == a) }
                }
            }
        }
        item { KeyCard(Ai.ASTRA, "OpenAI key", "Used by Astra 6.3. It starts with sk-") }
        item { KeyCard(Ai.GEMINI, "Gemini key", "Used by Gemini 4 Argon now, and for making songs later. It needs billing turned on.") }
    }
}

@Composable
private fun KeyCard(ai: Ai, title: String, help: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var has by remember { mutableStateOf(Keys.has(ctx, ai)) }
    var text by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    fun test(k: String) {
        testing = true; note = "Checking..."
        scope.launch {
            val e = withContext(Dispatchers.IO) { runCatching { Taste.client.test(ai, k) }.exceptionOrNull() }
            note = when (e) { null -> "The key works."; is java.net.UnknownHostException -> "Saved, but there is no internet to check it."; else -> e.message }
            testing = false
        }
    }
    Card3D {
        Head(title + if (has) "  ✓ saved" else "")
        Small(help)
        OutlinedTextField(
            text, { text = it }, Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(),
            label = { Text(if (has) "Paste a new $title to replace it" else "Paste your $title") }, shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = C.Bg, unfocusedContainerColor = C.Bg, focusedBorderColor = C.Blue, unfocusedBorderColor = C.TrayTop, focusedTextColor = C.Ink, unfocusedTextColor = C.Ink),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn3D("Save", { val k = text.trim(); Keys.save(ctx, ai, k); has = true; text = ""; test(k) }, Modifier.weight(1f), color = C.Green, enabled = text.isNotBlank() && !testing)
            if (has) {
                Btn3D("Test", { Keys.get(ctx, ai)?.let { test(it) } ?: run { note = "This key can't be read any more. Paste it again." } }, color = C.Blue, enabled = !testing)
                Btn3D("Remove", { Keys.remove(ctx, ai); has = false; note = null }, color = C.Muted, enabled = !testing)
            }
        }
        note?.let { Text(it, color = if (it == "The key works.") C.Green else C.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
    }
}
