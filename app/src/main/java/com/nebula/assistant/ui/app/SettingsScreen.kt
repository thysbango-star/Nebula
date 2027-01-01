package com.nebula.assistant.ui.app

import androidx.compose.foundation.layout.width

import androidx.compose.ui.semantics.selected

import androidx.compose.ui.semantics.semantics

import androidx.compose.ui.graphics.Brush

import androidx.compose.foundation.layout.heightIn

import androidx.compose.material.icons.automirrored.rounded.ArrowBack

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nebula.assistant.data.NebulaPrefs
import kotlinx.coroutines.launch

data class SettingsActions(
    val close: () -> Unit,
    val saveKey: (String) -> Unit,
    val testKey: suspend (String) -> String,
    val getKey: () -> Unit,
    val setWake: (Boolean) -> Unit,
    val wakeSensitivity: (Float) -> Unit,
    val requestPerm: (Perm) -> Unit,
    val restricted: () -> Unit,
    val previewSound: (Boolean) -> Unit,
    val setDefaultSound: (Boolean) -> Unit,
    val setTheme: (String) -> Unit,
    val replayOnboarding: () -> Unit,
)

@Composable
fun SettingsScreen(prefs: NebulaPrefs, perms: List<Perm>, a: SettingsActions, version: String) {
    val p = Pal
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var keyStatus by remember { mutableStateOf<String?>(null) }
    var hasKey by remember { mutableStateOf(prefs.groqKey.isNotBlank()) }
    var testing by remember { mutableStateOf(false) }
    var wake by remember { mutableStateOf(prefs.wakeEnabled) }
    var sens by remember { mutableFloatStateOf(prefs.sensitivity) }
    var glow by remember { mutableFloatStateOf(prefs.vibranceIntensity) }
    var theme by remember { mutableStateOf(prefs.theme) }
    var tick by remember { mutableStateOf(0) } // re-read toggles after changes

    Column(Modifier.fillMaxSize().background(p.bg).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", a.close)
        }
        Text("Settings", style = MaterialTheme.typography.displayMedium, modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 4.dp))

        Group("Groq · Nebula's brain", if (hasKey) "Connected" else "Not set up", if (hasKey) p.ok else p.warn) {
            Text("Nebula thinks with Groq: fast and consistent. Paste your key from console.groq.com (starts with gsk_). It stays on this phone.", style = MaterialTheme.typography.bodySmall, color = p.dim)
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.bg).padding(14.dp)) {
                if (key.isEmpty()) Text(if (hasKey) "Replace key…" else "gsk_…", color = p.faint, style = MaterialTheme.typography.bodyMedium)
                BasicTextField(key, { key = it.trim() }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.text), cursorBrush = SolidColor(p.flame), modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Btn("Save", primary = true) { if (key.length >= 20) { a.saveKey(key); key = ""; hasKey = true; keyStatus = "Saved. Tap Test to check it." } else keyStatus = "That doesn't look like a full key." }
                Btn(if (testing) "Testing…" else "Test") { if (!testing) scope.launch { testing = true; keyStatus = a.testKey(key); testing = false } }
                Spacer(Modifier.weight(1f))
                Text("Get a free key ›", style = MaterialTheme.typography.labelLarge, color = p.flame, modifier = Modifier.pressable(a.getKey))
            }
            keyStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = p.dim, modifier = Modifier.padding(top = 10.dp)) }
        }

        IntelligenceGroup(prefs)
        ConnectionsCheck(prefs)

        Group("Hey Nebula") {
            Toggle("Listen for the wake word", "Fully offline. Nothing leaves your phone until Nebula wakes.", wake) { wake = it; a.setWake(it) }
            Text("Sensitivity · ${if (sens < 0.34f) "Relaxed" else if (sens > 0.66f) "Eager" else "Balanced"}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
            Slider(sens, { sens = it }, onValueChangeFinished = { a.wakeSensitivity(sens) }, colors = sliderColors())
            Toggle("Speak replies", "Answers out loud as well as on screen.", prefs.speakReplies) { prefs.speakReplies = it; tick++ }
            Keyed(tick) {
                Toggle("Conversation mode", "After Nebula answers it keeps listening a few seconds, so you can just ask a follow-up.", prefs.followUps) { prefs.followUps = it; tick++ }
                Toggle("Share my screen", "Nebula looks at your screen when you ask something, so it understands what you're looking at. Needs Screen control (Android 11+).", prefs.screenShare) { prefs.screenShare = it; tick++ }
            }
        }

        NameCoach(prefs)

        VoiceGroup(prefs)

        Group("Nebula presence") {
            Keyed(tick) {
                Text("Glass", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 6.dp))
                val style = com.nebula.assistant.voice.GlassStyle.of(prefs.glassStyle)
                ChipRow(com.nebula.assistant.voice.GlassStyle.entries.map { it.label }, style.label) { label ->
                    com.nebula.assistant.voice.GlassStyle.entries.firstOrNull { it.label == label }?.let { prefs.glassStyle = it.id; tick++ }
                }
                Text(style.note, style = MaterialTheme.typography.bodySmall, color = Pal.dim, modifier = Modifier.padding(top = 6.dp))
                Toggle("Edge light", "A soft light round the screen edge that shows what Nebula is doing. Never covers anything you can tap.", prefs.edgeLight) { prefs.edgeLight = it; tick++ }
                Toggle("Lighter effects (V2 Lite)", "Simpler glass, light and call-up pixels for older or slower phones. Saves battery; Nebula looks a little flatter.", prefs.lighterEffects) { prefs.lighterEffects = it; tick++ }
            }
        }

        Group("Nebula Notch") {
            NotchSize(prefs)
            Keyed(tick) {
                Toggle("Notch", "The live island at the top of your screen.", prefs.notchEnabled) { prefs.notchEnabled = it; tick++ }
                Toggle("Music", "What's playing, with controls.", prefs.notchMusic) { prefs.notchMusic = it; tick++ }
                Toggle("Incoming calls", "Answer or decline from the island.", prefs.notchCalls) { prefs.notchCalls = it; tick++ }
                Toggle("Messages", "New message previews with reply.", prefs.notchMessages) { prefs.notchMessages = it; tick++ }
                Toggle("Live Activities", "Rides, deliveries, directions, timers and downloads from your apps, live in the notch.", prefs.notchLive) { prefs.notchLive = it; tick++ }
                Toggle("Volume", "Animated level when you press the volume keys.", prefs.notchVolume) { prefs.notchVolume = it; tick++ }
                Toggle("Earbuds & headphones", "Shows when AirPods, Buds or headphones connect.", prefs.notchDevices) { prefs.notchDevices = it; tick++ }
                Toggle("Charging", "A battery fills in the notch when you plug in or unplug.", prefs.notchCharging) { prefs.notchCharging = it; tick++ }
                Toggle("Ring / silent", "Shows the bell when you switch between ring, vibrate and silent.", prefs.notchRinger) { prefs.notchRinger = it; tick++ }
                Toggle("Unlock animation", "Scan ring → tick when your phone unlocks.", prefs.notchUnlock) { prefs.notchUnlock = it; tick++ }
                Toggle("Nebula tasks", "Live progress of what Nebula is doing.", prefs.notchTasks) { prefs.notchTasks = it; tick++ }
            }
            Text("Needs Screen control (and Notification access for music, messages and calls).", style = MaterialTheme.typography.bodySmall, color = p.faint, modifier = Modifier.padding(top = 6.dp))
        }

        R3cketGroup(prefs)
        SportsGroup(prefs)
        ContactGroup(prefs)
        BeamGroup(prefs)
        RovianGroup(prefs)

        Group("Vibrance glow") {
            Text("The light that wraps the screen when Nebula wakes.", style = MaterialTheme.typography.bodySmall, color = p.dim)
            Slider(glow, { glow = it }, onValueChangeFinished = { prefs.vibranceIntensity = glow }, colors = sliderColors())
        }

        Group("Sounds") {
            Keyed(tick) {
                Toggle("Voice cues", "Chimes when Nebula wakes and stops listening.", prefs.voiceCues) { prefs.voiceCues = it; tick++ }
                Toggle("Task sounds", "When a task completes, fails or needs you.", prefs.taskSounds) { prefs.taskSounds = it; tick++ }
            }
            Text("Nebula's own ringtone and notification tone", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("▶ Ringtone") { a.previewSound(true) }
                Btn("Set as ringtone") { a.setDefaultSound(true) }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("▶ Chime") { a.previewSound(false) }
                Btn("Set for notifications") { a.setDefaultSound(false) }
            }
        }

        Group("Messaging") {
            Keyed(tick) { Toggle("Ask before sending messages", "Calls and payments always ask.", prefs.confirmMessages) { prefs.confirmMessages = it; tick++ } }
        }

        Group("Appearance") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (v, l) -> Chip(l, theme == v) { theme = v; a.setTheme(v) } }
            }
            Spacer(Modifier.height(16.dp))
            Text("Theme", style = MaterialTheme.typography.labelLarge, color = p.dim)
            Spacer(Modifier.height(10.dp))
            ThemePicker()
        }

        Group("Permissions") {
            perms.forEach { perm -> PermRow(perm) { a.requestPerm(perm) } }
            Text("Can't switch on Screen control or Notification access? Android blocks them for apps installed from a file. Open App info → ⋮ → “Allow restricted settings”, then try again.",
                style = MaterialTheme.typography.bodySmall, color = p.dim, modifier = Modifier.padding(top = 8.dp))
            Text("Open App info ›", style = MaterialTheme.typography.labelLarge, color = p.flame, modifier = Modifier.padding(top = 8.dp).pressable(a.restricted))
        }

        Group("About") {
            Text("Nebula $version", style = MaterialTheme.typography.bodyMedium)
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val scope = rememberCoroutineScope()
            var upd by remember { mutableStateOf("") }
            Text("Check for updates ›", style = MaterialTheme.typography.labelLarge, color = p.flame, modifier = Modifier.padding(top = 8.dp).pressable(onClick = {
                upd = "Checking…"
                scope.launch { val i = runCatching { com.nebula.assistant.support.Updates.check(ctx) }.getOrNull(); upd = if (i != null) "${i.name} is ready — see the banner at the top." else "You're on the latest version." }
            }))
            if (upd.isNotEmpty()) Text(upd, style = MaterialTheme.typography.bodySmall, color = p.dim)
            Text("Report a problem to Claude ›", style = MaterialTheme.typography.labelLarge, color = p.flame, modifier = Modifier.padding(top = 8.dp).pressable(onClick = {
                com.nebula.assistant.support.Reporter.open(ctx, "Problem: (describe what went wrong)")
            }))
            Text("Opens a pre-filled report on GitHub for you to check and send. Claude reads new reports daily, fixes them and ships an update.",
                style = MaterialTheme.typography.bodySmall, color = p.dim)
            Text("Show the welcome tour again ›", style = MaterialTheme.typography.labelLarge, color = p.flame, modifier = Modifier.padding(top = 8.dp).pressable(a.replayOnboarding))
        }
        Spacer(Modifier.height(30.dp))
    }
}

