package com.byso.musicproducer.ui

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.byso.musicproducer.diag.Diag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.byso.musicproducer.audio.*
import com.byso.musicproducer.mix.*
import com.byso.musicproducer.split.Stem
import com.byso.musicproducer.data.Library
import kotlinx.coroutines.*
import java.io.File
import kotlin.math.*

private val ink=Color(0xff29253e)
private val berry=Color(0xffbe245a)
private val mint=Color(0xff09684e)
private fun secs(n:Long)="%.2fs".format(n.toDouble()/RATE)

@Composable private fun Chip(name:String,on:Boolean=false,modifier:Modifier=Modifier,action:()->Unit) {
    Button(action,modifier.heightIn(min=43.dp),shape=RoundedCornerShape(13.dp),contentPadding=PaddingValues(9.dp,6.dp),
        colors=ButtonDefaults.buttonColors(containerColor=if(on)mint else Color(0xffedeaf6),contentColor=if(on)Color.White else ink)) {
        Text(name,fontSize=14.sp)
    }
}
@Composable private fun Strip(content:@Composable RowScope.()->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp),content=content)
}
@Composable private fun Panel(title:String,close:()->Unit,body:@Composable ColumnScope.()->Unit){
    Dialog(close,DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxWidth(.96f).heightIn(max=650.dp),shape=RoundedCornerShape(22.dp),color=Color.White,contentColor=ink) {
            Column(Modifier.padding(15.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                    TextButton(close){Text("Close")}
                }
                Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp),content=body)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun MomentBar(u:MixUi){
    val ctx=LocalContext.current
    var page by rememberSaveable { mutableStateOf("") }
    var selected by remember {mutableStateOf<Moment?>(null)}
    var revision by remember {mutableIntStateOf(0)}
    var origin by remember {mutableLongStateOf(0)}
    var repeating by remember {mutableStateOf(false)}
    var saved by remember {mutableStateOf(emptyList<Moment>())}
    LaunchedEffect(revision,page){if(page!="")saved=withContext(Dispatchers.IO){Moment.all(ctx)}}
    fun open(p:String){
        origin=u.frame;page=p
    }
    fun close(){
        if(u.player.engine.mix!==u.mix)u.finishAudition(origin)
        page="";selected=null
    }
    fun capture(edit:Boolean){
        val m=u.capture(ctx)?:return
        if(edit){selected=m;open("edit")}else{
            m.store(ctx);revision++;u.msg="Saved · "+m.name
            toast(ctx,"Saved in Moments")
        }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.weight(.88f).height(44.dp).background(berry,RoundedCornerShape(13.dp))
            .combinedClickable(onClick={capture(false)},onLongClick={capture(true)}),contentAlignment=Alignment.Center){
            Text("♥ Like",color=Color.White,fontSize=14.sp)
        }
        Chip("Moments",false,Modifier.weight(1.2f)){open("list")}
        Chip("Video beat",false,Modifier.weight(1.33f)){open("video")}
        if(repeating && u.player.repeatRange!=null)Chip("Stop ∞",true){u.jump(u.frame);repeating=false}
        else Chip("Redo"){u.redo()}
    }
    if(page=="video") VideoPanel(u){close()}
    if(page=="list")Panel("Moments & loops",{close()}) {
        val c=u.mix.clips.firstOrNull { it.track==u.sel && origin in it.x until it.end && it.family!=0 }
        if(c!=null) {
            var scope by remember {mutableIntStateOf(0)}
            Text("Change instruments in this loop")
            Strip { listOf("This repeat","All linked","From here").forEachIndexed{i,name->Chip(name,scope==i){scope=i}} }
            Strip { PART_ORDER.forEach {stem->
                Chip(stem.label,(c.muted and (1 shl stem.ordinal))==0){u.change("Loop updated"){it.editRepeat(c,stem.ordinal,scope)}}
            } }
            Chip("Detach this repeat"){u.change("Detached"){it.with(c.copy(family=0))}}
        }
        Strip{
            Chip("Select manually",true){u.capture(ctx,origin)?.let {selected=it;page="edit"}}
            Chip("High point here"){u.coProduce(ctx,"Peak");close()}
        }
        Text("Tap ♥ during playback to collect a moment. Hold it to set your own limits. Keep the source songs in Library.",fontSize=14.sp)
        if(saved.isEmpty()) Text("Your saved moments will appear here.")
        for(m in saved){
            Column(Modifier.fillMaxWidth().background(Color(0xfff7f5fb),RoundedCornerShape(15.dp)).padding(10.dp)){
                Text(m.name,style=MaterialTheme.typography.titleMedium)
                Text(secs(m.length)+" · "+m.part().tracks.size+" track(s)",fontSize=13.sp)
                Strip{
                    Chip("Open",true){
                        if(m.part().tracks.any{!File(MixStore.stems(it),Stem.VOCALS.fileName).exists()})toast(ctx,"The source is missing from Library.")
                        else {selected=m;page="edit"}
                    }
                    Chip("Preview"){u.audition(m.part())}
                    Chip("Stop"){u.finishAudition(origin)}
                    var confirm by remember(m.key){mutableStateOf(false)}
                    Chip(if(confirm)"Confirm delete" else "Delete"){
                        if(confirm){ctx.getSharedPreferences("moments",0).edit().remove("m"+m.key).apply();revision++}else confirm=true
                    }
                }
            }
        }
        if(u.previousVersions.isNotEmpty()){
            Text("Recent versions · this session")
            u.previousVersions.take(8).forEachIndexed {i,m->
                Chip("Restore "+(i+1)+" back · "+m.tracks.size+" tracks · "+secs(m.end)){
                    close();u.change("Restored"){m};u.sel=m.tracks.firstOrNull()?.id;u.jump(0)
                }
            }
        }
    }
    if(page=="edit")selected?.let {m->
        MomentEditor(u,m,origin,saved,{close()},{repeating=true})
    }
}

