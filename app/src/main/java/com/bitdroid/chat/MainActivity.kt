package com.bitdroid.chat

import android.os.Bundle
import android.app.role.RoleManager
import android.provider.Settings
import android.widget.Toast
import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.shape.CircleShape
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

data class Message(val user:Boolean,val text:String,val model:String="",val sources:List<Source> = emptyList())
data class Chat(val id:String=UUID.randomUUID().toString(),val title:String="New chat",val messages:List<Message> = emptyList())
class Store(c:Context) {
    val prefs=c.getSharedPreferences("chat",Context.MODE_PRIVATE)
    fun load():List<Chat> = runCatching {
        val a=JSONArray(prefs.getString("history","[]"))
        List(a.length()) { i ->
            val o=a.getJSONObject(i); val messages=o.getJSONArray("messages")
            Chat(o.getString("id"),o.getString("title"),List(messages.length()) {j ->
                val m=messages.getJSONObject(j); Message(m.getBoolean("user"),m.getString("text"),m.optString("model"),m.optJSONArray("sources")?.let{a->List(a.length()){k->val v=a.getJSONObject(k);Source(v.getString("title"),v.getString("url"),v.optString("extract"))}}?:emptyList())
            })
        }
    }.getOrDefault(emptyList())
    fun save(chats:List<Chat>) {
        val a=JSONArray()
        chats.forEach { chat ->
            val m=JSONArray()
            chat.messages.forEach { m.put(JSONObject().put("user",it.user).put("text",it.text).put("model",it.model).put("sources",JSONArray().apply{it.sources.forEach{src->put(JSONObject().put("title",src.title).put("url",src.url).put("extract",src.extract))}})) }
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
        window.isStatusBarContrastEnforced=false
        window.isNavigationBarContrastEnforced=false
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
        setContent { ChatApp(this) }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatApp(context:Context) {
    val store=remember { Store(context) }
    val scope=rememberCoroutineScope()
    val clipboard=LocalClipboardManager.current
    val roleLauncher=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    fun selectAssistant() {
        val manager=context.getSystemService(RoleManager::class.java)
        if(manager?.isRoleAvailable(RoleManager.ROLE_ASSISTANT)==true && !manager.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
            if(runCatching {roleLauncher.launch(manager.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))}.isSuccess)return
        }
        for(action in listOf(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,Settings.ACTION_VOICE_INPUT_SETTINGS,Settings.ACTION_SETTINGS)) {
            if(runCatching {context.startActivity(Intent(action))}.isSuccess)return
        }
        Toast.makeText(context,"Choose bitChat under Android default digital assistant apps.",Toast.LENGTH_LONG).show()
    }
    var chats by remember { mutableStateOf(store.load()) }
    var current by remember { mutableStateOf(chats.firstOrNull()?.id ?: UUID.randomUUID().toString()) }
    var page by remember { mutableStateOf(if((context as? ComponentActivity)?.intent?.getBooleanExtra("settings_only",false)==true)"settings" else "chat") }
    var theme by remember { mutableStateOf(store.prefs.getString("theme","System") ?: "System") }
    var effects by remember { mutableStateOf(store.prefs.getBoolean("effects",true)) }
    val motion=effects && ValueAnimator.areAnimatorsEnabled()
    var modelId by remember { mutableStateOf(store.prefs.getString("model","int4") ?: "int4") }
    var accepted by remember { mutableStateOf(store.prefs.getBoolean("terms",false)) }
    var saveHistory by remember { mutableStateOf(store.prefs.getBoolean("save",true)) }
    var input by remember { mutableStateOf("") }
    var voiceOpen by remember { mutableStateOf(false) }
    var mode by remember {mutableStateOf(store.prefs.getString("intelligence_mode","Fast")?:"Fast")}
    var notes by remember {mutableStateOf(store.prefs.getString("memory_notes","").orEmpty())}
    var researchConsent by remember {mutableStateOf(store.prefs.getBoolean("research_consent",false))}
    var showResearchConsent by remember {mutableStateOf(false)}
    var allowSystemSpeech by remember { mutableStateOf(store.prefs.getBoolean("system_speech",false)) }
    var attachment by remember { mutableStateOf<ImageEvidence?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var scanGeneration by remember { mutableIntStateOf(0) }
    val imagePicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) {
            val ticket=++scanGeneration
            scanning=true;attachment=null;run {
                scope.launch {
                    val result=runCatching { DocumentReader.read(context,uri) }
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
    val selected=Brain.models.firstOrNull {it.id==modelId} ?: Brain.models.first()
    val model=if(mode=="Intelligent") Brain.models.first{it.modern} else selected
    val ready=remember(model.id,revision) {Brain.ready(context,model)}
    val chat=chats.firstOrNull {it.id==current} ?: Chat(current)
    val listState=key(current) { rememberLazyListState() }
    val dark=theme=="Dark" || theme=="Amoled" || (theme=="System" && isSystemInDarkTheme())
    fun persist(next:List<Chat>) {chats=next; if(saveHistory) store.save(next)}
    fun put(c:Chat) {persist(listOf(c)+chats.filterNot {it.id==c.id})}
    fun newChat() {current=UUID.randomUUID().toString(); input=""; error=""; scanGeneration++; scanning=false;attachment=null;page="chat"}
    fun select(m:Model) {modelId=m.id;mode=if(m.modern)"Intelligent" else "Fast";store.prefs.edit().putString("model",m.id).putString("intelligence_mode",mode).apply(); pick=false; error=""}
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
        val q=(spoken ?: input).trim().ifBlank { if(evidence!=null) "What can you read or identify in this attachment?" else "" }
        if(q.isEmpty() || busy || scanning) {onDone?.invoke(null);return}
        val before=chats.firstOrNull {it.id==current} ?: Chat(current)
        val displayed=if(evidence==null)q else q+"\n\n["+evidence.kind+" attachment · on-device analysis]\n"+evidence.summary()
        val next=before.copy(title=if(before.messages.isEmpty()) q.take(48) else before.title,messages=before.messages+Message(true,displayed))
        val calculated=if(evidence==null)Calculator.answer(q) else null
        val greeting=if(evidence==null) quickGreeting(q) else null
        (calculated ?: greeting)?.let { result ->
            put(next.copy(messages=next.messages+Message(false,result,if(calculated!=null)"Calculator" else "Vee · Quick reply")))
            if(spoken==null)input=""
            error="";onDone?.invoke(result)
            return
        }
        if(mode=="Research" && evidence==null) {
            if(!researchConsent){showResearchConsent=true;onDone?.invoke(null);return}
            put(next);if(spoken==null)input="";error="";busy=true;generatingChat=next.id;live.value=""
            scope.launch {
                var answer:String?=null
                try {
                    val sources=Research.search(q)
                    answer=Research.answer(sources)
                    chats.firstOrNull{it.id==next.id}?.let{saved->put(saved.copy(messages=saved.messages+Message(false,answer!!,"Research · Reference results",sources)))}
                }catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Research failed"}
                finally{busy=false;generatingChat=null;onDone?.invoke(answer)}
            }
            return
        }
        if(!ready || !accepted) {page="settings";onDone?.invoke(null);return}
        put(next); if(spoken==null) {input="";attachment=null}
        live.value=""; error=""; busy=true; status="Generating…"; generatingChat=next.id
        scope.launch {
            val latest=AtomicReference("")
            val publisher=launch {
                while(isActive) {
                    val nextText=latest.get()
                    if(nextText!=live.value)live.value=nextText
                    delay(180)
                }
            }
            var completed:String?=null
            try {
                val response=Brain.answer(context,model,q,before.messages,evidence?.summary(),evidence?.pixels) {chunk -> latest.set(chunk)}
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
    // Reversed layout keeps the latest response at the bottom without scrolling
    // on each token. A user reading older messages retains their position.
    val lastUserIndex=chat.messages.indexOfLast { it.user }
    LaunchedEffect(current,page,lastUserIndex) {
        if(page=="chat" && lastUserIndex>=0) {
            withFrameNanos { }
            if(listState.layoutInfo.totalItemsCount>0)listState.scrollToItem(0)
        }
    }
    SideEffect {
        (context as? ComponentActivity)?.window?.let { window ->
            val controller=WindowCompat.getInsetsController(window,window.decorView)
            controller.isAppearanceLightStatusBars=!dark
            controller.isAppearanceLightNavigationBars=!dark
            window.isStatusBarContrastEnforced=false
            window.isNavigationBarContrastEnforced=false
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(if(dark) android.graphics.Color.BLACK else android.graphics.Color.WHITE))
        }
    }
    val palette=if(dark) darkColorScheme(primary=Color(0xffF1F1F3),background=Color.Black,surface=Color(0xff101012),surfaceVariant=Color(0xff19191C),onSurface=Color(0xffF2F2F4),onSurfaceVariant=Color(0xffA0A0A8),outline=Color(0xff404046),secondaryContainer=Color(0xff252528),onSecondaryContainer=Color.White)
        else lightColorScheme(primary=Color(0xff303039),background=Color.White,surface=Color(0xffF7F7F9),surfaceVariant=Color(0xffEFEFF2),onSurface=Color(0xff18181B),onSurfaceVariant=Color(0xff696970),outline=Color(0xffB9B9C0))
    MaterialTheme(colorScheme=palette) {
        Scaffold(containerColor=palette.background,
            modifier=Modifier.fillMaxSize().background(palette.background).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top+WindowInsetsSides.Horizontal)),
            contentWindowInsets=WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom),
            topBar={
                ChatHeader(page,if(mode=="Research")"Research · Online references" else model.title,busy,openHistory={page=if(page=="chat") "history" else "chat"},
                    openSettings={page=if(page=="settings") "chat" else "settings"},newChat={newChat()},pickModel={pick=true})
            },
            bottomBar={
                if(page=="chat") Column(Modifier.fillMaxWidth().background(palette.background).imePadding().navigationBarsPadding().padding(horizontal=12.dp,vertical=8.dp)) {
                    if(!ready && mode!="Research") TextButton(onClick={page="settings"},enabled=!busy) {Text("Set up your local AI")}
                    if(error.isNotBlank()) Text(error,color=palette.error,modifier=Modifier.padding(8.dp))
                    if(scanning || attachment!=null) Surface(shape=RoundedCornerShape(18.dp),color=palette.surface,modifier=Modifier.fillMaxWidth().padding(bottom=8.dp)) {
                        Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
                            Icon(Icons.Default.Description,"Attachment",tint=palette.primary)
                            Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                                Text(if(scanning)"Reading image…" else (attachment?.kind ?: "File")+" attached",fontWeight=FontWeight.Medium)
                                Text(if(scanning)"On-device analysis" else attachment?.summary()?.take(100).orEmpty(),fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                            }
                            IconButton(onClick={scanGeneration++;scanning=false;attachment=null}){Icon(Icons.Default.Close,"Remove attachment")}
                        }
                    }
                    GlassComposer(input=input,onInput={input=it},busy=busy,scanning=scanning,attached=attachment!=null,dark=dark,motion=motion,
                        onAttach={imagePicker.launch(arrayOf("image/*","application/pdf","text/*"))},onVoice={if(ready && accepted)voiceOpen=true else page="settings"},onSend={send()})
                    Text("Runs on your device · AI can make mistakes",fontSize=11.sp,color=palette.onSurfaceVariant,modifier=Modifier.align(Alignment.CenterHorizontally).padding(top=8.dp))
                }
            }
        ) { padding ->
            Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().clipToBounds()) {
            when(page) {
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
                        GlassMark(dark,Modifier.size(54.dp))
                        Column {Text("Make it yours",fontSize=28.sp,fontWeight=FontWeight.SemiBold)
                            Text("Local models, appearance and privacy",color=palette.onSurfaceVariant)}
                    }
                    Spacer(Modifier.height(24.dp))
                    Text("AI models",fontWeight=FontWeight.SemiBold,fontSize=18.sp)
                    Text("Gemma 3 is lightweight. Gemma 4 is an experimental larger model with actual image input. Every model must pass inference before use.",fontSize=13.sp)
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                        listOf("Fast","Intelligent","Research").forEach{option->
                            FilterChip(selected=mode==option,onClick={
                                if(option=="Research"&&!researchConsent)showResearchConsent=true
                                else {mode=option;if(option=="Fast"&&selected.modern){modelId="int4";store.prefs.edit().putString("model","int4").apply()};store.prefs.edit().putString("intelligence_mode",mode).apply()}
                            },enabled=!busy,label={Text(option)})
                        }
                    }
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
                        listOf("System","Light","Amoled").forEach {t->FilterChip(selected=theme==t||(theme=="Dark"&&t=="Amoled"),onClick={theme=t;store.prefs.edit().putString("theme",t).apply()},label={Text(t)})}
                    }
                    Row(Modifier.fillMaxWidth().padding(top=10.dp),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {Text("Animated effects");Text("Thinking shimmer and voice animation",fontSize=12.sp,color=palette.onSurfaceVariant)}
                        Switch(checked=effects,onCheckedChange={effects=it;store.prefs.edit().putBoolean("effects",it).apply()})
                    }
                    Spacer(Modifier.height(24.dp))
                    Text("Vee assistant",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                    Surface(shape=RoundedCornerShape(22.dp),color=palette.surface,modifier=Modifier.fillMaxWidth().padding(vertical=8.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Your phone's digital assistant",fontWeight=FontWeight.Medium)
                            Text("Choose bitChat in Android's assistant settings. Use the power-button assistant gesture if supported by your ROM.",fontSize=13.sp,color=palette.onSurfaceVariant)
                            Button(onClick={selectAssistant()},modifier=Modifier.padding(top=8.dp)){Text("Set as default assistant")}
                        }
                    }
                    Text("Voice and images",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {Text("Allow system speech service");Text("Optional fallback if offline recognition is unavailable. Your Android speech provider may use the internet.",fontSize=12.sp,color=palette.onSurfaceVariant)}
                        Switch(checked=allowSystemSpeech,onCheckedChange={allowSystemSpeech=it;store.prefs.edit().putBoolean("system_speech",it).apply()})
                    }
                    Text("Gemma 4 receives actual image pixels; Gemma 3 uses local OCR and object labels. PDF and text attachments use extracted text.",fontSize=13.sp,color=palette.onSurfaceVariant)
                    Spacer(Modifier.height(20.dp))
                    Text("Personal memory",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                    Text("Optional notes stored only on this device. Vee uses them as context. Edit or clear anytime.",fontSize=13.sp,color=palette.onSurfaceVariant)
                    OutlinedTextField(notes,{notes=it.take(1800);store.prefs.edit().putString("memory_notes",notes).apply()},modifier=Modifier.fillMaxWidth(),placeholder={Text("Preferences, projects or other useful context")},maxLines=5)
                    TextButton(onClick={notes="";store.prefs.edit().remove("memory_notes").apply()}){Text("Clear memory")}
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)){Text("Online reference access");Text("Research sends only the current question to public services.",fontSize=12.sp,color=palette.onSurfaceVariant)}
                        Switch(checked=researchConsent,onCheckedChange={if(it)showResearchConsent=true else {researchConsent=false;if(mode=="Research")mode="Fast";store.prefs.edit().putBoolean("research_consent",false).putString("intelligence_mode",mode).apply()}})
                    }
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
                        GlassMark(dark,Modifier.size(76.dp))
                        Spacer(Modifier.height(18.dp))
                        Text("How can I help?",fontSize=30.sp,fontWeight=FontWeight.SemiBold,color=palette.onSurface)
                        Text(if(ready) "Ask Vee anything." else "Set up Gemma to start chatting.",color=palette.onSurfaceVariant)
                        Spacer(Modifier.height(20.dp))
                        listOf("Explain a concept","Help me write something","Brainstorm app ideas").forEach {suggestion->
                            OutlinedButton(onClick={input=suggestion},shape=RoundedCornerShape(20.dp)) {Text(suggestion)}
                        }
                    } else LazyColumn(state=listState,reverseLayout=true,modifier=Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=18.dp,vertical=14.dp),verticalArrangement=Arrangement.spacedBy(20.dp)) {
                        val count=chat.messages.size
                        // The pending assistant item has the same key as its final saved answer.
                        items(count= count + if(streaming) 1 else 0,key={position ->
                            val index=count-1-position+if(streaming)1 else 0
                            chat.id+"-"+index
                        }) {position ->
                            val index=count-1-position+if(streaming)1 else 0
                            if(index==count) StreamingMessage(live,if(mode=="Research")"Research" else model.title,motion,dark)
                            else {
                                val m=chat.messages[index]
                                Column(Modifier.fillMaxWidth(),horizontalAlignment=if(m.user) Alignment.End else Alignment.Start) {
                                    if(!m.user) Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.padding(bottom=8.dp)) {
                                        GlassMark(dark,Modifier.size(23.dp))
                                        Text(m.model,fontSize=12.sp,color=palette.onSurfaceVariant)
                                    }
                                    if(m.user) {
                                        val shape=RoundedCornerShape(23.dp)
                                        Box(Modifier.widthIn(max=310.dp).clip(shape).background(glassFill(dark)).border(0.75.dp,glassEdge(dark),shape).padding(horizontal=15.dp,vertical=11.dp)) {
                                            Text(m.text,fontSize=16.sp,lineHeight=23.sp)
                                        }
                                    } else androidx.compose.foundation.text.selection.SelectionContainer {
                                        Text(m.text,Modifier.fillMaxWidth().padding(start=1.dp),fontSize=16.sp,lineHeight=25.sp)
                                    }
                                    if(!m.user && m.sources.isNotEmpty()) Column(Modifier.padding(top=6.dp)) {
                                        m.sources.forEachIndexed{i,source->TextButton(onClick={runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(source.url)))}}){Text("["+(i+1)+"] "+source.title+" ↗")}}
                                    }
                                    if(!m.user) Row(verticalAlignment=Alignment.CenterVertically) {
                                        IconButton(onClick={clipboard.setText(AnnotatedString(m.text))},modifier=Modifier.size(40.dp)) {Icon(Icons.Default.ContentCopy,"Copy response",Modifier.size(17.dp),tint=palette.onSurfaceVariant)}
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
        if(voiceOpen) VoiceDialog(allowSystemSpeech,motion,dark,onDismiss={voiceOpen=false},onQuestion={q,done->send(q,done)})
        if(showResearchConsent) AlertDialog(onDismissRequest={showResearchConsent=false},title={Text("Enable online research?")},text={Text("The current research question will be sent to Wikipedia and, for music queries, MusicBrainz. Your images, memory and other chat messages are not sent. Public services can be unavailable and results may be incomplete.")},confirmButton={TextButton(onClick={researchConsent=true;mode="Research";store.prefs.edit().putBoolean("research_consent",true).putString("intelligence_mode",mode).apply();showResearchConsent=false;pick=false}){Text("Enable")}},dismissButton={TextButton(onClick={showResearchConsent=false}){Text("Cancel")}})
        if(pick) AlertDialog(onDismissRequest={pick=false},title={Text("Choose a model")},text={Column {
            TextButton(onClick={if(!researchConsent)showResearchConsent=true else {mode="Research";store.prefs.edit().putString("intelligence_mode",mode).apply();pick=false}}){Text("Research · Online references")}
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
        Row(Modifier.fillMaxWidth().height(58.dp).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=openHistory,modifier=Modifier.size(46.dp)) {
                Icon(if(page=="chat") Icons.Default.Menu else Icons.Default.ArrowBack,if(page=="chat") "Chat history" else "Back to chat")
            }
            Column(Modifier.weight(1f)) {
                Text(when(page) {"history"->"Your chats";"settings"->"Settings";else->"bitChat"},fontSize=21.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                if(page=="chat") Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.clickable(enabled=!busy,onClick=pickModel)) {
                    Text(modelTitle,fontSize=12.sp,color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,fill=false))
                    Icon(Icons.Default.ArrowDropDown,"Select model",Modifier.size(18.dp))
                }
            }
            Row(Modifier.clip(CircleShape).background(glassFill(colors.background==Color.Black)).border(0.75.dp,glassEdge(colors.background==Color.Black),CircleShape),verticalAlignment=Alignment.CenterVertically) {
                IconButton(onClick=newChat,modifier=Modifier.size(44.dp)) {Icon(Icons.Default.Edit,"New chat",Modifier.size(20.dp))}
                IconButton(onClick=openSettings,enabled=!busy || page=="settings",modifier=Modifier.size(44.dp)) {Icon(Icons.Default.Settings,"Settings",Modifier.size(20.dp))}
            }
        }
    }
}
@Composable
private fun StreamingMessage(live:State<String>,modelTitle:String,motion:Boolean,dark:Boolean) {
    val text=live.value
    val colors=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.padding(bottom=8.dp)) {
            GlassMark(dark,Modifier.size(23.dp))
            Text(modelTitle,fontSize=12.sp,color=colors.onSurfaceVariant)
            if(text.isBlank()) {
                Spacer(Modifier.width(4.dp))
                ThinkingGlow(motion,Modifier.size(74.dp,18.dp))
            }
        }
        if(text.isBlank()) Text("Thinking…",fontSize=14.sp,color=colors.onSurfaceVariant,modifier=Modifier.padding(vertical=3.dp))
        else Text(text,fontSize=16.sp,lineHeight=25.sp,modifier=Modifier.fillMaxWidth().padding(start=1.dp))
    }
}