// ---------------------------------------------------------------------- backup keys

// ---------------------------------------------------------------------- voice


/**
 * Settings › Check connections: tries each service Nebula uses, for real, and says plainly what works and why not.
 * (Thinking with Gemini, Gemini's voice, ElevenLabs' voice, OpenAI.)
 */
@Composable
private fun ConnectionsCheck(prefs: NebulaPrefs) {
    val p = Pal
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var lines by remember { mutableStateOf<List<Pair<Boolean?, String>>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    Group("Check connections", if (busy) "Checking…" else "", p.dim) {
        Text("Tests each service Nebula uses, right now, and tells you what's working.", style = MaterialTheme.typography.bodySmall, color = p.dim)
        lines.forEach { (ok, t) ->
            Text("${when (ok) { true -> "✓"; false -> "✗"; null -> "–" }}  $t", style = MaterialTheme.typography.bodySmall,
                color = when (ok) { true -> p.ok; false -> p.warn; null -> p.dim }, modifier = Modifier.padding(top = 6.dp))
        }
        Row(Modifier.padding(top = 10.dp)) {
            Btn(if (busy) "Checking…" else "Check connections", primary = true) {
                if (!busy) scope.launch {
                    busy = true; lines = emptyList()
                    com.nebula.assistant.rovian.Registry.benched.clear()
                    val out = mutableListOf<Pair<Boolean?, String>>()
                    fun add(ok: Boolean?, t: String) { out += ok to t; lines = out.toList() }
                    if (prefs.groqKey.isBlank()) add(false, "Thinking (Groq): no key yet. Paste it at the top of Settings.")
                    else {
                        val r = com.nebula.assistant.agent.AiClient(prefs).test("")
                        add(r.startsWith("Connected"), if (r.startsWith("Connected")) "Thinking (Groq): working." else "Thinking (Groq): $r")
                    }
                    if (prefs.geminiKey.isBlank()) add(null, "Gemini (voice, Live and pictures): not added.")
                    else {
                        val r = com.nebula.assistant.agent.AiClient(prefs).testGemini()
                        add(r.startsWith("Connected"), if (r.startsWith("Connected")) "Gemini: working." else "Gemini: $r")
                        val v = com.nebula.assistant.voice.Speaker(ctx).probe("gemini")
                        add(v == null, if (v == null) "Gemini voice: working." else "Gemini voice: $v")
                    }
                    if (prefs.elevenKey.isBlank()) add(null, "ElevenLabs voice: no key yet. Add it under Voice.")
                    else { val v = com.nebula.assistant.voice.Speaker(ctx).probe("eleven"); add(v == null, if (v == null) "ElevenLabs voice: working." else "ElevenLabs voice: $v") }
                    if (prefs.openaiKey.isBlank()) add(null, "OpenAI (optional): not added.")
                    else { val o = openAiCheck(prefs.openaiKey); add(o == null, if (o == null) "OpenAI: working." else "OpenAI: $o") }
                    busy = false
                }
            }
        }
    }
}

/** A tiny real request to OpenAI. null = it answers; otherwise the plain reason (no credit, bad key…). */
private suspend fun openAiCheck(key: String, base: String = "https://api.openai.com/v1", model: String = com.nebula.assistant.agent.AiClient.OPENAI_MODEL): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching {
        val c = (java.net.URL("$base/chat/completions").openConnection() as java.net.HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 8000; readTimeout = 20000
            setRequestProperty("Authorization", "Bearer ${key.trim()}"); setRequestProperty("Content-Type", "application/json")
        }
        val body = org.json.JSONObject().put("model", model)
            .put("messages", org.json.JSONArray().put(org.json.JSONObject().put("role", "user").put("content", "Say hi.")))
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val err = if (code in 200..299) "" else c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
        c.disconnect()
        when {
            code in 200..299 -> null
            code == 401 -> "the key isn't valid."
            "insufficient_quota" in err || "billing" in err -> "this account has no credit, so Nebula won't use it until it's topped up."
            code == 429 -> "rate-limited right now."
            else -> "error $code."
        }
    }.getOrElse { "couldn't reach it." }
}

/** The voices on the user's own ElevenLabs account, by name (real list from their key). */
@Composable
private fun ElevenVoices(prefs: NebulaPrefs, onStatus: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var voices by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var chosen by remember { mutableStateOf(prefs.elevenVoice) }
    var loading by remember { mutableStateOf(false) }
    Text("Voice: ${prefs.elevenVoiceName}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
    if (voices.isEmpty()) Row(Modifier.padding(top = 8.dp)) {
        Btn(if (loading) "Loading…" else "Load my voices") {
            if (!loading) scope.launch {
                loading = true
                voices = runCatching {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val c = (java.net.URL("https://api.elevenlabs.io/v1/voices").openConnection() as java.net.HttpURLConnection).apply {
                            setRequestProperty("xi-api-key", prefs.elevenKey.trim()); connectTimeout = 8000; readTimeout = 15000
                        }
                        val code = c.responseCode
                        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                        c.disconnect()
                        if (code !in 200..299) error(if (code == 401) "ElevenLabs didn't accept the key." else "ElevenLabs error $code.")
                        val arr = org.json.JSONObject(text).optJSONArray("voices") ?: org.json.JSONArray()
                        (0 until arr.length()).map { arr.getJSONObject(it) }.map { it.optString("voice_id") to it.optString("name").substringBefore(" - ") }
                            .filter { it.first.isNotBlank() }
                    }
                }.getOrElse { onStatus(it.message ?: "Couldn't load voices."); emptyList() }
                loading = false
            }
        }
    } else Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        voices.forEach { (id, name) -> Chip(name, chosen == id) { chosen = id; prefs.elevenVoice = id; prefs.elevenVoiceName = name; onStatus("$name it is. Tap Hear Nebula.") } }
    }
}

