package com.byso.musicproducer.mix

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.byso.musicproducer.audio.*
import com.byso.musicproducer.data.*
import com.byso.musicproducer.split.Stem
import java.io.File
import kotlin.math.*
import kotlin.random.Random
import org.json.JSONObject

data class Feel(val bpm:Int=102,val energy:Double=.65,val swing:Double=.08,val bass:Double=.65,val seed:Int=1)

object Score {
    fun feel(ctx:Context, mix:Mix, words:String="", reference:Mix?=null, influence:Float=.35f, seed:Int=Random.nextInt()):Feel {
        val prefs=ctx.getSharedPreferences("studio",0)
        val learned=runCatching{ JSONObject(prefs.getString("loop","")!!).optJSONObject("learn") }.getOrNull()
        val q=words.lowercase()
        val tempo=if(mix.beat>0) RATE*60/mix.beat else learned?.optDouble("tempo",102.0)?:102.0
        val other=reference?.beat?.takeIf {it>0}?.let {RATE*60/it} ?: tempo
        val v=if(reference==null)0.0 else influence.toDouble()
        val energy=when { Regex("quiet|soft|calm|gentle|emotional").containsMatchIn(q)->.36
            Regex("hard|fast|power|drive|aggressive|intense").containsMatchIn(q)->.94
            else->ctx.getSharedPreferences("moments",0).getFloat("energy",.64f).toDouble() }
        val swing=(learned?.optDouble("swing",10.0)?:10.0)/100
        val bass=if(q.contains("bass"))1.0 else (learned?.optDouble("bass",66.0)?:66.0)/100
        return Feel(((1-v)*tempo+other*v+(if(q.contains("fast"))10 else if(q.contains("slow"))-12 else 0)).roundToInt().coerceIn(60,170),energy,swing.coerceIn(0.0,.45),bass.coerceIn(.15,1.0),seed)
    }
    // Render original offline patterns in chunks. Each part has its own edit and export lane.
    fun render(frames:Long,feel:Feel,cues:List<Long>,part:Stem,kind:String,write:(ShortArray,Int)->Unit) {
        val step=RATE*15.0/feel.bpm
        val rng=Random(feel.seed)
        val degrees=intArrayOf(0,2,3,5,7,9,10)
        val root=42+rng.nextInt(7)
        val motif=IntArray(8){degrees[rng.nextInt(degrees.size)]}
        val pattern=BooleanArray(16){it==0 || rng.nextDouble()<.15+feel.energy*.26}
        val mark=cues.sorted()
        val pad=ShortArray(8192)
        var at=0L
        var ci=-1
        var noise=feel.seed or 1
        val tau=2*PI
        fun hz(m:Int)=440.0*2.0.pow((m-69)/12.0)
        val notes=DoubleArray(8){hz(root+motif[it])}
        val sub=DoubleArray(4){hz(root+motif[it*2]-12)}
        val impact=kind=="Peak" || kind=="Drop"
        while(at<frames) {
            val n=minOf(4096L,frames-at).toInt()
            for(i in 0 until n) {
                val p=at+i
                while(ci+1<mark.size && mark[ci+1]<=p)ci++
                val dist=if(ci<0)10.0 else (p-mark[ci])/RATE.toDouble()
                val ahead=if(ci+1<mark.size)(mark[ci+1]-p)/RATE.toDouble() else 10.0
                val f=p.toDouble()/frames
                var j=(p/step).toInt()
                if(j%2==1 && p<(j+feel.swing)*step)j--
                val slot=j%16
                val t=(p-step*(j+(j%2)*feel.swing))/RATE
                val s=step/RATE
                val time=p.toDouble()/RATE
                val beat=time%(4*s)
                val attack=min(1.0,t*280)
                val end=min(1.0,((1+if(j%2==0)feel.swing else -feel.swing)*s-t)*180).coerceAtLeast(0.0)
                noise=noise xor (noise shl 13);noise=noise xor (noise ushr 17);noise=noise xor (noise shl 5)
                val hiss=noise/2147483648.0
                val lift=when(kind){"Before"->.24+.76*f; "Peak"->.26+.74*(1-f);"Drop"->if(time<.11)0.0 else min(1.0,(time-.11)*100);else->.90+.10*sin(f*PI)}
                val value=when(part){
                    Stem.DRUMS->{
                        val kick=if(slot%8==0 || (slot%2==0 && pattern[slot])) sin(tau*(49*t+2.4*(1-exp(-38*t))))*exp(-16*t)*.79 else 0.0
                        val snare=if(slot==4||slot==12) hiss*exp(-23*t)*.43 else 0.0
                        val hats=if(slot%2==0 || feel.energy>.76) hiss*exp(-84*t)*.18 else 0.0
                        (kick+snare+hats)*attack*end
                    }
                    Stem.BASS->{
                        val a=tau*sub[(j/4)%4]*beat
                        (sin(a)+.24*sin(a*2))*exp(-3.8*beat)*min(1.0,beat*120)*min(1.0,(4*s-beat)*100)*feel.bass*.72
                    }
                    Stem.OTHER->hiss*(.27*exp(-4*ahead)+.46*exp(-15*dist))+sin(tau*(70*dist+2*(1-exp(-27*dist))))*.6*exp(-10*dist)
                    else->{
                        val pluck=time%(2*s)
                        val a=tau*notes[(j/2)%8]*2*pluck
                        val tone=(sin(a)+.35*sin(a*2.003)+.18*sin(3*a))*exp(-9*pluck)*min(1.0,pluck*145)*min(1.0,(2*s-pluck)*120)
                        val accent=if(ci<0)0.0 else sin(tau*notes[0]*4*dist)*exp(-5*dist)*.23
                        tone*.29+accent
                    }
                }
                val gain=if(impact)1.0 else .72+.28*feel.energy
                val fade=minOf(1.0,p/155.0,(frames-p)/minOf(RATE*.35,frames*.12))
                val sample=(value*gain*lift*fade*25000).coerceIn(-32000.0,32000.0).toInt().toShort()
                pad[i*2]=sample;pad[i*2+1]=sample
            }
            write(pad,n*2);at+=n
        }
    }
    fun make(ctx:Context,title:String,len:Long,feel:Feel,cues:List<Long>,kind:String,stop:()->Boolean):Song {
        val files=mutableMapOf<Stem,File>()
        try {
            val parts=when(kind){"Effects"->listOf(Stem.OTHER);"Fill"->listOf(Stem.DRUMS);else->listOf(Stem.DRUMS,Stem.BASS,Stem.PIANO)}
            for (stem in parts) {
                val f=File.createTempFile("render",".wav",ctx.cacheDir);files[stem]=f
                WavWriter(f).use { writer -> render(len,feel,cues,stem,kind){ a,n ->MixStore.stopIf(stop());writer.write(a,n)} }
            }
            return Library.addRendered(title,files,len)
        } finally {files.values.forEach {it.delete()}}
    }
    fun attach(m:Mix,s:Song,x:Long,role:String,level:Int=85):Mix {
        val next=m.add(s.id,s.title,MixStore.frames(s.id))
        val t=next.tracks.last()
        val enabled=when(role){
            "speech","original" -> setOf(Stem.VOCALS)
            "effects"->setOf(Stem.OTHER)
            "fill"->setOf(Stem.DRUMS)
            else->setOf(Stem.PIANO,Stem.DRUMS,Stem.BASS)
        }
        return next.with(t.copy(on=Stem.entries.map{it in enabled},vol=List(6){level},role=role,locked=role=="original"))
            .with(next.clips.last().copy(x=x,style="Off"))
    }

