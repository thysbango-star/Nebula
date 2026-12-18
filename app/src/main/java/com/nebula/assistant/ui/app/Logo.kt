package com.nebula.assistant.ui.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nebula.assistant.voice.rememberReducedMotion
import kotlinx.coroutines.launch

/** The Nebula 2027 mark (the node "N" and its two moons), traced from the brand artwork, in a 100 x 100 box. */
object NebulaLogo {
    private val parts = listOf(
        "M39.80,89.82a10.15,10.15 0,1 1,20.30,0a10.15,10.15 0,1 1,-20.30,0Z",
        "M10.06,31.11L9.58,32.07L9.17,33.24L8.83,34.96L8.83,37.09L8.89,37.16L9.03,38.26L9.37,39.29L9.37,39.49L9.79,40.45L9.99,40.73L9.99,40.87L11.16,42.58L12.40,43.82L13.22,44.44L14.80,45.40L15.97,46.63L16.66,47.87L17.07,49.24L17.07,50.07L17.14,50.14L17.14,57.83L17.07,57.90L17.00,59.00L16.66,59.89L16.66,60.10L15.83,61.47L15.21,62.16L14.18,62.98L13.08,63.60L12.12,64.35L10.61,66.07L10.06,66.96L9.44,68.27L9.03,69.64L8.89,70.74L8.83,70.81L8.83,72.94L8.89,73.01L8.96,73.76L9.37,75.34L9.79,76.30L9.99,76.58L9.99,76.72L11.16,78.43L12.74,79.95L13.91,80.70L14.87,81.18L16.45,81.73L16.79,81.73L17.48,81.94L18.37,81.94L18.44,82.01L20.30,81.94L20.98,81.73L21.33,81.73L22.63,81.32L24.48,80.36L25.72,79.40L26.27,78.85L27.44,77.34L27.85,76.65L27.85,76.51L28.06,76.24L28.40,75.41L28.81,73.97L28.95,72.53L29.02,72.46L29.02,71.43L28.95,71.36L28.81,69.85L28.26,68.06L27.58,66.69L26.48,65.18L24.90,63.74L23.04,62.57L21.94,61.47L21.12,60.03L20.84,59.20L20.78,58.45L20.71,58.38L20.71,49.59L20.98,48.28L21.81,46.70L23.04,45.40L23.80,44.85L24.55,44.44L25.72,44.02L26.06,44.02L26.48,43.89L27.99,43.89L28.40,44.02L28.74,44.02L29.84,44.44L37.12,48.63L38.22,49.59L38.63,50.07L39.18,50.96L39.66,52.20L39.80,52.88L39.80,53.43L39.87,53.50L39.87,55.01L40.01,55.49L40.01,55.98L40.21,56.52L40.21,56.80L40.42,57.21L40.42,57.42L41.04,58.79L42.20,60.51L43.78,62.02L44.95,62.77L46.26,63.39L47.29,63.74L48.73,64.01L50.52,64.08L50.58,64.01L51.75,63.94L52.37,63.74L52.64,63.74L53.47,63.39L53.67,63.39L54.70,62.91L55.87,62.23L56.08,62.23L56.49,62.02L57.38,61.81L59.10,61.81L60.61,62.23L61.30,62.57L62.60,63.39L62.74,63.39L63.56,63.94L64.05,64.15L68.17,66.55L68.99,67.24L69.54,67.86L70.02,68.54L70.43,69.37L70.84,70.81L70.84,72.05L70.91,72.12L70.91,73.01L71.05,73.49L71.05,73.90L71.46,75.34L72.08,76.72L73.18,78.37L74.42,79.60L75.72,80.56L77.44,81.39L77.64,81.39L78.54,81.73L79.64,81.94L81.63,82.01L81.70,81.94L82.45,81.94L83.48,81.73L85.06,81.18L86.57,80.36L87.33,79.81L88.91,78.23L89.87,76.79L90.69,74.79L90.90,74.04L90.90,73.63L91.11,72.60L91.04,70.60L90.97,70.54L90.90,69.78L90.69,68.96L90.49,68.54L90.49,68.34L89.73,66.76L88.70,65.32L87.53,64.15L86.71,63.53L85.06,62.50L84.17,61.61L83.28,60.16L82.93,59.13L82.86,58.31L82.80,58.24L82.80,49.66L82.86,49.59L82.86,49.11L83.21,47.94L84.03,46.50L84.72,45.74L85.41,45.19L86.37,44.64L87.33,43.96L88.50,42.86L89.11,42.10L89.66,41.28L90.35,39.90L90.56,39.15L90.69,38.94L91.04,37.29L91.04,36.68L91.11,36.61L91.04,34.75L90.97,34.68L90.90,33.93L90.69,33.38L90.69,33.10L90.56,32.90L90.49,32.49L89.53,30.56L88.70,29.46L87.60,28.37L86.16,27.34L85.27,26.85L84.24,26.44L82.93,26.10L82.04,26.03L81.97,25.96L79.36,26.03L77.71,26.44L75.93,27.27L75.17,27.75L74.14,28.57L73.52,29.19L72.42,30.63L71.46,32.62L71.05,34.07L71.05,34.55L70.91,35.10L70.91,37.09L71.26,38.87L71.81,40.32L72.42,41.35L72.42,41.48L73.25,42.58L74.48,43.82L75.52,44.57L76.68,45.26L77.92,46.50L78.47,47.32L78.81,48.08L79.09,48.97L79.16,50.00L79.22,50.07L79.22,57.83L79.16,57.90L79.09,59.00L78.74,60.03L78.33,60.85L77.85,61.54L76.55,62.77L75.65,63.32L74.90,63.67L74.00,63.94L73.59,63.94L73.04,64.08L72.29,64.08L72.22,64.01L71.33,63.94L69.81,63.39L67.89,62.23L65.62,60.99L64.80,60.44L64.66,60.44L63.84,59.89L63.02,59.48L62.26,58.93L61.50,58.17L60.89,57.28L60.27,55.84L60.06,54.95L60.06,53.30L59.99,53.23L59.86,51.85L59.65,51.30L59.65,51.03L58.83,49.11L58.28,48.21L57.52,47.25L56.63,46.36L54.98,45.19L53.33,44.44L51.82,44.02L51.34,44.02L50.79,43.89L49.00,43.89L48.94,43.96L47.70,44.09L47.42,44.23L47.15,44.23L46.74,44.44L46.53,44.44L45.16,45.05L44.27,45.60L43.10,46.02L42.75,46.02L42.34,46.15L40.97,46.15L39.94,45.95L38.63,45.40L31.56,41.28L30.39,40.18L29.98,39.63L29.57,38.87L29.57,38.74L29.43,38.60L29.02,37.09L29.02,35.44L28.95,35.37L28.81,33.93L28.40,32.55L27.78,31.18L27.23,30.29L26.48,29.33L25.10,28.02L23.94,27.27L22.15,26.44L20.36,26.03L18.03,25.96L17.96,26.03L17.48,26.03L16.38,26.24L15.90,26.44L15.49,26.51L14.11,27.13L13.50,27.47L12.47,28.23L11.09,29.60Z",
        "M31.78,18.13a18.17,18.17 0,1 1,36.33,0a18.17,18.17 0,1 1,-36.33,0Z"
    )
    val paths: List<Path> by lazy { parts.map { PathParser().parsePathString(it).toPath() } }
    val Coral = Color(0xFFFB7775)
    val Amber = Color(0xFFFEC25A)
    val Cream = Color(0xFFFDE4A3)
    val Violet = Color(0xFFC98BEC)
    val brand: Brush get() = Brush.linearGradient(listOf(Coral, Amber, Violet), Offset(0f, 0f), Offset(100f, 100f))
}

