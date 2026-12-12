package com.nebula.assistant.edge

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import com.nebula.assistant.agent.GroqClient
import com.nebula.assistant.data.NebulaPrefs
import com.nebula.assistant.voice.VoiceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/**
 * Hosts the Nebula Edge in a full-screen accessibility overlay, under the Notch.
 *
 * Opening: a picture of the screen is taken first (while the edge is still hidden), then the edge appears and
 * shrinks that picture back. While it is frozen the edge takes touches (tap outside to close, draw a loop to find
 * something). The moment Nebula starts working on the real screen, the picture grows back to full size and the edge
 * lets every touch through, keeping only the notch.
 */
class EdgeController(
    private val service: AccessibilityService,
    private val wm: WindowManager,
    private val makeView: (@Composable () -> Unit) -> ComposeView,
) : EdgeEvents {
    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private val prefs = NebulaPrefs(service)
    private var view: ComposeView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var shot by mutableStateOf<ImageBitmap?>(null)
    private var soft by mutableStateOf<ImageBitmap?>(null)
    private var picture: Bitmap? = null
    private var showing = false
    private var touchable: Boolean? = null
    private var looking: Job? = null
    /** Bottom of the camera cut-out, so nothing sits under the camera. */
    var cutoutBottom by mutableStateOf(0f)
    /** Circle to find uses the screen edge; voice uses the iOS 27-style orb. Stays on the edge until it has closed. */
    private var edgeMode by mutableStateOf(false)

    val enabled get() = prefs.edgeLook

    fun start() {
        if (view != null) return
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "Nebula Edge"
        }
        val v = makeView {
            val voice by VoiceState.session.collectAsState()
            val dcaf by EdgeBus.dcaf.collectAsState()
            val live by EdgeBus.live.collectAsState()
            val tasks by com.nebula.assistant.data.Store.tasks.collectAsState()
            val task = tasks.firstOrNull { it.isActive && !it.isReminder }
            if (edgeMode || dcaf !is Dcaf.Idle) NebulaEdge(voice, dcaf, live, shot, soft, cutoutBottom, this@EdgeController, onHidden = { hidden() }, task = task)
            else NebulaVoice27(voice, soft, cutoutBottom, this@EdgeController, onHidden = { hidden() }, task = task)
        }
        v.visibility = View.GONE
        runCatching { wm.addView(v, p); view = v; lp = p }
        EdgeBus.hideForShot = { hide ->
            main.post { view?.visibility = if (hide) View.INVISIBLE else if (showing) View.VISIBLE else View.GONE }
        }
        scope.launch {
            combine(VoiceState.session, EdgeBus.dcaf, EdgeBus.live) { s, d, l -> Triple(s, d, l) }.collect { (s, d, l) ->
                val want = enabled && ((s.active && !s.gaming) || d !is Dcaf.Idle)
                if (d !is Dcaf.Idle) edgeMode = true
                if (want && !showing) show()
                if (l) EdgeBus.frozen = null
                setTouchable(want && !l && shot != null)
            }
        }
    }

    fun stop() {
        scope.cancel()
        view?.let { runCatching { wm.removeView(it) } }
        view = null; lp = null
        EdgeBus.hideForShot = null
        EdgeBus.frozen = null
    }

    private fun wanted(): Boolean {
        val s = VoiceState.session.value
        return enabled && ((s.active && !s.gaming) || EdgeBus.dcaf.value !is Dcaf.Idle)
    }

    private fun show() {
        showing = true
        scope.launch {
            val bmp = capture()
            picture = bmp
            shot = bmp?.asImageBitmap()
            soft = bmp?.let { Bitmap.createScaledBitmap(it, (it.width / 14).coerceAtLeast(2), (it.height / 14).coerceAtLeast(2), true).asImageBitmap() }
            EdgeBus.frozen = if (EdgeBus.live.value) null else bmp
            if (!wanted()) { hidden(); return@launch }
            view?.visibility = View.VISIBLE
            setTouchable(!EdgeBus.live.value && shot != null)
        }
    }

    private fun hidden() {
        if (wanted()) return // asked again while closing: stay
        view?.visibility = View.GONE
        setTouchable(false)
        showing = false
        edgeMode = false
        shot = null; soft = null; picture = null
        looking?.cancel()
        EdgeBus.frozen = null
        EdgeBus.reset()
    }

    private fun setTouchable(on: Boolean) {
        val v = view ?: return; val p = lp ?: return
        if (touchable == on) return
        touchable = on
        p.flags = if (on) p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() else p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { wm.updateViewLayout(v, p) }
    }

    /** A software copy of the screen, taken before the edge shows (so the edge isn't in it). Android 11+. */
    private suspend fun capture(): Bitmap? {
        if (Build.VERSION.SDK_INT < 30) return null
        return withTimeoutOrNull(800) {
            suspendCancellableCoroutine<Bitmap?> { cont ->
                runCatching {
                    service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                            val out = runCatching {
                                val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)!!
                                hw.copy(Bitmap.Config.ARGB_8888, false).also { r.hardwareBuffer.close() }
                            }.getOrNull()
                            if (cont.isActive) cont.resume(out)
                        }
                        override fun onFailure(code: Int) { if (cont.isActive) cont.resume(null) }
                    })
                }.onFailure { if (cont.isActive) cont.resume(null) }
            }
        }
    }

    // ------------------------------------------------------------------ events from the edge

    override fun finishTalking() { VoiceState.onAgain?.invoke() }

    override fun close() {
        looking?.cancel()
        EdgeBus.dcaf.value = Dcaf.Idle
        if (VoiceState.session.value.active) VoiceState.onStop?.invoke()
    }

    override fun again() { VoiceState.onAgain?.invoke() }

    override fun openUrl(url: String) {
        runCatching { service.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        close()
    }

    override fun circleStart() {
        looking?.cancel()
        // Keep the edge open (DCAF first), then stop listening.
        EdgeBus.dcaf.value = Dcaf.Circling(emptyList())
        if (VoiceState.session.value.active) VoiceState.onStop?.invoke()
    }

    override fun circling(points: List<Offset>) { EdgeBus.dcaf.value = Dcaf.Circling(points) }

    override fun circleEnd(points: List<Offset>) {
        val d = service.resources.displayMetrics.density
        val b = boundsOf(points)
        if (b.width < 36 * d && b.height < 36 * d) { EdgeBus.dcaf.value = Dcaf.Idle; return }
        EdgeBus.dcaf.value = Dcaf.Found(b, points)
        val bmp = picture
        looking = scope.launch {
            val result = runCatching { look(bmp, b) }
            val now = EdgeBus.dcaf.value as? Dcaf.Found ?: return@launch
            if (now.bounds != b) return@launch
            EdgeBus.dcaf.value = result.fold(
                { now.copy(result = it, error = null) },
                { now.copy(error = (it as? GroqClient.Spoken)?.spoken ?: "Couldn't read that. Tap to close") },
            )
        }
    }

    override fun openResult() {
        val f = EdgeBus.dcaf.value as? Dcaf.Found ?: return
        EdgeBus.dcaf.value = f.copy(open = true)
    }

    override fun search(r: DcafResult) =
        openUrl("https://www.google.com/search?q=" + Uri.encode(r.query.ifBlank { r.title }))

    override fun copy(r: DcafResult) {
        val cm = service.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("Nebula", r.copy.ifBlank { r.answer }))
        Toast.makeText(service, "Copied", Toast.LENGTH_SHORT).show()
    }

    override fun openTask(taskId: String) {
        runCatching {
            service.startActivity(Intent(service, com.nebula.assistant.ui.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(com.nebula.assistant.ui.MainActivity.EXTRA_TAB, "tasks").putExtra(com.nebula.assistant.ui.MainActivity.EXTRA_TASK, taskId))
        }
        close()
    }

    // ------------------------------------------------------------------ circle to find

    private fun boundsOf(points: List<Offset>): Rect {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        points.forEach { l = min(l, it.x); t = min(t, it.y); r = max(r, it.x); b = max(b, it.y) }
        return Rect(l, t, r, b)
    }

    /** Crops what you circled from the frozen picture and asks the vision model what it is and what you want. */
    private suspend fun look(bmp: Bitmap?, bounds: Rect): DcafResult = withContext(Dispatchers.Default) {
        if (bmp == null) throw GroqClient.Spoken("I need Screen control on Android 11 or later for this.")
        val v = view
        val w = (v?.width ?: bmp.width).toFloat(); val h = (v?.height ?: bmp.height).toFloat()
        // Where the picture was drawn: the screen shrunk to 94 %, centred (as the edge draws it).
        val c = Rect(w * 0.03f, h * 0.03f, w * 0.97f, h * 0.97f)
        val sx = bmp.width / c.width; val sy = bmp.height / c.height
        val padX = bounds.width * 0.12f; val padY = bounds.height * 0.12f
        val l = ((bounds.left - padX - c.left) * sx).toInt().coerceIn(0, bmp.width - 2)
        val t = ((bounds.top - padY - c.top) * sy).toInt().coerceIn(0, bmp.height - 2)
        val r = ((bounds.right + padX - c.left) * sx).toInt().coerceIn(l + 1, bmp.width)
        val b = ((bounds.bottom + padY - c.top) * sy).toInt().coerceIn(t + 1, bmp.height)
        val crop = Bitmap.createBitmap(bmp, l, t, r - l, b - t)
        val scale = min(1f, 768f / max(crop.width, crop.height))
        val small = if (scale < 1f) Bitmap.createScaledBitmap(crop, (crop.width * scale).toInt().coerceAtLeast(1), (crop.height * scale).toInt().coerceAtLeast(1), true) else crop
        val bos = java.io.ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 85, bos)
        val b64 = android.util.Base64.encodeToString(bos.toByteArray(), android.util.Base64.NO_WRAP)
        val raw = GroqClient(prefs).vision(PROMPT, b64)
        parse(raw)
    }

    companion object {
        internal const val PROMPT = "The image is only the part of the screen the user circled with their finger. Work out what it is and what " +
            "they most likely want to know. Reply with one JSON object and nothing else: {\"guess\": \"Nebula's best guess at what they " +
            "want, 2 to 4 words in sentence case, such as Find this place, Identify this plant, What is this, Translate this, " +
            "Summarise this, Add to calendar or Check this message\", \"title\": \"what it is, at most 6 words\", \"answer\": \"2 to 4 " +
            "short sentences that do the guess: where the place is, what the thing is and roughly what it costs, the translation, " +
            "the summary, the date and time, or whether the message looks like a scam. Say so if you are not sure.\", \"query\": " +
            "\"a web search that would go deeper\", \"copy\": \"the exact text in the image if it is mostly text, otherwise empty\"}"

        internal fun parse(raw: String): DcafResult {
            val s = raw.indexOf('{'); val e = raw.lastIndexOf('}')
            val j = if (s >= 0 && e > s) runCatching { JSONObject(raw.substring(s, e + 1)) }.getOrNull() else null
            if (j == null) return DcafResult("What is this", raw.lineSequence().firstOrNull().orEmpty().take(40), raw.take(400), raw.take(80))
            return DcafResult(
                guess = j.optString("guess").ifBlank { "What is this" }.take(32),
                title = j.optString("title").ifBlank { "Here's what I see" }.take(60),
                answer = j.optString("answer").take(600),
                query = j.optString("query"),
                copy = j.optString("copy"),
            )
        }
    }
}