internal fun glassFill(dark:Boolean)=Brush.verticalGradient(
    if(dark)listOf(Color(0xff252527),Color(0xff111113),Color(0xff171719))
    else listOf(Color.White,Color(0xffF2F2F4),Color(0xffE9E9ED)))
internal fun glassEdge(dark:Boolean)=Brush.verticalGradient(
    if(dark)listOf(Color.White.copy(alpha=0.26f),Color.White.copy(alpha=0.06f),Color.White.copy(alpha=0.15f))
    else listOf(Color.White,Color(0xffD0D0D6),Color(0xffBEBEC6)))

@Composable
private fun GlassMark(dark:Boolean,modifier:Modifier=Modifier) {
    Box(modifier.clip(CircleShape).background(glassFill(dark)).border(0.8.dp,glassEdge(dark),CircleShape),contentAlignment=Alignment.Center) {
        Icon(Icons.Default.AutoAwesome,null,Modifier.fillMaxSize(0.50f),tint=if(dark)Color(0xffEEEEF0)else Color(0xff25252B))
    }
}

@Composable
private fun ThinkingGlow(motion:Boolean,modifier:Modifier=Modifier) {
    // Read animated state only in the draw phase, not in the chat layout.
    val phase:State<Float> = if(motion) {
        val transition=rememberInfiniteTransition(label="Thinking shimmer")
        transition.animateFloat(0f,1f,infiniteRepeatable(tween(1600,easing=LinearEasing),RepeatMode.Reverse),label="Shimmer")
    } else remember {mutableStateOf(0.5f)}
    Canvas(modifier.semantics {contentDescription="Processing"}) {
        val p=phase.value
        val x=size.width*(0.15f+0.7f*p)
        val y=size.height*0.5f
        val r=size.height*0.48f
        drawRoundRect(Brush.horizontalGradient(listOf(Color(0xff638CF5).copy(alpha=0.14f),Color(0xffB289F9).copy(alpha=0.16f),Color(0xff6DE6DB).copy(alpha=0.08f))),cornerRadius=androidx.compose.ui.geometry.CornerRadius(r,r))
        drawRoundRect(Brush.radialGradient(listOf(Color(0xffC4B7FF).copy(alpha=0.88f),Color(0xff7196FB).copy(alpha=0.46f),Color.Transparent),Offset(x,y),size.width*0.47f),cornerRadius=androidx.compose.ui.geometry.CornerRadius(r,r))
    }
}

