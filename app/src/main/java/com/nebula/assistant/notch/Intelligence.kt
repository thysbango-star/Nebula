package com.nebula.assistant.notch

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nebula.assistant.data.NebulaTask
import com.nebula.assistant.voice.VoiceState
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Nebula Intelligence, in the notch.
 *
 * Nebula's assistant lives in the island the way iOS 27's Siri lives in the Dynamic Island, and borrows Gemini's
 * newer motion: the brand mark is a working sphere, and the voice is a field of sparkling dots, not bars.
 *
 *   listening   a wide pill: the sphere breathes with your voice, the dots swell where you're loudest
 *   thinking    a slim pill: the sphere turns faster, a light runs through the label, a task shows its real %
 *   answering   a card opens out of the island: the answer writes itself in, sources and follow-ups under it
 *               (drag the card down to carry on in the chat, flick it up to put it away)
 *   follow-up   the card stays, the dots come back in its footer while Nebula listens again
 *
 * Every state is a fixed size (see [intelligenceGeo]) so the island's own spring morph does the moving.
 * Nothing is blurred live; light comes from gradients.
 */

/** The sizes the island takes for each assistant state. */
internal fun intelligenceGeo(v: VoiceState.Session, pillH: Dp, full: Dp): Geo {
    val card = 32.dp
    return when {
        v.phase == VoiceState.Phase.ERROR -> Geo(300.dp, pillH + 6.dp, (pillH + 6.dp) / 2)
        v.phase == VoiceState.Phase.THINKING -> Geo(304.dp, pillH + 18.dp, (pillH + 18.dp) / 2)
        v.phase == VoiceState.Phase.LISTENING && v.transcript.isBlank() && !(v.followUp && v.reply.isNotBlank()) ->
            Geo(296.dp, pillH + 6.dp, (pillH + 6.dp) / 2)
        v.phase == VoiceState.Phase.LISTENING && v.transcript.isNotBlank() -> {
            val lines = ceil(v.transcript.takeLast(140).length / 28f).toInt().coerceIn(1, 5)
            Geo(full, (88 + lines * 28).coerceIn(120, 240).dp, card)
        }
        else -> {
            val lines = ceil(v.reply.length / 29f).toInt().coerceIn(1, 12)
            val echo = if (v.transcript.isNotBlank()) 22 else 0
            val src = if (v.sources.isNotEmpty()) 38 else 0
            Geo(full, (132 + lines * 25 + echo + src).coerceIn(180, 480).dp, card)
        }
    }
}

/** What the island shows while Nebula is listening, thinking or answering. */
@Composable
internal fun IntelligenceView(s: VoiceState.Session, c: NotchHost, task: NebulaTask?, pillH: Dp) {
    when {
        s.phase == VoiceState.Phase.ERROR -> ErrorPill(s, pillH)
        s.phase == VoiceState.Phase.THINKING -> ThinkingPill(s, task, pillH)
        s.phase == VoiceState.Phase.LISTENING && s.transcript.isBlank() && !(s.followUp && s.reply.isNotBlank()) -> ListenPill(s, pillH)
        s.phase == VoiceState.Phase.LISTENING && s.transcript.isNotBlank() -> CaptionCard(s)
        else -> AnswerCard(s, c)
    }
}

// ------------------------------------------------------------------------------------------------ the states

@Composable
private fun ListenPill(s: VoiceState.Session, pillH: Dp) {
    val h = pillH + 6.dp
    Row(
        Modifier.fillMaxSize().clickable { VoiceState.onAgain?.invoke() }.padding(start = 5.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NebulaSphere(h - 10.dp, s.phase, s.level)
        Spacer(Modifier.width(12.dp))
        SparkleWave(s.level, Modifier.weight(1f).fillMaxHeight().padding(vertical = 5.dp))
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Rounded.Close, "Stop listening", tint = Dim,
            modifier = Modifier.size(h - 6.dp).clip(CircleShape).clickable { VoiceState.onStop?.invoke() }.padding(9.dp))
    }
}

