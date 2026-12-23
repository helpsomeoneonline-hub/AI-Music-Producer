package com.byso.musicproducer

import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.taste.Ai
import com.byso.musicproducer.taste.AiClient
import com.byso.musicproducer.taste.Measure
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

class TasteTest {
    private val dir = Files.createTempDirectory("taste").toFile()

    /** Kick, hats and a C major chord; the bass and volume come in at [drop] seconds. */
    private fun song(bpm: Double, drop: Double, secs: Int = 30, chord: DoubleArray = doubleArrayOf(261.6, 329.6, 392.0, 523.3)) = File(dir, "$bpm.wav").also { f ->
        WavWriter(f).use { w ->
            val n = RATE * secs; val s = ShortArray(n * 2); val beat = 60 / bpm; val rnd = java.util.Random(1)
            for (i in 0 until n) {
                val t = i / RATE.toDouble(); val b = t % beat; val h = t % (beat / 2)
                val g = if (t < drop) 0.25 else 1.0
                var v = 0.4 * sin(2 * PI * 60 * b) * exp(-b * 18) + 0.05 * rnd.nextGaussian() * exp(-h * 80)
                for (c in chord) v += 0.04 * sin(2 * PI * c * t)
                if (t >= drop) v += 0.25 * sin(2 * PI * 65.4 * t)
                val x = (v * g * 26000).toInt().coerceIn(-32768, 32767).toShort(); s[i * 2] = x; s[i * 2 + 1] = x
            }
            w.write(s, s.size)
        }
    }

    @Test fun measuresTempoKeyAndTheDrop() {
        for (bpm in listOf(75.0, 92.0, 120.0, 128.0, 160.0)) {
            val m = Measure.song(song(bpm, 14.0), null, listOf(14_600L))
            println("$bpm -> $m")
            val got = m.getDouble("tempo_bpm")
            assertTrue("tempo $got for $bpm", listOf(bpm, bpm / 2, bpm * 2).any { abs(got - it) < 1.0 })
            if (bpm in 90.0..130.0) assertTrue("octave $got", abs(got - bpm) < 1.0)
            assertEquals("C major", m.getString("likely_key"))
            val j = m.getJSONArray("biggest_energy_jumps")
            assertTrue("drop: $j", (0 until j.length()).any { abs(j.getJSONObject(it).getDouble("at_seconds") - 14) <= 1 && j.getJSONObject(it).getDouble("change_db") > 5 })
            val tap = m.getJSONArray("moments_the_listener_tapped").getJSONObject(0)
            assertTrue("tap $tap", tap.getDouble("bass_change_db") > 5 && tap.getDouble("loudness_change_db") > 5)
        }
    }

    @Test fun survivesSilenceAndVeryShortSongs() {
        for (n in listOf(10, 3000, RATE * 8)) {
            val f = File(dir, "s$n.wav"); WavWriter(f).use { it.write(ShortArray(n * 2), n * 2) }
            JSONObject(Measure.song(f, null, listOf(0L, 5000L)).toString())
        }
    }

    private val schema = JSONObject().put("type", "object")

    @Test fun sendsOpenAiWhatItsDocsAskFor() {
        var sent = JSONObject()
        val c = AiClient { m, url, h, b ->
            assertEquals("POST", m); assertEquals("https://api.openai.com/v1/responses", url); assertEquals("Bearer k1", h["Authorization"]); sent = JSONObject(b!!)
            200 to """{"status":"completed","output":[{"type":"reasoning","summary":[]},{"type":"message","content":[{"type":"output_text","text":"{\"headline\":\"hi\"}"}]}],"usage":{"output_tokens":321}}"""
        }
        val a = c.ask(Ai.ASTRA, "k1", "sys", "why", schema, "QUJD")
        assertEquals("hi", a.json.getString("headline")); assertEquals(321, a.outTokens)
        assertEquals("gpt-6.3-astra", sent.getString("model")); assertEquals(false, sent.getBoolean("store"))
        val au = sent.getJSONArray("input").getJSONObject(1).getJSONArray("content").getJSONObject(0)
        assertEquals("input_audio", au.getString("type")); assertEquals("data:audio/mp4;base64,QUJD", au.getString("audio_url"))
        assertEquals("json_schema", sent.getJSONObject("text").getJSONObject("format").getString("type"))
    }

    @Test fun sendsGeminiWhatItsDocsAskFor() {
        var sent = JSONObject()
        val c = AiClient { _, url, h, b ->
            assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-4-argon:generateContent", url); assertEquals("k2", h["x-goog-api-key"]); sent = JSONObject(b!!)
            200 to """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"thinking","thought":true},{"text":"{\"headline\":\"yo\"}"}]}}],"usageMetadata":{"candidatesTokenCount":100,"thoughtsTokenCount":50}}"""
        }
        val a = c.ask(Ai.GEMINI, "k2", "sys", "why", schema, "QUJD")
        assertEquals("yo", a.json.getString("headline")); assertEquals(150, a.outTokens)
        val p: JSONArray = sent.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertEquals("audio/m4a", p.getJSONObject(0).getJSONObject("inlineData").getString("mimeType"))
    }

    @Test fun badKeysGetAPlainMessageThatNeverShowsTheKey() {
        fun msg(ai: Ai, code: Int, body: String): String {
            try { AiClient { _, _, _, _ -> code to body }.test(ai, "sk-secret") } catch (e: IOException) { return e.message!! }
            fail("no error"); return ""
        }
        val a = msg(Ai.ASTRA, 401, """{"error":{"message":"Incorrect API key provided: sk-secret"}}""")
        val g = msg(Ai.GEMINI, 400, """{"error":{"message":"API key not valid.","details":[{"reason":"API_KEY_INVALID"}]}}""")
        val q = msg(Ai.ASTRA, 429, """{"error":{"code":"insufficient_quota","message":"You exceeded your current quota"}}""")
        assertTrue(a, "did not accept" in a && "secret" !in a); assertTrue(g, "did not accept" in g); assertTrue(q, "credit" in q)
    }
}
