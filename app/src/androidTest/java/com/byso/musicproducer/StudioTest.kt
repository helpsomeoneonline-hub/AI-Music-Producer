package com.byso.musicproducer

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.byso.musicproducer.audio.RATE
import com.byso.musicproducer.audio.WavWriter
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.mix.Mix
import com.byso.musicproducer.mix.MixStore
import com.byso.musicproducer.split.Stem
import com.byso.musicproducer.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Every control on the one-screen Studio, by touch, with two made-up songs. */
class StudioTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext

    private fun shot(name: String) {
        rule.waitForIdle(); Thread.sleep(500)
        val b = inst.uiAutomation.takeScreenshot() ?: return
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.let { File(it, "$name.jpg") }.outputStream().use {
            Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), 400, 400 * b.height / b.width, true).compress(Bitmap.CompressFormat.JPEG, 72, it)
        }
    }
    private fun any(d: String) = rule.onAllNodes(hasContentDescription(d, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun text(t: String) = rule.onAllNodes(hasText(t, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun until(what: String, ms: Long = 20_000, f: () -> Boolean) = try { rule.waitUntil(ms) { f() } } catch (e: Throwable) { shot("fail"); throw AssertionError("Waited for: $what", e) }
    private fun find(d: String) = rule.onAllNodes(hasContentDescription(d)).onFirst()
    private fun press(d: String) { until(d) { any(d) }; runCatching { find(d).performScrollTo() }; find(d).performTouchInput { down(center); advanceEventTime(60); up() }; rule.waitForIdle() }
    private fun slide(d: String, ax: Float, bx: Float, ay: Float = 0.6f, by: Float = 0.6f) { runCatching { find(d).performScrollTo() }; find(d).performTouchInput { down(Offset(width * ax, height * ay)); for (i in 1..12) moveTo(Offset(width * (ax + (bx - ax) * i / 12), height * (ay + (by - ay) * i / 12))); up() }; rule.waitForIdle() }
    /** The saved mix, once nothing is still being worked out. */
    private fun mix(): Mix {
        val f = File(ctx.filesDir, "mix/mix.json"); var was = ""; val end = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < end) { rule.waitForIdle(); Thread.sleep(900); if (any("Stop")) { was = ""; continue }; val now = f.readText(); if (now == was) break; was = now }
        return Mix.from(org.json.JSONObject(f.readText()))
    }

    private fun song(name: String, hz: Double): String {
        val n = RATE * 20
        fun part(s: Stem, f: (Double, Double) -> Double) = File(ctx.cacheDir, "$name-${s.name}.wav").also { file ->
            WavWriter(file).use { w -> val a = ShortArray(n * 2); for (i in 0 until n) { val v = (f((i % (RATE / 2)) / RATE.toDouble(), i / RATE.toDouble()) * 20000).toInt().toShort(); a[i * 2] = v; a[i * 2 + 1] = v }; w.write(a, a.size) }
        }
        val files = mapOf(
            Stem.DRUMS to part(Stem.DRUMS) { t, _ -> 0.7 * sin(2 * PI * 60 * t) * exp(-t * 14) }, Stem.BASS to part(Stem.BASS) { _, u -> 0.25 * sin(2 * PI * hz * u) },
            Stem.VOCALS to part(Stem.VOCALS) { t, u -> 0.25 * sin(2 * PI * hz * 4 * doubleArrayOf(1.0, 1.25, 1.5, 1.25, 1.125, 1.5, 1.6667, 1.5)[(u * 2).toInt() % 8] * t) * minOf(1.0, t * 50, (0.47 - t).coerceAtLeast(0.0) * 30) },
        )
        return Library.addRendered(name, files, n.toLong()).id
    }

    @Test fun everyControl() {
        val a = song("Sunset Road", 55.0); val b = song("Island Night", 73.4)
        MixStore.open(ctx)
        val len = RATE * 20L
        var m = Mix().add(a, "Sunset Road", len).add(b, "Island Night", len)
        m = m.with(m.clips[1].copy(x = RATE * 15L)); MixStore.save(m)
        ActivityScenario.launch(MainActivity::class.java)
        until("the mix") { any("Song 2, Island Night") }; Thread.sleep(2500); shot("01-studio")

        // Moving a song sideways moves it. Sliding up or down only scrolls.
        slide("Song 2, Island Night", 0.6f, 0.5f); val moved = mix().clips[1].x; assertTrue("not moved: $moved", moved < RATE * 14L)
        slide("Song 2, Island Night", 0.6f, 0.61f, 0.8f, -0.6f); assertEquals(moved, mix().clips[1].x)
        press("Undo"); assertEquals(RATE * 15L, mix().clips[1].x); press("Redo"); assertEquals(moved, mix().clips[1].x)

        // Sound
        press("Song 1, Sunset Road"); press("Drums part"); assertEquals(false, mix().tracks[0].on[Stem.DRUMS.ordinal]); shot("02-parts")
        press("Only Bass".takeIf { any(it) } ?: "Only Drums"); shot("03-only"); press("Undo"); press("Undo")
        assertTrue(mix().tracks[0].on.all { it })
        slide("Drums amount", 0.9f, 0.4f, 0.5f, 0.5f); assertTrue("volume", mix().tracks[0].vol[Stem.DRUMS.ordinal] in 25..60)
        press("Speed & key"); press("Higher key"); shot("04-speed"); until("key change", 120_000) { Thread.sleep(400); !any("Stop") && mix().tracks[0].key == 1 }
        press("Fades"); slide("Fade in amount", 0.05f, 0.5f, 0.5f, 0.5f); assertTrue(mix().tracks[0].fadeIn > 10); shot("05-fades"); press("Parts")

        // Cut
        press("Cut"); shot("06-cut"); slide("Timeline", 0.02f, 0.2f, 0.5f, 0.5f)
        press("Split here"); assertEquals(2, mix().clips.count { it.track == m.tracks[0].id }); press("Undo")
        press("Cut a piece out"); press("Start here"); slide("Timeline", 0.2f, 0.3f, 0.5f, 0.5f); press("End here"); shot("07-cut-piece"); press("Cut it out")
        assertEquals(2, mix().clips.count { it.track == m.tracks[0].id }); press("Undo"); press("Done cutting"); press("Later"); press("Undo"); press("Snap is on"); press("Snap is off")

        // Blend
        press("Blend into Island Night"); press("Beat drop"); shot("08-blend"); assertEquals("Beat drop", mix().clips.last().style)
        press("Hear it"); until("playing") { any("Pause mix") }; Thread.sleep(1500); press("Pause mix"); until("paused") { any("Play mix") }
        press("Whole mix"); shot("09-blend-whole"); press("Back to this join")

        // Ideas
        press("Ideas"); shot("10-ideas"); val before = mix().tracks.size
        press("Add a drum fill"); until("a drum fill", 90_000) { mix().tracks.size == before + 1 }; press("What does it need?"); shot("11-tip")
        press("Coach: Ask"); until("coach") { text("Producer coach") }; shot("12-coach"); rule.onAllNodes(hasText("Done")).onFirst().performClick()

        // Like, then use the liked part
        press("Song 1, Sunset Road"); rule.onAllNodes(hasText("Like")).onFirst().performClick(); until("liked") { ctx.getSharedPreferences("moments", 0).all.keys.any { it.startsWith("m") } }
        press("Add"); shot("13-add-songs"); press("Liked"); until("a liked card") { any("+ Add at the line") || any("to mix") }; shot("14-liked")
        val n = mix().tracks.size; rule.onAllNodes(hasText("+ Add at the line")).onFirst().performClick(); assertTrue(mix().tracks.size > n); press("Undo"); assertEquals(n, mix().tracks.size)
        press("Hum"); shot("15-hum"); press("Video"); shot("16-video")

        // Beat, made by the real beat maker
        press("Beat"); until("the beat maker", 60_000) { text("Make a beat") }; press("Dancehall"); press("Make a beat"); Thread.sleep(4000); shot("17-beat")
        val k = mix().tracks.size; press("Use this beat"); until("a beat in the mix", 60_000) { mix().tracks.size == k + 1 }
        assertTrue(mix().tracks.last().title.startsWith("Beat ·")); assertTrue("beat length", mix().tracks.last().src > RATE * 20L); shot("18-beat-added")

        // A new song out of two others, then another take, then the safer kind
        for (id in listOf(a, b)) File(Library.dir(id), "song.json").let { f -> f.writeText(f.readText().replace("Made in this app", "Test band")) }
        Library.init(ctx)
        press("Songs"); press("Make a song from my songs"); shot("27-remix"); if (rule.onAllNodes(hasText("1.  Sunset Road")).fetchSemanticsNodes().isEmpty()) rule.onAllNodes(hasText("Sunset Road", substring = true)).onFirst().performClick()
        rule.onAllNodes(hasText("Island Night")).onLast().performClick(); press("Both"); shot("28-remix-two"); press("15 seconds"); press("Make it")
        until("a new song", 120_000) { any("Try another") }; shot("29-remixed")
        val r = mix().tracks.last(); assertTrue(r.title, r.title.startsWith("Remix ·") && "Sunset Road" in r.title && "Island Night" in r.title)
        assertTrue("originals off", mix().tracks.filter { it.songId == a || it.songId == b }.all { t -> t.on.none { it } }); assertTrue(r.src in RATE * 12L..RATE * 19L)
        val had = mix().tracks.size; press("Try another"); until("another take", 120_000) { !any("Stop") && mix().tracks.last().songId != r.songId }; assertEquals(had, mix().tracks.size)
        press("Play mix"); Thread.sleep(1500); press("Pause mix")
        press("Undo"); press("Undo"); assertEquals(k + 1, mix().tracks.size); assertTrue(mix().tracks[0].on.all { it }); press("Song ${k + 1}, ${mix().tracks.last().title}")

        // Remove, then bring back
        press("Remove track ${k + 1} from mix"); assertEquals(k, mix().tracks.size); press("Undo"); assertEquals(k + 1, mix().tracks.size)
        press("Add"); shot("19-tray"); press("Add"); shot("20-tray-hidden"); press("Sound"); press("Zoom"); press("Zoom"); shot("21-zoom"); press("Zoom"); press("Zoom")

        // Save
        press("Save"); shot("22-save"); press("Save M4A"); until("saved", 120_000) { text("Saved in Music") }; press("Close"); rule.waitForIdle()
        if (any("Save M4A")) press("Close")

        // The other areas, and back
        press("Menu"); shot("23-menu"); rule.onAllNodes(hasText("My songs")).onFirst().performClick(); until("library") { text("Back to my mix") }; shot("24-library")
        rule.onAllNodes(hasText("Back to my mix", substring = true)).onFirst().performClick(); until("the mix again") { any("Song 2, Island Night") }
        press("Menu"); rule.onAllNodes(hasText("My Taste")).onFirst().performClick(); until("taste") { text("Back to my mix") }; shot("25-taste")
        rule.onAllNodes(hasText("Back to my mix", substring = true)).onFirst().performClick(); until("the mix again") { any("Song 2, Island Night") }
        press("Menu"); rule.onAllNodes(hasText("Beat maker, all controls")).onFirst().performClick(); Thread.sleep(9000); shot("26-beat-maker"); press("Back to my mix"); until("the mix again") { any("Song 2, Island Night") }
        assertNotNull(mix())
    }

    /** A video with scene changes plus two songs: the new song fits the picture and saves as a video. */
    @Test fun videoAndTwoSongs() {
        val ids = listOf(song("Sunset Road", 55.0), song("Island Night", 73.4))
        for (id in ids) File(Library.dir(id), "song.json").let { f -> f.writeText(f.readText().replace("Made in this app", "Test band")) }
        Library.init(ctx); MixStore.open(ctx)
        val mp4 = File(ctx.cacheDir, "cuts.mp4").apply { outputStream().use { o -> inst.context.assets.open("cuts.mp4").use { it.copyTo(o) } } }
        val name = MixStore.addVideo(android.net.Uri.fromFile(mp4))
        val scored = com.byso.musicproducer.mix.Score.video(ctx, MixStore.staged(Mix(), name), name, true, false, true, "Balanced", { false }) {}
        assertEquals("scene changes ${scored.cues}", 2, scored.cues.size); MixStore.save(scored)
        ActivityScenario.launch(MainActivity::class.java)
        press("Add"); press("Songs"); press("Make a song from my songs"); until("the songs") { rule.onAllNodes(hasText("Sunset Road")).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasText("Sunset Road")).onLast().performClick(); rule.onAllNodes(hasText("Island Night")).onLast().performClick()
        press("Song 2"); assertTrue(text("to match your video and its 2 big moments")); shot("40-video-sheet"); press("Make it")
        until("a new song", 120_000) { any("Try another") }; shot("41-video-remixed")
        val m = mix(); assertEquals(1, m.tracks.size); assertEquals(m.videoFrames, m.tracks[0].src); assertEquals(0L, m.clips[0].x); assertEquals(scored.cues, m.cues)
        press("Play mix"); Thread.sleep(4000); shot("42-video-playing"); press("Pause mix")
        press("Try another"); until("another", 120_000) { !any("Stop") && mix().tracks[0].songId != m.tracks[0].songId }; assertEquals(1, mix().tracks.size)
        press("Add"); press("Songs"); press("Make a song from my songs"); press("Same feel"); shot("43-same-feel"); press("Make it")
        until("same feel", 120_000) { !any("Stop") && mix().tracks.single().title.startsWith("Same feel") }
        press("Add"); press("Songs"); press("Make a song from my songs"); press("Same melody"); shot("45-melody"); press("Violin"); press("Reggae"); shot("46-melody-picked"); press("Make it")
        until("the melody", 180_000) { !any("Stop") && mix().tracks.single().title.startsWith("Violin ·") }; shot("47-melody-done")
        mix().tracks.single().let { assertTrue(it.title.endsWith("Reggae")); assertEquals(false, it.on[Stem.VOCALS.ordinal]); assertTrue(it.on[Stem.OTHER.ordinal]); assertEquals(m.videoFrames, it.src) }
        val was = mix().tracks.single().songId; press("Try another"); until("another melody", 180_000) { !any("Stop") && mix().tracks.single().let { it.songId != was && it.title.startsWith("Violin ·") } }
        press("Save"); press("Save video".takeIf { any(it) } ?: com.byso.musicproducer.mix.MixExport.Kind.VIDEO.action); until("saved", 180_000) { text("Saved in ") }; shot("44-saved")
    }
}
