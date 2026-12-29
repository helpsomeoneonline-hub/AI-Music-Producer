package com.byso.musicproducer

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.byso.musicproducer.audio.*
import com.byso.musicproducer.mix.*
import org.junit.Test
import kotlinx.coroutines.*
import org.junit.Assert.*
import java.io.File

class ScoreTest {
    @Test fun soundAndPicture(){
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        MixStore.open(ctx)
        val orphan=File(ctx.cacheDir,"recovery.mp4")
        inst.context.assets.open("silent.mp4").use { input->orphan.outputStream().use {input.copyTo(it)} }
        val recovered=MixStore.addVideo(Uri.fromFile(orphan))
        MixStore.open(ctx)
        assertEquals(recovered,MixStore.recovery)
        for(audio in listOf(true,false)){
            val name=if(audio)"tools.mp4" else "silent.mp4"
            val f=File(ctx.cacheDir,name)
            inst.context.assets.open(name).use { stream->f.outputStream().use {stream.copyTo(it)} }
            val v=MixStore.addVideo(Uri.fromFile(f))
            val staged=MixStore.staged(Mix(),v)
            assertTrue(staged.videoPending)
            assertTrue(staged.end>0)
            MixStore.save(staged)
            val reopened=MixStore.open(ctx)
            assertEquals(staged,reopened)
            assertTrue(MixStore.video(reopened)!!.exists())
            val m=Score.video(ctx,Mix(),v,true,!audio,true,"Bass",{false},{})
            assertFalse(m.videoPending)
            assertTrue(m.cues.isNotEmpty())
            assertEquals(audio,m.tracks.any{it.role=="original"})
            assertEquals(!audio,m.tracks.any{it.role=="effects"})
            assertEquals(1,m.tracks.count{it.role=="music"})
            val restored=Mix.from(m.toJson())
            assertEquals(m,restored)
            Engine(m,MixStore::stems).use{ e->
                val block=FloatArray(8192)
                e.render(RATE.toLong(),block,4096)
                assertTrue(block.maxOrNull()!!>40f)
                if(audio){
                    val solo=FloatArray(8192)
                    e.render(RATE.toLong(),solo,4096,m.tracks.first().id to com.byso.musicproducer.split.Stem.VOCALS.ordinal)
                    assertTrue(solo.maxOrNull()!!>40f)
                }
            }
            MixStore.save(m)
            assertEquals(m,MixStore.open(ctx))
            MixExport.run(MixExport.Kind.VIDEO,"Check-"+name,m,{false},{})
            if(!audio)runBlocking {
                val scope=CoroutineScope(Dispatchers.Main+SupervisorJob())
                val ui=withContext(Dispatchers.Main){MixUi(ctx,scope,m)}
                val job=withContext(Dispatchers.Main){ui.generateVideo(Uri.fromFile(f),true,false,true)}
                job.join()
                assertNull(ui.problem)
                assertNotNull(ui.mix.video)
                assertNotEquals(v,ui.mix.video)
                assertFalse(ui.mix.videoPending)
                withContext(Dispatchers.Main){ui.close();scope.cancel()}
                assertEquals(ui.mix,MixStore.open(ctx))
            }
        }
    }
}