    fun accents(m:Mix,frames:Long,weight:Float):List<Long>{
        if(m.end<=0 || weight<=0f)return emptyList()
        val bins=32
        val values=DoubleArray(bins)
        Engine(m,MixStore::stems).use {e->
            val audio=FloatArray(4096)
            for(i in values.indices){
                e.render(m.end*i/bins,audio,2048)
                values[i]=audio.sumOf {abs(it.toDouble())}
            }
        }
        return (1 until bins).sortedByDescending {values[it]-values[it-1]}.take(ceil(8*weight).toInt()).map { frames*it/bins }.sorted()
    }
    fun scan(r:MediaMetadataRetriever,ms:Long,stop:()->Boolean,update:(Float)->Unit):List<Long> {
        val gap=maxOf(125L,ms/220)
        var last:IntArray?=null
        val changes=mutableListOf<Pair<Long,Long>>()
        for(t in 0 until ms step gap) {
            MixStore.stopIf(stop())
            val b=try {r.getScaledFrameAtTime(t*1000,MediaMetadataRetriever.OPTION_CLOSEST,48,48)}
            catch(e:RuntimeException){com.byso.musicproducer.diag.Diag.problem("Video frame scan",e);break}?:continue
            val px=IntArray(b.width*b.height)
            b.getPixels(px,0,b.width,0,0,b.width,b.height);b.recycle()
            val old=last
            if(old!=null && old.size==px.size){
                var change=0L
                for(i in px.indices)for(k in 0..16 step 8)change+=abs(((px[i] shr k) and 255)-((old[i] shr k) and 255))
                if(change>px.size*8L)changes.add(t to change)
            }
            last=px;update(t.toFloat()/ms)
        }
        val selected=mutableListOf<Long>()
        for ((t,_) in changes.sortedByDescending {it.second}) {
            if(selected.all { abs(it-t)>800 })selected.add(t)
            if(selected.size>=minOf(64,1+(ms/2200).toInt()))break
        }
        return selected.sorted().map { it*RATE/1000 }
    }

