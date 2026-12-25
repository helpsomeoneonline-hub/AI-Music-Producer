package com.byso.musicproducer

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.platform.app.InstrumentationRegistry
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.split.SplitService
import com.byso.musicproducer.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Whole journey on a real Android system: add, download AI, split, play, mark, save. */
class FlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()

    private fun shot(name: String) {
        rule.waitForIdle(); Thread.sleep(600)
        val dir = File(inst.targetContext.getExternalFilesDir(null), "shots").apply { mkdirs() }
        val b = inst.uiAutomation.takeScreenshot()
        File(dir, "$name.jpg").outputStream().use {
            Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), 480, 480 * b.height / b.width, true).compress(Bitmap.CompressFormat.JPEG, 80, it)
        }
    }
    private fun scrollTo(t: String) = rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(hasText(t))

    /** Lifts the target clear of the bottom bar. */
    private fun swipe() = rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performTouchInput { swipeUp(centerY, centerY / 2) }

    @Test fun wholeJourney() {
        val ctx = inst.targetContext
        shot("1-empty")
        val f = File(ctx.cacheDir, "Test_Beat.src")
        WavWriter(f).use { w ->
            val n = RATE * 12; val s = ShortArray(n * 2)
            for (i in 0 until n) {
                val t = (i % (RATE / 2)) / RATE.toDouble(); val u = i / RATE.toDouble()
                val v = 0.5 * sin(2 * PI * 55 * t) * exp(-t * 12) + 0.2 * sin(2 * PI * 82.4 * u) + 0.1 * sin(2 * PI * 440 * u) * exp(-t * 4)
                val x = (v * 32000).toInt().toShort(); s[i * 2] = x; s[i * 2 + 1] = x
            }
            w.write(s, s.size)
        }
        val id = Library.add(Uri.fromFile(f)).id
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Open").fetchSemanticsNodes().isNotEmpty() }
        shot("2-library")
        rule.onAllNodesWithText("Open").onFirst().performClick()
        rule.waitUntil(30_000) { rule.onAllNodesWithText("Play").fetchSemanticsNodes().isNotEmpty() }
        shot("3-song")

        SplitService.start(ctx, id, 0)
        Thread.sleep(8000)
        shot("4-splitting")
        val end = System.currentTimeMillis() + 15 * 60_000
        while (SplitService.job.value != null && System.currentTimeMillis() < end) Thread.sleep(500)
        assertNull(SplitService.error.value)
        val song = Library.song(id)!!
        assertTrue("not split", song.isSplit)
        println("emulator split 12 s in ${song.splitTookMs} ms")
        assertTrue(kotlin.math.abs(song.splitMs - 12_000) < 100)

        rule.waitUntil(20_000) { rule.onAllNodesWithText("Play").fetchSemanticsNodes().isNotEmpty() }
        shot("5-mixer")
        rule.onNodeWithText("Play").performClick()
        Thread.sleep(3000)
        rule.onNodeWithText("THIS PART HITS!").performClick()
        rule.waitUntil(20_000) { Library.song(id)!!.hits.size == 1 }
        assertTrue("player did not move: ${Library.song(id)!!.hits}", Library.song(id)!!.hits[0] > 500)
        rule.onNodeWithText("Pause").performClick()
        scrollTo("Drums")
        shot("6-instruments")
        rule.onAllNodesWithText("Save").onFirst().performClick()
        rule.waitUntil(10_000) { Library.clips.value.size == 1 }
        assertEquals(10_000L, Library.clips.value[0].lengthMs)
        Library.exportToMusic(Library.clipFile(Library.clips.value[0].id), "ci test")
        whyAndTaste(ctx, id)
        inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Inspiration").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Inspiration").performClick()
        shot("7-inspiration")
        rule.onNodeWithText("Play").performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Stop").fetchSemanticsNodes().isNotEmpty() }
        mixer(ctx, id)
    }

    /** Two songs in the new mixer: blend, remove a part, play, and save every kind of sound file. */
    private fun mixer(ctx: android.content.Context, id: String) {
        fun tap(d: String) = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(d)).onFirst().performClick()
        fun idle() { Thread.sleep(500); rule.waitUntil(180_000) { rule.onAllNodesWithText("Stop").fetchSemanticsNodes().isEmpty() } }
        rule.onNodeWithText("Mixer").performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Your mix is empty").fetchSemanticsNodes().isNotEmpty() }
        shot("16-mixer-empty")
        tap("Songs")
        repeat(2) {
            val add = androidx.compose.ui.test.hasContentDescription("Add ${Library.song(id)!!.title} to mix")
            rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(add); swipe()
            rule.onAllNodes(add).onFirst().performClick(); idle()
        }
        shot("17-mixer-songs")
        inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        rule.waitUntil(20_000) { rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Voice, Song 2")).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(3000); tap("Drums, Song 1"); shot("18-mixer")
        tap("Play mix")
        fun has(d: String) = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(d)).fetchSemanticsNodes().isNotEmpty()
        rule.waitUntil(10_000) { has("Pause mix") }
        rule.waitUntil(20_000) { rule.onAllNodesWithText("0:0", substring = true).fetchSemanticsNodes().none { n -> n.config[androidx.compose.ui.semantics.SemanticsProperties.Text].any { it.text.startsWith("0:00") || it.text.startsWith("0:01") } } }
        // Scrolling by finger while it plays: forward and back on a track, then back to the start on the ruler.
        fun slide(d: String, a: Float, b: Float) = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(d)).onFirst().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * a, centerY)); for (i in 1..10) moveTo(androidx.compose.ui.geometry.Offset(width * (a + (b - a) * i / 10), centerY)); up() }
        fun at(): Double { rule.mainClock.advanceTimeBy(200); return rule.onNode(androidx.compose.ui.test.SemanticsMatcher("clock") { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.any { Regex("\\d:\\d\\d\\.\\d").matches(it.text) } == true }).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].first().text.substringAfter(':').toDouble() }
        val track = "Song 1, ${Library.song(id)!!.title}"
        slide(track, 0.05f, 0.27f); val far = at(); slide(track, 0.27f, 0.1f); val near = at(); slide("Timeline", 0.1f, 0f); val start = at()
        println("emulator facts scroll $far $near $start")
        assertTrue("scroll on a track: $far $near $start", far in 7.0..11.5 && near in 2.5..5.5 && start < 2.5)
        tap("Pause mix"); rule.waitUntil(10_000) { has("Play mix") }; shot("19-mixer-played")
        // Cut between two marked points, then bring it back.
        fun pieces(): List<Pair<Long, Long>> { rule.mainClock.advanceTimeBy(500); rule.waitForIdle(); Thread.sleep(1500); return com.byso.musicproducer.mix.Mix.from(org.json.JSONObject(File(ctx.filesDir, "mix/mix.json").readText())).let { m -> m.clips.filter { it.track == m.tracks[0].id }.sortedBy { it.x }.map { it.x to it.end } } }
        val whole = pieces(); assertEquals(1, whole.size)
        tap("Cut"); slide("Timeline", 0.05f, 0.1f); tap("Start of cut at the line"); slide("Timeline", 0.1f, 0.2f)
        tap("Zoom"); tap("Zoom"); tap("Nudge later"); tap("End of cut at the line"); shot("22-cut-marks"); tap("Cut out between the marks")
        val two = pieces(); println("emulator facts cut $two"); assertEquals(2, two.size); assertTrue("cut at $two", kotlin.math.abs(two[0].second / 44100.0 - 3.0) < 0.3 && kotlin.math.abs(two[1].first / 44100.0 - 6.1) < 0.3)
        shot("23-cut-done"); tap("Undo"); assertEquals(whole, pieces()); tap("Move"); tap("Zoom"); tap("Zoom")
        rule.waitForIdle(); Thread.sleep(1500)
        val m = com.byso.musicproducer.mix.Mix.from(org.json.JSONObject(File(ctx.filesDir, "mix/mix.json").readText()))
        assertEquals(2, m.tracks.size); assertTrue("Smart Blend did not run", m.tracks[1].matched); assertTrue("scrolling moved a song", m.clips.minOf { it.x } == 0L)
        tap("Adjust"); shot("20-adjust"); inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); rule.waitForIdle()
        tap("Export"); shot("21-export"); inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK); rule.waitForIdle()
        for (k in com.byso.musicproducer.mix.MixExport.Kind.entries) if (k != com.byso.musicproducer.mix.MixExport.Kind.VIDEO)
            assertTrue("Music" in com.byso.musicproducer.mix.MixExport.run(k, "ci mix", m, { false }) {})
    }

    /** The "why" journey with a stand-in for the AI, so no key or money is needed. */
    private fun whyAndTaste(ctx: android.content.Context, id: String) {
        var audio = ByteArray(0)
        val whyText = org.json.JSONObject("""{"headline":"The deep drum lands before anything else, and the bass never lets go.","instant_hook_at_seconds":0,"instant_hook":"A heavy, round drum hits on the very first beat with nothing in front of it.","reasons":[{"title":"The drum hits you first","explanation":"There is no slow build. The low drum is there from the first moment.","at_seconds":0},{"title":"One bass note that stays","explanation":"The bass holds under everything, so the song feels steady.","at_seconds":4},{"title":"Plenty of space","explanation":"Only three sounds are playing, so each one stands out.","at_seconds":-1}],"recipe":["Drum on the first beat","Long, steady bass note","Few sounds at once","About 120 beats a minute"],"taste_match_percent":0,"confidence":"low"}""").toString()
        val tasteText = org.json.JSONObject("""{"headline":"You like songs that hit straight away and keep a heavy, steady bottom end.","loves":[{"title":"No waiting","explanation":"All 3 liked songs are at full energy within a second."},{"title":"Deep, held bass","explanation":"The bass stays under the whole song in all 3."}],"avoids":[],"why_so_instantly":"The drum and bass land together in the first second, so there is nothing to wait for.","try_next":"Add a song you like that starts slowly. It will show if the fast start really matters to you.","confidence":"low"}""").toString()
        com.byso.musicproducer.taste.Taste.client = com.byso.musicproducer.taste.AiClient { m, _, h, b ->
            if (h.containsKey("x-goog-api-key")) return@AiClient 429 to """{"error":{"message":"Quota exceeded for sk-leak-12345"}}"""
            assertEquals("Bearer sk-test-key", h["Authorization"])
            if (m == "GET") 200 to "{}" else {
                val c = org.json.JSONObject(b!!).getJSONArray("input").getJSONObject(1).getJSONArray("content")
                val withAudio = c.getJSONObject(0).getString("type") == "input_audio"
                if (withAudio) audio = android.util.Base64.decode(c.getJSONObject(0).getString("audio_url").substringAfter("base64,"), 0)
                Thread.sleep(500)
                val out = org.json.JSONArray().put(org.json.JSONObject().put("type", "message").put("content", org.json.JSONArray().put(org.json.JSONObject().put("type", "output_text").put("text", if (withAudio) whyText else tasteText))))
                200 to org.json.JSONObject().put("status", "completed").put("output", out).put("usage", org.json.JSONObject().put("output_tokens", 900)).toString()
            }
        }
        // Key goes in through the real Settings screen.
        inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        // A slow test phone can miss the first press.
        runCatching { rule.waitUntil(8_000) { rule.onAllNodesWithText("Settings").fetchSemanticsNodes().isNotEmpty() } }.onFailure { inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK) }
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Settings").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Paste your OpenAI key").performTextInput("sk-test-key")
        rule.onAllNodesWithText("Save").onFirst().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("The key works.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("sk-test-key", com.byso.musicproducer.taste.Keys.get(ctx, com.byso.musicproducer.taste.Ai.ASTRA))
        assertTrue("key stored in the open", ctx.getSharedPreferences("keys", 0).all.values.none { "sk-test" in it.toString() })
        inst.uiAutomation.executeShellCommand("input keyevent 111").close(); Thread.sleep(800)
        shot("8-settings")
        rule.onNodeWithText("My Songs").performClick()
        rule.onAllNodesWithText("I like it").onFirst().performClick()
        shot("9-rated")
        rule.onAllNodesWithText("Open").onFirst().performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Play").fetchSemanticsNodes().isNotEmpty() }
        scrollTo("Tell me why"); rule.onNodeWithText("Tell me why").performClick()
        shot("10-ask")
        rule.onNodeWithText("Send").performClick()
        rule.waitUntil(90_000) { com.byso.musicproducer.taste.Taste.busy.value == null }
        assertNull(com.byso.musicproducer.taste.Taste.error.value)
        // The audio really is an M4A of the whole song.
        val f = File(ctx.cacheDir, "check.m4a").apply { writeBytes(audio) }
        val r = android.media.MediaMetadataRetriever(); r.setDataSource(f.path)
        val ms = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong(); r.release()
        assertTrue("audio is $ms ms", kotlin.math.abs(ms - 12_000) < 300)
        val facts = org.json.JSONObject(File(Library.dir(id), "facts.json").readText())
        println("emulator facts $facts")
        assertTrue(facts.has("instruments")); assertEquals(1, facts.getJSONArray("moments_the_listener_tapped").length())
        rule.waitUntil(20_000) { rule.onAllNodesWithText("The recipe").fetchSemanticsNodes().isNotEmpty() }
        scrollTo("Why I like it"); shot("11-why")
        rule.onAllNodesWithText("Right").onFirst().performClick()
        rule.waitUntil(20_000) { com.byso.musicproducer.taste.Taste.whys.value[id]!![com.byso.musicproducer.taste.Ai.ASTRA]!!.reasons[0].mark == 1 }
        // Switch AI: Astra's answer hides, Gemini fails, and the failure is explained in Diagnostics.
        val gem = com.byso.musicproducer.taste.Ai.GEMINI
        assertEquals("ci-built-in-key", com.byso.musicproducer.taste.Keys.get(ctx, gem)) // from the build
        assertEquals("a [key] b", com.byso.musicproducer.diag.Diag.clean("a ci-built-in-key b"))
        com.byso.musicproducer.taste.Keys.save(ctx, gem, "g-test")
        assertEquals("g-test", com.byso.musicproducer.taste.Keys.get(ctx, gem)) // typed one wins
        rule.onNodeWithText("Gemini 4 Argon").performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Tell me why").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Tell me why").performClick(); rule.onNodeWithText("Send").performClick()
        rule.waitUntil(60_000) { com.byso.musicproducer.taste.Taste.error.value != null }
        shot("13-switched")
        com.byso.musicproducer.taste.Taste.clearError()
        rule.onNodeWithText("Astra 6.3").performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithText("The recipe").fetchSemanticsNodes().isNotEmpty() }
        val pr = com.byso.musicproducer.diag.Diag.entries.value.first { it.isProblem }
        assertTrue(pr.toString(), "too many requests" in pr.what && pr.fix.isNotBlank())
        com.byso.musicproducer.diag.Diag.runChecks()
        val cs = com.byso.musicproducer.diag.Diag.checks.value; println("emulator facts checks $cs")
        assertEquals(10, cs.size)
        assertTrue(cs.first { it.name == "Splitting AI model" }.state == com.byso.musicproducer.diag.State.OK)
        val rep = com.byso.musicproducer.diag.Diag.report()
        assertTrue(rep, "sk-" !in rep && "g-test" !in rep && "Quota exceeded" in rep)
        // Three liked songs unlock the taste profile.
        repeat(2) { val s = Library.add(Uri.fromFile(Library.original(id))); Library.update(s.id) { x -> x.copy(rating = 1) } }
        inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        rule.waitUntil(20_000) { rule.onAllNodesWithText("My Taste").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("My Taste").performClick()
        rule.onNodeWithText("Find my taste").performClick(); rule.onNodeWithText("Send").performClick()
        rule.waitUntil(120_000) { com.byso.musicproducer.taste.Taste.busy.value == null }
        assertNull(com.byso.musicproducer.taste.Taste.error.value)
        shot("12-taste")
        rule.onNodeWithText("Settings").performClick()
        scrollTo("Open diagnostics"); swipe(); rule.onNodeWithText("Open diagnostics").performClick()
        shot("14-diagnostics")
        scrollTo("Technical details"); swipe(); shot("15-problem")
        rule.onNodeWithText("My Songs").performClick()
        rule.onAllNodesWithText("Open").onFirst().performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Back").fetchSemanticsNodes().isNotEmpty() }
    }
}
