package com.byso.musicproducer.split

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.byso.musicproducer.R
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.diag.Diag
import com.byso.musicproducer.taste.Problem
import com.byso.musicproducer.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.concurrent.thread

data class Job(val songId: String, val step: String, val progress: Float, val leftMs: Long = -1)

/** Splits one song at a time in the background, with a progress notification. */
class SplitService : Service() {
    companion object {
        private val jobFlow = MutableStateFlow<Job?>(null)
        private val errFlow = MutableStateFlow<String?>(null)
        val job: StateFlow<Job?> = jobFlow
        val error: StateFlow<String?> = errFlow
        @Volatile private var stop = false

        fun start(ctx: Context, songId: String, seconds: Int) {
            if (jobFlow.value != null) return
            stop = false; errFlow.value = null
            jobFlow.value = Job(songId, "Getting ready", 0f)
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, SplitService::class.java).putExtra("id", songId).putExtra("seconds", seconds))
            } catch (e: Exception) { Diag.problem("Splitting", e); jobFlow.value = null; errFlow.value = "Android would not start the splitter. Please try again." }
        }
        fun cancel() { stop = true }
        fun clearError() { errFlow.value = null }
    }

    private var busy = false
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == "stop") { cancel(); if (!busy) stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("split", "Splitting songs", NotificationManager.IMPORTANCE_LOW))
        ServiceCompat.startForeground(this, 1, note("Getting ready", 0f), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val id = i?.getStringExtra("id")
        if (busy) return START_NOT_STICKY
        if (id == null) { stopSelf(); return START_NOT_STICKY }
        busy = true
        val seconds = i.getIntExtra("seconds", 0)
        thread(name = "split") {
            val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "musicproducer:split")
            wake.acquire(4 * 3600_000L)
            try { work(id, seconds) } catch (_: CancellationException) {
            } catch (e: Throwable) {
                Diag.problem("Splitting", e)
                val p = Problem.of(e); errFlow.value = p.what + "\n" + p.fix
            } finally {
                File(Library.dir(id), "stems.part").deleteRecursively()
                runCatching { Library.update(id) { it.copy(interrupted = false) } }
                if (wake.isHeld) wake.release()
                jobFlow.value = null; busy = false
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    // Android 15 limits how long this kind of work may run in the background.
    override fun onTimeout(startId: Int, fgsType: Int) { cancel(); errFlow.value = "Android stopped the splitter because it ran too long." }

    private fun work(id: String, seconds: Int) {
        val song = Library.song(id) ?: return
        val cancelled = { stop }
        if (!ModelStore.ready(this)) {
            ModelStore.download(this, cancelled) { report(id, "Downloading the AI model (one time)", it) }
        }
        report(id, "Reading the song", 0f)
        val mix = Library.decoded(id, cancelled)
        val all = WavReader(mix).use { it.frames }
        val frames = if (seconds > 0) minOf(all, seconds.toLong() * RATE) else all
        val need = frames * 4 * Stem.entries.size + 100_000_000L
        if (filesDir.usableSpace < need) throw java.io.IOException("Not enough space. This song needs about ${need / 1_000_000} MB free.")
        // If the app dies while the AI runs, this flag tells the user next time.
        Library.update(id) { it.copy(interrupted = true) }
        report(id, "Loading the AI", 0f)
        val part = File(Library.dir(id), "stems.part").apply { deleteRecursively() }
        val t0 = SystemClock.elapsedRealtime()
        val cores = Runtime.getRuntime().availableProcessors()
        OnnxStemModel(ModelStore.file(this), (cores - 2).coerceIn(2, 6)).use { m ->
            var t1 = 0L
            Separator.separate(mix, part, m, frames, cancelled) { done, total ->
                val now = SystemClock.elapsedRealtime()
                if (done == 0) t1 = now
                val left = if (done > 0) (now - t1) / done * (total - done) else -1
                report(id, "Splitting instruments", done.toFloat() / total, left)
            }
        }
        val took = SystemClock.elapsedRealtime() - t0
        val dir = Library.stemsDir(id)
        dir.deleteRecursively()
        if (!part.renameTo(dir)) throw java.io.IOException("Could not save the instruments")
        Diag.note("Splitting", "${frames / RATE}s of music split in ${took / 1000}s")
        Library.update(song.id) {
            it.copy(splitMs = frames * 1000 / RATE, splitTookMs = took, durationMs = all * 1000 / RATE, interrupted = false)
        }
    }

    private var lastNote = 0L
    private fun report(id: String, step: String, p: Float, left: Long = -1) {
        jobFlow.value = Job(id, step, p, left)
        val now = SystemClock.elapsedRealtime()
        if (now - lastNote > 1000) {
            lastNote = now
            getSystemService(NotificationManager::class.java).notify(1, note(step, p))
        }
    }

    private fun note(text: String, p: Float): Notification = NotificationCompat.Builder(this, "split")
        .setSmallIcon(R.drawable.ic_note).setContentTitle(text).setOngoing(true).setOnlyAlertOnce(true)
        .setProgress(100, (p * 100).toInt(), p <= 0f)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .addAction(0, "Stop", PendingIntent.getService(this, 1, Intent(this, SplitService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE))
        .build()
}
