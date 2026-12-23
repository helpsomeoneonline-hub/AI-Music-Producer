package com.byso.musicproducer.split

import com.byso.musicproducer.audio.WavReader
import com.byso.musicproducer.audio.WavWriter
import java.io.Closeable
import java.io.File
import java.util.concurrent.CancellationException

/** Order matters: it is the model's output order. */
enum class Stem(val label: String) {
    DRUMS("Drums"), BASS("Bass"), OTHER("Other"), VOCALS("Vocals"), GUITAR("Guitar"), PIANO("Piano");
    val fileName get() = name.lowercase() + ".wav"
}

interface StemModel : Closeable {
    /** Frames the model takes at a time. */
    val segment: Int
    /** [mix] is left then right; the result is stem by stem, each left then right. */
    fun run(mix: FloatArray): FloatArray
}

object Separator {
    /** Splits [mix] into one WAV per stem, crossfading between model windows. */
    fun separate(
        mix: File, outDir: File, model: StemModel, maxFrames: Long = Long.MAX_VALUE,
        cancelled: () -> Boolean = { false }, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ) {
        val seg = model.segment
        val overlap = seg / 10
        val stride = seg - overlap
        val nStems = Stem.entries.size
        outDir.mkdirs()
        WavReader(mix).use { reader ->
            val total = minOf(reader.frames, maxFrames)
            require(total > 0) { "No audio in this file" }
            val chunks = if (total <= seg) 1 else 1 + ((total - seg + stride - 1) / stride).toInt()
            val writers = Stem.entries.map { WavWriter(File(outDir, it.fileName)) }
            try {
                val inter = ShortArray(seg * 2)
                val input = FloatArray(seg * 2)
                val acc = FloatArray(nStems * 2 * seg)
                val out = ShortArray(seg * 2)
                onProgress(0, chunks)
                for (c in 0 until chunks) {
                    if (cancelled()) throw CancellationException("Stopped")
                    val start = c.toLong() * stride
                    val n = reader.read(start, inter, minOf(seg.toLong(), total - start).toInt())
                    input.fill(0f)
                    for (i in 0 until n) {
                        input[i] = inter[i * 2] / 32768f
                        input[seg + i] = inter[i * 2 + 1] / 32768f
                    }
                    val res = model.run(input)
                    val last = c == chunks - 1
                    for (ch in 0 until nStems * 2) {
                        val o = ch * seg
                        for (i in 0 until n) {
                            var w = 1f
                            if (c > 0 && i < overlap) w = (i + 1f) / (overlap + 1)
                            if (!last && i >= stride) w = (seg - i).toFloat() / (overlap + 1)
                            acc[o + i] += res[o + i] * w
                        }
                    }
                    val flush = if (last) n else stride
                    for (s in 0 until nStems) {
                        val l = s * 2 * seg
                        val r = l + seg
                        for (i in 0 until flush) {
                            out[i * 2] = toShort(acc[l + i]); out[i * 2 + 1] = toShort(acc[r + i])
                        }
                        writers[s].write(out, flush * 2)
                    }
                    for (ch in 0 until nStems * 2) {
                        val o = ch * seg
                        System.arraycopy(acc, o + stride, acc, o, overlap)
                        java.util.Arrays.fill(acc, o + overlap, o + seg, 0f)
                    }
                    onProgress(c + 1, chunks)
                }
            } finally {
                writers.forEach { it.close() }
            }
        }
    }

    private fun toShort(v: Float) = Math.round(v * 32768f).coerceIn(-32768, 32767).toShort()
}
