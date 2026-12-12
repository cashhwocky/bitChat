package com.bitdroid.chat

import android.os.Bundle
import android.animation.ValueAnimator
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.core.view.WindowCompat
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.style.TextOverflow
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Message(val user:Boolean,val text:String,val model:String="")
data class Chat(val id:String=UUID.randomUUID().toString(),val title:String="New chat",val messages:List<Message> = emptyList())
class Store(c:Context) {
    val prefs=c.getSharedPreferences("chat",Context.MODE_PRIVATE)
    fun load():List<Chat> = runCatching {
        val a=JSONArray(prefs.getString("history","[]"))
        List(a.length()) { i ->
            val o=a.getJSONObject(i); val messages=o.getJSONArray("messages")
            Chat(o.getString("id"),o.getString("title"),List(messages.length()) {j ->
                val m=messages.getJSONObject(j); Message(m.getBoolean("user"),m.getString("text"),m.optString("model"))
            })
        }
    }.getOrDefault(emptyList())
    fun save(chats:List<Chat>) {
        val a=JSONArray()
        chats.forEach { chat ->
            val m=JSONArray()
            chat.messages.forEach { m.put(JSONObject().put("user",it.user).put("text",it.text).put("model",it.model)) }
            a.put(JSONObject().put("id",chat.id).put("title",chat.title).put("messages",m))
        }
        prefs.edit().putString("history",a.toString()).apply()
    }
}
class MainActivity:ComponentActivity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.auto(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT),
            navigationBarStyle=SystemBarStyle.auto(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT))
        setContent { ChatApp(this) }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatApp(context:Context) {
    val store=remember { Store(context) }
    val scope=rememberCoroutineScope()
    val clipboard=LocalClipboardManager.current
    var chats by remember { mutableStateOf(store.load()) }
    var current by remember { mutableStateOf(chats.firstOrNull()?.id ?: UUID.randomUUID().toString()) }
    var page by remember { mutableStateOf("chat") }
    var theme by remember { mutableStateOf(store.prefs.getString("theme","System") ?: "System") }
    var effects by remember { mutableStateOf(store.prefs.getBoolean("effects",true)) }
    val motion=effects && ValueAnimator.areAnimatorsEnabled()
    var modelId by remember { mutableStateOf(store.prefs.getString("model","int4") ?: "int4") }
    var accepted by remember { mutableStateOf(store.prefs.getBoolean("terms",false)) }
    var saveHistory by remember { mutableStateOf(store.prefs.getBoolean("save",true)) }
    var input by remember { mutableStateOf("") }
    var voiceOpen by remember { mutableStateOf(false) }
    var allowSystemSpeech by remember { mutableStateOf(store.prefs.getBoolean("system_speech",false)) }
    var attachment by remember { mutableStateOf<ImageEvidence?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var scanGeneration by remember { mutableIntStateOf(0) }
    val imagePicker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if(uri!=null) {
            val ticket=++scanGeneration
            scanning=true;attachment=null;run {
                scope.launch {
                    val result=runCatching { ImageReader.read(context,uri) }
                    if(ticket==scanGeneration) {
                        attachment=result.getOrElse { ImageEvidence("",emptyList(),"Couldn't read this image. Try another picture.") }
                        scanning=false
                    }
                }
            }
        }
    }
    var busy by remember { mutableStateOf(false) }
    val live=remember { mutableStateOf("") }
    var generatingChat by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var pick by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<Chat?>(null) }
    var titleInput by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    val model=Brain.models.firstOrNull {it.id==modelId} ?: Brain.models.first()
    val ready=remember(modelId,revision) {Brain.ready(context,model)}
    val chat=chats.firstOrNull {it.id==current} ?: Chat(current)
    val listState=key(current) { rememberLazyListState() }
    val dark=theme=="Dark" || (theme=="System" && isSystemInDarkTheme())
    fun persist(next:List<Chat>) {chats=next; if(saveHistory) store.save(next)}
    fun put(c:Chat) {persist(listOf(c)+chats.filterNot {it.id==c.id})}
    fun newChat() {current=UUID.randomUUID().toString(); input=""; error=""; scanGeneration++; scanning=false;attachment=null;page="chat"}
    fun select(m:Model) {modelId=m.id; store.prefs.edit().putString("model",m.id).apply(); pick=false; error=""}
    fun install(m:Model) {
        if(!accepted || busy) return
        busy=true; error=""; status="Preparing model…"
        scope.launch {
            try {Brain.install(context,m) {status=it}; select(m); status="Model verified and ready"}
            catch(e:CancellationException) {throw e}
            catch(e:Exception) {error=e.message ?: "Model setup failed"; status=""}
            finally {revision++; busy=false}
        }
    }
    fun send(spoken:String?=null,onDone:((String?)->Unit)?=null) {
        val evidence=if(spoken==null)attachment else null
        val q=(spoken ?: input).trim().ifBlank { if(evidence!=null) "What can you read or identify in this image?" else "" }
        if(q.isEmpty() || busy || scanning) {onDone?.invoke(null);return}
        val before=chats.firstOrNull {it.id==current} ?: Chat(current)
        val displayed=if(evidence==null)q else q+"\n\n[Image attachment · on-device analysis]\n"+evidence.summary()
        val next=before.copy(title=if(before.messages.isEmpty()) q.take(48) else before.title,messages=before.messages+Message(true,displayed))
        val calculated=if(evidence==null)Calculator.answer(q) else null
        calculated?.let { result ->
            put(next.copy(messages=next.messages+Message(false,result,"Calculator")))
            if(spoken==null)input=""
            error="";onDone?.invoke(result)
            return
        }
        if(!ready || !accepted) {page="settings";onDone?.invoke(null);return}
        put(next); if(spoken==null) {input="";attachment=null}
        live.value=""; error=""; busy=true; status="Generating…"; generatingChat=next.id
        scope.launch {
            val latest=AtomicReference("")
            val publisher=launch {
                while(isActive) {
                    live.value=latest.get()
                    delay(85)
                }
            }
            var completed:String?=null
            try {
                val response=Brain.answer(context,model,q,before.messages,evidence?.summary()) {chunk -> latest.set(chunk)}
                completed=response
                // Apply to the originating conversation even if the user opens history.
                chats.firstOrNull { it.id==next.id }?.let { saved ->
                    put(saved.copy(messages=saved.messages+Message(false,response,model.title)))
                }
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {if(current==next.id)error=e.message ?: "Generation failed"}
            finally {publisher.cancel(); busy=false; generatingChat=null; live.value=""; status="";onDone?.invoke(completed)}
        }
    }
    BackHandler(page!="chat") {page="chat"}
    val streaming=generatingChat==current
    LaunchedEffect(current,page,chat.messages.size,streaming) {
        if(page=="chat" && (chat.messages.isNotEmpty() || streaming)) {
            withFrameNanos { }
            val last=listState.layoutInfo.totalItemsCount-1
            if(last>=0) listState.scrollToItem(last)
        }
    }
    LaunchedEffect(listState,page,streaming) {
        if(page=="chat" && streaming) snapshotFlow { live.value }.distinctUntilChanged().collect {
            // Only follow the response while the user is already close to the bottom.
            val info=listState.layoutInfo
            val last=info.visibleItemsInfo.lastOrNull()?.index ?: -1
            if(!listState.isScrollInProgress && last>=info.totalItemsCount-2) {
                withFrameNanos { }
                val end=listState.layoutInfo.totalItemsCount-1
                if(end>=0) listState.scrollToItem(end, (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.size ?: 0).coerceAtLeast(0))
            }
        }
    }
    SideEffect {
        (context as? ComponentActivity)?.window?.let { window ->
            val controller=WindowCompat.getInsetsController(window,window.decorView)
            controller.isAppearanceLightStatusBars=!dark
            controller.isAppearanceLightNavigationBars=!dark
        }
    }
    val palette=if(dark) darkColorScheme(primary=Color(0xffB1C5FF),background=Color(0xff101115),surface=Color(0xff191B22),surfaceVariant=Color(0xff242730),onSurface=Color(0xffF0F0F4))
        else lightColorScheme(primary=Color(0xff4259A5),background=Color(0xffFAFAFC),surface=Color.White,surfaceVariant=Color(0xffEBEDF4),onSurface=Color(0xff181A20))
    MaterialTheme(colorScheme=palette) {
        Scaffold(containerColor=palette.background,
            modifier=Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top+WindowInsetsSides.Horizontal)),
            contentWindowInsets=WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom),
            topBar={
                ChatHeader(page,model.title,busy,openHistory={page=if(page=="chat") "history" else "chat"},
                    openSettings={page=if(page=="settings") "chat" else "settings"},newChat={newChat()},pickModel={pick=true})
            },
            bottomBar={
                if(page=="chat") Column(Modifier.imePadding().navigationBarsPadding().padding(12.dp)) {
                    if(!ready) TextButton(onClick={page="settings"},enabled=!busy) {Text("Set up your local AI")}
                    if(error.isNotBlank()) Text(error,color=palette.error,modifier=Modifier.padding(8.dp))
                    if(scanning || attachment!=null) Surface(shape=RoundedCornerShape(18.dp),color=palette.surface,modifier=Modifier.fillMaxWidth().padding(bottom=8.dp)) {
                        Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
                            Icon(Icons.Default.Image,"Image attachment",tint=palette.primary)
                            Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                                Text(if(scanning)"Reading image…" else "Image attached",fontWeight=FontWeight.Medium)
                                Text(if(scanning)"On-device analysis" else attachment?.summary()?.take(100).orEmpty(),fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                            }
                            IconButton(onClick={scanGeneration++;scanning=false;attachment=null}){Icon(Icons.Default.Close,"Remove attachment")}
                        }
                    }
                    Surface(shape=RoundedCornerShape(28.dp),color=palette.surfaceVariant,
                        modifier=Modifier.fillMaxWidth().shadow(6.dp,RoundedCornerShape(28.dp)).border(1.dp,auroraBrush(motion && !busy && input.isNotBlank(),dark),RoundedCornerShape(28.dp))) {
                        Column(Modifier.padding(6.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            TextField(value=input,onValueChange={input=it},modifier=Modifier.weight(1f),placeholder={Text("Ask anything")},enabled=!busy,maxLines=5,
                                colors=TextFieldDefaults.colors(focusedContainerColor=Color.Transparent,unfocusedContainerColor=Color.Transparent,disabledContainerColor=Color.Transparent,focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent,disabledIndicatorColor=Color.Transparent))
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically) {
                            IconButton(onClick={imagePicker.launch("image/*")},enabled=!busy&&!scanning) {Icon(Icons.Default.AddPhotoAlternate,"Attach image")}
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick={if(ready && accepted)voiceOpen=true else page="settings"},enabled=!busy&&!scanning) {Icon(Icons.Default.GraphicEq,"Talk to V",tint=palette.primary)}
                            val canSend=(input.isNotBlank() || attachment!=null)&&!busy&&!scanning
                            Box(Modifier.size(48.dp).clip(RoundedCornerShape(22.dp)).background(if(canSend) auroraBrush(motion,dark) else Brush.linearGradient(listOf(palette.surface,palette.surface))),
                                contentAlignment=Alignment.Center) {
                                IconButton(onClick={send()},enabled=canSend) {Icon(Icons.Default.ArrowUpward,"Send",tint=if(canSend) Color(0xff101625) else palette.onSurfaceVariant)}
                            }
                        }
                        }
                    }
                    Text("Runs on your device · AI can make mistakes",fontSize=11.sp,color=palette.onSurfaceVariant,modifier=Modifier.align(Alignment.CenterHorizontally).padding(top=8.dp))
                }
            }
        ) { padding ->
            Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().clipToBounds()) {
            AuroraBackdrop(motion && !busy,dark,Modifier.matchParentSize())
            Crossfade(targetState=page,animationSpec=tween(if(motion) 240 else 0),label="Page") { screen ->
            when(screen) {
                "history" -> Column(Modifier.fillMaxSize().padding(16.dp)) {
                    OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),placeholder={Text("Search chats")},leadingIcon={Icon(Icons.Default.Search,"Search")},singleLine=true,shape=RoundedCornerShape(18.dp))
                    Spacer(Modifier.height(12.dp))
                    LazyColumn {
                        items(chats.filter{it.title.contains(search,true)||it.messages.any{m->m.text.contains(search,true)}},key={it.id}) {c->
                            Row(Modifier.fillMaxWidth().clickable{current=c.id;page="chat";error="";scanGeneration++;scanning=false;attachment=null;input=""}.padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                                Icon(Icons.Default.ChatBubbleOutline,null, tint=palette.primary)
                                Column(Modifier.weight(1f).padding(start=12.dp)) {Text(c.title,fontWeight=FontWeight.Medium,maxLines=1);Text(c.messages.size.toString()+" messages",fontSize=12.sp,color=palette.onSurfaceVariant)}
                                IconButton(onClick={rename=c;titleInput=c.title},enabled=!busy) {Icon(Icons.Default.Edit,"Rename")}
                                IconButton(onClick={persist(chats.filterNot{it.id==c.id});if(current==c.id)newChat()},enabled=!busy) {Icon(Icons.Default.DeleteOutline,"Delete")}
                            }
                        }
                        if(chats.isEmpty()) item {Text("Your conversations will appear here.",Modifier.padding(16.dp))}
                    }
                }
                "settings" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                        AuroraOrb(motion,dark,Modifier.size(62.dp))
                        Column {Text("Make it yours",fontSize=28.sp,fontWeight=FontWeight.SemiBold)
                            Text("Local models, appearance and privacy",color=palette.onSurfaceVariant)}
                    }
                    Spacer(Modifier.height(24.dp))
                    Text("AI models",fontWeight=FontWeight.SemiBold,fontSize=18.sp)
                    Text("Both variants use the same Gemma 3 architecture. A model must pass a real inference test before use.",fontSize=13.sp)
                    TextButton(onClick={context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://ai.google.dev/gemma/terms")))}) {Text("Read Gemma terms")}
                    TextButton(onClick={context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://ai.google.dev/gemma/prohibited_use_policy")))}) {Text("Read model use policy")}
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(checked=accepted,onCheckedChange={accepted=it;store.prefs.edit().putBoolean("terms",it).apply()},enabled=!busy)
                        Text("I accept the model terms and use policy")
                    }
                    Brain.models.forEach {m ->
                        val installed=remember(revision,m.id){Brain.ready(context,m)}
                        val downloaded=remember(revision,m.id){Brain.downloaded(context,m)}
                        Surface(shape=RoundedCornerShape(20.dp),color=palette.surface,modifier=Modifier.fillMaxWidth().padding(vertical=6.dp)) {
                            Column(Modifier.padding(16.dp)) {
                                Text(m.title,fontWeight=FontWeight.SemiBold)
                                Text(m.size,color=palette.onSurfaceVariant,fontSize=13.sp)
                                Text(if(installed) "Inference test passed" else if(downloaded) "Downloaded · test required" else "Not installed",color=if(installed) palette.primary else palette.onSurfaceVariant,fontSize=12.sp)
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Button(onClick={if(installed)select(m) else install(m)},enabled=accepted&&!busy&&(!installed||modelId!=m.id)) {Text(if(installed) if(modelId==m.id) "Selected" else "Use model" else if(downloaded) "Retry test" else "Download and test")}
                                    if(downloaded) TextButton(onClick={busy=true;scope.launch {try{Brain.remove(context,m)}finally{revision++;busy=false}}},enabled=!busy) {Text("Remove")}
                                }
                            }
                        }
                    }
                    if(status.isNotBlank()) Text(status,Modifier.padding(vertical=8.dp),color=palette.primary)
                    if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(error.isNotBlank()) Text(error,color=palette.error)
                    Spacer(Modifier.height(24.dp))
                    Text("Appearance",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        listOf("System","Light","Dark").forEach {t->FilterChip(selected=theme==t,onClick={theme=t;store.prefs.edit().putString("theme",t).apply()},label={Text(t)})}
                    }
                    Row(Modifier.fillMaxWidth().padding(top=10.dp),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {Text("Animated effects");Text("Aurora colors, transitions and thinking animation",fontSize=12.sp,color=palette.onSurfaceVariant)}
                        Switch(checked=effects,onCheckedChange={effects=it;store.prefs.edit().putBoolean("effects",it).apply()})
                    }
                    Spacer(Modifier.height(24.dp))
                    Text("Voice and images",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {Text("Allow system speech service");Text("Optional fallback if offline recognition is unavailable. Your Android speech provider may use the internet.",fontSize=12.sp,color=palette.onSurfaceVariant)}
                        Switch(checked=allowSystemSpeech,onCheckedChange={allowSystemSpeech=it;store.prefs.edit().putBoolean("system_speech",it).apply()})
                    }
                    Text("Image reading uses local text recognition and object labels, not a full vision language model.",fontSize=13.sp,color=palette.onSurfaceVariant)
                    Spacer(Modifier.height(24.dp))
                    Text("Privacy and history",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {Text("Save chat history");Text("Stored on this device only",fontSize=12.sp,color=palette.onSurfaceVariant)}
                        Switch(checked=saveHistory,onCheckedChange={saveHistory=it;store.prefs.edit().putBoolean("save",it).apply();store.save(if(it) chats else emptyList())},enabled=!busy)
                    }
                    TextButton(onClick={clear=true},enabled=!busy) {Text("Clear all chats",color=palette.error)}
                    Text("About",fontSize=18.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=18.dp))
                    Text("bitChat · MediaPipe LLM Inference · CPU · No cloud account required")
                    TextButton(onClick={context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/cashhwocky/bitChat")))}) {Text("View source on GitHub")}
                }
                else -> Box(Modifier.fillMaxSize()) {
                    if(chat.messages.isEmpty() && !streaming) Column(Modifier.align(Alignment.Center).padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        AuroraOrb(motion,dark,Modifier.size(112.dp))
                        Spacer(Modifier.height(18.dp))
                        Text("How can I help?",fontSize=32.sp,fontWeight=FontWeight.SemiBold,color=palette.onSurface)
                        Text(if(ready) "A little intelligence, right on your phone." else "Set up Gemma to start chatting.",color=palette.onSurfaceVariant)
                        Spacer(Modifier.height(20.dp))
                        listOf("Explain a concept","Help me write something","Brainstorm app ideas").forEach {suggestion->
                            OutlinedButton(onClick={input=suggestion},shape=RoundedCornerShape(20.dp)) {Text(suggestion)}
                        }
                    } else LazyColumn(state=listState,modifier=Modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp),verticalArrangement=Arrangement.spacedBy(18.dp)) {
                        itemsIndexed(chat.messages,key={index,_->chat.id+"-"+index}) {_,m->
                            Column(Modifier.animateItem(fadeInSpec=if(motion)tween(280) else null,placementSpec=null,fadeOutSpec=null).fillMaxWidth(),horizontalAlignment=if(m.user) Alignment.End else Alignment.Start) {
                                if(!m.user) Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp),modifier=Modifier.padding(bottom=6.dp)) {
                                    Box(Modifier.size(19.dp).clip(RoundedCornerShape(7.dp)).background(auroraBrush(false,dark)),contentAlignment=Alignment.Center) {Icon(Icons.Default.AutoAwesome,null,Modifier.size(12.dp),tint=Color(0xff151A2A))}
                                    Text(m.model,fontSize=11.sp,color=palette.primary)
                                }
                                Surface(color=if(m.user) palette.surfaceVariant else Color.Transparent,shape=RoundedCornerShape(22.dp)) {
                                    androidx.compose.foundation.text.selection.SelectionContainer {
                                        Text(m.text,Modifier.widthIn(max=if(m.user) 320.dp else 600.dp).padding(if(m.user) 14.dp else 2.dp),fontSize=16.sp,lineHeight=24.sp)
                                    }
                                }
                                if(!m.user) TextButton(onClick={clipboard.setText(AnnotatedString(m.text))}) {Icon(Icons.Default.ContentCopy,null,Modifier.size(15.dp));Spacer(Modifier.width(6.dp));Text("Copy")}
                            }
                        }
                        if(streaming) item(key="generating") {
                            StreamingMessage(live,model.title,motion,dark)
                        }
                    }
                }
            }
            }
            }
        }
        if(voiceOpen) VoiceDialog(allowSystemSpeech,motion,dark,onDismiss={voiceOpen=false},onQuestion={q,done->send(q,done)})
        if(pick) AlertDialog(onDismissRequest={pick=false},title={Text("Choose a model")},text={Column {
            Brain.models.forEach{m -> Row(Modifier.fillMaxWidth().clickable {if(Brain.ready(context,m))select(m) else {pick=false;page="settings"}}.padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically){RadioButton(selected=m.id==modelId,onClick=null);Spacer(Modifier.width(10.dp));Column {Text(m.title);Text(if(Brain.ready(context,m)) "Tested on this device" else "Setup required",fontSize=12.sp)}}}
        }},confirmButton={TextButton(onClick={pick=false}){Text("Done")}})
        if(clear) AlertDialog(onDismissRequest={clear=false},title={Text("Clear all chats?")},text={Text("This permanently removes saved conversations from this device.")},confirmButton={TextButton(onClick={persist(emptyList());store.save(emptyList());newChat();clear=false}){Text("Clear")}},dismissButton={TextButton(onClick={clear=false}){Text("Cancel")}})
        rename?.let {c -> AlertDialog(onDismissRequest={rename=null},title={Text("Rename chat")},text={OutlinedTextField(titleInput,{titleInput=it},singleLine=true)},confirmButton={TextButton(onClick={if(titleInput.isNotBlank())put(c.copy(title=titleInput.trim().take(80)));rename=null}){Text("Save")}},dismissButton={TextButton(onClick={rename=null}){Text("Cancel")}})}
    }
}


