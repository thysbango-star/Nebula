package com.nebula.assistant.voice

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Films Nebula Adaptive Presence from the real composables (CallIsland + GlowOverlay, the code the phone runs),
 * driven through every state by the real VoiceState with a simulated voice, on a test clock at 30 fps.
 * Then the same conversation in each Rovian Glass style. Only runs with -Pfilm.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w392dp-h850dp-xhdpi")
class PresenceFilm {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val fps = 30
    private var frame = 0
    private var t = 0.0
    private lateinit var out: File
    private var caption by mutableStateOf("")
    private var section by mutableStateOf("")
    private var scene by mutableStateOf("boot")
    private var thinking by mutableStateOf(false)
    private var landed by mutableStateOf(0)

    /** The real in-app composables (header, chat, composer, sidebar, glow), as the app lays them out. */
    @Composable
    private fun AppScene(which: String) {
        com.nebula.assistant.ui.app.OnAurora {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                if (which == "home") Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 0.78f to Color(0xFF050C1F), 1f to Color(0xFF172B70))))
                com.nebula.assistant.ui.app.ThinkingBloom(active = thinking, warm = false, landed = landed)
                Column(Modifier.fillMaxSize().padding(top = 28.dp)) {
                    com.nebula.assistant.ui.app.Header("Simon", "auto", which != "home", false, {}, {}, {}, {}, 0, {})
                    Box(Modifier.weight(1f)) {
                        val msgs = when (which) {
                            "home" -> emptyList()
                            else -> listOf(
                                com.nebula.assistant.data.ChatMessage(role = "user", text = "Hi"),
                            ) + (if (which == "answer" || which == "image") listOf(com.nebula.assistant.data.ChatMessage(role = "assistant",
                                text = "Hi Simon! Good to hear from you. What are we getting into today?")) else emptyList()) +
                                (if (which == "image") listOf(com.nebula.assistant.data.ChatMessage(role = "user", text = "Generate an image of a dog")) else emptyList())
                        }
                        val live = com.nebula.assistant.ui.app.ChatLive(
                            activity = if (which == "thinking" || which == "image") "Thinking…" else null, draft = null, model = "Gemini · Fast",
                            coin = com.nebula.assistant.rovian.CoinState.IDLE,
                            images = if (which == "image") listOf(com.nebula.assistant.agent.Jobs.Job(kind = "image", title = "dog", stage = "Creating your image")) else emptyList())
                        com.nebula.assistant.ui.app.ChatScreen(msgs, emptyMap(), emptyMap(), live, true, "Simon", com.nebula.assistant.ui.app.ChatActions({ _, _ -> }, {}, {}, { _, _ -> }, {}, {}, {})) {}
                    }
                }
                if (which == "drawer") com.nebula.assistant.ui.app.SideDrawer("Simon", emptyList(), null, emptyList(), emptyList(), {}, {}, {}, {}, {}, {})
            }
        }
    }

    @Test
    fun film() {
        assumeTrue(System.getProperty("nebula.film") == "1")
        out = File((System.getProperty("nebula.filmDir") ?: "build/notch-film").replace("notch-film", "presence-film")).apply { deleteRecursively(); mkdirs() }
        VoiceState.reset(); PresenceState.minimised.value = false; Glass.style.value = GlassStyle.OBSIDIAN; Glass.edgeLight.value = true; Glass.blur.value = false
        VoiceState.onStop = { VoiceState.reset() }
        com.nebula.assistant.ui.app.chatItemMotion = false
        VoiceState.onAgain = {}
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                when (scene) {
                    "boot" -> com.nebula.assistant.ui.app.OnAurora { com.nebula.assistant.ui.app.LogoBoot {} }
                    "live" -> {
                        HomeScreen()
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp)) { com.nebula.assistant.live.LiveMiniBar({}, {}) }
                    }
                    "call" -> {
                        HomeScreen()
                        GlowOverlay()
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = (ISLAND_BOTTOM_DP - ISLAND_GLOW_DP).dp)) {
                            CallIsland(onPlus = {}, onLive = {}, liveReady = true)
                        }
                    }
                    "iridium" -> { HomeScreen(); com.nebula.assistant.iridium.IridiumOverlay() }
                    else -> AppScene(scene)
                }
                Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color(0xCC0B0B0F)).padding(horizontal = 18.dp, vertical = 10.dp)) {
                    Text(section.uppercase(), color = Color(0xFFF2A31B), style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.6.sp))
                    Text(caption, color = Color.White, style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp))
                }
            }
        }
        try { script() } finally { finish() }
    }

    // ------------------------------------------------------------------ the reel

    private fun script() {
        section = "Boot"; scene = "boot"
        hold(0.9, "Light finds the edges of the mark"); snap("boot-1")
        hold(0.75); snap("boot-2")
        hold(0.55, "The ribbon sweeps in"); snap("boot-3")
        hold(0.5); snap("boot-4")
        hold(0.9)
        section = "Call-up (out of app)"; scene = "call"
        hold(0.5, "Your phone, before Nebula")
        conversation(full = true)
        section = "Nebula Live (out of app)"; com.nebula.assistant.live.Live.setMinimized(true); scene = "live"
        hold(0.6, "Live: floating buttons around the liquid light"); snap("live")
        hold(0.8); snap("live-2")
        com.nebula.assistant.live.Live.setMinimized(false)
        section = "In the app"; scene = "home"
        hold(1.2, "Home: greeting, Chat / Task, blue light rising"); snap("home")
        scene = "thinking"; thinking = true
        hold(1.6, "Sent: blue light blooms from the top while Nebula thinks"); snap("thinking")
        scene = "answer"; thinking = false; landed++
        hold(0.5, "The answer lands: the light flashes and clears"); snap("landed")
        hold(1.4); snap("answer")
        scene = "image"; thinking = true
        hold(1.8, "Making an image: a placeholder that becomes the picture"); snap("image")
        thinking = false
        scene = "drawer"
        hold(1.2, "Sidebar"); snap("drawer")
        iridium()
    }

    /** Iridium: Nebula working the screen — the pill, the cursor gliding before each action, a change of course. */
    private fun iridium() {
        val I = com.nebula.assistant.iridium.Iridium
        section = "Iridium (out of app)"; scene = "iridium"
        var st = com.nebula.assistant.iridium.Iridium.State(active = true, command = "Find jazz nights this Friday")
        I.preview(st); hold(0.7, "You ask — the pill shows what Nebula is doing"); snap("iri-1")
        st = st.copy(aim = com.nebula.assistant.iridium.Iridium.Aim(130f, 610f, android.graphics.Rect(70, 560, 714, 660),
            com.nebula.assistant.iridium.Iridium.Kind.TYPE, "Search", 1), step = "Typing “jazz nights Friday”")
        I.preview(st); hold(0.3, "The cursor glides to the field first"); snap("iri-2a"); hold(0.5); snap("iri-2")
        st = st.copy(aim = com.nebula.assistant.iridium.Iridium.Aim(637f, 745f, android.graphics.Rect(560, 700, 714, 790),
            com.nebula.assistant.iridium.Iridium.Kind.TAP, "Search", 2), step = "Tapping “Search”")
        I.preview(st); hold(0.6, "…then to the button, and taps"); st = st.copy(taps = 1); I.preview(st); hold(0.12); snap("iri-3")
        hold(0.5)
        st = st.copy(steer = "Actually, make it Saturday", command = "Actually, make it Saturday", step = "Changing course…")
        I.preview(st); hold(0.8, "Say something mid-task: it changes course"); snap("iri-4")
        I.preview(st.copy(active = false)); hold(0.6, "Done: Iridium fades away")
    }

    private fun snap(name: String) {
        val v = (rule.activity.findViewById<android.view.ViewGroup>(android.R.id.content)).getChildAt(0)
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(bmp))
        File(out, "still-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    private fun conversation(full: Boolean) {
        start()
        hold(0.1, "Activation — the pill springs out, the dots wash in"); if (full) snap("call-arrive-1")
        hold(0.1); if (full) snap("call-arrive-2")
        hold(0.25); if (full) snap("call-arrive-3")
        hold(if (full) 0.55 else 0.45)
        speak(if (full) 2.6 else 1.6, "Listening — bars follow your microphone"); if (full) snap("call-listen")
        if (full) { VoiceState.level(0f); hold(0.6, "Silence — the bars settle into a quiet ripple") }
        think(if (full) 2.4 else 1.2); if (full) snap("call-think")
        respond("Tomorrow looks sunny in Johannesburg, around 27 degrees, with a light breeze after lunch.", if (full) 3.2 else 1.8); if (full) snap("call-answer")
        if (full) {
            // Voice Interrupt: you talk over Nebula.
            VoiceState.update { it.copy(phase = VoiceState.Phase.LISTENING, transcript = "", level = 0f, followUp = false) }
            speak(1.8, "Interrupt — a flash, Nebula stops and listens")
            think(1.0)
            respond("Sure — take an umbrella just in case.", 1.0)
            PresenceState.minimised.value = true
            talk(2.4, "Compact presence — minimised, still talking")
            PresenceState.minimised.value = false
            talk(1.2, "Expanded again")
            VoiceState.update { it.copy(phase = VoiceState.Phase.DONE, level = 0f) }
            hold(1.0, "Done — the answer stays to read")
        }
        dismiss()
    }

    private fun start() {
        VoiceState.update { VoiceState.Session(phase = VoiceState.Phase.LISTENING, startedAt = System.currentTimeMillis() + frame) }
    }
    private fun speak(sec: Double, cap: String) { caption = cap; hold(sec) { u -> voice(u) } }
    private fun think(sec: Double) {
        VoiceState.update { it.copy(phase = VoiceState.Phase.THINKING, transcript = "What's the weather like tomorrow?", level = 0f) }
        hold(sec, "Processing — the bars gather into one breathing light")
    }
    private fun respond(reply: String, sec: Double) {
        VoiceState.update { it.copy(phase = VoiceState.Phase.SPEAKING, reply = reply, level = 0f) }
        caption = "Responding — the pill becomes a panel, bars follow Nebula's voice"
        hold(sec) { u -> voice(u * 1.13 + 3.0) * 0.85f }
    }
    private fun talk(sec: Double, cap: String) { caption = cap; hold(sec) { u -> voice(u * 1.1 + 7.0) * 0.8f } }
    private fun dismiss() {
        caption = "Dismiss — contracts and fades"
        VoiceState.reset()
        hold(0.9)
    }

    /** A believable speech level: syllables at ~4.4 Hz, phrases rising and falling, short pauses. */
    private fun voice(u: Double): Float {
        val syl = max(0.0, sin(u * 2 * PI * 4.4)).pow(0.7)
        val phrase = 0.6 + 0.4 * sin(u * 1.3)
        val pause = if ((u % 1.7) > 1.45) 0.15 else 1.0
        return (0.18 + 0.72 * syl * phrase * pause).toFloat().coerceIn(0f, 1f)
    }

    private fun hold(sec: Double, cap: String? = null, level: ((Double) -> Float)? = null) {
        cap?.let { caption = it }
        val start = t
        repeat((sec * fps).toInt().coerceAtLeast(1)) {
            level?.let { VoiceState.level(it(t - start)) }
            rule.mainClock.advanceTimeBy(1000L / fps, ignoreFrameDuration = true)
            t += 1.0 / fps
            capture()
        }
    }

    @Composable
    private fun HomeScreen() {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF5E5D5C), Color(0xFF6E6D6B), Color(0xFF777674), Color(0xFF6A6968))))) {
            Column(Modifier.padding(top = 70.dp, start = 26.dp)) {
                Text("9:41", color = Color.White, style = TextStyle(fontSize = 64.sp, fontWeight = FontWeight.Light))
                Text("Wednesday, 16 December", color = Color.White.copy(alpha = 0.85f), style = TextStyle(fontSize = 15.sp))
            }
            val tints = listOf(0xFF34C759, 0xFF5AC8FA, 0xFF8E8E93, 0xFFFF9F0A, 0xFF7BE0A0, 0xFFFF6B8B, 0xFF6AA8FF, 0xFFFFE08A,
                0xFF2B2B30, 0xFF7EC8FF, 0xFFA28BFF, 0xFF9A9AA0, 0xFFEF6C50, 0xFF4FB3A9, 0xFFC28BEA, 0xFF5D6CF2)
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 150.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                for (r in 0 until 4) Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                    for (c in 0 until 4) Box(Modifier.size(62.dp).clip(RoundedCornerShape(18.dp)).background(Color(tints[r * 4 + c])))
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 54.dp).width(330.dp).height(52.dp).clip(RoundedCornerShape(26.dp)).background(Color.White.copy(alpha = 0.85f)),
                contentAlignment = Alignment.CenterStart) {
                Text("Search", color = Color(0xFF555555), style = TextStyle(fontSize = 16.sp), modifier = Modifier.padding(start = 22.dp))
            }
        }
    }

    // ------------------------------------------------------------------ frames → video

    private var ffmpeg: Process? = null
    private var raw: java.io.OutputStream? = null

    private fun capture() {
        val v = (rule.activity.findViewById<android.view.ViewGroup>(android.R.id.content)).getChildAt(0)
        val w = v.width and 1.inv(); val h = v.height and 1.inv()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try { v.draw(android.graphics.Canvas(bmp)) } catch (e: Throwable) {
            println("FILM DRAW FAILED in scene $scene at frame $frame"); e.printStackTrace(System.out); throw e
        }
        val tool = System.getProperty("nebula.ffmpeg").orEmpty()
        if (raw == null && tool.isNotEmpty() && File(tool).canExecute()) {
            ffmpeg = ProcessBuilder(tool, "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "bgra", "-s", "${w}x$h", "-r", "$fps", "-i", "-",
                "-c:v", "libx264", "-preset", "medium", "-crf", "20", "-pix_fmt", "yuv420p", "-movflags", "+faststart", File(out, "presence.mp4").absolutePath)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT).start()
            raw = java.io.BufferedOutputStream(ffmpeg!!.outputStream, 1 shl 22)
        }

        val r = raw
        if (r != null) {
            val buf = java.nio.ByteBuffer.allocate(w * h * 4); bmp.copyPixelsToBuffer(buf); r.write(buf.array())
        }
        frame++
        bmp.recycle()
    }

    private fun finish() {
        raw?.close(); ffmpeg?.waitFor(); raw = null
        println("Presence film: $frame frames")
    }
}