@Composable
private fun VoiceGroup(prefs: NebulaPrefs) {
    val p = Pal
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var engine by remember { mutableStateOf(prefs.voiceEngine) }
    var voice by remember { mutableStateOf(prefs.liveVoice) }
    var fast by remember { mutableStateOf(prefs.elevenFast) }
    var eleven by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf(false) }
    val speaker = remember { com.nebula.assistant.voice.Speaker(ctx) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { speaker.release() } }

    fun test() {
        if (playing) { speaker.stop(); playing = false; return }
        scope.launch {
            playing = true; status = null
            speaker.speak("Hey, I'm Nebula. This is how I'll sound when we talk.")
            status = speaker.lastProblem?.let { "Used the phone voice: $it" } ?: if (prefs.voiceEngine == "system") "That's the phone's own voice." else "That's the natural voice. Sounds good?"
            playing = false
        }
    }

    Group("Voice", when (engine) { "gemini" -> "Gemini"; "eleven" -> "ElevenLabs"; else -> "Phone" }, p.ok) {
        Text("How Nebula sounds when it talks back.", style = MaterialTheme.typography.bodySmall, color = p.dim)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("eleven" to "ElevenLabs", "gemini" to "Gemini", "system" to "Phone voice").forEach { (v, l) ->
                Chip(l, engine == v) { engine = v; prefs.voiceEngine = v; status = null }
            }
        }
        when (engine) {
            "gemini" -> {
                Text("Nebula's own natural voice from Gemini, the same one as Live, using your Gemini key.",
                    style = MaterialTheme.typography.bodySmall, color = p.dim, modifier = Modifier.padding(top = 10.dp))
                Text("Voice", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Charon", "Puck", "Kore", "Aoede", "Fenrir", "Leda", "Orus", "Zephyr").forEach { v -> Chip(v, voice == v) { voice = v; prefs.liveVoice = v; status = null } }
                }
            }
            "eleven" -> {
                Text("Clean, sophisticated voices from ElevenLabs. Paste your API key (elevenlabs.io → Profile → API keys); it stays on this phone. Nebula still thinks and searches with Gemini.",
                    style = MaterialTheme.typography.bodySmall, color = p.dim, modifier = Modifier.padding(top = 10.dp))
                Box(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.bg).padding(14.dp)) {
                    if (eleven.isEmpty()) Text(if (prefs.elevenKey.isNotBlank()) "Key saved · paste to replace" else "ElevenLabs key", color = p.faint, style = MaterialTheme.typography.bodyMedium)
                    BasicTextField(eleven, { eleven = it.trim() }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.text), cursorBrush = SolidColor(p.flame), modifier = Modifier.fillMaxWidth())
                }
                if (eleven.isNotEmpty()) Row(Modifier.padding(top = 8.dp)) { Btn("Save key", primary = true) { prefs.elevenKey = eleven; eleven = ""; status = "Saved. Load your voices below." } }
                if (prefs.elevenKey.isNotBlank()) ElevenVoices(prefs) { status = it }
                Toggle("Faster replies", "Uses ElevenLabs' quickest model. Off: their best-sounding model, a moment slower to start.", fast) { fast = it; prefs.elevenFast = it }
            }
            else -> Text("Uses the voice installed on your phone (Samsung or Google). Works offline.",
                style = MaterialTheme.typography.bodySmall, color = p.dim, modifier = Modifier.padding(top = 10.dp))
        }
        Row(Modifier.padding(top = 12.dp)) { Btn(if (playing) "■ Stop" else "▶ Hear Nebula", primary = true) { test() } }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = p.dim, modifier = Modifier.padding(top = 8.dp)) }
    }
}

// ---------------------------------------------------------------------- notch size

@Composable
private fun NotchSize(prefs: NebulaPrefs) {
    val p = Pal
    var scale by remember { mutableFloatStateOf(prefs.notchScale) }
    var height by remember { mutableFloatStateOf(prefs.notchHeight) }
    var y by remember { mutableFloatStateOf(prefs.notchY) }
    var x by remember { mutableFloatStateOf(prefs.notchX) }
    val scope = rememberCoroutineScope()
    var hide by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun live(set: () -> Unit) { set(); hide?.cancel(); com.nebula.assistant.notch.NotchBus.preview.value = true }
    fun done() { hide?.cancel(); hide = scope.launch { kotlinx.coroutines.delay(1800); com.nebula.assistant.notch.NotchBus.preview.value = false } }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { com.nebula.assistant.notch.NotchBus.preview.value = false } }

    Text("Size & position — the island moves as you drag.", style = MaterialTheme.typography.bodySmall, color = p.dim)
    SliderRow("Size", "${(scale * 100).toInt()}%", scale, 0.7f..1.5f, { scale = it; live { prefs.notchScale = it } }, ::done)
    SliderRow("Height", "${(height * 100).toInt()}%", height, 0.7f..1.6f, { height = it; live { prefs.notchHeight = it } }, ::done)
    SliderRow("Down from top", "${y.toInt()}", y, -20f..60f, { y = it; live { prefs.notchY = it } }, ::done)
    SliderRow("Left / right", "${x.toInt()}", x, -120f..120f, { x = it; live { prefs.notchX = it } }, ::done)
    Row(Modifier.padding(top = 4.dp, bottom = 8.dp)) {
        Btn("Reset") { scale = 1f; height = 1f; y = 0f; x = 0f; live { prefs.notchScale = 1f; prefs.notchHeight = 1f; prefs.notchY = 0f; prefs.notchX = 0f }; done() }
    }
}

@Composable
private fun SliderRow(label: String, value: String, v: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit, onDone: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelMedium, color = Pal.dim)
    }
    Slider(v, onChange, valueRange = range, onValueChangeFinished = onDone, colors = sliderColors())
}

// ---------------------------------------------------------------------- R3cket