@Composable
private fun ThinkingPill(s: VoiceState.Session, task: NebulaTask?, pillH: Dp) {
    val h = pillH + 18.dp
    Row(Modifier.fillMaxSize().padding(start = 7.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        NebulaSphere(h - 14.dp, s.phase, 0f)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val label = task?.title?.takeIf { it.isNotBlank() } ?: "Thinking"
            ShimmerText(label, TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 17.sp))
            if (s.transcript.isNotBlank()) Text(s.transcript, color = Faint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 15.sp))
        }
        if (task != null) {
            Text("${(task.progress * 100).roundToInt()}%", color = Color.White, modifier = Modifier.padding(horizontal = 8.dp),
                style = TextStyle(fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, fontFeatureSettings = "tnum"))
        }
        Box(Modifier.size(h - 16.dp).clip(CircleShape).background(Glass).clickable { VoiceState.onStop?.invoke() }, contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Stop, "Stop", tint = Color.White, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun ErrorPill(s: VoiceState.Session, pillH: Dp) {
    Row(Modifier.fillMaxSize().padding(start = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        NebulaSphere(pillH - 4.dp, s.phase, 0f)
        Spacer(Modifier.width(10.dp))
        Text(s.reply.ifBlank { "Something went wrong" }, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp), modifier = Modifier.weight(1f))
        Text("Try again", color = Color.White, style = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
            modifier = Modifier.clip(CircleShape).background(Glass).clickable { VoiceState.onAgain?.invoke() }.padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

/** While you talk (when words are already known): live captions, the newest words arriving softly. */
@Composable
private fun CaptionCard(s: VoiceState.Session) {
    Column(Modifier.fillMaxSize().clickable { VoiceState.onAgain?.invoke() }.padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.rise(0)) {
            NebulaSphere(24.dp, s.phase, s.level)
            Spacer(Modifier.width(10.dp))
            Text("Listening", color = Dim, style = label())
            Spacer(Modifier.weight(1f))
            SparkleWave(s.level, Modifier.size(width = 120.dp, height = 24.dp))
        }
        Spacer(Modifier.height(10.dp))
        StreamText(s.transcript.takeLast(140), Color.White,
            TextStyle(fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp), Modifier.rise(1), speed = 90f)
    }
}

/** The answer: a card out of the island. Drag it down to continue in the chat; flick it up to put it away. */
@Composable
private fun AnswerCard(s: VoiceState.Session, c: NotchHost) {
    val ctx = LocalContext.current
    var drag by remember { mutableFloatStateOf(0f) }
    val follow = s.phase == VoiceState.Phase.LISTENING
    Column(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (drag > 64.dp.toPx()) { c.openApp("chat", null); VoiceState.onStop?.invoke() }
                        else if (drag < -40.dp.toPx()) VoiceState.onStop?.invoke()
                        drag = 0f
                    },
                    onDragCancel = { drag = 0f },
                ) { _, dy -> drag += dy }
            }
            .graphicsLayer { translationY = (drag * 0.3f).coerceIn(-14.dp.toPx(), 22.dp.toPx()) }
            .padding(start = 20.dp, end = 14.dp, top = 14.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.rise(0)) {
            NebulaSphere(24.dp, s.phase, s.level)
            Spacer(Modifier.width(10.dp))
            Text("Nebula", color = Color.White, style = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp))
            if (c.notchPrefs.screenShare) {
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Rounded.Visibility, null, tint = Sky, modifier = Modifier.size(13.dp))
                Text(" Sees your screen", color = Sky, style = label().copy(fontSize = 11.sp))
            }
            Spacer(Modifier.weight(1f))
            CloseDot { VoiceState.onStop?.invoke() }
        }
        if (s.transcript.isNotBlank()) Text("“${s.transcript}”", color = Faint, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 12.sp), modifier = Modifier.padding(top = 8.dp).rise(1))
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp, end = 6.dp).verticalScroll(rememberScrollState()).rise(1)) {
            StreamText(s.reply, Color.White, TextStyle(fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 19.sp, lineHeight = 25.sp), Modifier)
        }
        if (s.sources.isNotEmpty()) {
            Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()).rise(2), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                s.sources.take(5).forEach { src ->
                    val host = runCatching { android.net.Uri.parse(src.url).host?.removePrefix("www.") }.getOrNull() ?: src.title
                    Row(
                        Modifier.clip(CircleShape).background(Glass).clickable {
                            runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(src.url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            VoiceState.onStop?.invoke()
                        }.padding(start = 4.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(18.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                            Text(host.take(1).uppercase(), color = Color.White, style = TextStyle(fontFamily = Body, fontWeight = FontWeight.Bold, fontSize = 10.sp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(host, color = Color.White, maxLines = 1, style = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 11.sp))
                    }
                }
            }
        }
        Row(Modifier.padding(top = 10.dp).height(36.dp).rise(3), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (follow) {
                SparkleWave(s.level, Modifier.size(width = 92.dp, height = 26.dp))
                Text("Listening for a follow-up", color = Dim, style = label(), modifier = Modifier.weight(1f))
            } else {
                GlassPill("Ask a follow-up", Icons.Rounded.Mic, Modifier.weight(1f)) { VoiceState.onAgain?.invoke() }
                if (s.taskId != null) GlassPill("Task", Icons.Rounded.TaskAlt) { c.openApp("tasks", s.taskId); VoiceState.onStop?.invoke() }
                GlassPill("Chat", Icons.Rounded.Forum) { c.openApp("chat", null); VoiceState.onStop?.invoke() }
                if (s.phase == VoiceState.Phase.SPEAKING) Box(Modifier.size(36.dp).clip(CircleShape).background(NotchGradient).clickable { VoiceState.onStop?.invoke() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Stop, "Stop", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
        // The handle says "this goes somewhere": drag down for the chat.
        Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 7.dp).size(width = 34.dp, height = 4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f)))
    }
}

@Composable
private fun GlassPill(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(36.dp).clip(CircleShape).background(Glass).clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = Color.White, maxLines = 1, style = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 12.sp))
    }
}

