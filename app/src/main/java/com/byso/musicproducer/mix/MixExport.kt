package com.byso.musicproducer.mix

import android.content.ContentValues
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.byso.musicproducer.audio.Encoder
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.split.Stem
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** Saves the finished mix to the phone. */
object MixExport {
    enum class Kind(val title: String, val note: String, val action: String) {
        VIDEO("Video", "The video with your mix on it", "Save video"),
        M4A("M4A", "Small file, easy to send", "Save M4A"),
        WAV("WAV", "Full quality", "Save WAV"),
        PARTS("Separate parts", "One file for each part you kept", "Save parts"),
    }

    /** Returns where it went, in plain words. */
    fun run(kind: Kind, name: String, m: Mix, cancelled: () -> Boolean, progress: (Float) -> Unit): String {
        if (m.end == 0L) throw IOException("Add a song to the mix first")
        val clean = name.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().take(80).ifBlank { "My mix" }
        val wav = MixStore.temp("mix.wav"); val m4a = MixStore.temp("mix.m4a"); val mp4 = MixStore.temp("mix.mp4")
        try {
            if (kind == Kind.PARTS) {
                val parts = m.tracks.withIndex().filter { (_, t) -> m.clips.any { it.track == t.id } }
                    .flatMap { (i, t) -> Stem.entries.indices.filter { t.on[it] && t.vol[it] > 0 }.map { Triple(i, t, it) } }
                if (parts.isEmpty()) throw IOException("Every part is switched off")
                parts.forEachIndexed { n, (i, t, s) ->
                    render(m, wav, t.id to s, cancelled) { progress((n + it) / parts.size) }
                    store(wav, "$clean - ${i + 1} ${t.title.take(40)} - ${Stem.entries[s].label}.wav", "audio/x-wav", false)
                }
                return "${parts.size} files saved in Music / AI Music Producer"
            }
            render(m, wav, null, cancelled) { progress(it * 0.6f) }
            if (kind == Kind.WAV) { store(wav, "$clean.wav", "audio/x-wav", false); return "Saved in Music / AI Music Producer" }
            Encoder.toM4a(wav, m4a, Int.MAX_VALUE / 100_000, 2, 256_000); progress(0.85f); MixStore.stopIf(cancelled())
            if (kind == Kind.M4A) { store(m4a, "$clean.m4a", "audio/mp4", false); return "Saved in Music / AI Music Producer" }
            join(MixStore.video(m) ?: throw IOException("Add a video first"), m4a, mp4, cancelled); progress(0.95f)
            store(mp4, "$clean.mp4", "video/mp4", true)
            return "Saved in Movies / AI Music Producer"
        } finally { wav.delete(); m4a.delete(); mp4.delete() }
    }

    private fun render(m: Mix, dest: File, only: Pair<Int, Int>?, cancelled: () -> Boolean, progress: (Float) -> Unit) = Engine(m, MixStore::stems).use { e ->
        WavWriter(dest).use { w ->
            val n = 4096; val f = FloatArray(n * 2); val s = ShortArray(n * 2); var at = 0L
            while (at < m.end) {
                MixStore.stopIf(cancelled())
                val k = minOf(n.toLong(), m.end - at).toInt()
                e.render(at, f, k, only); Engine.toShorts(f, s, k); w.write(s, k * 2); at += k
                progress(at.toFloat() / m.end)
            }
        }
    }

    /** Puts the mix under the video's own picture. The picture is copied as it is, so it keeps its quality. */
    private fun join(video: File, audio: File, dest: File, cancelled: () -> Boolean) {
        val v = MediaExtractor(); val a = MediaExtractor()
        val mux = MediaMuxer(dest.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            v.setDataSource(video.path); a.setDataSource(audio.path)
            fun pick(x: MediaExtractor, type: String) = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(type) == true }
                ?.also { x.selectTrack(it) } ?: throw IOException("That video could not be read")
            val vf = v.getTrackFormat(pick(v, "video/")); val af = a.getTrackFormat(pick(a, "audio/"))
            val r = MediaMetadataRetriever()
            val turn = try { r.setDataSource(video.path); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0 } finally { r.release() }
            val vt: Int
            try { vt = mux.addTrack(vf) } catch (e: IllegalStateException) { throw IOException("This type of video can't be saved. Use an MP4 video.") }
            val at = mux.addTrack(af)
            mux.setOrientationHint(turn); mux.start(); started = true
            val big = if (vf.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) vf.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
            val buf = ByteBuffer.allocateDirect(maxOf(big, 4 shl 20)); val info = MediaCodec.BufferInfo()
            val end = if (vf.containsKey(MediaFormat.KEY_DURATION)) vf.getLong(MediaFormat.KEY_DURATION) else Long.MAX_VALUE
            while (true) {
                MixStore.stopIf(cancelled())
                val tv = v.sampleTime; val ta = a.sampleTime.let { if (it > end) -1 else it }
                if (tv < 0 && ta < 0) break
                val useV = ta < 0 || (tv in 0..ta)
                val x = if (useV) v else a
                val size = x.readSampleData(buf, 0)
                info.set(0, size, x.sampleTime, if (x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                mux.writeSampleData(if (useV) vt else at, buf, info); x.advance()
            }
        } finally { v.release(); a.release(); if (started) runCatching { mux.stop() }; mux.release() }
    }

    private fun store(src: File, name: String, mime: String, video: Boolean) {
        val app = MixStore.context()
        val folder = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC
        if (Build.VERSION.SDK_INT < 29) { src.copyTo(File(app.getExternalFilesDir(folder)!!.apply { mkdirs() }, name), overwrite = true); return }
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/AI Music Producer"); put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val cr = app.contentResolver
        val uri: Uri = cr.insert(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v) ?: throw IOException("Could not save to your phone")
        try {
            cr.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) { cr.delete(uri, null, null); throw e }
    }
}
