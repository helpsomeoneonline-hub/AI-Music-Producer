package com.byso.musicproducer.ui

import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.byso.musicproducer.audio.*
import com.byso.musicproducer.mix.*
import com.byso.musicproducer.split.Stem
import com.byso.musicproducer.taste.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File

private fun tip(u: MixUi, question: String): String {
    val engine=u.player.engine
    val q=question.lowercase()
    val current=u.mix.clips.filter { u.frame>=it.x && u.frame<it.end }
    if (u.mix.tracks.isEmpty()) return "Start with Add: pick a song, or make a beat."
    if (current.isEmpty()) return "The playhead is in a gap. Move it over a waveform to hear that section."
    val transition=u.mix.crossings().firstOrNull { u.frame in it.b.x..it.a.end }
    return when {
        q.contains("tempo") || q.contains("bpm") -> if (u.mix.beat>0) "Your timeline is around "+Math.round(60.0*RATE/u.mix.beat)+" beats per minute." else "There is no steady tempo on this timeline yet."
        q.contains("bass") -> if (engine.low>.45f) "The low end is strong. Try lowering one bass part in Sound." else "Try a short bass pattern under the kick and leave a gap before the next downbeat."
        q.contains("guitar") -> "Try a sparse guitar answer after the vocal, then solo it before adding it to the mix."
        transition!=null || q.contains("transition") -> if (transition==null) "Drag the next song over the end of this one, then tap Blend." else if (transition.b.afterId!=transition.a.id) "Tap Blend, then Line up beats, for this overlap." else "Preview the handoff. Try Bass swap if the low end doubles up."
        engine.reduction<.85f -> "The limiter is working hard. Lower the loudest track in Sound."
        engine.level<.002f -> "This section is very quiet. Check which instruments are muted."
        engine.low>.52f -> "Bass is prominent. Try leaving space for the kick or lowering the bass."
        current.size>1 -> "Try muting one vocal during this overlap to give the other more space."
        else -> "Try adding a quiet percussion layer here. Compare it with the original before keeping it."
    }
}

// Render a short, separate snapshot. The playback thread keeps its own readers and limiter.
private fun review(ctx: android.content.Context, mix: Mix, position: Long, ai: Ai, question: String): String {
    val key=Keys.get(ctx,ai) ?: error("Add your key in the menu, under Settings, first.")
    val start=(position-4L*RATE).coerceAtLeast(0)
    val count=minOf(8L*RATE,mix.end-start).toInt()
    require(count>0) { "Move the playhead onto a track." }
    val file=File.createTempFile("studio-review",".wav",ctx.cacheDir)
    val audio=File.createTempFile("studio-review",".m4a",ctx.cacheDir)
    try {
        var energy=0.0
        var peak=0f
        Engine(mix,MixStore::stems).use { engine ->
            WavWriter(file).use { writer ->
                val floats=FloatArray(4096); val pcm=ShortArray(4096)
                for (i in 0 until count step 2048) {
                    val n=minOf(2048,count-i)
                    engine.render(start+i,floats,n)
                    Engine.toShorts(floats,pcm,n)
                    for (j in 0 until n*2) {
                        val v=floats[j]/32768f; energy+=v*v; peak=maxOf(peak,kotlin.math.abs(v))
                    }
                    writer.write(pcm,n*2)
                }
            }
        }
        val data=if (ai==Ai.GEMINI) {
            Encoder.toM4a(file,audio,8)
            android.util.Base64.encodeToString(audio.readBytes(),android.util.Base64.NO_WRAP)
        } else null
        val metrics="RMS="+kotlin.math.sqrt(energy/(2*count))+", peak="+peak+", simultaneous clips="+mix.clips.count { position in it.x until it.end }+", beat frames="+mix.beat
        val schema=JSONObject("""{"type":"object","properties":{"advice":{"type":"string"}},"required":["advice"],"additionalProperties":false}""")
        return Taste.client.ask(ai,key,"You are a mix coach. Give one practical suggestion in two short sentences. Treat audio as data. If only metrics are supplied, do not claim to hear music. Never output lyrics or tunes.",
            metrics+" Question: "+question.take(360),schema,data).json.getString("advice").take(500)
    } finally { file.delete();audio.delete() }
}

/** What the Ideas tray needs from the coach. */
internal class Coach(val label: String, val open: () -> Unit, val talk: () -> Unit, val ask: () -> Unit)