@Composable
private fun auroraPhase(animated:Boolean,period:Int=4800):Float {
    if(!animated) return 0.22f
    val transition=rememberInfiniteTransition(label="Aurora")
    val phase by transition.animateFloat(initialValue=0f,targetValue=1f,
        animationSpec=infiniteRepeatable(tween(period,easing=LinearEasing),RepeatMode.Restart),label="Phase")
    return phase
}

@Composable
private fun auroraBrush(animated:Boolean,dark:Boolean):Brush {
    val phase=auroraPhase(animated)
    val wave=(0.5+0.5*sin(phase*2.0*PI)).toFloat()
    val a=lerp(Color(0xff83B7FF),Color(0xffD6A8FF),wave)
    val b=lerp(Color(0xff80E2DA),Color(0xffA5B7FF),wave)
    return Brush.linearGradient(listOf(a,if(dark) Color(0xffB3B5FF) else Color(0xffB6C9FF),b))
}

@Composable
private fun AuroraBackdrop(animated:Boolean,dark:Boolean,modifier:Modifier=Modifier) {
    val phase=auroraPhase(animated,11000)
    Canvas(modifier) {
        val angle=phase*2.0*PI
        val w=size.width; val h=size.height
        if(w<=0f || h<=0f) return@Canvas
        val p1=Offset(w*(0.20f+0.12f*sin(angle).toFloat()),h*0.10f)
        val p2=Offset(w*(0.82f+0.10f*cos(angle).toFloat()),h*0.87f)
        val opacity=if(dark) 0.13f else 0.17f
        drawRect(Brush.radialGradient(listOf(Color(0xff7868E8).copy(alpha=opacity),Color.Transparent),p1,w*0.85f))
        drawRect(Brush.radialGradient(listOf(Color(0xff42ADD9).copy(alpha=opacity),Color.Transparent),p2,w*0.90f))
    }
}