@Composable private fun MomentEditor(u:MixUi,m:Moment,origin:Long,saved:List<Moment>,close:()->Unit,repeatOn:()->Unit) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var a by remember {mutableLongStateOf(m.from)}
    var b by remember {mutableLongStateOf(m.until)}
    var title by remember {mutableStateOf(m.name)}
    var source by remember {mutableStateOf(m.source)}
    var count by remember {mutableIntStateOf(4)}
    var duration by remember {mutableStateOf("")}
    var words by remember {mutableStateOf("")}
    var style by rememberSaveable {mutableStateOf("After")}
    var reference by remember {mutableStateOf<Moment?>(null)}
    var weight by remember {mutableFloatStateOf(.35f)}
    var building by remember {mutableStateOf(false)}
    var candidate by remember {mutableStateOf<Mix?>(null)}
    var draft by remember {mutableStateOf<Mix?>(null)}
    var variation by remember {mutableIntStateOf(0)}
    val current=m.copy(from=a,until=b,name=title,source=source)
    val piece=current.part()
    val speech=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){r->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let {words=it}
    }
    fun play(x:Mix){if(x.end>0)u.audition(x)else toast(ctx,"Select a section with sound.")}
    fun put(x:Mix,n:Int=1,length:Long=x.end){
        if(x.clips.isEmpty() || n !in 1..128 || x.clips.size*n>2000){toast(ctx,"Choose 1–128 repeats and a section containing audio.");return}
        close()
        u.change("Added at the playhead"){it.paste(x,origin,n,length)}
        u.sel=u.mix.tracks.lastOrNull()?.id;u.jump(origin)
    }
    fun build(){
        if(building || piece.end==0L)return
        building=true
        val choice=style
        val ref=reference
        val direction=words
        val mixWeight=weight
        val index=variation++
        scope.launch {
            try {
                val x=withContext(Dispatchers.Default){
                    val feel=Score.feel(ctx,piece,direction,ref?.part(),mixWeight)
                    val frames=if(choice=="Variation")current.length.coerceAtMost(30L*RATE) else (RATE*240.0/feel.bpm*2).roundToLong()
                    val accents=ref?.part()?.let { Score.accents(it,frames,mixWeight) }.orEmpty()
                    val made=Score.make(ctx,"$choice · take "+(index+1),frames,feel,accents.ifEmpty {listOf(0L)},choice,{!isActive})
                    Score.attach(Mix(beat=RATE*60.0/feel.bpm),made,0,"idea")
                }
                draft=x
                val heard=when(choice){
                    "Before"->x.paste(piece,x.end,1)
                    "Variation"->x
                    else->piece.paste(x,current.length,1)
                }
                candidate=heard;play(heard)
            } catch(e:Exception){if(isActive)toast(ctx,e.message?:"Try another section.")}
            finally {building=false}
        }
    }
    Panel("Shape your moment",close) {
        OutlinedTextField(title,{title=it.take(60)},label={Text("Name")},singleLine=true,modifier=Modifier.fillMaxWidth())
        Text(secs(a)+" — "+secs(b)+"   ·   "+secs(b-a))
        val length=source.end.coerceAtLeast(1)
        val preview=remember(source,u.peaks.size){source.tracks.firstOrNull()?.let { u.peaks[it.id] }}
        Canvas(Modifier.fillMaxWidth().height(50.dp).background(ink,RoundedCornerShape(9.dp))){
            val x=a.toFloat()/length*size.width;val end=b.toFloat()/length*size.width
            drawRect(Color(0xff158569),Offset(x,0f),androidx.compose.ui.geometry.Size(end-x,size.height))
            if(preview!=null && preview.first().isNotEmpty())for(i in 0..149){
                val y=preview.maxOf { (it[it.size*i/150].toInt() and 255) }/255f*size.height*.48f
                val px=size.width*i/150
                drawLine(Color.White,Offset(px,size.height/2-y),Offset(px,size.height/2+y),2f)
            }
        }
        Text("Start")
        Slider(a.toFloat()/length,{a=(it*length).toLong().coerceIn(0,(b-Mix.MIN).coerceAtLeast(0))})
        Text("End")
        Slider(b.toFloat()/length,{b=(it*length).toLong().coerceIn((a+Mix.MIN).coerceAtMost(length),length)})
        Strip{
            Chip("Start −50ms"){a=(a-RATE/20).coerceAtLeast(0)}
            Chip("Start +50ms"){a=(a+RATE/20).coerceAtMost(b-Mix.MIN)}
            Chip("End −50ms"){b=(b-RATE/20).coerceAtLeast(a+Mix.MIN)}
            Chip("End +50ms"){b=(b+RATE/20).coerceAtMost(length)}
        }
        Strip{
            Chip("Loop ∞",true){play(piece)}
            Chip("Stop"){u.finishAudition(origin)}
            Chip("Save moment",true){
                if(piece.end>0){
                    current.store(ctx)
                    if(source.beat>0)ctx.getSharedPreferences("moments",0).edit().putInt("bars",((b-a)/(4*source.beat)).roundToInt().coerceIn(1,16)).apply()
                    toast(ctx,"Saved in Moments")
                }
            }
        }
        Text("Choose the parts to keep",style=MaterialTheme.typography.titleMedium)
        piece.tracks.forEach { t->
            Text(t.title,fontSize=13.sp)
            Strip{PART_ORDER.forEach {s->
                Chip(s.label,t.on[s.ordinal]){source=source.with(t.copy(on=t.on.mapIndexed {i,v->if(i==s.ordinal)!v else v}))}
            }}
        }
        Strip{
            Chip("Start with this",true){ if(piece.end>0){close();u.change("Started from moment · Undo to restore"){piece};u.sel=piece.tracks.firstOrNull()?.id;u.jump(0)} }
            Chip("Paste at playhead"){put(piece)}
        }
        Text("Repeat this arrangement",style=MaterialTheme.typography.titleMedium)
        Strip{listOf(2,4,8,16).forEach {n->Chip("×$n",count==n && duration.isBlank()){count=n;duration=""}}}
        OutlinedTextField(duration,{duration=it.filter(Char::isDigit).take(4)},label={Text("Optional length in seconds")},singleLine=true)
        Strip{
            Chip("Insert repeats",true){
                val d=duration.toLongOrNull()?.times(RATE)
                if(d==null)put(piece,count,b-a)
                else {
                    val n=ceil(d.toDouble()/(b-a)).toInt()
                    if(n !in 1..128 || piece.clips.isEmpty() || n*piece.clips.size>2000)toast(ctx,"Use a length of 1–128 repeats.")
                    else{
                        val seq=Mix().paste(piece,0,n,b-a)
                        put(seq.copy(clips=seq.clips.filter {it.x<d}.map {it.copy(len=minOf(it.len,d-it.x))}))
                    }
                }
            }
            Chip("Loop on timeline"){
                if(source==u.mix){close();u.loop(a,b);repeatOn()}
                else toast(ctx,"Use Start with this first or preview with Loop ∞.")
            }
        }
        Text("Build around this moment",style=MaterialTheme.typography.titleMedium)
        Strip{listOf("Before","After","Variation","Drop","Peak").forEach {v->Chip(v,style==v){style=v}}}
        Text("For a new drop, end the selection just before the old one. The app plays the new drop after your buildup.",fontSize=13.sp)
        OutlinedTextField(words,{words=it},label={Text("Direction · soft, fast, bass, hard…")},modifier=Modifier.fillMaxWidth())
        Strip{
            Chip("Speak"){runCatching{speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true))}.onFailure {toast(ctx,"Use the text field instead.")}}
            Chip("My taste",reference==null){reference=null}
            saved.filter{it.key!=m.key}.forEach {s->Chip(s.name.take(24),reference==s){reference=s}}
        }
        if(reference!=null){Text("Reference influence · "+(weight*100).roundToInt()+"%");Slider(weight,{weight=it})}
        Chip(if(building)"Creating…" else if(candidate==null)"Generate & listen" else "Try another",true){build()}
        candidate?.let {x->
            Text("Take $variation · preview with your moment")
            Strip{
                Chip("Listen"){play(x)}
                Chip("Keep arrangement",true){
                    close();u.change("Kept take $variation · Undo to restore"){x};u.sel=x.tracks.lastOrNull()?.id;u.jump(0)
                }
                Chip("Paste new part only"){draft?.let{put(it)}}
            }
        }
    }
}

