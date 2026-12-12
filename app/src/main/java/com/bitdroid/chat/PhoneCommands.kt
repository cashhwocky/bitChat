package com.bitdroid.chat

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings

/*
 * Vee's quick commands: things the phone should just DO (timer, alarm, flashlight, call, open an
 * app, settings). They're matched from the start of what you said, so a question like
 * "what do you call a baby cat" goes to the LLM instead of opening the dialer.
 * command() returns null when it isn't a command; the caller then asks the LLM (or, with no
 * brain downloaded, searches the web).
 */
class PhoneCommands(private val ctx: Context) {

    data class Result(val reply: String, val closeAfter: Boolean = true, val launch: Intent? = null)

    fun execute(intent: Intent): Boolean = start(intent)

    /** "hey vee, set a timer..." -> "set a timer..." */
    fun clean(raw: String): String = raw.lowercase().trim()
        .replace(Regex("^(hey|hi|ok|okay|yo)?\\s*vee[,!.]?\\s*"), "")
        .replace(Regex("^(please|can you|could you|would you)\\s+"), "")
        .replace(Regex("[?.!]+$"), "")
        .trim()

    /** Model proposals are never arbitrary intents, shell commands, or messages. */
    fun isAiAction(raw: String): Boolean {
        val t = raw.trim()
        return t.matches(Regex("(?i)(flashlight (on|off)|open (settings|wifi settings|bluetooth settings)|set a timer for [1-9][0-9]{0,2} minutes)")) ||
            t.matches(Regex("(?i)open [a-z0-9][a-z0-9 ._'-]{0,59}"))
    }

    fun command(raw: String): Result? {
        val t = clean(raw)
        if (t.isBlank()) return Result("I'm here! What's up?", closeAfter = false)

        // only a greeting on its own; "hey how are you" is a chat, not a command
        if (t.matches(Regex("(hi|hey|hello|yo|sup|hiya)( there)?"))) return Result("Hey! What can I do?", closeAfter = false)
        if (t.matches(Regex("(thanks|thank you|thx|ty)( vee)?.*"))) return Result("Anytime!")
        if (t.matches(Regex("(never ?mind|cancel|stop|bye|goodbye)"))) return Result("Okay!")

        // flashlight / torch
        Regex("^(turn (on|off) (the )?(flashlight|torch)|(flashlight|torch)( on| off)?)$").find(t)?.let {
            val on = !t.contains("off")
            return if (setTorch(on)) Result(if (on) "Flashlight on." else "Flashlight off.")
                   else Result("I couldn't reach the flashlight.")
        }

        // timer: "set a timer for 10 minutes", "timer 5 minutes"
        Regex("^(set )?(a )?timer (for )?(\\d+)\\s*(second|sec|minute|min|hour)s?$").find(t)?.let { m ->
            val n = m.groupValues[4].toIntOrNull()?.takeIf { it in 1..999 } ?: return Result("Choose a timer from 1 to 999 units.", false)
            val unit = m.groupValues[5]
            val secs = when { unit.startsWith("s") -> n; unit.startsWith("h") -> n * 3600; else -> n * 60 }
            val word = when { unit.startsWith("s") -> "second"; unit.startsWith("h") -> "hour"; else -> "minute" }
            val i = Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, secs).putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return Result("Setting a timer for $n $word${if (n == 1) "" else "s"}.", launch = i)
        }

        // alarm: "set an alarm for 7:30 am", "wake me up at 6"
        Regex("^(set (an )?alarm|wake me up)( for| at)?\\s*(\\d{1,2})(?::|\\s)?(\\d{2})?\\s*(am|pm|a\\.m|p\\.m)?").find(t)?.let { m ->
            var hr = m.groupValues[4].toIntOrNull() ?: 7
            val min = m.groupValues[5].toIntOrNull() ?: 0
            val ap = m.groupValues[6]
            if (hr !in 0..23 || min !in 0..59 || (ap.isNotBlank() && hr !in 1..12)) return Result("That alarm time isn't valid.", false)
            if (ap.startsWith("p") && hr < 12) hr += 12
            if (ap.startsWith("a") && hr == 12) hr = 0
            val i = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hr).putExtra(AlarmClock.EXTRA_MINUTES, min)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return Result("Setting your alarm.", launch = i)
        }

        if (t.matches(Regex("(what('?s| is) (the |my )?)?(battery( level| percentage)?|how much battery( is)? left)"))) {
            val battery = ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
            val pct = battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            return Result(if (pct in 0..100) "Your battery is at $pct percent." else "Battery level is unavailable.", false)
        }
        if (t.matches(Regex("(what('?s| is) (the )?time|what time is it|time)"))) {
            return Result("It's " + android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date()) + ".", false)
        }

        // weather -> bitPrecip if it's installed
        if (t.matches(Regex("(what'?s the |how'?s the )?(weather|forecast)( today| tomorrow| like)?"))) {
            val precip = ctx.packageManager.getLaunchIntentForPackage("com.bitdroid.precip")
            if (precip != null) return Result("Opening the weather.", launch = precip.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return search("weather")
        }

        // call / dial: opens the dialer (no call permission needed)
        Regex("^(call|dial|phone)\\s+(.+)$").find(t)?.let { m ->
            val who = m.groupValues[2]
            val num = who.filter { it.isDigit() || it == '+' }
            val i = Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (num.length >= 3) i.data = Uri.parse("tel:$num")
            return Result("Opening the dialer.", launch = i)
        }

        // settings panels
        if (t.matches(Regex("(open |show )?(the )?(wi-?fi|wifi)( settings)?"))) return panel(Settings.ACTION_WIFI_SETTINGS, "Wi-Fi settings.")
        if (t.matches(Regex("(open |show )?(the )?bluetooth( settings)?"))) return panel(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth settings.")
        if (t.matches(Regex("(open )?settings"))) return panel(Settings.ACTION_SETTINGS, "Settings.")

        // "open <app>" / "launch <app>"
        Regex("^(open|launch|start)\\s+(.+?)( app)?$").find(t)?.let { m ->
            val name = m.groupValues[2].trim()
            val launch = appByName(name)
            if (launch != null) return Result("Opening $name.", launch = launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return Result("I couldn't find an app called $name.")
        }

        // explicit web searches stay web searches
        Regex("^(search( the web)?( for)?|google|look up)\\s+(.+)$").find(t)?.let { return search(it.groupValues[4]) }

        return null
    }

    /** Used when there's no LLM downloaded: hand the question to a web search. */
    fun search(q: String): Result {
        val i = Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", q).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return Result("Searching the web.", launch = Intent(Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun appByName(name: String): Intent? {
        val pm = ctx.packageManager
        val target = name.lowercase().replace(" ", "")
        var best: String? = null
        for (a in pm.getInstalledApplications(0)) {
            if (pm.getLaunchIntentForPackage(a.packageName) == null) continue
            val label = pm.getApplicationLabel(a).toString().lowercase().replace(" ", "")
            if (label == target) { best = a.packageName; break }
            if (best == null && label.isNotEmpty() && (label.contains(target) || target.contains(label))) best = a.packageName
        }
        return best?.let { pm.getLaunchIntentForPackage(it) }
    }

    private fun setTorch(on: Boolean): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull { cid ->
            cm.getCameraCharacteristics(cid).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return false
        cm.setTorchMode(id, on); true
    }.getOrDefault(false)

    private fun panel(action: String, reply: String): Result =
        Result(reply, launch = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun start(i: Intent): Boolean = runCatching { ctx.startActivity(i); true }.getOrDefault(false)
}
