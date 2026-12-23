package com.byso.musicproducer.taste

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class Ai(
    val label: String, val company: String, val model: String,
    /** US dollars per million tokens, and audio tokens billed per second (Dec 2026 prices). */
    val inPrice: Double, val outPrice: Double, val audioPerSec: Double,
) {
    ASTRA("Astra 6.3", "OpenAI", "gpt-6.3-astra", 8.0, 40.0, 20.0),
    GEMINI("Gemini 4 Argon", "Google", "gemini-4-argon", 4.0, 20.0, 32.0);

    fun cost(audioSec: Double, textTokens: Int, outTokens: Int) =
        (audioSec * audioPerSec + textTokens) * inPrice / 1e6 + outTokens * outPrice / 1e6
}

class AiAnswer(val json: JSONObject, val outTokens: Int)

/** Talks to OpenAI or Google directly with the owner's own key. */
class AiClient(private val http: (method: String, url: String, headers: Map<String, String>, body: String?) -> Pair<Int, String> = ::request) {
    companion object {
        /** Hard ceiling per question, so one answer can never run up a bill. */
        const val MAX_OUT = 10_000

        private fun request(method: String, url: String, headers: Map<String, String>, body: String?): Pair<Int, String> {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = method; c.connectTimeout = 20_000; c.readTimeout = 300_000
                headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                if (body != null) {
                    val b = body.toByteArray()
                    c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.setFixedLengthStreamingMode(b.size)
                    c.outputStream.use { it.write(b) }
                }
                val code = c.responseCode
                return code to ((if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: "")
            } finally { c.disconnect() }
        }
    }

    /** Free check: asks for the model's details, which only works with a good key. */
    fun test(ai: Ai, key: String) {
        val (code, text) = when (ai) {
            Ai.ASTRA -> http("GET", "https://api.openai.com/v1/models/${ai.model}", mapOf("Authorization" to "Bearer $key"), null)
            Ai.GEMINI -> http("GET", "https://generativelanguage.googleapis.com/v1beta/models/${ai.model}", mapOf("x-goog-api-key" to key), null)
        }
        if (code !in 200..299) throw problem(ai, code, text)
    }

    /** [m4a] is base64 audio, or null for a text-only question. */
    fun ask(ai: Ai, key: String, system: String, prompt: String, schema: JSONObject, m4a: String?): AiAnswer = when (ai) {
        Ai.ASTRA -> openAi(ai, key, system, prompt, schema, m4a)
        Ai.GEMINI -> gemini(ai, key, system, prompt, schema, m4a)
    }

    private fun openAi(ai: Ai, key: String, system: String, prompt: String, schema: JSONObject, m4a: String?): AiAnswer {
        val content = JSONArray()
        if (m4a != null) content.put(JSONObject().put("type", "input_audio").put("audio_url", "data:audio/mp4;base64,$m4a"))
        content.put(JSONObject().put("type", "input_text").put("text", prompt))
        val body = JSONObject().put("model", ai.model).put("store", false).put("max_output_tokens", MAX_OUT)
            .put("reasoning", JSONObject().put("effort", "medium"))
            .put("input", JSONArray().put(JSONObject().put("role", "system").put("content", system)).put(JSONObject().put("role", "user").put("content", content)))
            .put("text", JSONObject().put("format", JSONObject().put("type", "json_schema").put("name", "music_taste").put("strict", true).put("schema", schema)))
        val (code, text) = http("POST", "https://api.openai.com/v1/responses", mapOf("Authorization" to "Bearer $key"), body.toString())
        if (code !in 200..299) throw problem(ai, code, text)
        val r = JSONObject(text)
        if (r.optString("status") == "incomplete") throw IOException("${ai.label} hit the cost limit before finishing. Please try again.")
        val sb = StringBuilder()
        val out = r.getJSONArray("output")
        for (i in 0 until out.length()) {
            val c = out.getJSONObject(i).takeIf { it.optString("type") == "message" }?.optJSONArray("content") ?: continue
            for (k in 0 until c.length()) c.getJSONObject(k).let {
                if (it.optString("type") == "refusal") throw IOException("${ai.label} would not answer about this song.")
                if (it.optString("type") == "output_text") sb.append(it.getString("text"))
            }
        }
        return parse(ai, sb.toString(), r.optJSONObject("usage")?.optInt("output_tokens") ?: 0)
    }

    private fun gemini(ai: Ai, key: String, system: String, prompt: String, schema: JSONObject, m4a: String?): AiAnswer {
        val parts = JSONArray()
        if (m4a != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/m4a").put("data", m4a)))
        parts.put(JSONObject().put("text", prompt))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("maxOutputTokens", MAX_OUT)
                .put("responseFormat", JSONObject().put("text", JSONObject().put("mimeType", "application/json").put("schema", schema))))
        val (code, text) = http("POST", "https://generativelanguage.googleapis.com/v1beta/models/${ai.model}:generateContent", mapOf("x-goog-api-key" to key), body.toString())
        if (code !in 200..299) throw problem(ai, code, text)
        val r = JSONObject(text)
        val cand = r.optJSONArray("candidates")?.optJSONObject(0) ?: throw IOException("${ai.label} would not answer about this song.")
        if (cand.optString("finishReason") == "MAX_TOKENS") throw IOException("${ai.label} hit the cost limit before finishing. Please try again.")
        val p = cand.optJSONObject("content")?.optJSONArray("parts") ?: throw IOException("${ai.label} would not answer about this song.")
        val sb = StringBuilder()
        for (i in 0 until p.length()) p.getJSONObject(i).let { if (!it.optBoolean("thought")) sb.append(it.optString("text")) }
        val u = r.optJSONObject("usageMetadata")
        return parse(ai, sb.toString(), (u?.optInt("candidatesTokenCount") ?: 0) + (u?.optInt("thoughtsTokenCount") ?: 0))
    }

    private fun parse(ai: Ai, text: String, out: Int): AiAnswer {
        val a = text.indexOf('{'); val b = text.lastIndexOf('}')
        if (a < 0 || b < a) throw IOException("${ai.label} sent back an empty answer. Please try again.")
        return AiAnswer(try { JSONObject(text.substring(a, b + 1)) } catch (e: org.json.JSONException) { throw IOException("${ai.label} sent back a garbled answer. Please try again.") }, out)
    }

    private fun problem(ai: Ai, code: Int, text: String): IOException {
        val err = runCatching { JSONObject(text).getJSONObject("error") }.getOrNull()
        val msg = err?.optString("message").orEmpty()
        val low = text.lowercase()
        return IOException(when {
            code == 401 || "api_key_invalid" in low || "api key not valid" in low -> "${ai.company} did not accept the key. Check it in Settings."
            "insufficient_quota" in low || code == 402 || "billing" in low -> "Your ${ai.company} account has no credit or billing is off. Add credit on their website, then try again."
            code == 429 -> "${ai.company} says too many requests, or you've reached your limit. Wait a minute and try again."
            code == 403 || code == 404 -> "Your ${ai.company} key can't use ${ai.label} yet. ${msg.take(160)}"
            code >= 500 -> "${ai.company} is having trouble right now. Try again shortly."
            else -> "${ai.company} said: ${msg.take(200).ifBlank { "error $code" }}"
        })
    }
}
