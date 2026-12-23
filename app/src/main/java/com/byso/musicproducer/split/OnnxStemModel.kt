package com.byso.musicproducer.split

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Demucs htdemucs_6s, phone build: 3.9 second window, spectrum maths done here instead of in the model. */
class OnnxStemModel(file: File, threads: Int) : StemModel {
    override val segment = 171_990
    private val stems = Stem.entries.size
    private val stft = Stft(segment)
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val mixBuf = direct(segment * 2)
    private val specBuf = direct(2 * Stft.BINS * stft.frames * 2)
    private val spec = FloatArray(specBuf.capacity())
    private val freq = FloatArray(stems * 4 * Stft.BINS * stft.frames)
    private val result = FloatArray(stems * 2 * segment)

    private fun direct(n: Int): FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    init {
        session = OrtSession.SessionOptions().use { o ->
            o.setIntraOpNumThreads(threads)
            // Together these cut peak memory by about 40%.
            o.setCPUArenaAllocator(false)
            o.setMemoryPatternOptimization(false)
            // Lets fast and slow phone cores share work instead of waiting on the slow ones.
            o.addConfigEntry("session.dynamic_block_base", "4")
            env.createSession(file.absolutePath, o)
        }
    }

    override fun run(mix: FloatArray): FloatArray {
        stft.forward(mix, spec)
        mixBuf.clear(); mixBuf.put(mix); mixBuf.rewind()
        specBuf.clear(); specBuf.put(spec); specBuf.rewind()
        OnnxTensor.createTensor(env, mixBuf, longArrayOf(1, 2, segment.toLong())).use { m ->
            OnnxTensor.createTensor(env, specBuf, longArrayOf(1, 2, Stft.BINS.toLong(), stft.frames.toLong(), 2)).use { s ->
                session.run(mapOf("mix" to m, "spec" to s)).use { r ->
                    copy(r.get("time").get() as OnnxTensor, result)
                    copy(r.get("freq").get() as OnnxTensor, freq)
                }
            }
        }
        for (i in 0 until stems) stft.inverseAdd(freq, i * 4 * Stft.BINS * stft.frames, result, i * 2 * segment)
        return result
    }

    private fun copy(t: OnnxTensor, dst: FloatArray) {
        val b = t.floatBuffer
        check(b.remaining() == dst.size) { "Unexpected model output: ${b.remaining()}" }
        b.get(dst)
    }

    override fun close() = session.close()
}
