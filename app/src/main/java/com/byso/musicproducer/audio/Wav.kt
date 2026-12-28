package com.byso.musicproducer.audio

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

const val RATE = 44100
private const val HEADER = 44

/** 16-bit stereo 44.1 kHz WAV, written as a stream. */
class WavWriter(private val file: File) : Closeable {
    private val out = BufferedOutputStream(file.outputStream(), 1 shl 16)
    var frames = 0L; private set

    init { out.write(header(0)) }

    /** Interleaved stereo samples, [count] = number of shorts. */
    fun write(s: ShortArray, count: Int) {
        val b = ByteArray(count * 2)
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(s, 0, count)
        out.write(b)
        frames += count / 2
    }

    fun silence(count:Long) { require(frames==0L && count>=0); frames=count }
    override fun close() {
        out.close()
        RandomAccessFile(file, "rw").use { it.write(header(frames)); it.setLength(HEADER+4*frames) }
    }

    private fun header(frames: Long): ByteArray {
        val data = (frames * 4).toInt()
        return ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + data); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(2); putInt(RATE); putInt(RATE * 4)
            putShort(4); putShort(16); put("data".toByteArray()); putInt(data)
        }.array()
    }
}

/** Random-access reader for files made by [WavWriter]. */
class WavReader(file: File) : Closeable {
    private val raf = RandomAccessFile(file, "r")
    val frames: Long = ((raf.length() - HEADER) / 4).coerceAtLeast(0)
    private var bytes = ByteArray(0)

    /** Reads up to [n] frames into [dst] (interleaved). Returns frames read, 0 at the end. */
    fun read(start: Long, dst: ShortArray, n: Int): Int {
        val want = minOf(n.toLong(), frames - start).toInt()
        if (want <= 0) return 0
        if (bytes.size < want * 4) bytes = ByteArray(want * 4)
        raf.seek(HEADER + start * 4)
        raf.readFully(bytes, 0, want * 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(dst, 0, want * 2)
        return want
    }

    override fun close() = raf.close()
}

