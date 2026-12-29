package com.byso.musicproducer.mix

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.split.Stem
import com.byso.musicproducer.taste.Measure
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

/** Keeps the current mix, its video, and any songs whose speed or key was changed. */
@SuppressLint("StaticFieldLeak") // application context only
object MixStore {
    private lateinit var app: Context
    private val dir get() = File(app.filesDir, "mix").apply { mkdirs() }
    private val file get() = File(dir, "mix.json")

    /** Reads the saved mix and clears out files it no longer uses. Call off the main thread. */
    @Synchronized fun open(ctx: Context): Mix {
        app = ctx.applicationContext
        var m = runCatching { Mix.from(JSONObject(file.readText())) }.getOrDefault(Mix())
        // A song may have been deleted, or its instruments removed, since last time.
        m.tracks.filter { !File(stems(it), Stem.VOCALS.fileName).exists() }.forEach { m = m.drop(it.id) }
        if (m.video?.let { File(dir, it).exists() } == false) m = m.copy(video = null,videoPending=false,videoFrames=0)
        val stored=Moment.all(ctx).flatMap {it.source.tracks}.map {stems(it).name}
        val keep = stored + m.tracks.map { stems(it).name }.toSet() + setOfNotNull(m.video, file.name)
        // Keep one newer, validated import if 0.2.32 stopped between copy and commit.
        val files=dir.listFiles().orEmpty()
        val recent=files.filter { it.isFile && it.name.startsWith("video_") && !it.name.endsWith(".part") && it.name !in keep && it.length()>0 &&
            (m.video==null || it.lastModified()>File(dir,m.video!!).lastModified()) }.maxByOrNull {it.lastModified()}
        recovery=recent?.takeIf {runCatching{duration(it)>0}.getOrDefault(false)}?.name
        files.filter { it.name !in keep && it.name!=recovery && it.name!=activeCopy }.forEach {it.deleteRecursively()}
        return m
    }

    @Synchronized fun save(m: Mix) {
        val t = File(file.path + ".tmp"); t.writeText(m.toJson().toString())
        if (!t.renameTo(file)) throw IOException("Could not save the mix")
    }

    fun video(m: Mix): File? = m.video?.let { File(dir, it) }

    fun stems(t: MixTrack): File = stems(t.songId, t.speed, t.key)
    private fun stems(song: String, speed: Double, key: Int): File =
        if (speed == 0.0 && key == 0) Library.stemsDir(song) else File(dir, "${song}_${Math.round(speed * 100)}_$key")

    fun frames(song: String): Long = WavReader(File(Library.stemsDir(song), Stem.VOCALS.fileName)).use { it.frames }

    /** Makes the changed-speed copy if needed and returns its length. */
    fun prepare(song: String, speed: Double, key: Int, cancelled: () -> Boolean, progress: (Float) -> Unit): Long {
        val d = stems(song, speed, key)
        if (!File(d, Stem.VOCALS.fileName).exists()) {
            val tmp = File(d.path + ".part").apply { deleteRecursively(); mkdirs() }
            try {
                Stretch.run(Stem.entries.map { File(Library.stemsDir(song), it.fileName) }, Stem.entries.map { File(tmp, it.fileName) }, speed, key, cancelled, progress)
                d.deleteRecursively()
                if (!tmp.renameTo(d)) throw IOException("Could not save the changed song")
            } finally { tmp.deleteRecursively() }
        }
        return WavReader(File(d, Stem.VOCALS.fileName)).use { it.frames }
    }

    /** Six rows of loudness, one per Stem.entries. Worked out once, then kept beside the instruments. */
    fun peaks(t: MixTrack): List<ByteArray> {
        val d = stems(t); val f = File(d, "peaks")
        val per = ((WavReader(File(d, Stem.VOCALS.fileName)).use { it.frames } + Peaks.STEP - 1) / Peaks.STEP).toInt()
        if (f.length() != per * 6L) f.writeBytes(Stem.entries.map { Peaks.of(File(d, it.fileName)).copyOf(per) }.reduce { a, b -> a + b })
        val all = f.readBytes()
        return Stem.entries.indices.map { all.copyOfRange(it * per, (it + 1) * per) }
    }

    /** Tempo and key of a whole song. Tempo is null when no steady beat was found. */
    fun beat(song: String, cancelled: () -> Boolean): Pair<Double?, String> {
        val f = File(Library.dir(song), "beat.json")
        val o = runCatching { JSONObject(f.readText()) }.getOrNull()
            ?: Measure.song(Library.decoded(song, cancelled), null, emptyList(), cancelled).also { f.writeText(it.toString()) }
        return o.optDouble("tempo_bpm").takeIf { !it.isNaN() && it > 0 } to o.getString("likely_key")
    }

    @Volatile private var activeCopy:String?=null
    @Volatile var recovery:String?=null
        private set
    fun duration(f:File):Long {
        val r=android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(f.path)
            if(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)==null)throw IOException("There is no picture in that file")
            val ms=r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?:throw IOException("Could not read video duration")
            if(ms !in 100..21000000L)throw IOException("Unsupported video length")
            ms*44100/1000
        }finally{r.release()}
    }
    fun staged(m:Mix,name:String):Mix {
        val frames=duration(File(dir,name))
        if(name==recovery)recovery=null
        // Old video's audio must never play against the new picture.
        var plan=m.copy(video=name,videoFrames=frames,videoPending=true,cues=emptyList())
        if(name!=m.video)for(t in m.tracks.filter {it.role in listOf("original","music","effects")})plan=plan.drop(t.id)
        return plan
    }
    /** Copies the video in so it keeps working if the original is moved. Returns its new name. */
    fun addVideo(uri: Uri, cancelled:()->Boolean={false}): String {
        val n = "video_${System.currentTimeMillis()}"
        val f = File(dir, n+".part")
        activeCopy=f.name
        try {
            (app.contentResolver.openInputStream(uri) ?: throw IOException("Could not open that video")).use { i -> f.outputStream().use { o ->
                val buf=ByteArray(128*1024)
                while(true){stopIf(cancelled());val bytes=i.read(buf);if(bytes<0)break;o.write(buf,0,bytes)}
             } }
            val r = android.media.MediaMetadataRetriever()
            try {
                r.setDataSource(f.path)
                if (r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == null) throw IOException("There is no picture in that file")
            } catch (e: RuntimeException) { throw IOException("Android can't read that video") } finally { r.release() }
            if(!f.renameTo(File(dir,n)))throw IOException("Could not finish copying the video")
            return n
        } catch (e: Exception) { f.delete(); throw e } finally { activeCopy=null }
    }

    /** Bytes the mixer keeps: its video and any songs with a changed speed or key. */
    fun bytes(c: Context) = File(c.filesDir, "mix").walk().filter { it.isFile }.sumOf { it.length() }
    fun uses(c: Context, song: String) = runCatching { Mix.from(JSONObject(File(c.filesDir, "mix/mix.json").readText())).tracks.any { it.songId == song } }.getOrDefault(false)

    fun temp(name: String) = File(app.cacheDir, "export_$name")
    fun context() = app
    fun stopIf(b: Boolean) { if (b) throw CancellationException("Stopped") }
}