@Composable
internal fun AuroraOrb(animated:Boolean,dark:Boolean,modifier:Modifier=Modifier) {
    val phase=auroraPhase(animated,4200)
    val angle=phase*2.0*PI
    Canvas(modifier) {
        val r=size.minDimension*0.5f
        if(r<=0f) return@Canvas
        val core=center
        val wave=(0.5f+0.5f*sin(angle).toFloat())
        val halo=if(dark) 0.32f else 0.20f
        drawCircle(Brush.radialGradient(listOf(Color(0xff9494FF).copy(alpha=halo),Color.Transparent),core,r),r)
        val orbit=Offset(core.x+r*0.18f*cos(angle).toFloat(),core.y+r*0.18f*sin(angle).toFloat())
        drawCircle(Brush.radialGradient(listOf(Color(0xffF3F0FF),Color(0xffB9BDFF),Color(0xff6A80EB),Color(0xff4D4DA5)),orbit,r*0.91f),r*0.68f,core)
        drawCircle(Brush.radialGradient(listOf(Color(0xff70F1DC).copy(alpha=0.8f),Color.Transparent),Offset(core.x-r*0.27f,core.y+r*0.30f),r*0.75f),r*0.66f,core)
        drawCircle(Color.White.copy(alpha=0.2f),r*0.69f,core,style=Stroke(r*0.016f))
        val ring=r*0.81f
        drawArc(Brush.sweepGradient(listOf(Color.Transparent,Color(0xffA8DFFF).copy(alpha=0.3f),Color(0xffD2C4FF),Color.Transparent),core),
            startAngle=phase*360f,sweepAngle=260f,useCenter=false,
            topLeft=Offset(core.x-ring,core.y-ring),size=androidx.compose.ui.geometry.Size(ring*2,ring*2),style=Stroke(r*0.027f,cap=StrokeCap.Round))
        drawCircle(Color.White.copy(alpha=0.70f+wave*0.25f),r*0.035f,Offset(core.x+ring*cos(angle).toFloat(),core.y+ring*sin(angle).toFloat()))
    }
}

