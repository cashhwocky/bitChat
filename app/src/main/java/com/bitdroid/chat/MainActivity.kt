package com.bitdroid.chat

import android.os.Bundle
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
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
    var modelId by remember { mutableStateOf(store.prefs.getString("model","int4") ?: "int4") }
    var accepted by remember { mutableStateOf(store.prefs.getBoolean("terms",false)) }
    var saveHistory by remember { mutableStateOf(store.prefs.getBoolean("save",true)) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf("") }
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
    val listState=rememberLazyListState()
    val dark=theme=="Dark" || (theme=="System" && isSystemInDarkTheme())
    fun persist(next:List<Chat>) {chats=next; if(saveHistory) store.save(next)}
    fun put(c:Chat) {persist(listOf(c)+chats.filterNot {it.id==c.id})}
    fun newChat() {if(!busy) {current=UUID.randomUUID().toString(); input=""; error=""; page="chat"}}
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
    fun send() {
        val q=input.trim()
        if(q.isEmpty() || busy) return
        if(!ready || !accepted) {page="settings"; return}
        val before=chat
        val next=before.copy(title=if(before.messages.isEmpty()) q.take(48) else before.title,messages=before.messages+Message(true,q))
        put(next); input=""; live=""; error=""; busy=true; status="Generating…"
        scope.launch {
            try {
                val response=Brain.answer(context,model,q,before.messages) {chunk -> scope.launch {if(busy) live=chunk} }
                put(next.copy(messages=next.messages+Message(false,response,model.title)))
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {error=e.message ?: "Generation failed"}
            finally {busy=false; live=""; status=""}
        }
    }
    BackHandler(page!="chat" && !busy) {page="chat"}
    LaunchedEffect(chat.messages.size,live) {val count=listState.layoutInfo.totalItemsCount; if(page=="chat" && count>0) listState.scrollToItem(count-1)}
    val palette=if(dark) darkColorScheme(primary=Color(0xffB1C5FF),background=Color(0xff101115),surface=Color(0xff191B22),surfaceVariant=Color(0xff242730),onSurface=Color(0xffF0F0F4))
        else lightColorScheme(primary=Color(0xff4259A5),background=Color(0xffFAFAFC),surface=Color.White,surfaceVariant=Color(0xffEBEDF4),onSurface=Color(0xff181A20))
    MaterialTheme(colorScheme=palette) {
        Scaffold(containerColor=palette.background,contentWindowInsets=WindowInsets.safeDrawing,
            topBar={
                Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick={page=if(page=="chat") "history" else "chat"},enabled=!busy) {Icon(if(page=="chat") Icons.Default.Menu else Icons.Default.ArrowBack,contentDescription="Navigation")}
                    Column(Modifier.weight(1f)) {
                        Text(when(page) {"history"->"Your chats"; "settings"->"Settings"; else->"bitChat"},fontSize=21.sp,fontWeight=FontWeight.SemiBold)
                        if(page=="chat") Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.clickable(enabled=!busy){pick=true}) {
                            Text(model.title,fontSize=12.sp,color=palette.primary); Icon(Icons.Default.ArrowDropDown,"Select model",Modifier.size(18.dp))
                        }
                    }
                    IconButton(onClick={newChat()},enabled=!busy) {Icon(Icons.Default.Edit,"New chat")}
                    IconButton(onClick={page=if(page=="settings") "chat" else "settings"},enabled=!busy) {Icon(Icons.Default.Settings,"Settings")}
                }
            },
            bottomBar={
                if(page=="chat") Column(Modifier.imePadding().navigationBarsPadding().padding(12.dp)) {
                    if(!ready) TextButton(onClick={page="settings"},enabled=!busy) {Text("Set up your local AI")}
                    if(error.isNotBlank()) Text(error,color=palette.error,modifier=Modifier.padding(8.dp))
                    Surface(shape=RoundedCornerShape(28.dp),color=palette.surfaceVariant) {
                        Row(Modifier.padding(8.dp),verticalAlignment=Alignment.Bottom) {
                            TextField(value=input,onValueChange={input=it},modifier=Modifier.weight(1f),placeholder={Text("Ask anything")},enabled=!busy,maxLines=5,
                                colors=TextFieldDefaults.colors(focusedContainerColor=Color.Transparent,unfocusedContainerColor=Color.Transparent,disabledContainerColor=Color.Transparent,focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent,disabledIndicatorColor=Color.Transparent))
                            FilledIconButton(onClick={send()},enabled=input.isNotBlank()&&!busy) {Icon(Icons.Default.ArrowUpward,"Send")}
                        }
                    }
                    Text("Runs on your device · AI can make mistakes",fontSize=11.sp,color=palette.onSurfaceVariant,modifier=Modifier.align(Alignment.CenterHorizontally).padding(top=8.dp))
                }
            }
        ) { padding ->
            when(page) {
                "history" -> Column(Modifier.padding(padding).padding(16.dp)) {
                    OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),placeholder={Text("Search chats")},leadingIcon={Icon(Icons.Default.Search,"Search")},singleLine=true,shape=RoundedCornerShape(18.dp))
                    Spacer(Modifier.height(12.dp))
                    LazyColumn {
                        items(chats.filter{it.title.contains(search,true)||it.messages.any{m->m.text.contains(search,true)}},key={it.id}) {c->
                            Row(Modifier.fillMaxWidth().clickable(enabled=!busy){current=c.id;page="chat";error=""}.padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                                Icon(Icons.Default.ChatBubbleOutline,null, tint=palette.primary)
                                Column(Modifier.weight(1f).padding(start=12.dp)) {Text(c.title,fontWeight=FontWeight.Medium,maxLines=1);Text(c.messages.size.toString()+" messages",fontSize=12.sp,color=palette.onSurfaceVariant)}
                                IconButton(onClick={rename=c;titleInput=c.title},enabled=!busy) {Icon(Icons.Default.Edit,"Rename")}
                                IconButton(onClick={persist(chats.filterNot{it.id==c.id});if(current==c.id)newChat()},enabled=!busy) {Icon(Icons.Default.DeleteOutline,"Delete")}
                            }
                        }
                        if(chats.isEmpty()) item {Text("Your conversations will appear here.",Modifier.padding(16.dp))}
                    }
                }
                "settings" -> Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                    Text("Make it yours",fontSize=28.sp,fontWeight=FontWeight.SemiBold)
                    Text("Local models, appearance and privacy",color=palette.onSurfaceVariant)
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
                else -> Box(Modifier.padding(padding).fillMaxSize()) {
                    if(chat.messages.isEmpty() && !busy) Column(Modifier.align(Alignment.Center).padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Icon(Icons.Default.AutoAwesome,null,Modifier.size(44.dp),tint=palette.primary)
                        Spacer(Modifier.height(18.dp))
                        Text("How can I help?",fontSize=32.sp,fontWeight=FontWeight.SemiBold)
                        Text(if(ready) "A little intelligence, right on your phone." else "Set up Gemma to start chatting.",color=palette.onSurfaceVariant)
                        Spacer(Modifier.height(20.dp))
                        listOf("Explain a concept","Help me write something","Brainstorm app ideas").forEach {suggestion->
                            OutlinedButton(onClick={input=suggestion},shape=RoundedCornerShape(20.dp)) {Text(suggestion)}
                        }
                    } else LazyColumn(state=listState,modifier=Modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp),verticalArrangement=Arrangement.spacedBy(18.dp)) {
                        items(chat.messages) {m->
                            Column(Modifier.fillMaxWidth(),horizontalAlignment=if(m.user) Alignment.End else Alignment.Start) {
                                if(!m.user) Text(m.model,fontSize=11.sp,color=palette.primary,modifier=Modifier.padding(bottom=6.dp))
                                Surface(color=if(m.user) palette.surfaceVariant else Color.Transparent,shape=RoundedCornerShape(22.dp)) {
                                    androidx.compose.foundation.text.selection.SelectionContainer {
                                        Text(m.text,Modifier.widthIn(max=if(m.user) 320.dp else 600.dp).padding(if(m.user) 14.dp else 2.dp),fontSize=16.sp,lineHeight=24.sp)
                                    }
                                }
                                if(!m.user) TextButton(onClick={clipboard.setText(AnnotatedString(m.text))}) {Icon(Icons.Default.ContentCopy,null,Modifier.size(15.dp));Spacer(Modifier.width(6.dp));Text("Copy")}
                            }
                        }
                        if(busy) item {Column {Text(model.title,fontSize=11.sp,color=palette.primary);Text(live.ifBlank {status.ifBlank{"Thinking…"}},fontSize=16.sp,lineHeight=24.sp)}}
                    }
                }
            }
        }
        if(pick) AlertDialog(onDismissRequest={pick=false},title={Text("Choose a model")},text={Column {
            Brain.models.forEach{m -> Row(Modifier.fillMaxWidth().clickable {if(Brain.ready(context,m))select(m) else {pick=false;page="settings"}}.padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically){RadioButton(selected=m.id==modelId,onClick=null);Spacer(Modifier.width(10.dp));Column {Text(m.title);Text(if(Brain.ready(context,m)) "Tested on this device" else "Setup required",fontSize=12.sp)}}}
        }},confirmButton={TextButton(onClick={pick=false}){Text("Done")}})
        if(clear) AlertDialog(onDismissRequest={clear=false},title={Text("Clear all chats?")},text={Text("This permanently removes saved conversations from this device.")},confirmButton={TextButton(onClick={persist(emptyList());store.save(emptyList());newChat();clear=false}){Text("Clear")}},dismissButton={TextButton(onClick={clear=false}){Text("Cancel")}})
        rename?.let {c -> AlertDialog(onDismissRequest={rename=null},title={Text("Rename chat")},text={OutlinedTextField(titleInput,{titleInput=it},singleLine=true)},confirmButton={TextButton(onClick={if(titleInput.isNotBlank())put(c.copy(title=titleInput.trim().take(80)));rename=null}){Text("Save")}},dismissButton={TextButton(onClick={rename=null}){Text("Cancel")}})}
    }
}
