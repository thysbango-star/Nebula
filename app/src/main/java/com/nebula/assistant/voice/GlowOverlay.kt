package com.nebula.assistant.voice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.sin

private val Blue = Color(0xFF3D7BFF)
private val Violet = Color(0xFF9B6BFF)
private val Pink = Color(0xFFFF4F8B)
private val Amber = Color(0xFFFFC247)
private val Cyan = Color(0xFF46C7FF)
private val Mint = Color(0xFF3DDC97)
private val Orange = Color(0xFFFF7A3D)
/** Head of the light first, tail (nearest the notch) last: the notch splits into these as it pours round. */
private val Bands = listOf(Blue, Cyan, Mint, Amber, Orange, Pink, Violet)

/**
 * "Hey Nebula" light, Gemini-style, born from the Notch:
 *  1. the notch splits into bands of colour that pour down both edges of the screen, head first in blue,
 *  2. they meet at the bottom, where the light is widest and brightest; up the sides it softens,
 *  3. it breathes with your voice, the colours drifting slowly along the edge,
 *  4. when Nebula closes, the light drains down off the bottom of the screen. Never touchable.
 */
@Composable
fun GlowOverlay() {
    val s by VoiceState.session.collectAsState()
    var t by remember { mutableFloatStateOf(0f) }
    val pour = remember { Animatable(0f) }      // 0 = inside the notch, 1 = reached the bottom
    val drain = remember { Animatable(0f) }     // 0 = full edge, 1 = drained off the bottom
    val presence = remember { Animatable(0f) }

    LaunchedEffect(s.active) {
        if (s.active) {
            val start = withFrameNanos { it }
            drain.snapTo(0f)
            launch { presence.animateTo(1f, tween(160)) }
            launch { pour.snapTo(0f); pour.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
            while (true) withFrameNanos { t = (it - start) / 1e9f }
        } else if (presence.value > 0f) {
            val start = withFrameNanos { it } - (t * 1e9f).toLong()
            launch { while (true) withFrameNanos { t = (it - start) / 1e9f } }
            launch { drain.animateTo(1f, tween(620, easing = FastOutSlowInEasing)) }
            presence.animateTo(0f, tween(760))
            coroutineContext.cancelChildren()
        }
    }

    val smooth = remember { floatArrayOf(0f) }
    val path = remember { Path() }
    val measure = remember { PathMeasure() }
    val seg = remember { Path() }
    val sizeKey = remember { floatArrayOf(0f, 0f) }

    Canvas(Modifier.fillMaxSize()) {
        val a = presence.value
        if (a <= 0.01f) return@Canvas
        val target = when (s.phase) {
            VoiceState.Phase.LISTENING -> s.level
            VoiceState.Phase.SPEAKING -> 0.35f + 0.25f * ((sin(t * 7.3f) + sin(t * 3.1f)) / 2f)
            VoiceState.Phase.THINKING -> 0.3f + 0.1f * sin(t * 5f)
            else -> 0.12f
        }
        smooth[0] += (target - smooth[0]) * 0.2f
        val lv = smooth[0]

        if (sizeKey[0] != size.width || sizeKey[1] != size.height) {
            sizeKey[0] = size.width; sizeKey[1] = size.height
            buildEdge(path, size.width, size.height, 46.dp.toPx(), 0f)
            measure.setPath(path, false)
        }
        val total = measure.length
        val half = total / 2f
        val head = half * pour.value                      // how far the light has poured from the notch
        val tail = half * drain.value                     // on closing, the top of the light slides down
        val settled = pour.value
        val drift = if (s.phase == VoiceState.Phase.THINKING) t * 0.45f else t * 0.08f

        // Bottom bloom: arrives as the two streams meet, breathes with the voice.
        bloom(a * (settled * 1.6f - 0.6f).coerceIn(0f, 1f) * (1f - drain.value * 0.6f), lv, t)

        // The two streams, drawn piece by piece so each part of the edge has its own colour band.
        val pieces = 18
        if (head > tail + 1f) for (side in 0..1) {
            for (k in 0 until pieces) {
                val f0 = k / pieces.toFloat(); val f1 = (k + 1) / pieces.toFloat()
                var s0 = tail + (head - tail) * f0; var s1 = tail + (head - tail) * f1 + 1f
                if (side == 1) { val a0 = total - s1; val a1 = total - s0; s0 = a0; s1 = a1 }
                seg.reset(); measure.getSegment(s0.coerceAtLeast(0f), s1.coerceAtMost(total), seg, true)
                // colour: head (f=1) is blue, towards the notch it runs through the bands; slowly drifting
                val colour = band((1f - (f0 + f1) / 2f) + drift)
                // the bottom of the screen is where the light gathers: wider and brighter low, softer high
                val along = ((s0 + s1) / 2f).let { if (side == 1) total - it else it } / half // 0 top .. 1 bottom
                val low = (0.35f + 0.65f * along * along) * (1f - (1f - settled) * 0.4f)
                val swell = 1f + 0.9f * lv
                listOf(64.dp to 0.05f, 34.dp to 0.1f, 16.dp to 0.2f, 7.dp to 0.42f, 2.5.dp to 0.75f).forEach { (w, al) ->
                    drawPath(seg, colour, alpha = (al * a * low).coerceIn(0f, 1f), style = Stroke(w.toPx() * swell * (0.6f + 0.6f * low), cap = StrokeCap.Butt))
                }
            }
        }
        // Bright heads while the light is still pouring, and a flash where they meet at the bottom.
        if (pour.value in 0.02f..0.985f) {
            for (pt in listOf(measure.getPosition(head), measure.getPosition(total - head))) {
                val r = 40.dp.toPx()
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.85f * a), Blue.copy(alpha = 0.35f * a), Color.Transparent), pt, r), r, pt)
            }
        }
        val meet = ((pour.value - 0.9f) / 0.1f).coerceIn(0f, 1f) * (1f - ((t - 0.95f) / 0.5f).coerceIn(0f, 1f))
        if (meet > 0.01f && drain.value == 0f) {
            val c = Offset(size.width / 2, size.height); val r = size.width * 0.45f
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.45f * meet * a), Cyan.copy(alpha = 0.2f * meet * a), Color.Transparent), c, r), r, c)
        }
    }
}