// ------------------------------------------------------------------------------------------------ the pieces

/** Seconds since this first drew, read every frame (only used by things that are always moving). */
@Composable
internal fun liveSeconds(): State<Float> = produceState(0f) {
    val start = withFrameNanos { it }
    while (true) withFrameNanos { value = (it - start) / 1_000_000_000f }
}

/**
 * The brand mark as a working sphere: four lights (ember, flame, violet, sky) drifting inside a glass bead.
 * Listening makes it breathe with your voice; thinking makes the lights turn faster.
 */
@Composable
internal fun NebulaSphere(size: Dp, phase: VoiceState.Phase, level: Float, modifier: Modifier = Modifier) {
    val busy = phase == VoiceState.Phase.THINKING
    val target = rememberUpdatedState(if (busy) 2.8f else if (phase == VoiceState.Phase.LISTENING) 1.4f else 0.9f)
    var a by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = 0L; var sp = target.value
        while (true) withFrameNanos { n ->
            if (last != 0L) {
                val dt = ((n - last) / 1e9f).coerceAtMost(0.05f)
                sp += (target.value - sp) * min(1f, dt * 2.5f)
                a += dt * sp
            }
            last = n
        }
    }
    val lv by animateFloatAsState(level.coerceIn(0f, 1f), spring(dampingRatio = 0.62f, stiffness = 420f), label = "lv")
    Canvas(modifier.size(size)) {
        val r0 = this.size.minDimension / 2
        val scale = when (phase) {
            VoiceState.Phase.LISTENING -> 0.84f + 0.16f * lv
            VoiceState.Phase.THINKING -> 0.9f + 0.04f * sin(a * 3.2f)
            else -> 0.93f + 0.02f * sin(a * 1.6f)
        }
        val r = r0 * scale
        val c = center
        clipPath(Path().apply { addOval(Rect(c, r)) }) {
            drawCircle(Color(0xFF110D1A), r, c)
            val lights = listOf(Ember to 0f, Flame to 2.1f, Violet to 4.0f, Sky to 5.3f)
            lights.forEachIndexed { i, (col, ph) ->
                val w = 0.8f + i * 0.27f
                val ang = a * w + ph
                val orbit = r * (0.36f + 0.14f * sin(a * 0.6f + i * 1.7f))
                val p = Offset(c.x + cos(ang) * orbit, c.y + sin(ang) * orbit * 0.82f)
                drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.78f), col.copy(alpha = 0f)), p, r * 0.74f), r * 0.74f, p, blendMode = BlendMode.Plus)
            }
            // glass: a soft highlight up top, a little shade below
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.34f), Color.Transparent), Offset(c.x - r * 0.34f, c.y - r * 0.46f), r * 0.42f), r, c)
            drawCircle(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.32f)), c.y, c.y + r), r, c)
            if (phase == VoiceState.Phase.ERROR) drawCircle(Red.copy(alpha = 0.5f), r, c)
        }
        val sw = 0.8.dp.toPx()
        drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.18f)), c.y - r, c.y + r), r - sw / 2, c, style = Stroke(sw))
    }
}

/**
 * The voice as a field of dots (after Gemini's Neural Expressive look): three rows that swell and spread where the
 * voice is, coloured along the Nebula palette, with the odd sparkle above.
 */