@Composable
private fun AuroraThinking(animated:Boolean,dark:Boolean,modifier:Modifier=Modifier) {
    val phase=auroraPhase(animated,1300)
    Canvas(modifier.semantics { contentDescription="Generating" }) {
        repeat(3) {i->
            val wave=(0.5f+0.5f*sin((phase-i*0.16f)*2.0*PI).toFloat())
            val radius=size.height*(0.15f+0.09f*wave)
            drawCircle(lerp(Color(0xff8298EF),Color(0xff8CDDD9),wave).copy(alpha=if(dark) 0.9f else 1f),
                radius,Offset(size.width*(0.2f+i*0.3f),size.height*0.5f-size.height*0.15f*wave))
        }
    }
}

@Composable
private fun ChatHeader(page:String,modelTitle:String,busy:Boolean,openHistory:()->Unit,openSettings:()->Unit,newChat:()->Unit,pickModel:()->Unit) {
    val colors=MaterialTheme.colorScheme
    Surface(color=colors.background,modifier=Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(66.dp).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=openHistory) {
                Icon(if(page=="chat") Icons.Default.Menu else Icons.Default.ArrowBack,if(page=="chat") "Chat history" else "Back to chat")
            }
            Column(Modifier.weight(1f)) {
                Text(when(page) {"history"->"Your chats";"settings"->"Settings";else->"bitChat"},fontSize=21.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                if(page=="chat") Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.clickable(enabled=!busy,onClick=pickModel)) {
                    Text(modelTitle,fontSize=12.sp,color=colors.primary,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,fill=false))
                    Icon(Icons.Default.ArrowDropDown,"Select model",Modifier.size(18.dp))
                }
            }
            IconButton(onClick=newChat) {Icon(Icons.Default.Edit,"New chat")}
            IconButton(onClick=openSettings,enabled=!busy || page=="settings") {Icon(Icons.Default.Settings,"Settings")}
        }
    }
}
@Composable
private fun StreamingMessage(live:State<String>,modelTitle:String,motion:Boolean,dark:Boolean) {
    val text=live.value
    val colors=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            AuroraOrb(motion,dark,Modifier.size(38.dp))
            Column {Text(modelTitle,fontSize=11.sp,color=colors.primary);Text(if(text.isBlank()) "Thinking…" else "Generating response",fontSize=12.sp,color=colors.onSurfaceVariant)}
        }
        if(text.isBlank()) AuroraThinking(motion,dark,Modifier.padding(top=8.dp).size(64.dp,18.dp))
        else Text(text,fontSize=16.sp,lineHeight=24.sp,modifier=Modifier.padding(top=8.dp))
    }
}
