package com.nebula.assistant.voice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

private val Violet = Color(0xFF8B7CFF)
private val Blue = Color(0xFF3D7BFF)
private val Green = Color(0xFF2FD18B)
private val Pink = Color(0xFFFF4F7B)
private val Orange = Color(0xFFFF8A3D)
/** The band that runs along the bottom, leading colour first. */
private val Band = listOf(Blue, Green, Pink, Orange)

/** Where the call-up island sits (its centre), shared with [CallIsland]'s window. */
const val ISLAND_BOTTOM_DP = 52f
const val ISLAND_HEIGHT_DP = 64f

/**
 * "Hey Nebula", Gemini-style (studied frame by frame from the recording):
 *  1. the screen dims to a soft grey and a violet light rises round every edge (≈0.15 s),
 *  2. fine particles drift in towards the island at the bottom,
 *  3. a bright band — blue, green, pink, orange — runs along the bottom edge from left to right and up the right side,
 *  4. it settles into a quiet violet edge; the colours keep drifting slowly left to right along the bottom while
 *     Nebula listens, and the light behind the island breathes with your voice,
 *  5. on close everything fades. Never touchable; the island itself is a separate window ([CallIsland]).
 */
@Composable
fun GlowOverlay() {
    val s by VoiceState.session.collectAsState()
    var t by remember { mutableFloatStateOf(0f) }
    val presence = remember { Animatable(0f) }
    val sweep = remember { Animatable(0f) }

    LaunchedEffect(s.active) {
        if (s.active) {
            val start = withFrameNanos { it }
            launch { presence.animateTo(1f, tween(220)) }
            launch { sweep.snapTo(0f); sweep.animateTo(1f, tween(1250, easing = LinearEasing)) }
            while (true) withFrameNanos { t = (it - start) / 1e9f }
        } else if (presence.value > 0f) {
            val start = withFrameNanos { it } - (t * 1e9f).toLong()
            launch { while (true) withFrameNanos { t = (it - start) / 1e9f } }
            presence.animateTo(0f, tween(420, easing = FastOutSlowInEasing))
            coroutineContext.cancelChildren()
        }
    }

    val smooth = remember { floatArrayOf(0f) }
    val path = remember { Path() }
    val measure = remember { PathMeasure() }
    val seg = remember { Path() }
    val key = remember { floatArrayOf(0f, 0f) }
    // particles: a fixed, pleasing scatter (no randomness between frames)
    val dots = remember { List(70) { i -> floatArrayOf(((i * 137.508f) % 360f), 0.42f + ((i * 53) % 29) / 29f * 0.55f, ((i * 31) % 17) / 17f * 0.45f, 1.2f + (i % 4) * 0.45f) } }

    Canvas(Modifier.fillMaxSize()) {
        val a = presence.value
        if (a <= 0.01f) return@Canvas
        val target = when (s.phase) {
            VoiceState.Phase.LISTENING -> s.level
            VoiceState.Phase.SPEAKING -> 0.3f + 0.2f * ((sin(t * 7.3f) + sin(t * 3.1f)) / 2f)
            VoiceState.Phase.THINKING -> 0.25f + 0.08f * sin(t * 5f)
            else -> 0.1f
        }
        smooth[0] += (target - smooth[0]) * 0.18f
        val lv = smooth[0]
        val w = size.width; val h = size.height
        val island = Offset(w / 2, h - (ISLAND_BOTTOM_DP + ISLAND_HEIGHT_DP / 2).dp.toPx())

        // 1. the grey wash (Gemini lifts the screen to a hazy grey)
        drawRect(Color(0xFF5A5866).copy(alpha = 0.30f * a))

        // 2. violet light round every edge: strongest in the first second, then calm
        if (key[0] != w || key[1] != h) { key[0] = w; key[1] = h; edge(path, w, h, 44.dp.toPx()); measure.setPath(path, false) }
        val burst = 1f - ((t - 0.9f) / 0.8f).coerceIn(0f, 1f) * 0.55f
        listOf(80.dp to 0.10f, 44.dp to 0.14f, 20.dp to 0.2f, 8.dp to 0.3f).forEach { (wd, al) ->
            drawPath(path, Violet, alpha = al * a * burst, style = Stroke(wd.toPx()))
        }

        // 3. the colour band: left side down, along the bottom, up the right side (left to right)
        val total = measure.length
        val runStart = total * 0.20f; val runEnd = total * 0.80f  // path starts top-left going down the left side
        val headPos = runStart + (runEnd - runStart + total * 0.25f) * sweep.value
        val len = total * 0.22f
        val bandA = a * (1f - ((sweep.value - 0.85f) / 0.15f).coerceIn(0f, 1f))
        if (bandA > 0.01f) band(measure, seg, (headPos - len).coerceAtLeast(runStart), headPos.coerceAtMost(runEnd), bandA, lv)

        // 4. while listening: the colours keep drifting slowly left to right along the bottom edge
        val drift = (t * 0.12f) % 1f
        val bottom = Offset(w / 2, h)
        Band.forEachIndexed { i, c ->
            val x = (((drift + i / Band.size.toFloat()) % 1f) * 1.4f - 0.2f) * w
            val r = w * (0.34f + 0.1f * lv)
            val o = Offset(x, h + r * 0.35f)
            drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.32f * a * (0.4f + 0.6f * (1f - burst + 0.45f))), Color.Transparent), o, r), r, o)
        }
        // the soft light behind the island, breathing with the voice
        val gr = w * (0.42f + 0.18f * lv)
        drawCircle(Brush.radialGradient(listOf(Violet.copy(alpha = 0.35f * a), Blue.copy(alpha = 0.12f * a), Color.Transparent), island, gr), gr, island)
        drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.0f), Color.Transparent), bottom, 1f), 1f, bottom)

        // 2b. particles drifting in to the island (first ~1.3 s), then a faint shimmer around it
        dots.forEach { d ->
            val ang = Math.toRadians(d[0].toDouble()).toFloat()
            val delay = d[2]
            val p = ((t - delay) / 0.9f).coerceIn(0f, 1f)
            val ease = 1f - (1f - p) * (1f - p)
            val far = w * d[1]
            val rad = far * (1f - ease) + w * 0.2f * ease
            val pos = Offset(island.x + cos(ang) * rad, island.y + sin(ang) * rad * 0.55f)
            val al = when { p <= 0f -> 0f; p < 1f -> sin(p * Math.PI.toFloat()) * 0.85f; else -> 0.12f + 0.25f * lv }
            if (pos.y < h) drawCircle(Color.White.copy(alpha = al * a), d[3].dp.toPx() * (if (p >= 1f) 0.8f else 1f), pos)
        }
    }
}

