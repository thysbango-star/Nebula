package com.nebula.assistant.edge

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nebula.assistant.data.Source
import com.nebula.assistant.voice.VoiceState
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * Records the Nebula Edge (Nebula 3.0) from the real composable, frame by frame at 30 fps, on a phone-sized stage:
 * voice (notch → panel → streamed answer), working on the live screen, and circle to find. Only runs with -Pfilm.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w392dp-h850dp-xhdpi")
open class EdgeFilm {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val fps = 30
    private var frame = 0
    private lateinit var out: File

    private var voice by mutableStateOf(VoiceState.Session())
    private var dcaf by mutableStateOf<Dcaf>(Dcaf.Idle)
    private var live by mutableStateOf(false)
    private var task by mutableStateOf<com.nebula.assistant.data.NebulaTask?>(null)

    private val noop = object : EdgeEvents {
        override fun finishTalking() {}
        override fun close() {}
        override fun again() {}
        override fun openUrl(url: String) {}
        override fun circleStart() {}
        override fun circling(points: List<Offset>) {}
        override fun circleEnd(points: List<Offset>) {}
        override fun openResult() {}
        override fun search(r: DcafResult) {}
        override fun copy(r: DcafResult) {}
        override fun openTask(taskId: String) {}
    }

    /** File-name prefix, so the sharper (3x) recording can sit beside the normal one. */
    protected open val name = "edge"

