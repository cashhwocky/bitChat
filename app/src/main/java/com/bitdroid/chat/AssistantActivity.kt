package com.bitdroid.chat

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** ACTION_ASSIST entry point. Shares the same model and preferences as bitChat. */
class AssistantActivity:ComponentActivity() {
    private val turns=mutableListOf<Message>()
    private var running=false
    private fun unlocked()=getSystemService(KeyguardManager::class.java)?.isDeviceLocked==false
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        if(!unlocked()){finish();return}
        enableEdgeToEdge()
        window.isStatusBarContrastEnforced=false
        window.isNavigationBarContrastEnforced=false
        val prefs=Store(this).prefs
        setContent {
            MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xffF1F1F3),onPrimary=Color.Black,surface=Color(0xff141416),background=Color.Black,onSurface=Color.White,onSurfaceVariant=Color(0xffB6B6BB),secondaryContainer=Color(0xff29292C))) {
                VoiceDialog(prefs.getBoolean("system_speech",false),prefs.getBoolean("effects",true),true,
                    onDismiss={finish()},onQuestion={q,done->handle(q,done)},overlay=true,
                    onOpenChat={startActivity(Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP));finish()})
            }
        }
    }
    private fun handle(q:String,done:(String?)->Unit) {
        if(running||!unlocked()){done(null);return}
        val prefs=Store(this).prefs
        val model=Brain.models.firstOrNull{it.id==prefs.getString("model","int4")}?:Brain.models.first()
        val quick=Calculator.answer(q)?:quickGreeting(q)
        if(quick!=null){done(quick);return}
        // Only explicit user requests are routed to device actions. Model output never launches apps.
        val command=runCatching{PhoneCommands(this).command(q)}.getOrNull()
        if(command!=null) {
            if(command.launch==null){done(command.reply);return}
            // Leave alarm, dialer, and search confirmation to their respective activities.
            val success=runCatching{startActivity(command.launch);true}.getOrDefault(false)
            if(success){done(command.reply);finish()}else done("I couldn't open that on this phone.")
            return
        }
        if(!prefs.getBoolean("terms",false)||!Brain.ready(this,model)){done("Open bitChat settings and install a local AI model first.");return}
        running=true
        lifecycleScope.launch {
            try {
                val response=Brain.answer(applicationContext,model,q,turns.toList()){}
                turns.add(Message(true,q));turns.add(Message(false,response,model.title))
                while(turns.size>8)turns.removeAt(0)
                if(unlocked()&&!isFinishing)done(response)
            } catch(e:CancellationException){throw e}
            catch(e:Exception){if(!isFinishing)done("Vee couldn't generate a response. Try again in bitChat.")}
            finally{running=false}
        }
    }
}