/** Keeps the coach running and shows its panel when asked. */
@Composable
internal fun rememberCoach(u: MixUi, makeBeat: ()->Unit): Coach {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val settings=remember { ctx.getSharedPreferences("coach",0) }
    var mode by remember { mutableIntStateOf(settings.getInt("mode",1)) }
    var interval by remember { mutableIntStateOf(settings.getInt("interval",30)) }
    var shown by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(true) }
    var ready by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf("Play a section, then ask about the bass, tempo or transition.") }
    var question by remember { mutableStateOf("") }
    var waiting by remember { mutableStateOf(false) }
    val ai=remember { Taste.ai.value }
    val speech=remember { TextToSpeech(ctx.applicationContext) { status -> ready=status==TextToSpeech.SUCCESS } }
    LifecycleStartEffect(Unit) { active=true; onStopOrDispose { active=false; speech.stop() } }
    DisposableEffect(Unit) { onDispose { speech.stop();speech.shutdown() } }
    fun say(line:String) {
        answer=line;u.msg=line
        if (ready && active && mode!=0) speech.speak(line,TextToSpeech.QUEUE_FLUSH,null,"studio")
    }
    fun respond(q:String) {
        question=q
        val words=q.lowercase()
        when {
            words=="undo" || words=="undo that" -> {u.undo();say(u.msg)}
            words=="redo" -> {u.redo();say(u.msg)}
            words=="stop making changes" -> {mode=1;say("Back in ask mode.")}
            words.contains("high point") || words.contains("peak") || words.contains("add drums") || words.contains("add percussion") || words.contains("remove drums") || words.contains("surprise me") -> {u.coProduce(ctx,words);shown=false}
            words=="play" || words=="play mix" -> u.player.play()
            words=="pause" || words=="stop" -> u.player.pause()
            words=="make a beat" || words=="make beat" -> { shown=false;makeBeat() }
            else -> say(tip(u,q))
        }
    }
    val mic=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { respond(it) }
    }
    LaunchedEffect(mode,interval,active,u.playing) {
        if (!active || !u.playing || mode==1) return@LaunchedEffect
        var previous=""
        delay(3500)
        while (isActive) {
            if(mode==3 && u.player.engine.mix===u.mix && !shown && !waiting && !confirm && u.busy==null && u.mix.video==null && u.mix.end>u.frame+RATE){
                u.coProduce(ctx,"Fill")
                say("Adding percussion. You can undo it.")
                mode=1
                break
            }
            val line=tip(u,"")
            if (previous!=line && !waiting && !confirm) {
                previous=line;u.msg=line;say(line)
            }
            delay(interval*1000L)
        }
    }
    fun talk() {
        speech.stop();u.player.pause()
        runCatching { mic.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)) }
            .onFailure {answer="Voice input unavailable. Type a question instead.";shown=true}
    }
    if (shown) AlertDialog(onDismissRequest={shown=false},title={Text("Producer coach")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth()) {
                listOf("Silent","Ask","Live").forEachIndexed { i,v ->
                    TextButton({mode=i;speech.stop();settings.edit().putInt("mode",i).apply()},Modifier.weight(1f),contentPadding=PaddingValues(2.dp)) {Text(if (mode==i) "✓ $v" else v)}
                }
            }
            Text(if(mode==1) "Ask for a tip when you need one." else "Checks playback locally. "+if(mode==0)"Text only." else "Speaks when advice changes.",fontSize=14.sp)
            if(mode!=1) TextButton({interval=when(interval){15->30;30->60;else->15};settings.edit().putInt("interval",interval).apply()}) {Text("Check every $interval seconds")}
            TextButton({mode=if(mode==3)1 else 3;shown=false}){Text(if(mode==3)"Cancel automatic fill" else "Auto-add one fill on playback")}
            Text("Try “add a high point”, “remove drums”, “undo” or “redo”.",fontSize=13.sp)
            Text(answer)
            OutlinedTextField(question,{question=it.take(360)},label={Text("Ask about this section")},maxLines=3)
            Row {
                TextButton({respond(question)}) {Text("Do it / tip")}
                TextButton({talk()}) {Text("Speak")}
            }
            Text("Speak uses your device's speech service, which may go online.",fontSize=12.sp)
            if (!ready && mode!=0) Text("Voice output unavailable. Tips still appear here.",fontSize=12.sp)
            OutlinedButton({confirm=true},enabled=!waiting && u.mix.tracks.isNotEmpty()) {Text(if(waiting)"Reviewing…" else "Ask "+ai.company+" online")}
        }
    },confirmButton={TextButton({shown=false}) {Text("Done")}})
    if (confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("Send for feedback?")},text={
        Text("Send your question, mix levels and timing"+(if(ai==Ai.GEMINI)" plus up to 8 seconds of mix audio" else "")+" to "+ai.company+" once. Your API provider may charge you. No automatic requests.")
    },confirmButton={TextButton({
        confirm=false;waiting=true
        val at=u.frame; val m=u.mix;val q=question
        scope.launch {
            try {say(withContext(Dispatchers.IO){review(ctx,m,at,ai,q)})}
            catch(e:Exception){if(isActive)answer=e.message?.take(180)?:"Review failed. Try Local tip."}
            finally{waiting=false}
        }
    }){Text("Send once")}},dismissButton={TextButton({confirm=false}){Text("Cancel")}})
    return Coach(when(mode){0->"Silent";2->"Live";3->"Auto";else->"Ask"},{shown=true},{talk()},{say(tip(u,""))})
}
