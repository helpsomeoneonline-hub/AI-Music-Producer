package com.byso.musicproducer.mix

import android.content.Context
import com.byso.musicproducer.audio.*
import com.byso.musicproducer.data.Library
import com.byso.musicproducer.data.Song
import com.byso.musicproducer.split.Stem
import org.json.JSONObject
import java.io.File
import kotlin.math.*

data class Moment(val name:String,val source:Mix,val from:Long,val until:Long,val key:String=java.util.UUID.randomUUID().toString()) {
    val length get()=until-from
    fun part():Mix {
        val clips=source.clips.mapNotNull { c->
            val a=maxOf(from,c.x);val b=minOf(until,c.end)
            if(b<=a)null else c.copy(x=a-from,off=c.off+a-c.x,len=b-a)
        }
        return source.copy(name=name,tracks=source.tracks.filter {t-> clips.any {it.track==t.id}},clips=clips,video=null,beatAt=source.beatAt-from,cues=source.cues.filter {it in from until until}.map {it-from})
    }
    fun store(ctx:Context) {
        val p=ctx.getSharedPreferences("moments",0)
        val data=JSONObject().put("name",name).put("from",from).put("until",until).put("source",source.toJson()).put("time",System.currentTimeMillis())
        p.edit().putString("m$key",data.toString()).apply()
    }
    companion object {
        fun all(ctx:Context)=ctx.getSharedPreferences("moments",0).all.mapNotNull { (k,v)->
            if(!k.startsWith("m") || v !is String)null else runCatching {
                val o=JSONObject(v)
                o.getLong("time") to Moment(o.getString("name"),Mix.from(o.getJSONObject("source")),o.getLong("from"),o.getLong("until"),k.drop(1))
            }.getOrNull()
        }.sortedByDescending {it.first}.map {it.second}
    }
}

fun Mix.paste(piece:Mix,at:Long,count:Int,length:Long=piece.end):Mix {
    require(count in 1..128 && length>0 && piece.clips.isNotEmpty())
    require(count*piece.clips.size<=2000){"Select a shorter arrangement."}
    var id=next
    val group=id++
    val ids=piece.tracks.associate {it.id to id++}
    val extra=piece.tracks.map {it.copy(id=ids.getValue(it.id),role=if(it.role=="original")"sample" else it.role)}
    val inserted=(0 until count).flatMap {i->
        val map=piece.clips.associate {it.id to id++}
        piece.clips.map { c->c.copy(track=ids.getValue(c.track),id=map.getValue(c.id),x=at+length*i+c.x,family=group,afterId=map[c.afterId]?:-1,style="Off") }
    }
    return copy(tracks=tracks+extra,clips=clips+inserted,next=id,beat=if(beat==0.0)piece.beat else beat)
}

fun Mix.editRepeat(c:MixClip,stem:Int,scope:Int):Mix {
    val bit=1 shl stem
    val turnOff=(c.muted and bit)==0
    return copy(clips=clips.map {
        if(it.track!=c.track || it.family!=c.family || c.family==0 || (scope==0 && c.id!=it.id) || (scope==2 && it.x<c.x)) it
        else it.copy(muted=if(turnOff)it.muted or bit else it.muted and bit.inv())
    })
}
fun MixUi.capture(ctx:Context,at:Long=frame):Moment? {
    val m=mix
    if(m.end<Mix.MIN){msg="Add a song or beat before saving a moment.";return null}
    val point=at.coerceIn(0,m.end-1)
    val t=m.clips.firstOrNull {it.track==sel && point in it.x until it.end}?:m.clips.firstOrNull {point in it.x until it.end}
    if(t==null){msg="Move the playhead onto a waveform.";return null}
    val step=if(m.beat>0)m.beat else RATE*.5
    val bars=ctx.getSharedPreferences("moments",0).getInt("bars",4)
    val size=(step*4*bars).toLong().coerceIn(Mix.MIN,m.end)
    val near=point-size*2/3
    val env=peaks[t.track]
    fun strength(x:Long):Int {
        val i=((x-t.x+t.off)/Peaks.STEP).toInt()
        return env?.sumOf { (it.getOrNull(i)?.toInt()?:0) and 255 }?:0
    }
    val grid=if(m.beat>0)m.beat else RATE*.1
    val center=round((near-m.beatAt)/grid).toLong()
    val choices=(-8..8).map {((center+it)*grid+m.beatAt).roundToLong().coerceIn(0,m.end-size)}.filter {point in it until it+size}
    val a=choices.minByOrNull {strength(it)+strength(it+size-1)+abs(it-near)*100/RATE}?:near.coerceIn(0,m.end-size)
    val label=if(strength(point)>strength(a)*2)"Lift" else "Moment"
    return Moment("$label · "+mix.track(t.track)?.title.orEmpty().take(26)+" · "+point/RATE+"s",m,a,a+size)
}

