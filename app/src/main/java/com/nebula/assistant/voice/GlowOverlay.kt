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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private val Lavender = Color(0xFFB6A4FF)
/** Accent lights that travel round the rim, with where they start (fraction of the edge, clockwise from top-left). */
private val Accents = listOf(Color(0xFF4ADE80) to 0.30f, Color(0xFFFF5C8A) to 0.62f, Color(0xFFFF9A3C) to 0.70f, Color(0xFF5B8CFF) to 0.92f)

/** Where the call-up island sits, shared with [CallIsland]'s window. */
const val ISLAND_BOTTOM_DP = 40f
const val ISLAND_HEIGHT_DP = 58f

/**
 * "Hey Nebula", matched to Gemini's call-up frame by frame:
 *  - a soft lavender light hugs the screen edge, with small green, pink, orange and blue lights gliding round it,
 *  - it's there for about a second and then fades away completely (it's an arrival, not a frame round the screen),
 *  - the bottom of the screen darkens gently behind the island, and stays that way while Nebula is open.
 * Nothing else: no wash over the screen, no particles. Never touchable.
 */
@Composable
fun GlowOverlay() {
    val s by VoiceState.session.collectAsState()
    val rim = remember { Animatable(0f) }      // the edge light
    val travel = remember { Animatable(0f) }   // how far the accent lights have glided
    val shade = remember { Animatable(0f) }    // the darkening behind the island

    LaunchedEffect(s.active) {
        if (s.active) {
            launch { shade.animateTo(1f, tween(260)) }
            launch { travel.snapTo(0f); travel.animateTo(1f, tween(1500, easing = LinearEasing)) }
            rim.snapTo(0f)
            rim.animateTo(1f, tween(160))
            kotlinx.coroutines.delay(650)
            rim.animateTo(0f, tween(700, easing = FastOutSlowInEasing))
        } else {
            launch { rim.animateTo(0f, tween(200)) }
            shade.animateTo(0f, tween(320))
        }
    }

    val path = remember { Path() }
    val measure = remember { PathMeasure() }
    val seg = remember { Path() }
    val key = remember { floatArrayOf(0f, 0f) }

    Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        if (shade.value > 0.01f) drawRect(Brush.verticalGradient(0.62f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.38f * shade.value)))
        val a = rim.value
        if (a <= 0.01f) return@Canvas
        if (key[0] != w || key[1] != h) { key[0] = w; key[1] = h; edge(path, w, h, 44.dp.toPx()); measure.setPath(path, false) }
        // the lavender light: soft, a few layers fading out from the edge
        listOf(34.dp to 0.16f, 18.dp to 0.26f, 8.dp to 0.4f, 3.dp to 0.62f).forEach { (wd, al) ->
            drawPath(path, Lavender, alpha = al * a, style = Stroke(wd.toPx()))
        }
        // the accent lights gliding round it
        val total = measure.length
        Accents.forEach { (c, start) ->
            val head = ((start + travel.value * 0.28f) % 1f) * total
            val len = total * 0.09f
            for (k in 0 until 6) {
                val f0 = k / 6f; val f1 = (k + 1) / 6f
                val s0 = head - len + len * f0; val s1 = head - len + len * f1 + 1f
                if (s0 < 0f || s1 > total) continue
                seg.reset(); measure.getSegment(s0, s1, seg, true)
                val taper = kotlin.math.sin(((f0 + f1) / 2f) * Math.PI.toFloat())
                listOf(30.dp to 0.22f, 14.dp to 0.4f, 5.dp to 0.75f).forEach { (wd, al) ->
                    drawPath(seg, c, alpha = al * a * taper, style = Stroke(wd.toPx(), cap = StrokeCap.Butt))
                }
            }
        }
    }
}

/** Rounded screen edge, clockwise from the top-left corner. */
private fun edge(p: Path, w: Float, h: Float, r: Float) {
    p.reset()
    p.moveTo(r, 0f)
    p.lineTo(w - r, 0f); p.quadraticBezierTo(w, 0f, w, r)
    p.lineTo(w, h - r); p.quadraticBezierTo(w, h, w - r, h)
    p.lineTo(r, h); p.quadraticBezierTo(0f, h, 0f, h - r)
    p.lineTo(0f, r); p.quadraticBezierTo(0f, 0f, r, 0f)
}