@Composable
internal fun SparkleWave(level: Float, modifier: Modifier, colors: List<Color> = listOf(Ember, Flame, Violet, Sky)) {
    val t by liveSeconds()
    val lv by animateFloatAsState(level.coerceIn(0f, 1f), spring(dampingRatio = 0.55f, stiffness = 380f), label = "lv")
    Canvas(modifier) {
        val cols = (this.size.width / 7.dp.toPx()).toInt().coerceIn(8, 40)
        val gap = this.size.width / cols
        val mid = this.size.height / 2
        for (i in 0 until cols) {
            val u = i / (cols - 1f)
            val x = gap * (i + 0.5f)
            val env = sin(PI.toFloat() * u).pow(1.3f)
            val n = 0.5f + 0.5f * sin(i * 0.55f + t * 3.4f) * cos(i * 0.21f - t * 2.2f)
            val amp = (0.1f + env * (0.22f + 0.78f * lv) * (0.4f + 0.6f * n)).coerceIn(0f, 1f)
            val col = paletteAt(colors, (u + t * 0.05f) % 1f)
            for (j in -1..1) {
                val y = mid + j * (2.4.dp.toPx() + amp * this.size.height * 0.3f)
                val rad = (0.9.dp.toPx() + amp * 1.9.dp.toPx()) * (if (j == 0) 1f else 0.76f)
                val alpha = (0.28f + 0.72f * amp) * (if (j == 0) 1f else 0.66f)
                drawCircle(col.copy(alpha = alpha.coerceIn(0f, 1f)), rad, Offset(x, y))
            }
            val tw = twinkle(i, t)
            if (tw > 0f) drawCircle(Color.White.copy(alpha = (0.75f * tw * (0.35f + lv)).coerceIn(0f, 1f)), 0.9.dp.toPx(),
                Offset(x + gap * 0.3f, mid - this.size.height * (0.2f + 0.26f * hash01(i))))
        }
    }
}

/** A label with light running through it, like iOS's "searching". */
@OptIn(ExperimentalTextApi::class)
@Composable
internal fun ShimmerText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    val t by liveSeconds()
    var w by remember { mutableFloatStateOf(240f) }
    val x = ((t * 0.65f) % 1.5f - 0.25f) * w
    val brush = Brush.linearGradient(listOf(Dim, Color.White, Dim), start = Offset(x - 70f, 0f), end = Offset(x + 70f, 0f))
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = style.copy(brush = brush), modifier = modifier.onSizeChanged { w = it.width.toFloat().coerceAtLeast(40f) })
}

/**
 * Text that writes itself in: laid out whole from the start (so nothing reflows), revealed left to right with a
 * soft edge. [speed] is characters a second.
 */
@Composable
internal fun StreamText(text: String, color: Color, style: TextStyle, modifier: Modifier, speed: Float = 64f) {
    val fade = 16f
    val rev = remember(text) { Animatable(0f) }
    LaunchedEffect(text) {
        val end = text.length + fade
        rev.animateTo(end, tween(((end - rev.value) / speed * 1000f).toInt().coerceAtLeast(1), easing = LinearEasing))
    }
    val shown = rev.value
    val n = text.length
    val solid = (shown - fade).toInt().coerceIn(0, n)
    val edge = shown.toInt().coerceIn(0, n)
    val ann = buildAnnotatedString {
        withStyle(SpanStyle(color = color)) { append(text.substring(0, solid)) }
        for (i in solid until edge) {
            val k = ((shown - i) / fade).coerceIn(0f, 1f)
            withStyle(SpanStyle(color = color.copy(alpha = color.alpha * k))) { append(text[i]) }
        }
        withStyle(SpanStyle(color = Color.Transparent)) { append(text.substring(edge)) }
    }
    Text(ann, style = style, modifier = modifier)
}

private fun paletteAt(cs: List<Color>, u: Float): Color {
    val p = u.coerceIn(0f, 1f) * (cs.size - 1)
    val i = floor(p).toInt().coerceIn(0, cs.size - 2)
    return lerp(cs[i], cs[i + 1], p - i)
}

private fun hash01(i: Int): Float { val x = sin(i * 12.9898f) * 43758.547f; return x - floor(x) }

private fun twinkle(i: Int, t: Float): Float {
    val period = 1.6f + hash01(i) * 2.4f
    val ph = ((t + hash01(i + 7) * 5f) % period) / period
    return if (ph < 0.16f) sin(ph / 0.16f * PI.toFloat()) else 0f
}

/** The Search or Ask panel's look, kept with the island's so the two read as one object. */
object AskLook {
    /** The notch at rest, which the bar grows from. */
    val restWidth = 94.dp
    val restHeight = 36.dp
    val field = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 20.sp)
    val row = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 19.sp)
    val caption = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    val gradient: Brush = Brush.linearGradient(listOf(Ember, Flame, Violet))
}