@Composable
private fun R3cketGroup(prefs: NebulaPrefs) {
    val p = Pal
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var interval by remember { mutableFloatStateOf(prefs.clickInterval.toFloat()) }
    var showApps by remember { mutableStateOf(false) }
    Group("R3cket", "Game mode", p.flame) {
        Text("Spots when you're in a game. “Hey Nebula” becomes a slim bar at the top so play never stops, and you can say “auto-click”, “set tap points”, “faster” or “stop clicking”.",
            style = MaterialTheme.typography.bodySmall, color = p.dim)
        Keyed(tick) {
            Toggle("R3cket", "Detect games automatically.", prefs.r3cketEnabled) { prefs.r3cketEnabled = it; tick++ }
            Toggle("Quiet island", "Hide message pop-ups and music while you play.", prefs.r3cketQuiet) { prefs.r3cketQuiet = it; tick++ }
            Toggle("Keep screen awake", "Stops the screen dimming mid-game.", prefs.r3cketAwake) { prefs.r3cketAwake = it; tick++ }
            Toggle("Boost on launch", "Closes apps idling in the background to free memory for the game, and shows how much it freed.", prefs.r3cketBoost) { prefs.r3cketBoost = it; tick++ }
            Toggle("Do not disturb while playing", "Silences calls and notifications during a game, then puts things back.", prefs.r3cketDnd) {
                prefs.r3cketDnd = it; tick++
                if (it && !com.nebula.assistant.game.R3cket.dndAllowed(ctx)) runCatching {
                    ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            Toggle("Game HUD", "Game time, ping and the phone's heat state, no bigger than the notch. Tap it for R3cket's tools.", prefs.r3cketHud) { prefs.r3cketHud = it; tick++ }
            Toggle("Lite island while playing", "The notch drops its heavy effects and Nebula checks scores less often, so the game gets the phone.", prefs.r3cketLite) { prefs.r3cketLite = it; tick++ }
            Toggle("Crosshair", "A centre aim dot for shooters (can also be switched from the panel).", prefs.r3cketCrosshair) { prefs.r3cketCrosshair = it; tick++ }
        }
        val cps = 1000f / interval
        SliderRow("Auto-click speed", if (cps >= 1) "${"%.1f".format(cps)} taps/s" else "every ${"%.1f".format(interval / 1000f)} s",
            kotlin.math.ln(interval), kotlin.math.ln(30f)..kotlin.math.ln(5000f),
            { interval = kotlin.math.exp(it) }, { com.nebula.assistant.game.R3cket.setInterval(ctx, interval.toInt()) })
        Text("Some online games ban auto-clickers in their rules (and may suspend accounts). Use it in games where that's allowed.",
            style = MaterialTheme.typography.bodySmall, color = p.faint, modifier = Modifier.padding(top = 4.dp))
        Text(if (showApps) "Hide game list ›" else "Choose which apps count as games ›", style = MaterialTheme.typography.labelLarge, color = p.flame,
            modifier = Modifier.padding(top = 10.dp).pressable(onClick = { showApps = !showApps }))
        if (showApps) GameList(prefs)
    }
}

@Composable
private fun GameList(prefs: NebulaPrefs) {
    val p = Pal
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val apps = remember {
        val pm = ctx.packageManager
        pm.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }.filter { it.first != ctx.packageName }.sortedBy { it.second.lowercase() }
    }
    var picked by remember { mutableStateOf(prefs.gamePackages) }
    var blocked by remember { mutableStateOf(prefs.notGames) }
    // Looking inside apps for a game engine takes a moment: do it off the main thread.
    val detected by androidx.compose.runtime.produceState(emptySet<String>(), apps) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val clean = NebulaPrefs(ctx).also { } // fresh read, ignoring the user's own lists below
            apps.map { it.first }.filter { p -> p !in clean.gamePackages && p !in clean.notGames && com.nebula.assistant.game.R3cket.isGame(ctx, p, clean) }.toSet()
        }
    }
    Column(Modifier.padding(top = 6.dp)) {
        if (detected.isEmpty()) Text("Scanning your apps for games…", style = MaterialTheme.typography.bodySmall, color = p.faint)
        apps.forEach { (pkg, label) ->
            val auto = pkg in detected && pkg !in picked
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                if (auto) Text("auto", style = MaterialTheme.typography.labelMedium, color = p.ok, modifier = Modifier.padding(end = 8.dp))
                Switch((auto || pkg in picked) && pkg !in blocked, { on ->
                    picked = if (on && !auto) picked + pkg else picked - pkg; prefs.gamePackages = picked
                    blocked = if (on) blocked - pkg else if (auto) blocked + pkg else blocked; prefs.notGames = blocked
                }, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = p.flame, checkedBorderColor = Color.Transparent,
                    uncheckedThumbColor = p.faint, uncheckedTrackColor = p.surface2, uncheckedBorderColor = p.line))
            }
        }
    }
}

// ---------------------------------------------------------------------- Sports

