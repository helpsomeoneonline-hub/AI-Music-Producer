package com.byso.musicproducer.diag

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.split.ModelStore
import com.byso.musicproducer.split.Stem
import com.byso.musicproducer.taste.Ai
import com.byso.musicproducer.taste.AiProblem
import com.byso.musicproducer.taste.Keys
import com.byso.musicproducer.taste.Taste
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One thing that went wrong (or a plain note when [cause] is blank). */
data class Entry(val time: Long, val where: String, val what: String, val cause: String = "", val fix: String = "", val detail: String = "") {
    val isProblem get() = cause.isNotBlank()
}
enum class State { OK, WARN, BAD }
data class Check(val name: String, val state: State, val text: String, val fix: String = "")

/** Remembers every problem with its cause and fix, across restarts and crashes. Never stores keys. */
@SuppressLint("StaticFieldLeak") // application context only
object Diag {
    private const val KEEP = 150
    private lateinit var app: Context
    private val flow = MutableStateFlow<List<Entry>>(emptyList())
    private val checkFlow = MutableStateFlow<List<Check>>(emptyList())
    val entries: StateFlow<List<Entry>> = flow
    val checks: StateFlow<List<Check>> = checkFlow
    private val file get() = File(app.filesDir, "diag.jsonl")

    fun init(ctx: Context) {
        app = ctx.applicationContext
        flow.value = runCatching { file.readLines().mapNotNull { l -> runCatching { read(JSONObject(l)) }.getOrNull() }.takeLast(KEEP).reversed() }.getOrDefault(emptyList())
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { problem("App crash", e) }
            before?.uncaughtException(t, e)
        }
    }

    fun note(where: String, what: String) = add(Entry(System.currentTimeMillis(), where, clean(what)))

    fun problem(where: String, e: Throwable) {
        val (cause, fix) = explain(where, e)
        val detail = ((e as? AiProblem)?.detail?.plus("\n") ?: "") + e.stackTraceToString().lines().filter { it.isNotBlank() }.take(14).joinToString("\n")
        add(Entry(System.currentTimeMillis(), where, clean(e.message ?: e.javaClass.simpleName), cause, fix, clean(detail)))
    }

    /** Known failures get an exact cause and fix; anything else says so honestly. */
    fun explain(where: String, e: Throwable): Pair<String, String> {
        val m = e.message.orEmpty().lowercase()
        return when {
            e is AiProblem -> e.why to e.fix
            e is OutOfMemoryError -> "The phone ran out of free memory." to "Close other apps, or restart the phone, then try again. For splitting, start with the 30 second test."
            e is java.net.UnknownHostException -> "The phone could not reach the internet." to "Check Wi-Fi or mobile data, then try again."
            e is java.net.SocketTimeoutException -> "The other side took too long to answer. Usually a slow connection or a busy AI." to "Try again on a stronger connection. If it repeats, switch to the other AI."
            e is javax.net.ssl.SSLException -> "The secure connection was broken. This can be a wrong phone date, a VPN or a public Wi-Fi login page." to "Check the phone's date and time, turn off any VPN, or change network."
            "enospc" in m || "no space" in m || "not enough space" in m -> "The phone's storage is too full." to "Free some space, or open a song and delete its split instruments."
            "ai model" in m || "download was" in m || "cut off" in m -> "The one-time AI model download did not finish properly." to "Go to a stable Wi-Fi and tap split again. It carries on from where it stopped."
            "no sound found" in m || "can't read this file" in m || "could not be read" in m -> "The file is damaged, copy-protected, or a type Android can't play." to "Play it in your music app first. If it won't play there, get another copy, such as an MP3."
            e is android.media.MediaCodec.CodecException || "codec" in m -> "Android's own audio decoder failed on this file." to "Restart the phone and try once more. If only this song fails, use another copy of it."
            e is ai.onnxruntime.OrtException -> "The splitting AI failed to load or run, usually from low memory or a damaged model file." to "Run Check everything below. If the model shows a problem, tap its fix, then try the 30 second test."
            e is IOException && e.cause == null && "connection" in m -> "The connection dropped." to "Try again on a stronger connection."
            else -> "This one isn't on the known list, so the exact cause is not certain yet." to "Tap Copy report and send it to Claude. It holds the exact line of code that failed."
        }
    }

    /** Asks Android how the app last ended: catches kills that no code inside the app can see. */
    fun readLastExits() {
        if (Build.VERSION.SDK_INT < 30) return
        val p = app.getSharedPreferences("diag", Context.MODE_PRIVATE)
        val seen = p.getLong("exit", 0)
        val list = runCatching { app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10) }.getOrNull().orEmpty().filter { it.timestamp > seen }
        val mid = Library.songs.value.firstOrNull { it.interrupted }
        for (x in list.sortedBy { it.timestamp }) {
            val during = if (mid != null) " while splitting \"${mid.title}\"" else ""
            val mem = "Memory in use then: ${x.rss / 1024} MB. Android's note: ${x.description ?: "none"}"
            val e: Triple<String, String, String>? = when (x.reason) {
                ApplicationExitInfo.REASON_LOW_MEMORY -> Triple("Android closed the app$during", "The phone ran out of memory, so Android shut the app down.", "Close other apps first. Try the 30 second test, then the whole song.")
                ApplicationExitInfo.REASON_CRASH_NATIVE -> Triple("The splitting AI crashed$during", "The AI engine itself failed, most often from too little memory or a damaged model file.", "Run Check everything, close other apps, then try the 30 second test. If it repeats, send Claude the report.")
                ApplicationExitInfo.REASON_ANR -> Triple("The app froze$during", "The screen was blocked for too long.", "Tap Copy report and send it to Claude. This needs a code fix.")
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> Triple("Android closed the app$during", "The phone's battery saver decided the app was using too much power.", "In the phone's settings, set this app's battery use to No restrictions.")
                ApplicationExitInfo.REASON_SIGNALED -> if (mid == null) null else Triple("The phone killed the app$during", "Either memory ran out or the phone's battery saver stopped it in the background.", "Keep the app open while it splits, close other apps, and set its battery use to No restrictions.")
                else -> null // normal closes, updates, and crashes already recorded above
            }
            if (e != null) add(Entry(x.timestamp, "Last run", e.first, e.second, e.third, mem))
        }
        list.maxOfOrNull { it.timestamp }?.let { p.edit().putLong("exit", it).apply() }
    }

    /** Runs every health check. Free: key checks only ask for the AI's details. */
    fun runChecks() {
        val out = ArrayList<Check>()
        fun add(name: String, body: () -> Check) {
            out += try { body() } catch (e: Exception) { val (c, f) = explain(name, e); Check(name, State.BAD, clean(e.message ?: c), f) }
            checkFlow.value = out.toList()
        }
        checkFlow.value = emptyList()
        add("Memory") {
            val (free, total) = memory()
            when {
                total < 3500 -> Check("Memory", State.WARN, "This device has ${total} MB in all. Splitting needs about 1500 MB free.", "Use the 30 second test before whole songs.")
                free < 1500 -> Check("Memory", State.WARN, "$free MB free of $total MB. Splitting needs about 1500 MB.", "Close other apps before you split.")
                else -> Check("Memory", State.OK, "$free MB free of $total MB")
            }
        }
        add("Storage") {
            val mb = app.filesDir.usableSpace / 1_000_000
            if (mb < 500) Check("Storage", State.BAD, "$mb MB free. A 4 minute song needs about 350 MB to split.", "Free some space, or delete split instruments you no longer need.")
            else if (mb < 1500) Check("Storage", State.WARN, "$mb MB free. Enough for a few songs.", "Free some space soon.") else Check("Storage", State.OK, "$mb MB free")
        }
        add("Splitting AI model") {
            if (!ModelStore.ready(app)) Check("Splitting AI model", State.WARN, "Not downloaded yet (57 MB).", "It downloads the first time you split a song.")
            else if (ModelStore.verify(app)) Check("Splitting AI model", State.OK, "Downloaded and undamaged")
            else { ModelStore.file(app).delete(); Check("Splitting AI model", State.BAD, "The file was damaged, so it has been removed.", "Split a song on Wi-Fi and it will download a fresh copy.") }
        }
        add("Your songs") {
            val songs = Library.songs.value
            val lost = songs.filter { !Library.original(it.id).exists() }
            val broken = songs.filter { s -> s.isSplit && Stem.entries.any { !File(Library.stemsDir(s.id), it.fileName).exists() } }
            when {
                lost.isNotEmpty() -> Check("Your songs", State.BAD, "Missing audio: " + lost.joinToString { it.title }, "Delete those songs here and add them again.")
                broken.isNotEmpty() -> Check("Your songs", State.BAD, "Missing instruments: " + broken.joinToString { it.title }, "Open the song, delete its split instruments, then split it again.")
                else -> Check("Your songs", State.OK, "${songs.size} songs, ${songs.count { it.isSplit }} split, all files present")
            }
        }
        add("Notifications") {
            if (NotificationManagerCompat.from(app).areNotificationsEnabled()) Check("Notifications", State.OK, "On")
            else Check("Notifications", State.WARN, "Off, so you won't see splitting progress outside the app.", "Turn on notifications for this app in the phone's settings.")
        }
        add("Background use") {
            if (app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)) Check("Background use", State.OK, "No battery limits")
            else Check("Background use", State.WARN, "Your phone may stop long splits when the screen is off.", "In the phone's settings, set this app's battery use to No restrictions, or keep the app open.")
        }
        add("Sound") {
            if (app.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_MUSIC) == 0) Check("Sound", State.WARN, "Media volume is at zero.", "Turn up the media volume.")
            else Check("Sound", State.OK, "Media volume is up")
        }
        add("Internet") {
            val c = URL("https://huggingface.co/robots.txt").openConnection() as HttpURLConnection
            try { c.connectTimeout = 10_000; c.readTimeout = 10_000; c.responseCode } finally { c.disconnect() }
            Check("Internet", State.OK, "Connected")
        }
        for (ai in Ai.entries) add("${ai.company} key") {
            val k = Keys.get(app, ai)
            val name = "${ai.company} key"
            if (k == null) {
                if (Keys.has(app, ai)) Check(name, State.BAD, "Saved, but the phone can't unlock it any more.", "Paste the key again in Settings.")
                else Check(name, if (Taste.ai.value == ai) State.WARN else State.OK, "Not added", if (Taste.ai.value == ai) "Add it in Settings to use ${ai.label}." else "")
            } else { Taste.client.test(ai, k); Check(name, State.OK, "Works with ${ai.label}") }
        }
    }

    /** Everything needed to find a fault, with keys stripped out. */
    fun report(): String = clean(buildString {
        val i = app.packageManager.getPackageInfo(app.packageName, 0)
        val (free, total) = memory()
        append("AI Music Producer report\nVersion ${i.versionName}\nPhone ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.DISPLAY})\n")
        append("Processor ${if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE}, ${Runtime.getRuntime().availableProcessors()} cores\nMemory $free of $total MB free\nStorage ${app.filesDir.usableSpace / 1_000_000} MB free\nAI chosen ${Taste.ai.value.label}\n")
        append("\nSPLIT SPEEDS\n"); Library.songs.value.filter { it.isSplit }.take(10).forEach { append("${it.splitMs / 1000}s of music took ${it.splitTookMs / 1000}s\n") }
        append("\nCHECKS\n"); if (checkFlow.value.isEmpty()) append("Not run\n"); checkFlow.value.forEach { append("${it.state} ${it.name}: ${it.text}\n") }
        append("\nEVENTS, newest first\n")
        flow.value.take(40).forEach { append("${stamp(it.time)} [${it.where}] ${it.what}\n"); if (it.isProblem) append("  cause: ${it.cause}\n${it.detail.prependIndent("  ")}\n") }
    })

    fun clear() { synchronized(this) { file.delete(); flow.value = emptyList() } }
    fun stamp(t: Long): String = SimpleDateFormat("d MMM, h:mm:ss a", Locale.US).format(Date(t))

    private fun memory(): Pair<Long, Long> = ActivityManager.MemoryInfo().let { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it); it.availMem / 1_000_000 to it.totalMem / 1_000_000 }

    /** Removes anything shaped like a key. */
    fun clean(s: String) = Ai.entries.mapNotNull { Keys.builtIn(it) }.fold(s) { a, k -> a.replace(k, "[key]") }.replace(Regex("""sk-[A-Za-z0-9_\-*]{4,}"""), "[key]").replace(Regex("""\b(AIza|AQ\.)[A-Za-z0-9_\-]{6,}"""), "[key]").replace(Regex("""(?i)bearer\s+\S+"""), "Bearer [key]")

    @Synchronized private fun add(e: Entry) {
        val l = (listOf(e) + flow.value).sortedByDescending { it.time }.take(KEEP)
        flow.value = l
        runCatching {
            val t = File(file.path + ".tmp")
            t.writeText(l.reversed().joinToString("\n") { JSONObject().put("t", it.time).put("where", it.where).put("what", it.what).put("cause", it.cause).put("fix", it.fix).put("detail", it.detail).toString() })
            t.renameTo(file)
        }
    }
    private fun read(o: JSONObject) = Entry(o.getLong("t"), o.optString("where"), o.optString("what"), o.optString("cause"), o.optString("fix"), o.optString("detail"))
}