/** The mark, filled. [gradient] paints it in the brand colours; otherwise it's [tint] (white by default). */
@Composable
fun NebulaLogoMark(size: Dp, modifier: Modifier = Modifier, tint: Color = Color.White, gradient: Boolean = false) {
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension / 100f
        scale(s, s, pivot = Offset.Zero) {
            NebulaLogo.paths.forEach { if (gradient) drawPath(it, NebulaLogo.brand) else drawPath(it, tint) }
        }
    }
}

/**
 * The boot animation, modelled on the reference (studied frame by frame):
 *  1. Light finds the edges (0–1.7 s): on black, short glints of light catch the mark's edges and slide along them,
 *     more edges catching as it goes, with a second, offset outline turning behind — the mark as a 3D form in the
 *     dark — until the whole outline is lit.
 *  2. A breath of dark (1.7–1.95 s): the outline fades almost away.
 *  3. The ribbon (1.95–3.0 s): the solid mark sweeps in from the top-left round to the bottom-right in the brand
 *     colours, its leading edge falling off into shadow, the not-yet-filled parts showing as a dim outline.
 *  4. It holds, then fades into the app (~3.5 s). Tap to skip. "Remove animations": a simple fade.
 */
@Composable
fun LogoBoot(onDone: () -> Unit) {
    val reduced = rememberReducedMotion()
    val clock = remember { Animatable(0f) }
    val total = 3500f
    var done by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val finish = { if (!done) { done = true; onDone() } }
    LaunchedEffect(Unit) {
        if (reduced) { clock.snapTo(2600f); kotlinx.coroutines.delay(600); finish(); return@LaunchedEffect }
        clock.animateTo(total, tween(total.toInt(), easing = androidx.compose.animation.core.LinearEasing))
        finish()
    }
    val measure = remember { PathMeasure() }
    val seg = remember { Path() }
    val lens = remember { NebulaLogo.paths.map { p -> PathMeasure().also { it.setPath(p, true) }.length } }
    Box(Modifier.fillMaxSize().background(Color.Black).pressable(finish), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(156.dp)) {
            val t = clock.value
            val s = size.minDimension / 100f
            fun ease(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).let { it * it * it }
            val a1 = ease(t / 1700f)                                   // edges found
            val dark = when { t < 1700f -> 1f; t < 1950f -> 1f - (t - 1700f) / 250f * 0.8f; else -> 0.2f }
            val sweep = ease((t - 1950f) / 1050f)                      // ribbon progress
            val out = if (t < 3150f) 1f else (1f - (t - 3150f) / 350f).coerceIn(0f, 1f)
            val glintCol = listOf(NebulaLogo.Coral, NebulaLogo.Amber, NebulaLogo.Violet)

            scale(s, s, pivot = Offset.Zero) {
                // ---- 1. glints along the edges, and the turning echo behind
                val edgeA = (if (t < 1950f) dark else (0.25f * (1f - sweep))) * out
                if (edgeA > 0.01f) {
                    val turn = t / 1000f * 1.9f
                    val echo = Offset(kotlin.math.cos(turn) * 3.2f, kotlin.math.sin(turn) * 2.2f)
                    NebulaLogo.paths.forEachIndexed { pi, p ->
                        measure.setPath(p, true)
                        val len = lens[pi]
                        val glints = 4
                        for (g in 0 until glints) {
                            // each glint starts at its own moment and place, slides along, and grows towards the full edge
                            val start = (g * 0.17f + pi * 0.11f) % 0.6f
                            val life = ((a1 - start) / (1f - start)).coerceIn(0f, 1f)
                            if (life <= 0f) continue
                            val from = len * ((g / glints.toFloat() + pi * 0.23f + t / 9000f) % 1f)
                            val l = len * (0.06f + 0.94f * life) / glints * 1.15f
                            val col = glintCol[(g + pi) % 3]
                            for ((dx, dy, k) in listOf(Triple(echo.x, echo.y, 0.45f), Triple(0f, 0f, 1f))) {
                                translate(dx, dy) {
                                    var a = from; var b = from + l
                                    val pieces = if (b > len) listOf(a to len, 0f to (b - len)) else listOf(a to b)
                                    pieces.forEach { (x0, x1) ->
                                        seg.reset(); measure.getSegment(x0, x1, seg, true)
                                        drawPath(seg, col, alpha = 0.18f * edgeA * k, style = Stroke(5f, cap = StrokeCap.Round))
                                        drawPath(seg, col, alpha = 0.5f * edgeA * k, style = Stroke(1.8f, cap = StrokeCap.Round))
                                        drawPath(seg, NebulaLogo.Cream, alpha = 0.85f * edgeA * k * life, style = Stroke(0.6f, cap = StrokeCap.Round))
                                    }
                                }
                            }
                        }
                    }
                }
                // ---- 3. the ribbon: the solid mark revealed from top-left to bottom-right with a soft, shadowed front
                if (sweep > 0f) {
                    val front = -40f + sweep * 230f          // along the diagonal, in the 100-unit box
                    val reveal = Brush.linearGradient(0f to Color.White, ((front - 26f) / 190f).coerceIn(0f, 1f) to Color.White,
                        (front / 190f).coerceIn(0f, 1f) to Color.Transparent, 1f to Color.Transparent, start = Offset(-45f, -45f), end = Offset(145f, 145f))
                    // an offscreen layer just for the mark, so the reveal mask only cuts the mark
                    drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(-50f, -50f, 150f, 150f), androidx.compose.ui.graphics.Paint())
                    NebulaLogo.paths.forEach { drawPath(it, NebulaLogo.brand, alpha = out) }
                    drawRect(reveal, topLeft = Offset(-50f, -50f), size = androidx.compose.ui.geometry.Size(200f, 200f), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                    drawContext.canvas.restore()
                }
            }
        }
    }
}