/** The bright band between [s0] and [s1] on the edge path, head (s1) blue, tail orange, soft and wide. */
private fun DrawScope.band(m: PathMeasure, seg: Path, s0: Float, s1: Float, a: Float, lv: Float) {
    if (s1 <= s0) return
    val pieces = 16
    for (k in 0 until pieces) {
        val f0 = k / pieces.toFloat(); val f1 = (k + 1) / pieces.toFloat()
        seg.reset(); m.getSegment(s0 + (s1 - s0) * f0, s0 + (s1 - s0) * f1 + 1f, seg, true)
        val x = (1f - (f0 + f1) / 2f) * (Band.size - 1)
        val i = x.toInt().coerceIn(0, Band.size - 2)
        val c = lerp(Band[i], Band[i + 1], x - i)
        val taper = kotlin.math.sin(((f0 + f1) / 2f) * Math.PI.toFloat()).coerceAtLeast(0.15f)
        listOf(70.dp to 0.08f, 36.dp to 0.16f, 16.dp to 0.32f, 6.dp to 0.6f).forEach { (wd, al) ->
            drawPath(seg, c, alpha = al * a * taper, style = Stroke(wd.toPx() * (1f + 0.5f * lv), cap = StrokeCap.Butt))
        }
    }
}

/** Rounded screen edge, starting at the top-left corner going down the left side, along the bottom, up the right, across the top. */
private fun edge(p: Path, w: Float, h: Float, r: Float) {
    p.reset()
    p.moveTo(0f, r)
    p.lineTo(0f, h - r); p.quadraticBezierTo(0f, h, r, h)
    p.lineTo(w - r, h); p.quadraticBezierTo(w, h, w, h - r)
    p.lineTo(w, r); p.quadraticBezierTo(w, 0f, w - r, 0f)
    p.lineTo(r, 0f); p.quadraticBezierTo(0f, 0f, 0f, r)
}