@Composable private fun VideoPanel(u:MixUi,close:()->Unit){
    val ctx=LocalContext.current
    var keep by rememberSaveable {mutableStateOf(true)}
    var music by rememberSaveable {mutableStateOf(true)}
    var sounds by rememberSaveable {mutableStateOf(false)}
    var style by remember {mutableStateOf("Balanced")}
    var fresh by rememberSaveable {mutableStateOf(u.mix.video==null && u.mix.tracks.isEmpty())}
    fun start(uri:android.net.Uri?){
        u.player.pause()
        u.generateVideo(uri,music,sounds,keep,style,fresh)
        close()
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)start(uri) else { Diag.note("Video","Picker returned no file");toast(ctx,"No video selected") }}
    val speech=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null){
            val at=u.frame
            u.work("Importing voiceover"){
                val file=File.createTempFile("voice",".audio",ctx.cacheDir)
                val wav=File.createTempFile("voice",".wav",ctx.cacheDir)
                try {
                    ctx.contentResolver.openInputStream(uri)!!.use{input->file.outputStream().use{input.copyTo(it)}}
                    Decoder.toWav(file,wav)
                    val s=Library.addRendered("Voiceover",mapOf(Stem.VOCALS to wav),WavReader(wav).use{it.frames})
                    withContext(Dispatchers.Main){u.change("Voiceover added"){Score.attach(it,s,at,"speech",100)}}
                } finally {file.delete();wav.delete()}
            }
            close()
        }
    }
    Panel("Video to beat",close){
        Text("Your picture appears first. Stay in Studio while the soundtrack finishes.")
        if (u.videoStage.isNotEmpty()) {
            Text(u.videoStage+" · "+(u.progress*100).toInt()+"%")
            Chip("Stop processing"){u.stopWork();close()}
            return@Panel
        }
        if(u.recoverable!=null)Chip("Recover video copy",true,Modifier.fillMaxWidth()){
            u.player.pause()
            u.generateVideo(null,music,sounds,keep,style,fresh,true);close()
        }
        if(u.mix.videoPending)Chip("Rebuild soundtrack",true,Modifier.fillMaxWidth()){start(null)}
        @Composable fun option(label:String,v:Boolean,f:(Boolean)->Unit){
            Row(verticalAlignment=Alignment.CenterVertically){Text(label,Modifier.weight(1f));Switch(v,f)}
        }
        option("Keep original audio",keep){keep=it}
        option("Add background music",music){music=it}
        option("Add impact and whoosh effects",sounds){sounds=it}
        option("Lower music under original audio",u.mix.duck){v->u.change("Ducking changed"){it.copy(duck=v)}}
        if(u.mix.tracks.isNotEmpty())option("Start a new mix for this video",fresh){fresh=it}
        if(music)Strip{listOf("Balanced","Soft","Hard","Bass","Fast").forEach {s->Chip(s,style==s){style=s}}}
        Chip("Choose video & create",true,Modifier.fillMaxWidth()){Diag.note("Video","Opened file picker");picker.launch(arrayOf("video/*"))}
        if(u.mix.video!=null){
            Text("Rebuilding replaces the previous video audio, score and effects. Undo brings them back.",fontSize=13.sp)
            Strip{
                if(!u.mix.videoPending)Chip("Rebuild soundtrack",true){start(null)}
                Chip("Import voiceover"){speech.launch(arrayOf("audio/*"))}
            }
            for(t in u.mix.tracks.filter { it.role in listOf("original","music","effects","speech") }){
                Text(t.title+" · "+t.vol.maxOrNull()+"%")
                var level by remember(t.id){mutableFloatStateOf((t.vol.maxOrNull()?:100)/100f)}
                Slider(level,{level=it},onValueChangeFinished={
                    u.change("Level changed"){it.with(t.copy(vol=List(6){(level*100).roundToInt()}))}
                })
            }
            if(u.mix.cues.isNotEmpty()){
                Text("Jump to a motion cue")
                Strip{u.mix.cues.forEach {x-> Chip(secs(x)){close();u.jump(x,true)}}}
            }
        }
    }
}