@Composable
private fun GlassComposer(input:String,onInput:(String)->Unit,busy:Boolean,scanning:Boolean,attached:Boolean,dark:Boolean,motion:Boolean,onAttach:()->Unit,onVoice:()->Unit,onSend:()->Unit) {
    val colors=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(29.dp)
    val canSend=(input.isNotBlank()||attached)&&!busy&&!scanning
    Column(Modifier.fillMaxWidth().clip(shape).background(glassFill(dark)).border(1.dp,glassEdge(dark),shape).padding(horizontal=10.dp,vertical=7.dp)) {
        BasicTextField(value=input,onValueChange=onInput,enabled=!busy,maxLines=5,
            textStyle=TextStyle(color=colors.onSurface,fontSize=16.sp,lineHeight=23.sp),cursorBrush=SolidColor(colors.primary),
            modifier=Modifier.fillMaxWidth().heightIn(min=38.dp).padding(horizontal=7.dp,vertical=7.dp),
            decorationBox={inner->
                Box {if(input.isEmpty())Text("Ask anything",fontSize=16.sp,color=colors.onSurfaceVariant);inner()}
            })
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=onAttach,enabled=!busy&&!scanning,modifier=Modifier.size(44.dp)) {Icon(Icons.Default.AddPhotoAlternate,"Attach image or document",Modifier.size(21.dp),tint=colors.onSurfaceVariant)}
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(43.dp).clip(CircleShape).background(if(dark)Color(0xff29292C) else Color(0xffE2E2E7)).border(0.7.dp,glassEdge(dark),CircleShape),contentAlignment=Alignment.Center) {
                IconButton(onClick=onVoice,enabled=!busy&&!scanning) {Icon(Icons.Default.GraphicEq,"Talk to Vee",Modifier.size(22.dp),tint=colors.onSurface)}
            }
            Spacer(Modifier.width(7.dp))
            val sendColor by animateColorAsState(if(canSend) if(dark)Color(0xffF1F1F3)else Color(0xff202024) else if(dark)Color(0xff242426)else Color(0xffE1E1E5),animationSpec=tween(if(motion)180 else 0),label="Send color")
            Box(Modifier.size(43.dp).clip(CircleShape).background(sendColor),contentAlignment=Alignment.Center) {
                IconButton(onClick=onSend,enabled=canSend) {Icon(Icons.Default.ArrowUpward,"Send",Modifier.size(22.dp),tint=if(canSend)if(dark)Color.Black else Color.White else colors.onSurfaceVariant)}
            }
        }
    }
}

internal fun quickGreeting(q:String):String? {
    val normalized=q.trim().lowercase(java.util.Locale.ROOT).replace(Regex("[!?.,]+$"),"").replace('’','\'').trim()
    return when(normalized) {
        "hi","hey","hello","yo","hiya" -> "Hey! What can I help you with?"
        "what's up","whats up","what is up","sup","wassup" -> "Hey! What's on your mind?"
        "how are you","how's it going","hows it going" -> "I'm ready to help. How's it going with you?"
        else -> null
    }
}
