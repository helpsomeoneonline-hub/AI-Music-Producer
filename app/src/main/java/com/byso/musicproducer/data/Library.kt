package com.byso.musicproducer.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.byso.musicproducer.audio.Decoder
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.split.Stem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

data class Song(
    val id: String,
    val title: String,
    val artist: String = "",
    val durationMs: Long = 0,
    /** 0 = not split. Shorter than the song when only a test piece was split. */
    val splitMs: Long = 0,
    val splitTookMs: Long = 0,
    val hits: List<Long> = emptyList(),
    val interrupted: Boolean = false,
    /** 1 like, -1 not for me, 0 not said */
    val rating: Int = 0,
    val added: Long = System.currentTimeMillis(),
) {
    val isSplit get() = splitMs > 0
    val isPartial get() = isSplit && splitMs < durationMs - 1500
}

data class Clip(val id: String, val songTitle: String, val stem: Stem, val startMs: Long, val lengthMs: Long)

/** Songs and saved parts, kept in the app's private storage. */
object Library {
    private lateinit var app: Context
    private val songFlow = MutableStateFlow<List<Song>>(emptyList())
    private val clipFlow = MutableStateFlow<List<Clip>>(emptyList())
    val songs: StateFlow<List<Song>> = songFlow
    val clips: StateFlow<List<Clip>> = clipFlow

    private val songsDir get() = File(app.filesDir, "songs")
    private val clipsDir get() = File(app.filesDir, "clips")
    fun dir(id: String) = File(songsDir, id)
    fun original(id: String) = File(dir(id), "original")
    fun stemsDir(id: String) = File(dir(id), "stems")
    fun clipFile(id: String) = File(clipsDir, "$id.wav")
    private val decodeLock = Any()
    private fun fullWav(id: String) = File(app.cacheDir, "$id.wav")

