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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Where the call-up island sits, shared with [CallIsland]'s window. */
const val ISLAND_BOTTOM_DP = 40f
const val ISLAND_HEIGHT_DP = 58f

/**
 * The full-screen layer under Nebula's presence. Never touchable, never covers anything you use.
 *  - Behind the glass: the bottom of the screen darkens gently so the glass reads (not when compact).
 *  - Edge light (optional, in the glass style's colours), following what Nebula is doing:
 *      arrival    a soft light hugs the whole edge with small lights gliding round it, then fades (~1 s);
 *      listening  the lower corners glow with your voice;
 *      processing one light travels round the edge, breathing on a two-second rhythm;
 *      responding the lower edge pulses with Nebula's voice.
 *    Each change cross-fades over ~700 ms; with "Remove animations" on, only the steady glows remain.
 */
@Composable
fun GlowOverlay() {
    val s by VoiceState.session.collectAsState()
    val presence by PresenceState.current.collectAsState()
    val style by Glass.style.collectAsState()
    val edgeOn by Glass.edgeLight.collectAsState()
    val reduced = rememberReducedMotion()
    val pal = style.palette

    val rim = remember { Animatable(0f) }      // the arrival light
    val travel = remember { Animatable(0f) }   // how far the arrival lights have glided
    val shade = remember { Animatable(0f) }    // the darkening behind the glass

    val open = presence != Presence.HIDDEN && presence != Presence.COMPACT
    LaunchedEffect(open) { shade.animateTo(if (open) 1f else 0f, tween(if (open) 260 else 320)) }
    LaunchedEffect(s.active, s.startedAt) {
        if (s.active && edgeOn && !reduced) {
            launch { travel.snapTo(0f); travel.animateTo(1f, tween(1500, easing = LinearEasing)) }
            rim.snapTo(0f); rim.animateTo(1f, tween(160))
            kotlinx.coroutines.delay(650)
            rim.animateTo(0f, tween(700, easing = FastOutSlowInEasing))
        } else rim.animateTo(0f, tween(200))
    }

    // State lights: each eases in and out over ~700 ms, driven on the frame clock while Nebula is open.
    val lights = remember { FloatArray(3) }            // listening, processing, responding
    var level by remember { mutableFloatStateOf(0f) }
    var clock by remember { mutableFloatStateOf(0f) }
    var frame by remember { mutableIntStateOf(0) }
    val presenceNow by rememberUpdatedState(presence)
    val levelNow by rememberUpdatedState(s.level)
    val edgeNow by rememberUpdatedState(edgeOn)
    LaunchedEffect(s.active) {
        if (!s.active) { lights.fill(0f); frame++; return@LaunchedEffect }
        var last = 0L
        while (true) withFrameNanos { now ->
            val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
            val k = 1f - exp(-dt / 0.2f)   // ~700 ms to settle
            val p = presenceNow
            val targets = if (!edgeNow) floatArrayOf(0f, 0f, 0f) else floatArrayOf(
                if (p == Presence.LISTENING || p == Presence.ACTIVATION) 1f else 0f,
                if (p == Presence.PROCESSING) 1f else 0f,
                if (p == Presence.RESPONDING) 1f else 0f)
            for (i in 0..2) lights[i] += (targets[i] - lights[i]) * k
            level += (levelNow - level) * (1f - exp(-dt * if (levelNow > level) 14f else 4f))
            clock += dt
            frame++
        }
    }

    val path = remember { Path() }
    val measure = remember { PathMeasure() }
    val seg = remember { Path() }
    val key = remember { floatArrayOf(0f, 0f) }

    Canvas(Modifier.fillMaxSize()) {
        frame
        val w = size.width; val h = size.height
        if (shade.value > 0.01f) drawRect(Brush.verticalGradient(0.62f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.38f * shade.value)))
        if (key[0] != w || key[1] != h) { key[0] = w; key[1] = h; edge(path, w, h, 44.dp.toPx()); measure.setPath(path, false) }
        val total = measure.length
        val c0 = pal.edge[0]; val c1 = pal.edge[1 % pal.edge.size]; val c2 = pal.edge[2 % pal.edge.size]

        // listening: the lower corners glow with your voice (restrained)
        val li = lights[0]
        if (li > 0.01f) {
            val a = li * (0.12f + 0.4f * level)
            val r = w * (0.42f + 0.18f * level)
            corner(Offset(0f, h), r, c0, a); corner(Offset(w, h), r, c1, a)
        }
        // responding: the lower edge pulses with Nebula's voice
        val re = lights[2]
        if (re > 0.01f) {
            val a = re * (0.1f + 0.34f * level)
            drawRect(Brush.verticalGradient(0.82f to Color.Transparent, 1f to c1.copy(alpha = a)))
            corner(Offset(w / 2f, h + w * 0.1f), w * 0.6f, c0, a * 0.8f)
        }
        // processing: one light travelling round the edge, breathing every two seconds
        val pr = lights[1]
        if (pr > 0.01f && total > 0f) {
            val breath = 0.65f + 0.35f * sin(clock * PI.toFloat())
            val head = if (reduced) total * 0.75f else ((0.62f + clock / 3.2f) % 1f) * total
            val len = total * 0.14f
            for (k in 0 until 8) {
                val f0 = k / 8f; val f1 = (k + 1) / 8f
                var s0 = head - len + len * f0; var s1 = head - len + len * f1 + 1f
                if (s0 < 0f) { s0 += total; s1 += total }
                if (s1 > total) continue
                seg.reset(); measure.getSegment(s0, s1, seg, true)
                val taper = sin(((f0 + f1) / 2f) * PI.toFloat())
                listOf(26.dp to 0.18f, 12.dp to 0.32f, 4.dp to 0.55f).forEach { (wd, al) ->
                    drawPath(seg, if (k < 4) c2 else c0, alpha = al * pr * taper * breath, style = Stroke(wd.toPx(), cap = StrokeCap.Butt))
                }
            }
        }

        // arrival: a soft light hugs the edge, with small lights gliding round it
        val a = rim.value
        if (a > 0.01f && total > 0f) {
            val base = androidx.compose.ui.graphics.lerp(c0, Color.White, 0.35f)
            listOf(34.dp to 0.16f, 18.dp to 0.26f, 8.dp to 0.4f, 3.dp to 0.62f).forEach { (wd, al) ->
                drawPath(path, base, alpha = al * a, style = Stroke(wd.toPx()))
            }
            pal.edge.forEachIndexed { i, c ->
                val start = (0.3f + i * 0.21f) % 1f
                val hd = ((start + travel.value * 0.28f) % 1f) * total
                val ln = total * 0.09f
                for (k in 0 until 6) {
                    val f0 = k / 6f; val f1 = (k + 1) / 6f
                    val s0 = hd - ln + ln * f0; val s1 = hd - ln + ln * f1 + 1f
                    if (s0 < 0f || s1 > total) continue
                    seg.reset(); measure.getSegment(s0, s1, seg, true)
                    val taper = sin(((f0 + f1) / 2f) * PI.toFloat())
                    listOf(30.dp to 0.22f, 14.dp to 0.4f, 5.dp to 0.75f).forEach { (wd, al) ->
                        drawPath(seg, c, alpha = al * a * taper, style = Stroke(wd.toPx(), cap = StrokeCap.Butt))
                    }
                }
            }
        }
    }
    NotchHalo()
}

private fun DrawScope.corner(at: Offset, r: Float, c: Color, a: Float) {
    drawCircle(Brush.radialGradient(0f to c.copy(alpha = a.coerceIn(0f, 1f)), 0.5f to c.copy(alpha = a.coerceIn(0f, 1f) * 0.35f), 1f to Color.Transparent,
        center = at, radius = r), radius = r, center = at)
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
