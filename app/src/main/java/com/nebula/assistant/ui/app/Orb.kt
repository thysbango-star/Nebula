package com.nebula.assistant.ui.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import com.nebula.assistant.rovian.CoinState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The Nebula orb: a dark glass sphere holding a burst of light. It shows what COIN is doing —
 * slow drift at rest, a quicker spin while thinking, a pulse with the voice while speaking, rings while listening.
 */
@Composable
fun NebulaOrb(size: Dp, modifier: Modifier = Modifier, state: CoinState = CoinState.IDLE, level: Float = 0f) {
    val t = rememberInfiniteTransition(label = "orb")
    val busy = state == CoinState.THINKING || state == CoinState.TOOL_EXECUTION
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(if (busy) 2600 else 16000, easing = LinearEasing)), label = "spin")
    val breathe by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2400), RepeatMode.Reverse), label = "breathe")
    val ring by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "ring")
    val lv by animateFloatAsState(level.coerceIn(0f, 1f), spring(dampingRatio = 0.7f, stiffness = 500f), label = "lv")
    val listening = state == CoinState.LISTENING
    val speaking = state == CoinState.RESPONDING
    // Ray lengths are fixed per orb so the burst has character, not noise.
    val rays = remember { List(34) { i -> 0.42f + ((i * 37) % 23) / 23f * 0.5f } }

    Canvas(modifier.size(size)) {
        val c = Offset(this.size.width / 2, this.size.height / 2)
        val r = this.size.minDimension / 2 * 0.86f
        if (listening) for (k in 0..1) {
            val p = (ring + k * 0.5f) % 1f
            drawCircle(Color.White.copy(alpha = (1 - p) * 0.22f), r * (1f + p * 0.32f), c, style = Stroke(r * 0.02f))
        }
        val swell = 1f + (if (speaking) lv * 0.08f else breathe * 0.015f)
        val rr = r * swell
        // the sphere
        drawCircle(Brush.radialGradient(listOf(Color(0xFF34343A), Color(0xFF121214), Color(0xFF050506)), c, rr), rr, c)
        // light burst
        rotate(spin, c) {
            val energy = 0.75f + breathe * 0.15f + (if (speaking) lv * 0.5f else 0f) + (if (busy) 0.2f else 0f)
            rays.forEachIndexed { i, len ->
                val a = (i / rays.size.toFloat()) * 2 * PI.toFloat()
                val l = rr * len * energy.coerceAtMost(1.25f) * 0.78f
                val end = Offset(c.x + cos(a) * l, c.y + sin(a) * l)
                drawLine(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.95f), Color(0xFFD9D2FF).copy(alpha = 0f)), c, end),
                    c, end, strokeWidth = rr * (if (i % 3 == 0) 0.05f else 0.028f), cap = StrokeCap.Round)
            }
        }
        drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0.6f), Color.Transparent), c, rr * 0.34f), rr * 0.34f, c)
        // glass rim + top highlight
        drawCircle(Brush.sweepGradient(listOf(Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.25f), Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.35f)), c),
            rr, c, style = Stroke(rr * 0.035f))
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.18f), Color.Transparent), Offset(c.x - rr * 0.3f, c.y - rr * 0.45f), rr * 0.5f),
            rr * 0.5f, Offset(c.x - rr * 0.3f, c.y - rr * 0.45f))
    }
}

/** The grey light behind every 3.6 screen: matte graphite with a soft glow from the top (dark) or a pale mist (light). */
@Composable
fun Backdrop(modifier: Modifier = Modifier, glowY: Float = 0.18f, content: @Composable BoxScope.() -> Unit = {}) {
    val p = Pal
    Box(modifier.background(p.bg)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            if (p.dark) {
                drawRect(Brush.verticalGradient(listOf(Color(0xFF1C1C20), Color(0xFF0B0B0D), Color(0xFF070708))))
                drawCircle(Brush.radialGradient(listOf(Color(0xFF5A5A62).copy(alpha = 0.55f), Color.Transparent), Offset(w / 2, h * glowY), w * 0.9f),
                    w * 0.9f, Offset(w / 2, h * glowY))
                drawCircle(Brush.radialGradient(listOf(Color(0xFF8E7BFF).copy(alpha = 0.08f), Color.Transparent), Offset(w * 0.85f, h * 0.95f), w * 0.8f),
                    w * 0.8f, Offset(w * 0.85f, h * 0.95f))
            } else {
                drawRect(Brush.verticalGradient(listOf(Color(0xFFF7F7F8), Color(0xFFE6E6EA), Color(0xFFDCDCE1))))
                drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), Offset(w / 2, h * glowY), w * 0.85f), w * 0.85f, Offset(w / 2, h * glowY))
            }
        }
        content()
    }
}