@Composable
private fun SportsGroup(prefs: NebulaPrefs) {
    val p = Pal
    var tick by remember { mutableStateOf(0) }
    var following by remember { mutableStateOf(prefs.sportsTeams.mapNotNull(com.nebula.assistant.sports.Sports.Team::decode)) }
    var sport by remember { mutableStateOf<String?>(null) }
    var country by remember { mutableStateOf<String?>(null) }
    var league by remember { mutableStateOf<com.nebula.assistant.sports.Sports.League?>(null) }
    var query by remember { mutableStateOf("") }
    fun save(list: List<com.nebula.assistant.sports.Sports.Team>) { following = list; prefs.sportsTeams = list.map { it.encode() }.toSet() }
    Group("Sports", if (following.isEmpty()) null else "${following.size} team${if (following.size == 1) "" else "s"}", p.ok) {
        Text("Football, rugby and cricket (plus US sports). Follow your teams and their live score sits around the camera while they play; tap it for the full card. Goals, tries, sixes and wickets get their own moment.",
            style = MaterialTheme.typography.bodySmall, color = p.dim)
        Keyed(tick) {
            Toggle("Live scores in the notch", "Only while one of your teams is playing.", prefs.sportsOn) { prefs.sportsOn = it; tick++ }
            Toggle("Goal moments", "The goal animation, a buzz and a cheer when your team scores.", prefs.sportsGoals) { prefs.sportsGoals = it; tick++ }
            Toggle("Cards & substitutions", "Yellow and red cards (with rugby's sin-bin and 20-minute timers), substitution boards, and who scored.", prefs.sportsEvents) { prefs.sportsEvents = it; tick++ }
        }
        Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            listOf("Arsenal goal" to "goal", "Kick-off" to "intro", "Full time" to "fulltime", "Seagulls" to "gulls", "Springbok try" to "try", "Lineup" to "lineup", "VAR" to "var", "TMO" to "tmo",
                "Added time" to "added", "Red card" to "cards", "Substitution" to "sub", "A six" to "six")
                .forEachIndexed { i, (label, which) ->
                    if (i > 0) Spacer(Modifier.size(8.dp))
                    Btn(label, primary = i == 0) { com.nebula.assistant.sports.Sports.startDemo(which) }
                }
        }
        Text("Watch the top of your screen.", style = MaterialTheme.typography.bodySmall, color = p.faint, modifier = Modifier.padding(top = 4.dp))
        if (following.isNotEmpty()) {
            Text("Following", style = MaterialTheme.typography.labelLarge, color = p.dim, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
            following.forEach { t ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TeamDot(t)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(t.name, style = MaterialTheme.typography.bodyLarge)
                        val lg = com.nebula.assistant.sports.Sports.league(t.league)
                        Text(listOfNotNull(lg?.sport, lg?.name).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = p.faint)
                    }
                    Icon(Icons.Rounded.Close, "Unfollow", tint = p.faint, modifier = Modifier.size(22.dp).pressable(onClick = { save(following - t) }))
                }
            }
        }
        // Pick: sport → country → league → team.
        Text("Add a team", style = MaterialTheme.typography.labelLarge, color = p.dim, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
        val all = com.nebula.assistant.sports.Sports.LEAGUES
        ChipRow(com.nebula.assistant.sports.Sports.SPORTS, sport) { sport = if (sport == it) null else it; country = null; league = null; query = "" }
        sport?.let { sp ->
            val countries = all.filter { it.sport == sp }.map { it.country }.distinct()
            Text("Country", style = MaterialTheme.typography.labelMedium, color = p.faint, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
            ChipRow(countries, country) { c ->
                country = if (country == c) null else c; query = ""
                league = all.filter { it.sport == sp && it.country == c }.singleOrNull()
            }
            country?.let { c ->
                val leagues = all.filter { it.sport == sp && it.country == c }
                if (leagues.size > 1) {
                    Text("League", style = MaterialTheme.typography.labelMedium, color = p.faint, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                    ChipRow(leagues.map { it.name }, league?.name) { n -> league = leagues.firstOrNull { it.name == n }; query = "" }
                } else Text(leagues.firstOrNull()?.name ?: "", style = MaterialTheme.typography.bodySmall, color = p.dim, modifier = Modifier.padding(top = 8.dp))
            }
        }
        league?.let { lg ->
            val teams by androidx.compose.runtime.produceState<List<com.nebula.assistant.sports.Sports.Team>?>(null, lg) {
                value = runCatching { com.nebula.assistant.sports.Sports.teams(lg) }.getOrDefault(emptyList())
            }
            Box(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.surface2).padding(horizontal = 14.dp, vertical = 11.dp)) {
                if (query.isEmpty()) Text("Search ${lg.name}", style = MaterialTheme.typography.bodyMedium, color = p.faint)
                BasicTextField(query, { query = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.text),
                    cursorBrush = SolidColor(p.flame), modifier = Modifier.fillMaxWidth())
            }
            when {
                teams == null -> Text("Loading teams…", style = MaterialTheme.typography.bodySmall, color = p.faint, modifier = Modifier.padding(top = 8.dp))
                teams!!.isEmpty() -> Text("Couldn't load teams. Check your connection.", style = MaterialTheme.typography.bodySmall, color = p.warn, modifier = Modifier.padding(top = 8.dp))
                else -> Column(Modifier.padding(top = 6.dp)) {
                    teams!!.filter { query.isBlank() || it.name.contains(query, true) || it.abbr.contains(query, true) }.take(40).forEach { t ->
                        val same = { x: com.nebula.assistant.sports.Sports.Team -> x.league == t.league && x.id.ifEmpty { x.name } == t.id.ifEmpty { t.name } }
                        val on = following.any(same)
                        Row(Modifier.fillMaxWidth().pressable(onClick = { save(if (on) following.filterNot(same) else following + t) })
                            .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            TeamDot(t)
                            Text(t.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(start = 10.dp))
                            Text(if (on) "★" else "☆", style = MaterialTheme.typography.titleLarge, color = if (on) p.flame else p.faint)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- Rovian Intelligence

@Composable
private fun SubHead(t: String) = Text(t, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp))

@Composable
private fun RovianGroup(prefs: NebulaPrefs) {
    val p = Pal
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var granted by remember { mutableStateOf(com.nebula.assistant.intel.CalendarIntel.granted(ctx)) }
    val askCal = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok; if (ok) { prefs.calOn = true; com.nebula.assistant.intel.Planner.init(ctx) }; tick++
    }
    val askNotify = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { tick++ }
    var sens by remember { mutableFloatStateOf(prefs.interruptSens) }
    var showWidgets by remember { mutableStateOf(false) }
    val connected = prefs.calOn && granted
    val replan = { com.nebula.assistant.intel.Planner.replan(ctx) }
    Group("Rovian Intelligence", "New", p.flame) {
        Text("Widgets on your home screen, talking over Nebula to steer it, and a Nebula that knows your calendar and reminds you before things start.",
            style = MaterialTheme.typography.bodySmall, color = p.dim)

        SubHead("Widgets")
        Text(if (showWidgets) "Hide widget gallery ›" else "Widget gallery ›", style = MaterialTheme.typography.labelLarge, color = p.flame,
            modifier = Modifier.padding(top = 4.dp).pressable(onClick = { showWidgets = !showWidgets }))
        if (showWidgets) {
            com.nebula.assistant.widgets.Widgets.all.forEach { w ->
                Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(18.dp)).background(p.surface2).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(w.title, style = MaterialTheme.typography.bodyMedium)
                        Text(w.description, style = MaterialTheme.typography.bodySmall, color = p.dim)
                    }
                    Btn("Add") {
                        if (!com.nebula.assistant.widgets.Widgets.pin(ctx, w.kind))
                            android.widget.Toast.makeText(ctx, "Long-press your home screen → Widgets → Nebula → ${w.title}", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
            Text("“Add” asks your home screen to place it (you confirm). Or long-press an empty spot on your home screen → Widgets → Nebula, and drag one out. Most can be resized.",
                style = MaterialTheme.typography.bodySmall, color = p.faint, modifier = Modifier.padding(top = 8.dp))
        }
        Text("Sports & Daily refresh", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
        val rates = listOf(15 to "15 min", 30 to "30 min", 60 to "1 hour", 180 to "3 hours")
        Keyed(tick) { ChipRow(rates.map { it.second }, rates.firstOrNull { it.first == prefs.widgetRefresh }?.second) { l ->
            prefs.widgetRefresh = rates.first { it.second == l }.first; com.nebula.assistant.widgets.Widgets.schedule(ctx); tick++ } }
        Text("Music, Tasks and Voice update the moment something changes; scores refresh faster while your team is playing.",
            style = MaterialTheme.typography.bodySmall, color = p.faint, modifier = Modifier.padding(top = 6.dp))

        SubHead("Voice Interrupt")
        Keyed(tick) {
            Toggle("Talk over Nebula", "Just start talking while Nebula is speaking — it stops and listens. “Shorter”, “Show me”, “Wait, why?”, “Stop”…", prefs.interruptOn) { prefs.interruptOn = it; tick++ }
            Toggle("Only with headphones", "No speaker echo at all, so it never cuts itself off. Leave off to use it on the speaker too.", prefs.interruptHeadphonesOnly) { prefs.interruptHeadphonesOnly = it; tick++ }
            Toggle("Haptics", "A small tap when Nebula hears you cut in.", prefs.interruptHaptics) { prefs.interruptHaptics = it; tick++ }
            Toggle("Quick acknowledgement", "Nebula starts its new answer naturally — “Got you — the short version is…”.", prefs.interruptAck) { prefs.interruptAck = it; tick++ }
        }
        SliderRow("Sensitivity", if (sens < 0.34f) "Relaxed" else if (sens > 0.66f) "Eager" else "Balanced", sens, 0f..1f, { sens = it }, { prefs.interruptSens = sens })
        Text("Relaxed ignores TV, music and people nearby better; Eager reacts to quieter voices. On the speaker it's always a little stricter so Nebula's own voice doesn't trigger it.",
            style = MaterialTheme.typography.bodySmall, color = p.faint)

        SubHead("Calendar Intelligence")
        Keyed(tick) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (connected) "Calendar connected" else "Calendar not connected", style = MaterialTheme.typography.bodyMedium)
                    Text(if (connected) "Nebula can read your schedule to answer and remind you. It never changes your calendar." else "Ask “What's my day looking like?” and get real answers.",
                        style = MaterialTheme.typography.bodySmall, color = p.dim)
                }
                Btn(if (connected) "Disconnect" else "Connect", primary = !connected) {
                    if (connected) { prefs.calOn = false; replan(); tick++ }
                    else if (granted) { prefs.calOn = true; com.nebula.assistant.intel.Planner.init(ctx); tick++ }
                    else askCal.launch(android.Manifest.permission.READ_CALENDAR)
                }
            }
            if (connected) {
                val cals = remember(tick) { com.nebula.assistant.intel.CalendarIntel.calendars(ctx) }
                Text("Calendars Nebula can read", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                val chosen = prefs.calIds
                cals.forEach { c ->
                    val on = chosen.isEmpty() || c.id.toString() in chosen
                    Toggle(c.name, c.account, on) { v ->
                        val cur = (if (chosen.isEmpty()) cals.map { it.id.toString() }.toSet() else chosen).toMutableSet()
                        if (v) cur += c.id.toString() else cur -= c.id.toString()
                        prefs.calIds = if (cur.size == cals.size) emptySet() else cur; replan(); tick++
                    }
                }
                if (cals.isEmpty()) Text("No calendars on this phone yet.", style = MaterialTheme.typography.bodySmall, color = p.faint)
                Text("What Nebula can see", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
                ChipRow(listOf("Titles, times & places", "Only busy times"), if (prefs.calDetail == "full") "Titles, times & places" else "Only busy times") {
                    prefs.calDetail = if (it.startsWith("Titles")) "full" else "times"; tick++ }

                Toggle("Event notifications", "A heads-up before each event.", prefs.calNotify) { prefs.calNotify = it; replan(); tick++ }
                if (prefs.calNotify) {
                    Text("Remind me", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp, bottom = 8.dp))
                    val leads = listOf(0 to "At start", 5 to "5 min", 10 to "10 min", 15 to "15 min", 30 to "30 min", 60 to "1 hour")
                    ChipRow(leads.map { it.second } + "Custom", leads.firstOrNull { it.first == prefs.calLead }?.second ?: "Custom") { l ->
                        prefs.calLead = leads.firstOrNull { it.second == l }?.first ?: prefs.calLead.let { if (it in leads.map { x -> x.first }) 20 else it }; replan(); tick++ }
                    if (prefs.calLead !in listOf(0, 5, 10, 15, 30, 60)) {
                        var lead by remember { mutableFloatStateOf(prefs.calLead.toFloat()) }
                        SliderRow("Custom", "${lead.toInt()} min before", lead, 1f..180f, { lead = it }, { prefs.calLead = lead.toInt(); replan(); tick++ })
                    }
                    Toggle("Use the calendar's own reminders", "If an event already has a reminder, Nebula doesn't add another.", prefs.calUseOwn) { prefs.calUseOwn = it; replan(); tick++ }
                    Toggle("Free-time heads-ups", "“You have 30 minutes free before your next commitment.”", prefs.calFreeAlerts) { prefs.calFreeAlerts = it; replan(); tick++ }
                }
                Toggle("Morning briefing", "Your day in a few lines: first event, free windows, when you finish.", prefs.briefMorning) { prefs.briefMorning = it; replan(); tick++ }
                if (prefs.briefMorning) {
                    val t = prefs.briefTime
                    Text("Briefing time · %02d:%02d ›".format(t / 60, t % 60), style = MaterialTheme.typography.labelLarge, color = p.flame,
                        modifier = Modifier.padding(top = 6.dp).pressable(onClick = {
                            android.app.TimePickerDialog(ctx, { _, h, m -> prefs.briefTime = h * 60 + m; replan(); tick++ }, t / 60, t % 60, true).show()
                        }))
                }
                Toggle("Afternoon check-in", "At 13:00: what's left today.", prefs.briefAfternoon) { prefs.briefAfternoon = it; replan(); tick++ }
                Toggle("Tomorrow's preview", "At 20:00: when tomorrow starts.", prefs.briefTomorrow) { prefs.briefTomorrow = it; replan(); tick++ }
            }
            Toggle("Reminder notifications", "Reminders you ask Nebula for (“remind me at 5 to call Mom”), with Done and Snooze.", prefs.notifyReminders) { prefs.notifyReminders = it; replan(); tick++ }
            val notifOk = android.os.Build.VERSION.SDK_INT < 33 || androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!notifOk) Text("Notifications are off for Nebula — allow them ›", style = MaterialTheme.typography.labelLarge, color = p.flame,
                modifier = Modifier.padding(top = 8.dp).pressable(onClick = { if (android.os.Build.VERSION.SDK_INT >= 33) askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }))
            Text("Notification categories (sound, Do Not Disturb, on/off) ›", style = MaterialTheme.typography.labelLarge, color = p.flame,
                modifier = Modifier.padding(top = 8.dp).pressable(onClick = {
                    runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }))
            Text("Android decides exactly when background alerts are delivered; in deep sleep one can arrive a minute or two late.",
                style = MaterialTheme.typography.bodySmall, color = p.faint, modifier = Modifier.padding(top = 6.dp))

            SubHead("Privacy")
            val n = if (connected) prefs.calIds.size.takeIf { it > 0 } ?: com.nebula.assistant.intel.CalendarIntel.calendars(ctx).size else 0
            Text(when {
                !granted -> "Calendar access: not granted. Nebula can't read any calendar."
                !connected -> "Calendar access: granted to the app, but Calendar Intelligence is off — nothing is read."
                else -> "Calendar access: on · $n calendar${if (n == 1) "" else "s"} · ${if (prefs.calDetail == "full") "titles, times and places" else "busy times only"}. Read on demand, only for what you ask; nothing is stored except which alerts were already sent."
            }, style = MaterialTheme.typography.bodySmall, color = p.dim)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("Clear alert history") { com.nebula.assistant.intel.Planner.clearHistory(ctx); android.widget.Toast.makeText(ctx, "Cleared", android.widget.Toast.LENGTH_SHORT).show() }
                Btn("Clear calendar cache") { prefs.intelScheduled = "{}"; replan(); android.widget.Toast.makeText(ctx, "Cleared", android.widget.Toast.LENGTH_SHORT).show() }
            }
            Text("Revoke calendar permission ›", style = MaterialTheme.typography.labelLarge, color = p.flame,
                modifier = Modifier.padding(top = 10.dp).pressable(onClick = {
                    prefs.calOn = false; replan()
                    if (android.os.Build.VERSION.SDK_INT >= 33 && granted) { ctx.revokeSelfPermissionOnKill(android.Manifest.permission.READ_CALENDAR)
                        android.widget.Toast.makeText(ctx, "Calendar access will be removed when Nebula next closes.", android.widget.Toast.LENGTH_LONG).show() }
                    else runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    tick++
                }))
        }
    }
}

/** Nebula Contact: your card, and Bump (tap phones to swap cards, hold them together to Beam photos). */
@Composable
private fun ContactGroup(prefs: NebulaPrefs) {
    val p = Pal
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val mine = remember(tick) { com.nebula.assistant.bump.NebulaContact.mine(ctx) }
    var name by remember { mutableStateOf(mine?.name.orEmpty()) }
    var phone by remember { mutableStateOf(mine?.phone.orEmpty()) }
    var email by remember { mutableStateOf(mine?.email.orEmpty()) }
    var note by remember { mutableStateOf(mine?.note.orEmpty()) }
    var photo by remember { mutableStateOf(mine?.photo.orEmpty()) }
    var saved by remember { mutableStateOf(false) }
    val allowed = remember(tick) { com.nebula.assistant.bump.Bump.allowed(ctx) }
    val btOn = remember(tick) { com.nebula.assistant.bump.Bump.bluetoothOn(ctx) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) {
        tick++; com.nebula.assistant.bump.Bump.refresh()
    }
    val pickPhoto = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) { photo = com.nebula.assistant.bump.NebulaContact.photoFrom(ctx, u); saved = false }
    }
    Group("Nebula Contact", "New", p.flame) {
        Text("Tap two phones together to swap contact cards. Hold them together instead to Beam photos straight across. Nothing is shared until you tap Share on the notch.",
            style = MaterialTheme.typography.bodySmall, color = p.dim)
        Keyed(tick) { Toggle("Bump to share", "Works while your phone is unlocked and the notch is on.", prefs.bumpOn) { prefs.bumpOn = it; tick++; com.nebula.assistant.bump.Bump.refresh() } }
        if (!allowed) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Nearby devices", style = MaterialTheme.typography.bodyLarge)
                Text("So Nebula can feel the other phone and connect to it directly.", style = MaterialTheme.typography.bodySmall, color = p.dim)
            }
            Spacer(Modifier.size(10.dp))
            Btn("Allow", primary = true) { ask.launch(com.nebula.assistant.bump.Bump.permissions()) }
        }
        if (allowed && !btOn) Text("Turn on Bluetooth for Bump to work.", style = MaterialTheme.typography.bodySmall, color = p.flame, modifier = Modifier.padding(top = 4.dp))

        SubHead("Your card")
        Row(verticalAlignment = Alignment.CenterVertically) {
            val bmp = remember(photo) { com.nebula.assistant.bump.ContactCard("x", photo = photo).bitmap()?.asImageBitmap() }
            Box(Modifier.size(64.dp).clip(CircleShape).background(p.bg).pressable({ pickPhoto.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }),
                contentAlignment = Alignment.Center) {
                if (bmp != null) androidx.compose.foundation.Image(bmp, "Your card photo", Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                else Text("Photo", style = MaterialTheme.typography.labelMedium, color = p.dim)
            }
            Spacer(Modifier.size(12.dp))
            Text(if (photo.isEmpty()) "Tap to add a photo" else "Tap to change the photo", style = MaterialTheme.typography.bodySmall, color = p.dim)
        }
        CardField("Name", name) { name = it; saved = false }
        CardField("Phone", phone) { phone = it; saved = false }
        CardField("Email", email) { email = it; saved = false }
        CardField("Note (work, a handle…)", note) { note = it; saved = false }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Btn(if (saved) "Saved" else "Save card", primary = !saved) {
                if (name.isNotBlank()) { com.nebula.assistant.bump.NebulaContact.saveMine(ctx, com.nebula.assistant.bump.ContactCard(name.trim(), phone.trim(), email.trim(), note.trim(), photo)); saved = true; tick++ }
            }
            Spacer(Modifier.size(10.dp))
            if (name.isBlank()) Text("Add at least your name.", style = MaterialTheme.typography.bodySmall, color = p.faint)
        }

        Text("How close", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
        val reach = listOf(-48 to "Only touching", -55 to "Normal", -62 to "A little further")
        Keyed(tick) { ChipRow(reach.map { it.second }, reach.firstOrNull { it.first == prefs.bumpRssi }?.second) { l -> prefs.bumpRssi = reach.first { it.second == l }.first; tick++ } }

        val met = remember(tick) { com.nebula.assistant.bump.NebulaContact.met(ctx) }
        if (met.isNotEmpty()) {
            SubHead("People you've bumped")
            met.take(20).forEach { c ->
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).pressable({ com.nebula.assistant.bump.NebulaContact.addToContacts(ctx, c) }).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val b = remember(c.photo) { c.bitmap()?.asImageBitmap() }
                    Box(Modifier.size(40.dp).clip(CircleShape).background(p.bg), contentAlignment = Alignment.Center) {
                        if (b != null) androidx.compose.foundation.Image(b, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                        else Text(c.name.take(1).uppercase(), style = MaterialTheme.typography.labelLarge)
                    }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(c.name, style = MaterialTheme.typography.bodyLarge)
                        Text(listOf(c.phone, c.email).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { c.note }, style = MaterialTheme.typography.bodySmall, color = p.dim)
                    }
                    Text("Add", style = MaterialTheme.typography.labelLarge, color = p.flame)
                }
            }
        }
    }
}