/** A colour from the bands, sampled smoothly; x wraps so the drift loops without a seam. */
private fun band(x: Float): Color {
    val n = Bands.size
    val v = ((x % 1f) + 1f) % 1f * n
    val k = v.toInt().coerceIn(0, n - 1); val f = v - k
    return androidx.compose.ui.graphics.lerp(Bands[k], Bands[(k + 1) % n], f)
}

/** Rounded-rectangle screen edge as one path, starting at the top centre and going clockwise back to it. */
private fun buildEdge(p: Path, w: Float, h: Float, r: Float, inset: Float) {
    val l = inset; val t = inset; val rt = w - inset; val b = h - inset
    p.reset()
    p.moveTo(w / 2, t)
    p.lineTo(rt - r, t); p.quadraticBezierTo(rt, t, rt, t + r)
    p.lineTo(rt, b - r); p.quadraticBezierTo(rt, b, rt - r, b)
    p.lineTo(l + r, b); p.quadraticBezierTo(l, b, l, b - r)
    p.lineTo(l, t + r); p.quadraticBezierTo(l, t, l + r, t)
    p.lineTo(w / 2, t)
}

/** Soft colour light rising from the bottom edge; breathes with your voice. */
private fun DrawScope.bloom(k: Float, lv: Float, t: Float) {
    if (k <= 0.01f) return
    val w = size.width; val h = size.height
    val grow = 1f + 0.22f * lv
    fun blob(c: Color, x: Float, y: Float, r: Float, al: Float) {
        val rr = r * grow
        drawCircle(Brush.radialGradient(listOf(c.copy(alpha = al * k), c.copy(alpha = al * k * 0.3f), Color.Transparent), Offset(x, y), rr), rr, Offset(x, y))
    }
    val d = sin(t * 0.8f) * w * 0.07f
    blob(Blue, w * 0.18f + d, h * 1.05f, min(w, h) * 0.6f, 0.5f)
    blob(Mint, w * 0.4f - d, h * 1.08f, min(w, h) * 0.5f, 0.32f)
    blob(Amber, w * 0.6f + d * 0.5f, h * 1.1f, min(w, h) * 0.5f, 0.38f)
    blob(Pink, w * 0.82f - d, h * 1.05f, min(w, h) * 0.56f, 0.42f)
    blob(Violet, w * 0.5f, h * 1.14f, min(w, h) * 0.7f, 0.4f)
}
