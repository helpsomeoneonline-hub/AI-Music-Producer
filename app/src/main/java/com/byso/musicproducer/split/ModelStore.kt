package com.byso.musicproducer.split

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Downloads the splitting model once (about 136 MB) and checks it is the exact file expected. */
object ModelStore {
    const val URL_ =
        "https://huggingface.co/StemSplitio/htdemucs-6s-onnx/resolve/49df9b6989cf2150840ea65b0bef77a2e471b678/htdemucs_6s_fp16weights.onnx"
    const val SHA256 = "7ce55792e2231c93fbf92de95f5fd5b3a5e6c89f7db690dfd693e8f1dce56869"

    fun file(ctx: Context) = File(ctx.noBackupFilesDir, "htdemucs_6s.onnx")
    fun ready(ctx: Context) = file(ctx).exists()

    fun download(ctx: Context, cancelled: () -> Boolean, onProgress: (Float) -> Unit) {
        val dest = file(ctx)
        if (dest.exists()) return
        val part = File(dest.path + ".part")
        val c = URL(URL_).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000; c.readTimeout = 30_000
        if (part.length() > 0) c.setRequestProperty("Range", "bytes=${part.length()}-")
        try {
            val code = c.responseCode
            if (code == 416) { part.delete(); throw IOException("Download was damaged. Please try again.") }
            if (code != 200 && code != 206) throw IOException("The AI model could not be downloaded (error $code)")
            val resume = code == 206
            var done = if (resume) part.length() else 0L
            val total = done + c.contentLengthLong.coerceAtLeast(0)
            c.inputStream.use { i ->
                java.io.FileOutputStream(part, resume).use { o ->
                    val b = ByteArray(1 shl 16)
                    while (true) {
                        if (cancelled()) throw java.util.concurrent.CancellationException("Stopped")
                        val n = i.read(b)
                        if (n < 0) break
                        o.write(b, 0, n); done += n
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
            }
            if (total > 0 && done < total) throw IOException("The download was cut off. Tap again to carry on.")
        } finally { c.disconnect() }
        val md = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { i ->
            val b = ByteArray(1 shl 16)
            while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) }
        }
        if (md.digest().joinToString("") { "%02x".format(it) } != SHA256) {
            part.delete(); throw IOException("Download was damaged. Please try again.")
        }
        if (!part.renameTo(dest)) throw IOException("Could not save the AI model")
    }
}