    fun init(ctx: Context) {
        app = ctx.applicationContext
        songsDir.mkdirs(); clipsDir.mkdirs()
        songFlow.value = songsDir.listFiles().orEmpty().mapNotNull { d ->
            runCatching { readSong(JSONObject(File(d, "song.json").readText())) }.getOrNull()
        }.sortedByDescending { it.added }
        clipFlow.value = runCatching {
            val a = JSONArray(File(clipsDir, "clips.json").readText())
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                Clip(o.getString("id"), o.getString("song"), Stem.valueOf(o.getString("stem")), o.getLong("start"), o.getLong("len"))
            }.filter { clipFile(it.id).exists() }
        }.getOrDefault(emptyList())
    }

    fun song(id: String) = songFlow.value.firstOrNull { it.id == id }

    @Synchronized fun update(id: String, f: (Song) -> Song) {
        val s = f(song(id) ?: return)
        writeAtomic(File(dir(id), "song.json"), toJson(s).toString())
        songFlow.value = songFlow.value.map { if (it.id == id) s else it }
    }

    /** Copies the file in, so it keeps working if the original is moved. */
    fun add(uri: Uri): Song {
        val id = UUID.randomUUID().toString().take(12)
        val d = dir(id).apply { mkdirs() }
        try {
            (app.contentResolver.openInputStream(uri) ?: throw IOException("Could not open that file")).use { i ->
                original(id).outputStream().use { i.copyTo(it) }
            }
            var title: String? = null; var artist: String? = null; var dur = 0L
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(original(id).absolutePath)
                if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == null) throw IOException("No sound found in this file")
                title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            } catch (e: RuntimeException) {
                throw IOException("Android can't read this file")
            } finally { r.release() }
            val s = Song(id, title?.trim()?.ifBlank { null } ?: displayName(uri), artist.orEmpty().trim(), dur)
            writeAtomic(File(d, "song.json"), toJson(s).toString())
            synchronized(this) { songFlow.value = listOf(s) + songFlow.value }
            return s
        } catch (e: Exception) { d.deleteRecursively(); throw e }
    }

    /** Adds a tune made in the app. It is already split: the tune is one instrument and the others are silent. */
    fun addMade(title: String, sound: ShortArray, stem: Stem): Song {
        val id = UUID.randomUUID().toString().take(12); val ms = sound.size / 2 * 1000L / RATE
        val d = dir(id); val st = stemsDir(id).apply { mkdirs() }
        try {
            val quiet = ShortArray(sound.size)
            Stem.entries.forEach { s -> WavWriter(File(st, s.fileName)).use { it.write(if (s == stem) sound else quiet, sound.size) } }
            File(st, stem.fileName).copyTo(original(id))
            val s = Song(id, title, "Made in this app", ms, splitMs = ms)
            writeAtomic(File(d, "song.json"), toJson(s).toString())
            synchronized(this) { songFlow.value = listOf(s) + songFlow.value }
            return s
        } catch (e: Exception) { d.deleteRecursively(); throw e }
    }

    fun addRendered(title:String, files:Map<Stem,File>, frames:Long):Song {
        require(frames>0 && files.isNotEmpty())
        val id=UUID.randomUUID().toString().take(12)
        val st=stemsDir(id).apply {mkdirs()}
        try {
            for (stem in Stem.entries) {
                val f=File(st,stem.fileName)
                val src=files[stem]
                if(src==null) WavWriter(f).use { it.silence(frames) } else src.copyTo(f)
            }
            files.values.first().copyTo(original(id))
            val ms=frames*1000/RATE
            val song=Song(id,title,"Made in this app",ms,splitMs=ms)
            writeAtomic(File(dir(id),"song.json"),toJson(song).toString())
            synchronized(this){songFlow.value=listOf(song)+songFlow.value}
            return song
        } catch(e:Exception){dir(id).deleteRecursively();throw e}
    }
    private fun displayName(uri: Uri): String {
        val n = if (uri.scheme == "content") app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } else uri.lastPathSegment
        return (n ?: "Song").substringBeforeLast('.').replace('_', ' ').trim().ifBlank { "Song" }
    }

    @Synchronized fun remove(id: String) {
        songFlow.value = songFlow.value.filter { it.id != id }
        dir(id).deleteRecursively(); fullWav(id).delete()
        com.byso.musicproducer.taste.Taste.forget(id)
    }

    fun removeStems(id: String) {
        stemsDir(id).deleteRecursively()
        update(id) { it.copy(splitMs = 0, splitTookMs = 0) }
    }

    fun stemBytes(id: String) = stemsDir(id).listFiles().orEmpty().sumOf { it.length() }

    /** Full song as WAV; decoded once, then reused while the cache keeps it. */
    fun decoded(id: String, cancelled: () -> Boolean = { false }): File = fullWav(id).also { f ->
        synchronized(decodeLock) { if (!f.exists()) {
            app.cacheDir.listFiles { x -> x.name.endsWith(".wav") || x.name.endsWith(".part") }?.forEach { it.delete() }
            Decoder.toWav(original(id), f, cancelled)
        } }
    }

    fun saveClip(song: Song, stem: Stem, centerMs: Long, lengthMs: Long): Clip {
        val id = UUID.randomUUID().toString().take(12)
        var startMs = 0L; var gotMs = 0L
        WavReader(File(stemsDir(song.id), stem.fileName)).use { r ->
            val len = minOf(lengthMs * RATE / 1000, r.frames)
            val start = (centerMs * RATE / 1000 - len / 2).coerceIn(0, r.frames - len)
            val s = ShortArray((len * 2).toInt())
            r.read(start, s, len.toInt())
            // Tiny fades so a cut part never clicks.
            val fade = minOf(441, (len / 2).toInt())
            for (i in 0 until fade) for (c in 0..1) {
                val g = i / fade.toFloat()
                s[i * 2 + c] = (s[i * 2 + c] * g).toInt().toShort()
                val j = s.size - 2 - i * 2 + c
                s[j] = (s[j] * g).toInt().toShort()
            }
            WavWriter(clipFile(id)).use { it.write(s, s.size) }
            startMs = start * 1000 / RATE; gotMs = len * 1000 / RATE
        }
        val c = Clip(id, song.title, stem, startMs, gotMs)
        setClips(listOf(c) + clipFlow.value)
        return c
    }

    fun removeClip(id: String) { setClips(clipFlow.value.filter { it.id != id }); clipFile(id).delete() }

    @Synchronized private fun setClips(l: List<Clip>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("id", it.id).put("song", it.songTitle).put("stem", it.stem.name).put("start", it.startMs).put("len", it.lengthMs)) }
        writeAtomic(File(clipsDir, "clips.json"), a.toString())
        clipFlow.value = l
    }

    /** Copies a WAV to Music/AI Music Producer on the phone. */
    fun exportToMusic(src: File, name: String) {
        val clean = name.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().take(100) + ".wav"
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, clean); put(MediaStore.MediaColumns.MIME_TYPE, "audio/x-wav")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/AI Music Producer")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val cr = app.contentResolver
            val uri = cr.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v) ?: throw IOException("Could not save to Music")
            try {
                cr.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
                cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) { cr.delete(uri, null, null); throw e }
        } else {
            val d = File(app.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "").apply { mkdirs() }
            src.copyTo(File(d, clean), overwrite = true)
        }
    }

    private fun writeAtomic(f: File, text: String) {
        val t = File(f.path + ".tmp"); t.writeText(text)
        if (!t.renameTo(f)) throw IOException("Could not save")
    }

    private fun toJson(s: Song) = JSONObject().put("id", s.id).put("title", s.title).put("artist", s.artist)
        .put("durationMs", s.durationMs).put("splitMs", s.splitMs).put("splitTookMs", s.splitTookMs)
        .put("hits", JSONArray(s.hits)).put("interrupted", s.interrupted).put("rating", s.rating).put("added", s.added)

    private fun readSong(o: JSONObject): Song {
        val h = o.getJSONArray("hits")
        return Song(
            o.getString("id"), o.getString("title"), o.optString("artist"), o.getLong("durationMs"), o.getLong("splitMs"),
            o.optLong("splitTookMs"), (0 until h.length()).map { h.getLong(it) }, o.optBoolean("interrupted"), o.optInt("rating"), o.getLong("added"),
        )
    }
}