@Composable
private fun CardField(label: String, value: String, onChange: (String) -> Unit) {
    val p = Pal
    Box(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.bg).padding(14.dp)) {
        if (value.isEmpty()) Text(label, color = p.faint, style = MaterialTheme.typography.bodyMedium)
        BasicTextField(value, onChange, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.text), cursorBrush = SolidColor(p.flame), modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun BeamGroup(prefs: NebulaPrefs) {
    val p = Pal
    var tick by remember { mutableStateOf(0) }
    var visible by remember { mutableStateOf(com.nebula.assistant.beam.BeamController.visible) }
    Group("Beam", "New", p.flame) {
        Text("Double-tap the notch to send photos, videos, files or text to Nebula devices nearby — or through Quick Share, or with a QR code. The other person always accepts first.",
            style = MaterialTheme.typography.bodySmall, color = p.dim)
        Keyed(tick) {
            Toggle("Double-tap the notch", "Opens Beam. While it's on, the area over the camera takes taps.", prefs.beamDoubleTap) { prefs.beamDoubleTap = it; tick++ }
            Toggle("Haptics", "A tap when a Beam starts, arrives or lands.", prefs.beamHaptics) { prefs.beamHaptics = it; tick++ }
            Toggle("Offer Beam Link when it fails", "A QR fallback if a device can't be reached.", prefs.beamLinkFallback) { prefs.beamLinkFallback = it; tick++ }
        }
        Text("Who can find me", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
        ChipRow(listOf("Only while Beam is open", "Everyone nearby · 10 min"), if (visible) "Everyone nearby · 10 min" else "Only while Beam is open") {
            if (it.startsWith("Everyone")) { com.nebula.assistant.beam.BeamController.makeVisible(10); visible = true } else { com.nebula.assistant.beam.BeamController.hide(); visible = false }
        }
        Text("Largest Beam", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
        val sizes = listOf(100 to "100 MB", 500 to "500 MB", 2048 to "2 GB", 10240 to "10 GB")
        Keyed(tick) { ChipRow(sizes.map { it.second }, sizes.firstOrNull { it.first == prefs.beamMaxMb }?.second) { l -> prefs.beamMaxMb = sizes.first { it.second == l }.first; tick++ } }
        Text("Nebula-to-Nebula Beams are end-to-end encrypted over your Wi-Fi with a code you can check. Beam Link is plain http on your Wi-Fi, expires in 10 minutes and allows 3 downloads per file. Received files go to Downloads › Nebula Beam. There's also a Beam tile for Quick Settings.",
            style = MaterialTheme.typography.bodySmall, color = p.faint, modifier = Modifier.padding(top = 8.dp))
        Text("Clear Beam history ›", style = MaterialTheme.typography.labelLarge, color = p.flame,
            modifier = Modifier.padding(top = 10.dp).pressable(onClick = { prefs.beamHistory = "[]" }))
    }
}

@Composable
private fun ChipRow(items: List<String>, selected: String?, onPick: (String) -> Unit) {
    val p = Pal
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        items.forEach { item ->
            val on = item == selected
            Box(Modifier.padding(end = 6.dp).clip(CircleShape).background(if (on) p.text else p.surface2)
                .pressable(onClick = { onPick(item) }).padding(horizontal = 12.dp, vertical = 7.dp)) {
                Text(item, style = MaterialTheme.typography.labelLarge, color = if (on) p.bg else p.text)
            }
        }
    }
}

@Composable
private fun TeamDot(t: com.nebula.assistant.sports.Sports.Team) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val logo by androidx.compose.runtime.produceState(com.nebula.assistant.sports.Logos.cached(t.logo), t.logo) {
        if (value == null && t.logo.isNotBlank()) value = com.nebula.assistant.sports.Logos.get(ctx, t.logo)
    }
    logo?.let { b ->
        androidx.compose.foundation.Image(b.asImageBitmap(), t.name, modifier = Modifier.size(30.dp))
        return
    }
    Box(Modifier.size(30.dp).clip(CircleShape).background(Color(t.color)), contentAlignment = Alignment.Center) {
        Text(t.abbr.take(3), style = MaterialTheme.typography.labelSmall, color = Color.White)
    }
}

@Composable
private fun Keyed(k: Any, content: @Composable () -> Unit) = androidx.compose.runtime.key(k) { content() }

// ---------------------------------------------------------------------- name coach

/** Say your name five times; Nebula learns how it's spelled, how it sounds, and how to say it back. */
@Composable
private fun NameCoach(prefs: NebulaPrefs) {
    val p = Pal
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(prefs.userName) }
    var step by remember { mutableStateOf(-1) }           // -1 idle, 0..4 recording takes, 5 choosing
    var heard by remember { mutableStateOf(listOf<String>()) }
    var options by remember { mutableStateOf(listOf<String>()) }
    var chosen by remember { mutableStateOf(prefs.nameSayAs) }
    var status by remember { mutableStateOf<String?>(null) }
    var listening by remember { mutableStateOf(false) }
    val speaker = remember { com.nebula.assistant.voice.Speaker(ctx) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { speaker.release() } }
    fun say(spelling: String) = scope.launch { speaker.speak("Hi $spelling, nice to meet you.") }

    suspend fun take() {
        listening = true; status = null
        val wav = com.nebula.assistant.voice.Names.recordTake()
        listening = false
        if (wav == null) { status = "I didn't hear anything. Try again."; return }
        val t = runCatching { com.nebula.assistant.voice.Hearing.transcribe(prefs, wav, coaching = true) }.getOrElse { status = it.message; return }
            .trim().trim('.', '!', '?', ',').removePrefix("My name is ").removePrefix("my name is ").trim()
        heard = heard + t.ifBlank { "?" }
        step++
        if (step == 5) {
            status = "Finding how to say it…"
            options = runCatching { com.nebula.assistant.voice.Names.suggest(prefs, name, heard) }.getOrElse { listOf(name) }
            chosen = options.first(); status = "Tap each one to hear it, then pick the one that sounds like you."
        }
    }

    Group("Name coach", if (prefs.nameSayAs.isNotBlank()) "Learned" else null, p.ok) {
        Text("Teach Nebula your name: say it 5 times so Nebula hears it right and says it the way you do.", style = MaterialTheme.typography.bodySmall, color = p.dim)
        Box(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.bg).padding(14.dp)) {
            if (name.isEmpty()) Text("Your name, as you write it", color = p.faint, style = MaterialTheme.typography.bodyMedium)
            BasicTextField(name, { name = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.text),
                cursorBrush = SolidColor(p.flame), modifier = Modifier.fillMaxWidth())
        }
        when {
            step in 0..4 -> {
                Text("Say your name — take ${step + 1} of 5", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 14.dp))
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(5) { i -> Box(Modifier.size(10.dp).clip(CircleShape).background(if (i < step) p.ok else if (i == step) p.flame else p.surface2)) }
                }
                if (heard.isNotEmpty()) Text("Heard: ${heard.joinToString(" · ")}", style = MaterialTheme.typography.bodySmall, color = p.dim, modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Btn(if (listening) "Listening…" else "● Record", primary = true) { if (!listening) scope.launch { take() } }
                    Btn("Cancel") { step = -1; heard = emptyList() }
                }
            }
            step == 5 -> {
                Text("How should Nebula say it?", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 14.dp))
                Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    options.forEach { o -> Chip("▶ $o", chosen == o) { chosen = o; say(o) } }
                }
                Box(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.bg).padding(14.dp)) {
                    BasicTextField(chosen, { chosen = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.text),
                        cursorBrush = SolidColor(p.flame), modifier = Modifier.fillMaxWidth())
                }
                Text("Or type your own spelling above and tap Hear.", style = MaterialTheme.typography.bodySmall, color = p.faint, modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Btn("Save", primary = true) {
                        prefs.userName = name; prefs.nameSayAs = chosen
                        prefs.nameHeardAs = heard.filter { it != "?" }.map { it.lowercase() }.toSet()
                        step = -1; status = "Got it. Nebula will call you ${name}."
                        say(chosen)
                    }
                    Btn("Hear") { say(chosen) }
                    Btn("Start over") { step = 0; heard = emptyList() }
                }
            }
            else -> Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn(if (prefs.nameSayAs.isBlank()) "Teach my name" else "Coach again", primary = true) {
                    if (name.isBlank()) status = "Type your name first." else {
                        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                            status = "Nebula needs microphone permission (Permissions above)."
                        else { prefs.userName = name; step = 0; heard = emptyList() }
                    }
                }
                if (prefs.nameSayAs.isNotBlank()) Btn("Hear it") { say(prefs.nameSayAs) }
            }
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = p.dim, modifier = Modifier.padding(top = 8.dp)) }
    }
}

