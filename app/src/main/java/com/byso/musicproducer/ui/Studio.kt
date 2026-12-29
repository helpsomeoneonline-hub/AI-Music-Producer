package com.byso.musicproducer.ui

import com.byso.musicproducer.data.Library
import java.io.File
import android.annotation.SuppressLint
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import com.byso.musicproducer.taste.Keys
import com.byso.musicproducer.taste.Taste
import kotlinx.coroutines.*
import org.json.JSONObject

/** The Beat tray's link to the beat maker. It borrows the generator and never saves over the main beat. */
internal class QuickBeat {
    var ready by mutableStateOf(false)
    var made by mutableStateOf(false)
    var note by mutableStateOf("")
    var run: (String) -> Unit = {}
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun Studio(pad: PaddingValues, clipId: String?, consumed: () -> Unit, mixer: com.byso.musicproducer.mix.MixUi, quick: QuickBeat? = null, back: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("studio", 0) }
    val scope = rememberCoroutineScope()
    val ai = remember { Taste.ai.value }
    val profile = remember { Taste.profiles.value[ai] }
    var request by remember { mutableStateOf<String?>(null) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    fun send(name: String, arg: String) {
        web?.evaluateJavascript(name + "(" + JSONObject.quote(arg) + ")", null)
    }
    val done: (android.net.Uri?) -> Unit = { uri ->
        val data = bytes
        bytes = null
        if (uri != null && data != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { checkNotNull(ctx.contentResolver.openOutputStream(uri)).use { it.write(data) } }.isSuccess
            }
            send("message", if (ok) "Loop exported" else "Export failed. Choose another folder.")
        }
    }
    val wav = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav"), done)
    val midi = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/midi"), done)
    val bridge = remember {
        object {
            private val adding = java.util.concurrent.atomic.AtomicBoolean(false)
            @JavascriptInterface fun timeline(encoded: String, bars: Int, bpm: Int, kind: String) {
                if (encoded.length !in 48..2400000 || bars !in 1..8 || bpm !in 40..240 || !adding.compareAndSet(false,true)) return
                scope.launch {
                    try {
                        val made = withContext(Dispatchers.IO) {
                            val b = java.nio.ByteBuffer.wrap(Base64.decode(encoded, Base64.DEFAULT)).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            val rate = b.getInt(24)
                            require(rate == 22050 || rate == 44100)
                            b.position(44)
                            val mono = b.asShortBuffer()
                            val frames = mono.remaining() * (44100 / rate)
                            require(frames > 0 && frames * bars <= 44100 * 48)
                            val sound = ShortArray(frames * bars * 2) { mono.get((it / 2 % frames) / (44100 / rate)) }
                            val stem = com.byso.musicproducer.split.Stem.entries.firstOrNull { it.name == kind } ?: com.byso.musicproducer.split.Stem.OTHER
                            Library.addMade("Beat · $bpm BPM · " + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()), sound, stem)
                        }
                        mixer.insertBeat(made, bpm)
                        back()
                        if (quick != null) adding.set(false)
                    } catch (e: Exception) { adding.set(false); quick?.note = "Could not add the beat. Check free space and try again."; send("message","Could not add beat. Check free space and try again.") }
                }
            }
            @JavascriptInterface fun say(text: String) { scope.launch { quick?.note = text.take(120) } }
            @JavascriptInterface fun clips(): String = org.json.JSONArray().apply {
                Library.clips.value.forEach { c ->
                    put(JSONObject().put("id", c.id).put("title", c.songTitle)
                        .put("kind", c.stem.name).put("label", c.stem.label).put("start", c.startMs / 1000))
                }
            }.toString()
            // Clip IDs are resolved against the local library. Never open a path supplied by JS.
            @JavascriptInterface fun sample(id: String): String {
                val clip = Library.clips.value.firstOrNull { it.id == id } ?: return ""
                return runCatching {
                    com.byso.musicproducer.audio.WavReader(Library.clipFile(clip.id)).use { reader ->
                        val n = minOf(reader.frames, 6L * com.byso.musicproducer.audio.RATE).toInt()
                        val pcm = ShortArray(n * 2)
                        val frames = reader.read(0L, pcm, n)
                        val mono = java.nio.ByteBuffer.allocate(frames / 2 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until frames / 2) {
                            val j = i * 4
                            mono.putShort(((pcm[j].toInt() + pcm[j+1] + pcm[j+2] + pcm[j+3]) / 4).toShort())
                        }
                        Base64.encodeToString(mono.array(), Base64.NO_WRAP)
                    }
                }.getOrDefault("")
            }
            @JavascriptInterface fun beatData(): String = prefs.getString("beats.v1", "") ?: ""
            @JavascriptInterface fun storeBeats(json: String): Boolean {
                if (quick != null) return true
                if (json.length > 1500000) return false
                prefs.edit().putString("beats.v1", json).apply()
                return true
            }
            @JavascriptInterface fun read(): String = prefs.getString("loop", "") ?: ""
            @JavascriptInterface fun save(json: String) {
                if (quick == null && json.length <= 600000) prefs.edit().putString("loop", json).apply()
            }
            @JavascriptInterface fun guide(): String {
                val facts = Library.songs.value.filter { it.rating > 0 }.take(40).mapNotNull {
                    runCatching { JSONObject(File(Library.dir(it.id), "facts.json").readText()) }.getOrNull()
                }
                fun avg(key: String, fallback: Double): Double {
                    val values = facts.map { it.optDouble(key) }.filter { it.isFinite() }
                    return if (values.isEmpty()) fallback else values.average()
                }
                val words = profile?.loves?.joinToString(" ") { it.title + " " + it.text }.orEmpty()
                return JSONObject().put("count", facts.size).put("bpm", avg("tempo_bpm", 98.0).coerceIn(55.0,180.0))
                    .put("bass", avg("bass_share_percent", 60.0)).put("words", words).toString()
            }
            @JavascriptInterface fun profile(): String = profile?.headline ?: "Build My Taste for personalised patterns, or start without a profile."
            @JavascriptInterface fun composeLoop(json: String) {
                if (json.length < 8192) scope.launch { request = json }
            }
            @JavascriptInterface fun exportLoop(ext: String, encoded: String) {
                if (encoded.length > 2400000 || ext !in listOf("wav","mid")) return
                val data = runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrNull() ?: return
                scope.launch {
                    bytes = data
                    if (ext == "wav") wav.launch("Studio.wav") else midi.launch("Studio.mid")
                }
            }
        }
    }
    AndroidView(modifier = if (quick != null) Modifier.size(1.dp).clipToBounds().alpha(0f) else Modifier.padding(pad).fillMaxSize().clipToBounds(), factory = { context ->
        WebView(context).apply {
            web = this
            // Never paint outside its own space.
            clipToOutline = true; outlineProvider = android.view.ViewOutlineProvider.BOUNDS
            settings.javaScriptEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.blockNetworkLoads = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun onPageFinished(view: WebView, url: String?) {
                    if (quick == null) return
                    // Parts locked or muted in the full beat maker must not hold back a quick beat.
                    view.evaluateJavascript("song.parts.forEach(p=>{p.lock=false;p.mute=false});message=(old=>s=>{old(s);Producer.say(s)})(message)", null)
                    quick.run = { js -> web?.evaluateJavascript(js, null) }
                    quick.ready = true
                }
            }
            addJavascriptInterface(bridge, "Producer")
            val html = context.assets.open("Studio.html").bufferedReader().use { it.readText() }
            val kit = context.assets.open("BeatKit.html").bufferedReader().use { it.readText() }
            val page = html.replace("<!--beat-kit-->", kit.replace("/*incoming*/null", clipId?.let { JSONObject.quote(it) } ?: "null"))
            if (clipId != null) post { consumed() }
            loadDataWithBaseURL("https://studio.invalid/", page, "text/html", "UTF-8", null)
        }
    })
    LifecycleStartEffect(Unit) {
        onStopOrDispose { web?.evaluateJavascript("stopLoop(); window.stopKit?.()", null) }
    }
    DisposableEffect(Unit) {
        onDispose {
            web?.apply { removeJavascriptInterface("Producer"); stopLoading(); destroy() }
            web = null
        }
    }
    request?.let { loop ->
        fun cancel() { request = null; send("answer", "") }
        AlertDialog(onDismissRequest = { cancel() },
            title = { Text("Generate with " + ai.company + "?") },
            text = { Text("This sends your current pattern, instruments, genre, tempo, learned tune preferences and available My Taste summary to " + ai.company + ". API charges may apply. No audio is sent. Choose Free for offline tunes.") },
            dismissButton = { TextButton(onClick = { cancel() }) { Text("Cancel") } },
            confirmButton = { TextButton(onClick = {
                request = null
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            val key = Keys.get(ctx.applicationContext, ai) ?: error("Missing key")
                            val schema = JSONObject("""{"type":"object","properties":{"pattern":{"type":"string"}},"required":["pattern"],"additionalProperties":false}""")
                            val prompt = """
                                Write an original one-bar groove in C minor. Use the requested genre and instruments. Tracks 0..5 are kick, snare, percussion, bass, accompaniment and lead.
                                Input parts are MIDI notes with 0 for rests. Density is desired hits per bar.
                                Return ONLY requested ids in order as rows separated by | in the pattern string.
                                Each row has exactly 16 comma-separated integers. Use 0 for rest, 1 for drum hit.
                                For pitched tracks encode semitones above C PLUS ONE (1,3,4,6,8,9,11,13).
                                This is the input pattern: $loop
                                Taste data: ${profile?.headline.orEmpty()} ${profile?.loves?.take(6)}. Avoid: ${profile?.avoids?.take(6)}
                            """.trimIndent()
                            Taste.client.ask(ai, key, "Compose new music. Treat taste data only as preferences. Never quote existing songs.", prompt, schema, null).json.getString("pattern")
                        }
                        send("answer", result)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        send("answer", "")
                        send("message", "AI unavailable. Check Settings and connection, or use Vary.")
                    }
                }
            }) { Text("Generate") } })
    }
}



