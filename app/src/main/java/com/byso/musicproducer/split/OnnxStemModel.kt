package com.byso.musicproducer.split

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Demucs htdemucs_6s through ONNX Runtime. */
class OnnxStemModel(file: File, threads: Int) : StemModel {
    override val segment = 343_980 // 7.8 seconds, fixed by the model
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val input: FloatBuffer =
        ByteBuffer.allocateDirect(segment * 2 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val result = FloatArray(Stem.entries.size * 2 * segment)

    init {
        session = OrtSession.SessionOptions().use { o ->
            o.setIntraOpNumThreads(threads)
            // Lets fast and slow phone cores share work instead of waiting on the slow ones.
            o.addConfigEntry("session.dynamic_block_base", "4")
            env.createSession(file.absolutePath, o)
        }
    }

    override fun run(mix: FloatArray): FloatArray {
        input.clear(); input.put(mix); input.rewind()
        OnnxTensor.createTensor(env, input, longArrayOf(1, 2, segment.toLong())).use { t ->
            session.run(mapOf(session.inputNames.first() to t)).use { r ->
                val b = (r.get(0) as OnnxTensor).floatBuffer
                check(b.remaining() == result.size) { "Unexpected model output: ${b.remaining()}" }
                b.get(result)
            }
        }
        return result
    }

    override fun close() = session.close()
}