    fun video(ctx:Context,start:Mix,name:String,music:Boolean,fx:Boolean,keep:Boolean,style:String,stop:()->Boolean,progress:(Float)->Unit):Mix {
        val file=MixStore.video(start.copy(video=name))!!
        val r=MediaMetadataRetriever()
        val frames:Long
        val cues:List<Long>
        try {
            r.setDataSource(file.path)
            val ms=r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?:error("Unknown video length")
            require(ms in 100..21000000L){"Unsupported video length"}
            frames=ms*RATE/1000
            cues=if(music||fx) scan(r,ms,stop){progress(.5f*it)} else emptyList()
        } finally {r.release()}
        com.byso.musicproducer.diag.Diag.note("Video","Motion scan finished, ${cues.size} cues")
        val ex=MediaExtractor()
        val offset=try {
            ex.setDataSource(file.path)
            val track=(0 until ex.trackCount).firstOrNull {ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/")==true}
            track?.let {ex.selectTrack(it);ex.sampleTime.coerceAtLeast(0L)*RATE/1000000}
        }finally{ex.release()}
        var out=start.copy(video=name,cues=cues,videoPending=false,videoFrames=frames)
        for(t in start.tracks.filter {it.role in listOf("original","music","effects")})out=out.drop(t.id)
        if(keep && offset!=null && offset<frames){
            val wav=File.createTempFile("video-sound",".wav",ctx.cacheDir)
            try {
                Decoder.toWav(file,wav,stop)
                val n=WavReader(wav).use { it.frames }
                val original=Library.addRendered("Original video audio",mapOf(Stem.VOCALS to wav),n)
                out=attach(out,original,offset,"original",100)
                out=out.with(out.clips.last().copy(len=minOf(n,frames-offset)))
            }finally{wav.delete()}
        }
        com.byso.musicproducer.diag.Diag.note("Video","Audio read complete. Generating selected layers.")
        progress(.58f)
        val mood=feel(ctx,out,style)
        val tempo=(maxOf(mood.bpm-9,60)..minOf(170,mood.bpm+9)).minByOrNull {b->
            val step=RATE*60.0/b
            cues.sumOf {abs(it/step-round(it/step))}+.035*abs(mood.bpm-b)
        }?:mood.bpm
        if(music) {
            val musicTrack=make(ctx,"Score · $tempo BPM",frames,mood.copy(bpm=tempo),cues,"Score",stop)
            out=attach(out,musicTrack,0,"music",if(keep && offset!=null)45 else 75)
            out=out.copy(beat=RATE*60.0/tempo,beatAt=0.0)
        }
        progress(.9f)
        if(fx)out=attach(out,make(ctx,"Motion effects",frames,mood,cues,"Effects",stop),0,"effects",70)
        return out
    }
}

