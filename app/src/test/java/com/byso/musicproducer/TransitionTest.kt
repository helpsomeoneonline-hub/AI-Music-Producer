package com.byso.musicproducer
import com.byso.musicproducer.mix.*
import com.byso.musicproducer.audio.*
import com.byso.musicproducer.split.Stem
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.nio.file.Files

class TransitionTest {
    @Test fun crossingAndFade() {
        val dir=Files.createTempDirectory("studio-test").toFile()
        try {
            val m=Mix().add("a","A",44100L).add("b","B",44100L)
            val a=m.clips.first()
            val b=m.clips.last().copy(x=22050L,afterId=a.id)
            val plan=m.with(b)
            assertEquals(22050L,plan.crossings().single().length)
            assertTrue(m.crossings().isEmpty())
            assertTrue(m.with(b.copy(x=44100L)).crossings().isEmpty())
            assertEquals(22050L,Beat.align(22500L,0.0,0.0,22050.0))
            for (t in m.tracks) {
                val d=File(dir,t.songId).apply{mkdirs()}
                WavWriter(File(d,Stem.BASS.fileName)).use {w-> w.write(ShortArray(88200){ if(t.songId=="a") 8000 else -4000 },88200) }
            }
            for (style in listOf("Smooth","Auto","Bass swap","Beat drop","Instrument swap","DJ blend")) {
                Engine(plan.with(b.copy(style=style))) {File(dir,it.songId)}.use { engine ->
                    val samples=FloatArray(132300)
                    engine.render(0L,samples,66150)
                    assertEquals(8000f,samples[20000],1f)
                    assertEquals(-4000f,samples[110000],1f)
                    assertTrue(samples.all { it.isFinite() })
                    assertTrue((22050..44100).all { kotlin.math.abs(samples[it*2]-samples[it*2-2])<500 })
                }
            }
        } finally {dir.deleteRecursively()}
    }

    @Test fun linkedCopiesAndTrim(){
        val source=Mix().add("x","Bass",88200L).add("y","Drums",88200L)
        val part=Moment("loop",source,11025L,33075L).part()
        assertEquals(22050L,part.end)
        assertEquals(11025L,part.clips.first().off)
        val copied=Mix().paste(part,0L,8)
        assertEquals(16,copied.clips.size)
        assertEquals(176400L,copied.end)
        val c=copied.clips[8]
        assertEquals(1,copied.editRepeat(c,1,0).clips.count{it.muted!=0})
        assertEquals(8,copied.editRepeat(c,1,1).clips.count{it.muted!=0})
        assertEquals(4,copied.editRepeat(c,1,2).clips.count{it.muted!=0})
    }
}