    @Test
    fun film() {
        assumeTrue(System.getProperty("nebula.film") == "1")
        out = File(System.getProperty("nebula.filmDir") ?: "build/edge-film").apply { mkdirs() }
        out.listFiles()?.filter { it.name.startsWith("$name-") || (name == "edge" && it.name.startsWith("still-")) }?.forEach { it.delete() }
        val dm = rule.activity.resources.displayMetrics
        val w = dm.widthPixels; val h = dm.heightPixels
        val app = appScreen(w, h)
        val shot = app.asImageBitmap()
        val soft = Bitmap.createScaledBitmap(app, w / 14, h / 14, true).asImageBitmap()
        val d = dm.density
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                // The live app underneath (what you'd see when the edge lets go).
                Image(shot, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                NebulaEdge(voice, dcaf, live, shot, soft, 34 * d, noop, onHidden = {}, task = task)
            }
        }
        try { script(w.toFloat(), h.toFloat(), d) } finally { finish() }
    }

    private fun script(w: Float, h: Float, d: Float) {
        hold(0.8)
        still("00-app")

        // ---- Hey Nebula
        val t0 = System.currentTimeMillis()
        for (i in 0 until 30) { voice = VoiceState.Session(VoiceState.Phase.LISTENING, "", level = (0.25 + 0.2 * sin(i * 0.6)).toFloat(), startedAt = t0); hold(1.0 / 30) }
        still("01-notch-listening")
        val said = "What's the weather like in Cape Town this weekend"
        val ws = said.split(" ")
        for (i in ws.indices) {
            repeat(5) { k -> voice = voice.copy(transcript = ws.take(i + 1).joinToString(" "), level = (0.45 + 0.4 * sin((i * 5 + k) * 0.9)).toFloat()); hold(1.0 / 30) }
        }
        hold(0.4); still("02-transcript")
        voice = voice.copy(phase = VoiceState.Phase.THINKING, level = 0f); hold(1.6); still("03-thinking")
        voice = voice.copy(phase = VoiceState.Phase.SPEAKING,
            reply = "This weekend in **Cape Town** is mostly sunny: **24°** on Saturday, then the south-easter picks up on Sunday afternoon. Pack a light jacket for the evening.",
            sources = listOf(Source("Weather.com", "https://weather.com"), Source("Windy", "https://windy.com")))
        hold(0.6); still("04-streaming"); hold(2.4); still("05-answer")
        voice = voice.copy(phase = VoiceState.Phase.DONE); hold(1.0); still("06-done")
        voice = VoiceState.Session(); hold(1.0); still("07-closed")

        // ---- Nebula working on the live screen: the picture lets go, the notch stays
        voice = VoiceState.Session(VoiceState.Phase.LISTENING, "", startedAt = System.currentTimeMillis()); hold(0.8)
        voice = voice.copy(phase = VoiceState.Phase.THINKING, transcript = "Book a table at Kloof Street House for 7"); hold(0.8)
        val tk = com.nebula.assistant.data.NebulaTask(title = "Book a table", conversationId = "c", plan = listOf("a", "b", "c", "d"),
            steps = listOf(com.nebula.assistant.data.TaskStep(label = "Opening the booking page", status = com.nebula.assistant.data.StepStatus.DONE)))
        task = tk; live = true; hold(1.0)
        task = tk.copy(steps = tk.steps + com.nebula.assistant.data.TaskStep(label = "Choosing 19:00 for 2", status = com.nebula.assistant.data.StepStatus.DONE)); hold(0.8); still("08-live-working")
        voice = VoiceState.Session(); task = null; hold(0.8); live = false; hold(0.4)

        // ---- Circle to find
        voice = VoiceState.Session(VoiceState.Phase.LISTENING, "", startedAt = System.currentTimeMillis()); hold(0.7)
        val cx = w * 0.42f; val cy = h * 0.40f; val rx = w * 0.26f; val ry = h * 0.11f
        val pts = ArrayList<Offset>()
        dcaf = Dcaf.Circling(emptyList()); voice = VoiceState.Session()
        val n = 40
        for (i in 0..n) {
            val a = -1.9 + i / n.toDouble() * 6.6
            pts += Offset(cx + rx * cos(a).toFloat() * (1f + 0.05f * sin(a * 3).toFloat()), cy + ry * sin(a).toFloat())
            dcaf = Dcaf.Circling(pts.toList()); hold(1.0 / 30)
            if (i == n / 2) still("09-circling")
        }
        val b = Rect(pts.minOf { it.x }, pts.minOf { it.y }, pts.maxOf { it.x }, pts.maxOf { it.y })
        dcaf = Dcaf.Found(b, pts.toList()); hold(1.4); still("10-looking")
        val res = DcafResult("Find this place", "Lake Bled, Slovenia",
            "A glacial lake in the Julian Alps with a church on its island. About 55 minutes from Ljubljana by car; the walk round the lake takes about 1.5 hours.",
            "Lake Bled Slovenia")
        dcaf = (dcaf as Dcaf.Found).copy(result = res); hold(1.6); still("11-guess")
        dcaf = (dcaf as Dcaf.Found).copy(open = true); hold(0.4); still("12-opening"); hold(2.4); still("13-answer")
        dcaf = Dcaf.Idle; hold(1.2); still("14-closed")
    }

    // ------------------------------------------------------------------ stage helpers

    /** An invented travel app screen (no real app or artwork). */
    private fun appScreen(w: Int, h: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.shader = android.graphics.LinearGradient(0f, 0f, 0f, h * 0.62f, intArrayOf(0xFF6FA8DC.toInt(), 0xFFF3C9A8.toInt()), null, android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h * 0.62f, p)
        p.shader = null
        val far = android.graphics.Path().apply { moveTo(0f, h * 0.44f); lineTo(w * 0.2f, h * 0.33f); lineTo(w * 0.36f, h * 0.40f); lineTo(w * 0.55f, h * 0.29f); lineTo(w * 0.74f, h * 0.38f); lineTo(w.toFloat(), h * 0.31f); lineTo(w.toFloat(), h * 0.62f); lineTo(0f, h * 0.62f); close() }
        p.color = 0xFF5B6E8C.toInt(); c.drawPath(far, p)
        val near = android.graphics.Path().apply { moveTo(0f, h * 0.50f); lineTo(w * 0.3f, h * 0.43f); lineTo(w * 0.5f, h * 0.49f); lineTo(w * 0.8f, h * 0.42f); lineTo(w.toFloat(), h * 0.47f); lineTo(w.toFloat(), h * 0.62f); lineTo(0f, h * 0.62f); close() }
        p.color = 0xFF2E4A3E.toInt(); c.drawPath(near, p)
        p.color = 0xFF3D7FA6.toInt(); c.drawRect(0f, h * 0.53f, w.toFloat(), h * 0.62f, p)
        p.color = 0xFFF6F3EE.toInt(); c.drawRect(0f, h * 0.62f, w.toFloat(), h.toFloat(), p)
        p.color = 0xFF16161A.toInt(); p.textSize = w * 0.07f; p.typeface = android.graphics.Typeface.DEFAULT_BOLD
        c.drawText("Weekend escapes", w * 0.06f, h * 0.68f, p)
        p.textSize = w * 0.04f; p.typeface = android.graphics.Typeface.DEFAULT; p.color = 0xFF6B6B70.toInt()
        c.drawText("Lakes, mountains and quiet towns near you", w * 0.06f, h * 0.715f, p)
        for (i in 0 until 3) {
            val y = h * (0.75f + i * 0.075f)
            p.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(w * 0.06f, y, w * 0.94f, y + h * 0.06f, 28f, 28f, p)
            p.color = listOf(0xFFE8A87C, 0xFF85C1E9, 0xFFA3D9A5)[i].toInt(); c.drawRoundRect(w * 0.08f, y + h * 0.008f, w * 0.2f, y + h * 0.052f, 20f, 20f, p)
            p.color = 0xFF16161A.toInt(); p.textSize = w * 0.042f; c.drawText(listOf("Hidden coves", "Alpine lakes", "Vineyard trails")[i], w * 0.24f, y + h * 0.036f, p)
        }
        return b
    }

    private fun hold(sec: Double) {
        repeat((sec * fps).toInt().coerceAtLeast(1)) {
            rule.mainClock.advanceTimeBy(1000L / fps, ignoreFrameDuration = true)
            capture()
        }
    }

    private var ffmpeg: Process? = null
    private var raw: java.io.OutputStream? = null
    private var last: Bitmap? = null

    private fun capture() {
        val v = (rule.activity.findViewById<android.view.ViewGroup>(android.R.id.content)).getChildAt(0)
        val w = v.width and 1.inv(); val h = v.height and 1.inv()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(bmp))
        val tool = System.getProperty("nebula.ffmpeg").orEmpty()
        if (raw == null && tool.isNotEmpty() && File(tool).canExecute()) {
            ffmpeg = ProcessBuilder(tool, "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "bgra", "-s", "${w}x$h", "-r", "$fps", "-i", "-",
                "-c:v", "libx264", "-preset", "medium", "-crf", "20", "-pix_fmt", "yuv420p", "-movflags", "+faststart", File(out, "$name-animations.mp4").absolutePath)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT).start()
            raw = java.io.BufferedOutputStream(ffmpeg!!.outputStream, 1 shl 22)
        }
        raw?.let { r -> val buf = java.nio.ByteBuffer.allocate(w * h * 4); bmp.copyPixelsToBuffer(buf); r.write(buf.array()) }
        last?.recycle(); last = bmp
        frame++
    }

    /** Saves the last frame as a named still. */
    private fun still(name: String) {
        if (this.name != "edge") return
        last?.let { b -> File(out, "still-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun finish() {
        raw?.close(); ffmpeg?.waitFor(); raw = null
        println("Edge film: $frame frames")
    }
}

/** The same film at 3x density (1176 × 2550), sharp enough for close-ups in promo films. */
@Config(sdk = [34], qualifiers = "w392dp-h850dp-xxhdpi")
class EdgeFilmHd : EdgeFilm() {
    override val name = "edge-hd"
}
