package com.nebula.assistant.ui.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import com.nebula.assistant.voice.rememberReducedMotion
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * The Rovian Intelligence mark: four arcs on an electric-blue squircle, each sweeping clockwise from a bright white
 * tip that points to the centre, fading into the blue — the same shape turned four times.
 *
 * Its animation is one loop (from the brand film): the arcs draw back into their tips, the squircle closes around them
 * into a single dot, the dot splits into five, the centre one grows back into the squircle and the arcs sweep out again.
 */
object RovianLogo {
    val Blue = Color(0xFF2621F2)
    private const val R = 18.4f       // ring radius (in a 100 box)
    private const val T = 12.4f       // ring thickness
    private const val SWEEP = 300f
    private val centres = listOf(Offset(24.7f, 24.5f), Offset(75.1f, 24.5f), Offset(75.1f, 75f), Offset(24.7f, 75f))
    private val tipAngle = floatArrayOf(0f, 90f, 180f, 270f)
    private fun tip(i: Int) = centres[i] + Offset(R * cos(Math.toRadians(tipAngle[i].toDouble())).toFloat(), R * sin(Math.toRadians(tipAngle[i].toDouble())).toFloat())

    const val LOOP = 4.6f

    /** Draws the mark at animation time [t] seconds into the loop (any t ≥ [LOOP] = the still logo). */
    fun DrawScope.drawRovian(t: Float) {
        val s = size.minDimension / 100f
        fun p(o: Offset) = Offset(o.x * s, o.y * s)
        val c = Offset(50f, 50f)
        val tt = if (t >= LOOP) LOOP else t
        // phase progress helpers
        fun span(a: Float, b: Float) = ((tt - a) / (b - a)).coerceIn(0f, 1f)
        fun ease(x: Float) = x * x * (3f - 2f * x)
        fun springy(x: Float) = if (x <= 0f) 0f else if (x >= 1f) 1f else 1f - exp(-6f * x) * cos(9f * x)

        val retract = ease(span(0f, 0.6f))           // arcs draw back into their tips
        val close = ease(span(0.6f, 1.2f))           // squircle closes, dots gather
        val split = springy(span(1.6f, 2.25f))       // one dot becomes five
        val grow = springy(span(2.2f, 2.85f))        // centre grows into the squircle
        val sweep = ease(span(2.8f, 3.6f))           // arcs sweep out again

        // the squircle: full → closes to nothing → regrows from the centre dot
        val sq = if (tt < 2.2f) 1f - close else grow
        val dotR = 8f
        val side = if (tt < 2.2f) 100f * sq else (dotR * 2f) + (100f - dotR * 2f) * sq
        if (side > 0.5f) {
            val rad = if (tt < 2.2f) 27f * sq + (side / 2f) * (1f - sq) else lerpF(side / 2f, 27f, sq.coerceIn(0f, 1f))
            drawRoundRect(RovianLogo.Blue, p(c - Offset(side / 2f, side / 2f)), Size(side * s, side * s), CornerRadius(rad.coerceAtMost(side / 2f) * s))
        }
        // between the close and the regrow: the single dot, then five
        if (tt in 1.15f..2.3f) {
            val pulse = 1f + 0.08f * sin((tt - 1.2f) * 9f) * (1f - split)
            drawCircle(RovianLogo.Blue, dotR * pulse * s, p(c))
        }

        for (i in 0..3) {
            val tp = tip(i)
            // where the dot is: at its tip, pulled to the centre while closing, thrown back out by the split
            val pos = when {
                tt < 1.2f -> lerpO(tp, c, close)
                tt < 1.6f -> c
                else -> lerpO(c, tp, split)
            }
            val onBlue = if (tt < 1.2f) 1f - close else if (tt < 2.2f) 0f else (grow * 1.4f).coerceIn(0f, 1f)
            val colour = lerp(RovianLogo.Blue, Color.White, onBlue)
            val r = T / 2f * (if (tt in 1.2f..1.6f) 0f else 1f)
            val arc = if (tt < 0.6f) SWEEP * (1f - retract) else if (tt >= 2.8f) SWEEP * sweep else 0f
            if (arc > 1f && tt !in 0.6f..2.8f) {
                val ctr = p(centres[i]); val rr = R * s
                val a0 = tipAngle[i]
                val brush = object : ShaderBrush() {
                    override fun createShader(size: Size): Shader = android.graphics.SweepGradient(ctr.x, ctr.y,
                        intArrayOf(Color.White.toArgb(), Color.White.copy(alpha = 0.55f).toArgb(), Color.White.copy(alpha = 0.10f).toArgb(), Color.White.copy(alpha = 0.10f).toArgb()),
                        floatArrayOf(0f, 0.35f, SWEEP / 360f, 1f)).apply { setLocalMatrix(android.graphics.Matrix().apply { setRotate(a0, ctr.x, ctr.y) }) }
                }
                drawArc(brush, a0, arc, false, Offset(ctr.x - rr, ctr.y - rr), Size(rr * 2, rr * 2), style = Stroke(T * s, cap = StrokeCap.Butt))
            }
            if (r > 0f) drawCircle(colour, r * s, p(pos))
        }
    }

    private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun lerpO(a: Offset, b: Offset, t: Float) = Offset(lerpF(a.x, b.x, t), lerpF(a.y, b.y, t))
}

/**
 * The mark, animated. Plays the loop once when it appears (and again on tap); [loop] keeps it going.
 * With "Remove animations" on it simply shows the logo.
 */
@Composable
fun RovianMark(size: Dp, modifier: Modifier = Modifier, loop: Boolean = false) {
    val reduced = rememberReducedMotion()
    val t = remember { Animatable(if (reduced) RovianLogo.LOOP else 0f) }
    var plays by remember { mutableIntStateOf(0) }
    LaunchedEffect(plays, reduced) {
        if (reduced) { t.snapTo(RovianLogo.LOOP); return@LaunchedEffect }
        do {
            t.snapTo(0f)
            t.animateTo(RovianLogo.LOOP, tween((RovianLogo.LOOP * 1000).toInt(), easing = LinearEasing))
            if (loop) kotlinx.coroutines.delay(1200)
        } while (loop)
    }
    Canvas(modifier.size(size).clickable(remember { MutableInteractionSource() }, null) { plays++ }) {
        with(RovianLogo) { drawRovian(t.value) }
    }
}
