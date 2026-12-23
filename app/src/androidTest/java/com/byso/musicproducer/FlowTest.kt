package com.byso.musicproducer

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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
        rule.waitUntil(5000) { Library.song(id)!!.hits.size == 1 }
        assertTrue("player did not move: ${Library.song(id)!!.hits}", Library.song(id)!!.hits[0] > 500)
        rule.onNodeWithText("Pause").performClick()
        scrollTo("Drums")
        shot("6-instruments")
        rule.onAllNodesWithText("Save").onFirst().performClick()
        rule.waitUntil(10_000) { Library.clips.value.size == 1 }
        assertEquals(10_000L, Library.clips.value[0].lengthMs)
        Library.exportToMusic(Library.clipFile(Library.clips.value[0].id), "ci test")
        inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        rule.waitUntil(5000) { rule.onAllNodesWithText("Inspiration").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Inspiration").performClick()
        shot("7-inspiration")
        rule.onNodeWithText("Play").performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("Stop").fetchSemanticsNodes().isNotEmpty() }
    }
}
