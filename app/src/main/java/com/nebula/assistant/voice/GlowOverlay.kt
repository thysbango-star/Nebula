package com.nebula.assistant.voice

import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.draw.blur
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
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
const val ISLAND_HEIGHT_DP = 80f

/**
 * The full-screen layer under Nebula's presence (never touchable), driven by the Nebula Liquid Engine:
 *  - the screen settles under a soft wash and its corners fade, so it seems to lift towards you;
 *  - liquid light rises from the bottom of the screen, with soft glows coming in from the side edges, in the
 *    engine's colours and moods (listening blue/cyan, thinking violet, speaking brighter with magenta);
 *  - a fine dot texture shows only inside that light; as the pill arrives, a ripple runs out from it through the dots.
 * Edge light can be switched off in Settings; with "Remove animations" on, only the steady light remains.
 */
@Composable
fun GlowOverlay() {
    val s by VoiceState.session.collectAsState()
    val presence by PresenceState.current.collectAsState()
    val edgeOn by Glass.edgeLight.collectAsState()
    val reduced = rememberReducedMotion()

    val shade = remember { Animatable(0f) }
    val edge = remember { Animatable(0f) }
    val ripple = remember { Animatable(1f) }
    val open = presence != Presence.HIDDEN && presence != Presence.COMPACT
    LaunchedEffect(open) { shade.animateTo(if (open) 1f else 0f, tween(if (open) 300 else 260, easing = androidx.compose.animation.core.CubicBezierEasing(0.22f, 1f, 0.36f, 1f))) }
    LaunchedEffect(open && edgeOn) { edge.animateTo(if (open && edgeOn) 1f else 0f, tween(if (open) 450 else 300)) }
    LaunchedEffect(s.active, s.startedAt) {
        if (s.active && edgeOn && !reduced) { ripple.snapTo(0f); ripple.animateTo(1f, tween(1100, easing = LinearEasing)) }
    }
    val mood = when (presence) {
        Presence.ACTIVATION, Presence.LISTENING -> LiquidEngine.Mood.LISTENING
        Presence.PROCESSING -> LiquidEngine.Mood.THINKING
        Presence.RESPONDING -> if (s.phase == VoiceState.Phase.SPEAKING) LiquidEngine.Mood.SPEAKING else LiquidEngine.Mood.IDLE
        else -> LiquidEngine.Mood.IDLE
    }
    val liquid = rememberLiquid(mood, s.level, fill = 0.34f + 0.1f * s.level)
    val dots = remember { List(5) { ArrayList<Offset>(900) } }

    Box(Modifier.fillMaxSize()) {
        val e = edge.value
        // liquid light rising from the bottom of the screen
        if (e > 0.01f) LiquidSurface(liquid, Modifier.fillMaxWidth().fillMaxHeight(0.34f).align(Alignment.BottomCenter)
            .then(if (android.os.Build.VERSION.SDK_INT >= 31) Modifier.blur(36.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded) else Modifier),
            alpha = 0.42f * e, grain = 0f)
        Canvas(Modifier.fillMaxSize()) {
            liquid.tick
            val w = size.width; val h = size.height
            val sh = shade.value
            if (sh > 0.01f) {
                drawRect(Color(0xFF16161B).copy(alpha = 0.26f * sh))
                // the corners fade away, so the screen seems to lift
                drawRect(Brush.radialGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.42f * sh),
                    center = Offset(w / 2f, h * 0.55f), radius = kotlin.math.hypot(w, h) * 0.62f))
            }
            if (e <= 0.01f) return@Canvas
            val lv = liquid.level
            // side light coming in from the edges, in the engine's colours where it touches
            val cl = LiquidEngine.colorAt(liquid.phase, 0.05f); val cr = LiquidEngine.colorAt(liquid.phase, 0.95f)
            val rl = w * (0.55f + 0.08f * lv)
            val al = (0.30f + 0.18f * lv) * e
            drawRect(Brush.radialGradient(listOf(cl.copy(alpha = al), cl.copy(alpha = al * 0.35f), Color.Transparent), Offset(-w * 0.05f, h * 0.8f), rl))
            drawRect(Brush.radialGradient(listOf(cr.copy(alpha = al), cr.copy(alpha = al * 0.35f), Color.Transparent), Offset(w * 1.05f, h * 0.78f), rl))
            // the dot texture, only inside the light; the arrival ripple runs out from the pill through it
            val step = 8.dp.toPx(); val r = 1.3.dp.toPx()
            val pc = Offset(w / 2f, h - (ISLAND_BOTTOM_DP + ISLAND_HEIGHT_DP / 2f).dp.toPx())
            val ringR = ripple.value * kotlin.math.hypot(w, h) * 0.8f
            val band = 70.dp.toPx(); val ringOn = 1f - ripple.value
            dots.forEach { it.clear() }
            val top = h * 0.45f
            var y = top
            while (y < h) {
                var x = if (((y / step).toInt() and 1) == 1) step / 2f else 0f
                while (x < w) {
                    fun fall(cx: Float, cy: Float, rad: Float): Float {
                        val d = kotlin.math.hypot(x - cx, y - cy) / rad; return if (d >= 1f) 0f else (1f - d) * (1f - d)
                    }
                    var k = maxOf(fall(-w * 0.05f, h * 0.8f, rl), fall(w * 1.05f, h * 0.78f, rl), fall(w / 2f, h * 1.1f, w * 0.75f)) * e
                    if (ringOn > 0f) {
                        val d = (kotlin.math.hypot(x - pc.x, y - pc.y) - ringR) / band
                        k += kotlin.math.exp(-d * d) * ringOn * 0.9f
                    }
                    if (k > 0.08f) dots[(k * 5f).toInt().coerceIn(0, 4)].add(Offset(x, y))
                    x += step
                }
                y += step
            }
            for (b in 0 until 5) if (dots[b].isNotEmpty()) {
                val col = lerp(Color(0xFF8D86E8), Color(0xFFBFD0FF), b / 4f)
                drawPoints(dots[b], PointMode.Points, col, strokeWidth = r * (1.2f + b * 0.2f), cap = StrokeCap.Round, alpha = 0.18f + b * 0.12f)
            }
        }
    }
}