fun saveHit(ctx:Context,song:Song,ms:Long,enabled:List<Boolean>) {
    val center=ms*RATE/1000
    val length=RATE*8L
    if(song.isSplit){
        val frames=MixStore.frames(song.id)
        val m=Mix().add(song.id,song.title,frames)
        val a=(center-5L*RATE).coerceIn(0,(frames-length).coerceAtLeast(0))
        Moment(song.title+" · "+ms/1000+"s",m.with(m.tracks.first().copy(on=enabled)),a,minOf(a+length,frames)).store(ctx)
    } else {
        val tmp=File.createTempFile("hit",".wav",ctx.cacheDir)
        try{
            WavReader(Library.decoded(song.id)).use {reader->
                val a=(center-5L*RATE).coerceIn(0,(reader.frames-length).coerceAtLeast(0))
                val buffer=ShortArray(length.toInt()*2)
                val n=reader.read(a,buffer,length.toInt())
                WavWriter(tmp).use {it.write(buffer,n*2)}
                val s=Library.addRendered("Moment · "+song.title,mapOf(Stem.OTHER to tmp),n.toLong())
                val m=Mix().add(s.id,s.title,n.toLong())
                Moment(song.title+" · "+ms/1000+"s",m,0,m.end).store(ctx)
            }
        }finally{tmp.delete()}
    }
}

fun MixUi.coProduce(ctx:Context, words:String="Fill") {
    if(busy!=null || mix.end==0L)return
    val t=mix.track(sel?:-1)
    if(t?.locked==true && words.lowercase().contains("remove")){msg="Track locked";return}
    val at=frame
    if(words.lowercase().contains("remove drums") && t!=null){
        val split=mix.split(t.id,at)?:mix
        val result=split.split(t.id,at+2*RATE)?:split
        change("Drums muted for two seconds · Undo available"){result.copy(clips=result.clips.map {c->
            if(c.track==t.id && c.x>=at && c.x<at+2*RATE)c.copy(muted=c.muted or (1 shl Stem.DRUMS.ordinal)) else c
        })}
        return
    }
    val source=mix
    val looping=player.repeatRange
    work("Creating an editable layer"){
        val feel=Score.feel(ctx,source,words)
        val peak=words.contains("peak",true)||words.contains("high point",true)
        val bar=(RATE*240.0/feel.bpm).roundToLong()
        val len=if(peak)bar*2 else bar
        val song=Score.make(ctx,if(peak)"High point" else "Coach fill",len,feel,listOf(0L),if(peak)"Peak" else "Fill",{false})
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main){
            if(mix===source) {
                val x=if(looping!=null)looping.first else if(playing)frame else at
                change("Coach added a layer · Undo to remove"){Score.attach(it,song,x,if(peak)"peak" else "fill",70)}
                sel=mix.tracks.last().id
                if(looping!=null)loop(looping.first,looping.last+1)
            }
        }
    }
}