@Composable
private fun Group(title: String, badge: String? = null, badgeColor: Color = Color.Unspecified, content: @Composable ColumnScope.() -> Unit) {
    val p = Pal
    Spacer(Modifier.height(18.dp))
    Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = p.dim, modifier = Modifier.weight(1f))
        if (badge != null) Text(badge, style = MaterialTheme.typography.labelMedium, color = badgeColor)
    }
    NCard(Modifier.fillMaxWidth(), color = p.raised, radius = 24.dp) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) { content() }
    }
}

/** Settings › Theme: the colour family the orb, the call-up pill and every accent follow. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ThemePicker() {
    val p = Pal
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val current = Themes.selected.value
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NebulaTheme.values().forEach { t ->
            val on = t == current
            Row(Modifier.heightIn(min = 44.dp).pressable({ Themes.set(ctx, t) })
                .then(if (on) Modifier.clip(CircleShape).background(p.blueTint).border(2.dp, t.vivid, CircleShape) else Modifier.glass(CircleShape, 4.dp))
                .padding(start = 6.dp, end = 14.dp).semantics { selected = on },
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(Brush.radialGradient(listOf(Color.White, t.mist, t.vivid, t.deep),
                    center = androidx.compose.ui.geometry.Offset(28f, 24f), radius = 90f)))
                Spacer(Modifier.width(8.dp))
                Text(t.label, style = MaterialTheme.typography.labelLarge, color = if (on) p.flame else p.text)
            }
        }
    }
}

@Composable
fun Toggle(title: String, sub: String, value: Boolean, onChange: (Boolean) -> Unit) {
    val p = Pal
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = p.dim)
        }
        Spacer(Modifier.size(10.dp))
        Switch(value, onChange, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = p.vivid, checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = Color.White, uncheckedTrackColor = p.surface2, uncheckedBorderColor = Color.Transparent))
    }
}

@Composable
fun PermRow(perm: Perm, onAllow: () -> Unit) {
    val p = Pal
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(perm.title + if (perm.essential) "" else "", style = MaterialTheme.typography.bodyLarge)
            Text(perm.why, style = MaterialTheme.typography.bodySmall, color = p.dim)
        }
        Spacer(Modifier.size(10.dp))
        if (perm.granted) Icon(Icons.Rounded.CheckCircle, "Allowed", tint = p.ok, modifier = Modifier.size(28.dp))
        else Btn("Allow", primary = true, onClick = onAllow)
    }
}

@Composable
fun Btn(label: String, primary: Boolean = false, onClick: () -> Unit) {
    val p = Pal
    Box(Modifier.heightIn(min = 44.dp).pressable(onClick).clip(CircleShape).background(if (primary) p.vivid else p.surface2).padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (primary) Color.White else p.text)
    }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Pal.vivid, inactiveTrackColor = Pal.surface2)


/** Rovian Intelligence 26.4: the other providers, how Nebula picks models, and the Live voice. */
@Composable
private fun IntelligenceGroup(prefs: NebulaPrefs) {
    val p = Pal
    var gem by remember { mutableStateOf("") }
    var oai by remember { mutableStateOf("") }
    var hasGem by remember { mutableStateOf(prefs.geminiKey.isNotBlank()) }
    var hasOai by remember { mutableStateOf(prefs.openaiKey.isNotBlank()) }
    var grq by remember { mutableStateOf("") }
    var hasGrq by remember { mutableStateOf(prefs.groqKey.isNotBlank()) }
    var mode by remember { mutableStateOf(prefs.intelMode) }
    var voice by remember { mutableStateOf(prefs.liveVoice) }
    var liveModel by remember { mutableStateOf(prefs.liveModel) }
    Group("Rovian Intelligence 26.4", listOfNotNull("Groq".takeIf { hasGrq }, "Gemini".takeIf { hasGem }, "OpenAI".takeIf { hasOai }).joinToString(" · ").ifBlank { "No keys" }, p.dim) {
        Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            RovianMark(44.dp)
            Spacer(Modifier.padding(start = 12.dp))
            Text("Nebula's intelligence, by Rovian. Tap the mark to play it again.", style = MaterialTheme.typography.bodySmall, color = p.dim)
        }
        Text("Groq is the brain: chat, thinking, tools and web search. Gemini gives Nebula its natural voice, Live, pictures and images, and steps in if Groq can't answer. OpenAI is an optional backup.",
            style = MaterialTheme.typography.bodySmall, color = p.dim)
        KeyField("Groq API key", "From console.groq.com · Nebula's brain", hasGrq, grq, { grq = it }) { prefs.groqKey = grq; grq = ""; hasGrq = prefs.groqKey.isNotBlank() }
        KeyField("Gemini API key", "Optional · from aistudio.google.com · voice, Live, pictures and images", hasGem, gem, { gem = it }) { prefs.geminiKey = gem; gem = ""; hasGem = prefs.geminiKey.isNotBlank() }
        KeyField("OpenAI API key", "Optional · from platform.openai.com · backup brain and images", hasOai, oai, { oai = it }) { prefs.openaiKey = oai; oai = ""; hasOai = prefs.openaiKey.isNotBlank() }
        Text("Language", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
        Text("Nebula listens and answers in this language, and won't switch if it mishears you.", style = MaterialTheme.typography.bodySmall, color = p.dim)
        var lang by remember { mutableStateOf(prefs.voiceLanguage) }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Phone (${com.nebula.assistant.voice.Lang.name("")})", selected = lang.isBlank()) { lang = ""; prefs.voiceLanguage = "" }
            if (java.util.Locale.getDefault().language != "en") Chip("English", selected = lang == "en") { lang = "en"; prefs.voiceLanguage = "en" }
        }
        Text("Model choice", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("auto" to "Auto", "fast" to "Fast", "reasoning" to "Think").forEach { (k, l) -> Chip(l, selected = mode == k) { mode = k; prefs.intelMode = k } }
        }
        Text("Live voice", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Charon", "Puck", "Kore", "Aoede", "Fenrir", "Leda", "Orus", "Zephyr").forEach { v -> Chip(v, selected = voice == v) { voice = v; prefs.liveVoice = v } }
        }
        Text("Live model", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.bg).padding(14.dp)) {
            BasicTextField(liveModel, { liveModel = it.trim(); prefs.liveModel = liveModel }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.text), cursorBrush = SolidColor(p.flame), modifier = Modifier.fillMaxWidth())
        }
        Text("Gemini Live model ID. Change it if Google renames it.", style = MaterialTheme.typography.bodySmall, color = p.faint, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun KeyField(title: String, sub: String, has: Boolean, value: String, onChange: (String) -> Unit, onSave: () -> Unit) {
    val p = Pal
    Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = p.dim)
        }
        Text(if (has) "Added" else "Not added", style = MaterialTheme.typography.labelMedium, color = if (has) p.ok else p.faint)
    }
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(p.bg).padding(14.dp)) {
            if (value.isEmpty()) Text(if (has) "Replace key…" else "Paste key", color = p.faint, style = MaterialTheme.typography.bodyMedium)
            BasicTextField(value, { onChange(it.trim()) }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.text), cursorBrush = SolidColor(p.flame), modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.size(8.dp))
        Btn("Save", primary = true) { if (value.length >= 20) onSave() }
    }
}
