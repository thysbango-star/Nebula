package com.nebula.assistant.notch

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nebula.assistant.assist.AskPanel
import com.nebula.assistant.data.NebulaPrefs
import com.nebula.assistant.data.NebulaTask
import com.nebula.assistant.data.Source
import com.nebula.assistant.data.StepStatus
import com.nebula.assistant.data.TaskStatus
import com.nebula.assistant.data.TaskStep
import com.nebula.assistant.voice.VoiceState
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/**
 * Records Nebula Intelligence in the notch from the real composables, frame by frame at 30 fps: listening,
 * thinking, the answer card, a follow-up, a task with its real progress, and Search or Ask. Only runs with -Pfilm.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h720dp-xhdpi")
class AssistantFilm {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val fps = 30
    private var frame = 0
    private lateinit var out: File

    private class Host(override val context: android.content.Context) : NotchHost {
        override val notchPrefs = NebulaPrefs(context)
        override val layout = NotchController.Layout(1f, 1f, 0f, 0f)
        override val unlock: NotchController.UnlockPhase? = null
        override val volume: Pair<Float, Boolean>? = null
        override val phoneInCall = false
        override val charge: NotchBus.Charge? = null
        override val ringer: NotchBus.Ringer? = null
        override fun cutoutHeightPx() = (36 * context.resources.displayMetrics.density).toInt()
        override fun reserve(w: Int, h: Int) {}
        override fun fit(w: Int, h: Int, afterMs: Long) {}
        override fun talk() {}
        override fun openApp(tab: String?, taskId: String?) {}
        override fun later(ms: Long, f: () -> Unit) {}
    }

    private var st by mutableStateOf(IslandState())
    private var caption by mutableStateOf("")
    private var ask by mutableStateOf(false)
    private var askKey by mutableStateOf(0)
    private var typed by mutableStateOf("")
    private val t0 = System.currentTimeMillis()

    @Test
    fun film() {
        assumeTrue(System.getProperty("nebula.film") == "1")
        out = File(System.getProperty("nebula.filmDir") ?: "build/notch-film").apply { mkdirs() }
        val ctx = rule.activity
        val host = Host(ctx)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF1D2A44), Color(0xFF51466F), Color(0xFFC99A8E))))) {
                // A hint of an app behind: so you can see the island sits over whatever you're doing.
                Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 120.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Weekend", color = Color.White.copy(alpha = 0.92f), style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 30.sp))
                    repeat(4) { i ->
                        Box(Modifier.fillMaxWidth().height(if (i == 0) 150.dp else 78.dp).clip(RoundedCornerShape(26.dp)).background(Color.White.copy(alpha = 0.12f + 0.03f * i)))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 14.dp)) {
                    Text("9:41", color = Color.White, style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp))
                    Spacer(Modifier.weight(1f))
                    Text("5G  87%", color = Color.White, style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp))
                }
                Box(Modifier.fillMaxWidth().height(520.dp)) {
                    Island(st, host, onGoalDone = {}, onPanel = {})
                }
                Canvas(Modifier.align(Alignment.TopCenter).padding(top = 5.dp).size(32.dp)) {
                    drawCircle(Color(0xFF0C0C10), 5.5.dp.toPx(), Offset(size.width / 2, size.height / 2))
                    drawCircle(Color(0xFF26304A), 2.2.dp.toPx(), Offset(size.width / 2 - 1.dp.toPx(), size.height / 2 - 1.dp.toPx()))
                }
                if (ask) key(askKey) {
                    AskPanel(
                        recent = listOf("Book a table for two on Friday", "What's on my calendar tomorrow?", "Summarise my last voice note"),
                        screen = true, onAsk = {}, onMic = {}, onDone = {}, typed = typed, focus = false,
                    )
                }
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC0B0B0F)).padding(horizontal = 18.dp, vertical = 12.dp)) {
                    Text("NEBULA INTELLIGENCE", color = Color(0xFFF2A31B), style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.6.sp))
                    Text(caption, color = Color.White, style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp))
                }
            }
        }
        try { script() } finally { finish() }
    }

    private fun voice(f: (VoiceState.Session) -> VoiceState.Session) { st = st.copy(voice = f(st.voice)) }

    /** A speech-like level: syllables riding on phrase swells. */
    private fun speech(i: Int): Float {
        val s = i / fps.toFloat()
        val phrase = (0.55f + 0.45f * sin(s * 2.1f)).coerceAtLeast(0f)
        val syll = abs(sin(s * 11.3f)) * 0.7f + abs(sin(s * 5.7f + 1f)) * 0.3f
        return (phrase * syll).coerceIn(0f, 1f)
    }

    private fun script() {
        caption = "Lives in the notch"; hold(1.2)

        caption = "Listening: the sphere breathes with you, the dots follow your voice"
        voice { VoiceState.Session(VoiceState.Phase.LISTENING, startedAt = t0) }
        for (i in 0 until (3.4 * fps).toInt()) { voice { it.copy(level = speech(i)) }; hold(1.0 / fps) }

        caption = "Thinking: a light runs through the label"
        voice { it.copy(phase = VoiceState.Phase.THINKING, level = 0f, transcript = "What's the weather in Cape Town this weekend?") }
        hold(2.0)

        caption = "The answer opens out of the notch"
        voice {
            it.copy(phase = VoiceState.Phase.SPEAKING, reply = "Mostly sunny. Saturday reaches 24° with a light breeze; on Sunday the south-easter picks up in the afternoon, so take a jacket for the evening.",
                sources = listOf(Source("Weather service", "https://weather.example.org"), Source("Wind forecast", "https://wind.example.net")))
        }
        hold(5.2)
        voice { it.copy(phase = VoiceState.Phase.DONE) }; hold(0.8)

        caption = "A follow-up, without a button"
        voice { it.copy(phase = VoiceState.Phase.LISTENING, followUp = true, transcript = "") }
        for (i in 0 until (2.4 * fps).toInt()) { voice { it.copy(level = speech(i + 40)) }; hold(1.0 / fps) }

        caption = "A task shows its real progress, with Stop always there"
        val steps = listOf("Find Kloof Street House", "Check Friday at 19:30", "Book for two")
        var task = NebulaTask(title = "Booking a table for two", conversationId = "c", plan = steps)
        st = st.copy(tasks = listOf(task))
        voice { it.copy(phase = VoiceState.Phase.THINKING, level = 0f, followUp = false, transcript = "Book us a table there on Friday at half seven") }
        for (k in 1..3) {
            hold(1.1)
            task = task.copy(steps = steps.take(k).map { TaskStep(label = it, status = StepStatus.DONE) }, updatedAt = System.currentTimeMillis())
            st = st.copy(tasks = listOf(task))
        }
        task = task.copy(status = TaskStatus.COMPLETED)
        st = st.copy(tasks = listOf(task))
        voice { it.copy(phase = VoiceState.Phase.DONE, reply = "Done. You're booked at Kloof Street House on Friday at 19:30 for two. I've added it to your calendar.", sources = emptyList(), taskId = task.id) }
        hold(4.2)

        caption = "Flick it up and it goes back into the notch"
        voice { VoiceState.Session() }; st = st.copy(tasks = emptyList())
        hold(1.4)

        caption = "Swipe down on the notch: Search or Ask"
        st = st.copy(asking = true); typed = ""; askKey++; ask = true
        hold(1.2)
        val q = "Remind me to call Mom at six"
        for (n in 1..q.length) { typed = q.take(n); hold(0.06) }
        hold(1.0)
        ask = false; st = st.copy(asking = false)
        caption = "The answer comes back in the notch"
        voice { VoiceState.Session(VoiceState.Phase.THINKING, transcript = q, startedAt = t0) }
        hold(1.6)
        voice { it.copy(phase = VoiceState.Phase.DONE, reply = "I'll remind you to call Mom at 18:00 today.") }
        hold(3.2)
        voice { VoiceState.Session() }
        caption = ""
        hold(1.2)
    }

    // ------------------------------------------------------------------ helpers (as in NotchFilm)

    private fun hold(sec: Double) {
        repeat((sec * fps).toInt().coerceAtLeast(1)) {
            rule.mainClock.advanceTimeBy(1000L / fps, ignoreFrameDuration = true)
            capture()
        }
    }

    private var ffmpeg: Process? = null
    private var raw: java.io.OutputStream? = null

    private fun capture() {
        val v = (rule.activity.findViewById<android.view.ViewGroup>(android.R.id.content)).getChildAt(0)
        val w = v.width and 1.inv(); val h = v.height and 1.inv()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(bmp))
        val tool = System.getProperty("nebula.ffmpeg").orEmpty()
        if (raw == null && tool.isNotEmpty() && File(tool).canExecute()) {
            ffmpeg = ProcessBuilder(tool, "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "bgra", "-s", "${w}x$h", "-r", "$fps", "-i", "-",
                "-c:v", "libx264", "-preset", "medium", "-crf", "18", "-pix_fmt", "yuv420p", "-movflags", "+faststart", File(out, "assistant-animations.mp4").absolutePath)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT).start()
            raw = java.io.BufferedOutputStream(ffmpeg!!.outputStream, 1 shl 22)
        }
        if (frame % 90 == 45) File(out, "still-assistant-%05d.png".format(frame)).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val r = raw
        if (r != null) {
            val buf = java.nio.ByteBuffer.allocate(w * h * 4); bmp.copyPixelsToBuffer(buf); r.write(buf.array())
        }
        frame++
        bmp.recycle()
    }

    private fun finish() {
        raw?.close(); ffmpeg?.waitFor(); raw = null
        println("Assistant film: $frame frames")
    }
}
