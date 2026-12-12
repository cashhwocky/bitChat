package com.bitdroid.chat

import android.Manifest
import android.content.Context
import android.content.ComponentName
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.DialogProperties
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import java.util.Locale

/** Foreground-only alternating speech turns. Never records while Vee is speaking. */
@Composable
internal fun VoiceDialog(allowSystemSpeech:Boolean,motion:Boolean,dark:Boolean,onDismiss:()->Unit,onQuestion:(String,(String?)->Unit)->Unit,overlay:Boolean=false,onOpenChat:(()->Unit)?=null) {
    val context=LocalContext.current
    val question by rememberUpdatedState(onQuestion)
    val dismiss by rememberUpdatedState(onDismiss)
    var state by remember {mutableStateOf("Ready")}
    var transcript by remember {mutableStateOf("")}
    var typed by remember {mutableStateOf("")}
    var reply by remember {mutableStateOf("")}
    var auto by remember {mutableStateOf(true)}
    val autoNow by rememberUpdatedState(auto)
    var permission by remember {mutableStateOf(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)}
    val perm=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission=it; if(!it)state="Microphone permission needed" }
    var controller by remember {mutableStateOf<VoiceController?>(null)}
    DisposableEffect(context,allowSystemSpeech) {
        val c=VoiceController(context,allowSystemSpeech,{state=it},{transcript=it},{reply=it},{autoNow},{q,done->question(q,done)})
        controller=c
        val owner=context as? LifecycleOwner
        val observer=LifecycleEventObserver {_,event->if(event==Lifecycle.Event.ON_STOP){c.close();dismiss()} }
        owner?.lifecycle?.addObserver(observer)
        onDispose {owner?.lifecycle?.removeObserver(observer);c.close();controller=null}
    }
    LaunchedEffect(permission,controller) {
        if(permission)controller?.start()
    }
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=!overlay)) {
        val shape=RoundedCornerShape(32.dp)
        Box(Modifier.padding(horizontal=if(overlay)16.dp else 0.dp).widthIn(max=480.dp).fillMaxWidth().clip(shape).background(glassFill(dark)).border(1.dp,glassEdge(dark),shape)) {
            Column(Modifier.fillMaxWidth().heightIn(max=640.dp).verticalScroll(rememberScrollState()).padding(if(overlay)18.dp else 22.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Talk to Vee",fontWeight=FontWeight.SemiBold,fontSize=24.sp)
                        Text(if(overlay)"Phone assistant" else "Voice conversation",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick=onDismiss){Icon(Icons.Default.Close,"End voice session")}
                }
                Spacer(Modifier.height(24.dp))
                AuroraOrb(motion && (state=="Listening…"||state=="Thinking…"||state=="Speaking…"),dark,Modifier.size(if(overlay)100.dp else 130.dp))
                Spacer(Modifier.height(18.dp))
                Text(state,fontSize=18.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center)
                if(transcript.isNotBlank())Text("You: "+transcript.take(400),Modifier.padding(top=12.dp),textAlign=TextAlign.Center)
                if(reply.isNotBlank())Text(reply.take(600),Modifier.padding(top=12.dp),textAlign=TextAlign.Center,maxLines=8)
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(typed,{typed=it},placeholder={Text("Ask Vee")},modifier=Modifier.fillMaxWidth(),maxLines=3,shape=RoundedCornerShape(22.dp),
                    trailingIcon={IconButton(onClick={val q=typed.trim();if(q.isNotEmpty()){typed="";controller?.submit(q,false)}},enabled=typed.isNotBlank()&&state!="Thinking…"){Icon(Icons.Default.ArrowUpward,"Send question")}})
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Hands-free turns",Modifier.weight(1f))
                    Switch(checked=auto,onCheckedChange={auto=it})
                }
                Button(onClick={if(!permission)perm.launch(Manifest.permission.RECORD_AUDIO) else controller?.start()},enabled=state!="Listening…"&&state!="Finishing…"&&state!="Thinking…"&&state!="Speaking…",modifier=Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Mic,null);Spacer(Modifier.width(8.dp));Text(if(permission)"Speak" else "Enable microphone")
                }
                OutlinedButton(onClick={controller?.stopTurn()},enabled=state=="Listening…"||state=="Speaking…",modifier=Modifier.fillMaxWidth()) {Text("Pause")}
                if(onOpenChat!=null) TextButton(onClick=onOpenChat){Text("Open bitChat")}
                TextButton(onClick=onDismiss){Text("End conversation")}
                Text("Speech needs a compatible Android recognition service and installed voice. "+if(allowSystemSpeech)"System recognition may use the internet." else "Offline speech only.",fontSize=11.sp,textAlign=TextAlign.Center)
            }
        }
    }
}
private class VoiceController(
    private val context:Context,private val allowSystem:Boolean,
    private val state:(String)->Unit,private val transcript:(String)->Unit,private val reply:(String)->Unit,
    private val auto:()->Boolean,private val question:(String,(String?)->Unit)->Unit
) {
    private val handler=Handler(Looper.getMainLooper())
    private var closed=false
    private var listening=false
    private var waiting=false
    private var speaking=false
    private var paused=false
    private var recognizer:SpeechRecognizer?=null
    private var serial=0
    private var tried=0
    private var offlineAvailable=false
    private var providers:List<ComponentName> = emptyList()
    private fun releaseRecognizer() {
        serial++
        recognizer?.runCatching {cancel();destroy()}
        recognizer=null
    }
    private fun availableProviders():List<ComponentName> {
        val preferred=runCatching {Settings.Secure.getString(context.contentResolver,"voice_recognition_service")}.getOrNull()
        return context.packageManager.queryIntentServices(Intent("android.speech.RecognitionService"),0)
            .map{ComponentName(it.serviceInfo.packageName,it.serviceInfo.name)}
            .filter{it.packageName!=context.packageName && it.packageName!="com.bitdroid.vee"}
            .distinct().sortedByDescending{it.flattenToString()==preferred||it.flattenToShortString()==preferred}
    }
    private var tts:TextToSpeech?=null
    private var ttsReady=false
    init {
        tts=TextToSpeech(context.applicationContext) {status->
            handler.post {
                if(!closed && status==TextToSpeech.SUCCESS) {
                    val engine=tts
                    val voices=runCatching {engine?.voices.orEmpty()}.getOrDefault(emptySet())
                    val local=voices.filter{!it.isNetworkConnectionRequired && it.locale.language==Locale.getDefault().language && !it.features.orEmpty().contains("notInstalled")}.maxByOrNull{it.quality}
                    ttsReady=local!=null && engine?.setVoice(local)==TextToSpeech.SUCCESS
                    engine?.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                        override fun onStart(id:String?){}
                        override fun onDone(id:String?){handler.post {finishSpeaking()}}
                        @Deprecated("Deprecated in Android") override fun onError(id:String?){handler.post {if(!closed&&speaking){speaking=false;state("Speech output failed · tap Speak")}}}
                    })
                }
            }
        }
    }
    fun start() {
        if(closed||listening||waiting||speaking)return
        paused=false
        if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){state("Microphone permission needed");return}
        offlineAvailable=Build.VERSION.SDK_INT>=31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        providers=if(allowSystem)runCatching{availableProviders()}.getOrDefault(emptyList()) else emptyList()
        tried=0
        attempt()
    }
    private fun attempt() {
        if(closed||paused||waiting||speaking)return
        releaseRecognizer()
        val useOffline=offlineAvailable&&tried==0
        val index=tried-(if(offlineAvailable)1 else 0)
        if(!useOffline && index !in providers.indices) {
            listening=false
            state(if(allowSystem)"No working speech provider · type instead" else "Offline speech unavailable · type or enable fallback")
            return
        }
        tried++
        val id=serial
        try {
            val r=if(useOffline && Build.VERSION.SDK_INT>=31)SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                  else SpeechRecognizer.createSpeechRecognizer(context,providers[index])
            recognizer=r
            r.setRecognitionListener(object:RecognitionListener{
                override fun onReadyForSpeech(params:Bundle?){}
                override fun onBeginningOfSpeech(){}
                override fun onRmsChanged(rmsdB:Float){}
                override fun onBufferReceived(buffer:ByteArray?){}
                override fun onEndOfSpeech(){if(!closed&&listening&&id==serial)state("Finishing…")}
                override fun onError(error:Int){
                    if(closed||!listening||id!=serial)return
                    listening=false
                    releaseRecognizer()
                    when(error) {
                        SpeechRecognizer.ERROR_NO_MATCH,SpeechRecognizer.ERROR_SPEECH_TIMEOUT->state("Didn't catch that · tap Speak")
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS->state("Microphone permission needed")
                        else->{state("Trying another speech provider…");handler.postDelayed({if(!closed&&!paused&&id+1==serial)attempt()},400)}
                    }
                }
                override fun onResults(results:Bundle?){
                    if(closed||!listening||id!=serial)return
                    listening=false
                    val text=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                    releaseRecognizer()
                    if(text.isBlank()){state("Didn't catch that · tap Speak");return}
                    submit(text,true)
                }
                override fun onPartialResults(partialResults:Bundle?){if(!closed&&listening&&id==serial)partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(transcript)}
                override fun onEvent(eventType:Int,params:Bundle?){}
            })
            val intent=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE,Locale.getDefault().toLanguageTag())
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,1)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,useOffline)
            listening=true;transcript("");state("Listening…");r.startListening(intent)
        } catch(e:Exception){
            listening=false;releaseRecognizer()
            val retry=serial
            handler.postDelayed({if(!closed&&!paused&&retry==serial)attempt()},400)
        }
    }
    fun submit(text:String,spoken:Boolean) {
        if(closed||waiting||text.isBlank())return
        paused=!spoken
        listening=false; speaking=false
        releaseRecognizer();tts?.stop()
        transcript(text);reply("");waiting=true;state("Thinking…")
        question(text){answer->
            if(!closed){waiting=false
                if(answer.isNullOrBlank())state("Couldn't answer · try again")
                else {reply(answer);if(spoken)speak(answer) else state("Ready")}
            }
        }
    }
    private fun speak(text:String){
        if(closed)return
        if(!ttsReady){state("Reply ready · install an offline voice for audio");return}
        val spoken=text.replace(Regex("(?m)^[#*]+\\s*"),"").replace(Regex("[*_\u0060]"),"").take(3900)
        speaking=true;state("Speaking…")
        if(tts?.speak(spoken,TextToSpeech.QUEUE_FLUSH,null,"vee-turn")!=TextToSpeech.SUCCESS){speaking=false;state("Speech output unavailable")}
    }
    private fun finishSpeaking(){
        if(closed||!speaking)return
        speaking=false;state("Ready")
        if(auto()&&!paused)handler.postDelayed({if(!closed&&!paused)start()},500)
    }
    fun stopTurn(){
        if(closed)return
        paused=true;listening=false;speaking=false
        releaseRecognizer();tts?.stop();state("Paused")
    }
    fun close(){
        if(closed)return
        closed=true;handler.removeCallbacksAndMessages(null)
        releaseRecognizer()
        tts?.stop();tts?.shutdown();tts=null
    }
}
