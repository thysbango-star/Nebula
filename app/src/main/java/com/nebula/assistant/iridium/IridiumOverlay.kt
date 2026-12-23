package com.nebula.assistant.iridium

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nebula.assistant.ui.app.NebulaLogoMark
import com.nebula.assistant.voice.LiquidEngine
import kotlin.math.roundToInt
import kotlin.math.sin

/** Iridium blue — the label chip and highlights (the "Skydive" chip, in Nebula's electric blue). */
private val IriBlue = Color(0xFF2F6BFF)
private val IriInk = Color(0xFF0B0C10)

/**
 * The Iridium layer: full-screen, never touchable. Draws the command pill, the gliding cursor with its label,
 * the target highlight while typing, and a ripple each time Nebula taps.
 */
@Composable
fun IridiumOverlay() {
    val s by Iridium.state.collectAsState()
    val density = LocalDensity.current
    val conf = LocalConfiguration.current
    val screenW = with(density) { conf.screenWidthDp.dp.toPx() }

    val shown by animateFloatAsState(if (s.active) 1f else 0f, tween(if (s.active) 260 else 420), label = "iri")
    // The cursor flies out of the pill the first time, then glides from target to target.
    val pillAnchor = Offset(screenW / 2f, with(density) { 78.dp.toPx() })
    val pos = remember { Animatable(pillAnchor, Offset.VectorConverter) }
    val arrive = remember { Animatable(0f) }
    var lastSeq by remember { mutableStateOf(-1) }
    LaunchedEffect(s.aim?.seq) {
        val a = s.aim ?: return@LaunchedEffect
        if (lastSeq == -1) pos.snapTo(pillAnchor)
        lastSeq = a.seq
        arrive.snapTo(0f)
        // The highlight lands with the cursor (both done inside Iridium.GLIDE_MS), not after it settles.
        launch { arrive.animateTo(1f, tween(280, delayMillis = 200, easing = FastOutSlowInEasing)) }
        pos.animateTo(Offset(a.x, a.y), spring(dampingRatio = 0.84f, stiffness = 320f))
    }
    LaunchedEffect(s.active) { if (!s.active) lastSeq = -1 }

    // Tap ripple.
    val ripple = remember { Animatable(1f) }
    LaunchedEffect(s.taps) { if (s.taps > 0) { ripple.snapTo(0f); ripple.animateTo(1f, tween(620, easing = FastOutSlowInEasing)) } }

    // Shared clock for the pill's liquid edge.
    var t by remember { mutableStateOf(0f) }
    LaunchedEffect(s.active) { if (s.active) { val start = withFrameNanos { it }; while (true) withFrameNanos { t = (it - start) / 1e9f } } }

    if (shown <= 0.001f) return
    Box(Modifier.fillMaxSize().alpha(shown)) {
        // Target highlight: a soft blue selection around the field Nebula is typing in.
        val aim = s.aim
        Canvas(Modifier.fillMaxSize()) {
            if (aim?.box != null && aim.kind == Iridium.Kind.TYPE) {
                val b = aim.box; val pad = 6.dp.toPx(); val a = arrive.value
                val tl = Offset(b.left - pad, b.top - pad); val sz = Size(b.width() + pad * 2, b.height() + pad * 2)
                drawRoundRect(IriBlue.copy(alpha = 0.14f * a), tl, sz, CornerRadius(10.dp.toPx()))
                drawRoundRect(IriBlue.copy(alpha = 0.85f * a), tl, sz, CornerRadius(10.dp.toPx()), style = Stroke(2.dp.toPx()))
            }
            if (aim?.box != null && aim.kind == Iridium.Kind.TAP) {
                val b = aim.box; val pad = 4.dp.toPx(); val a = arrive.value * (1f - ripple.value * 0.6f)
                drawRoundRect(Color.White.copy(alpha = 0.10f * a), Offset(b.left - pad, b.top - pad),
                    Size(b.width() + pad * 2, b.height() + pad * 2), CornerRadius(12.dp.toPx()))
            }
            // Ripple at the tip.
            if (ripple.value < 1f) {
                val r = 10.dp.toPx() + 34.dp.toPx() * ripple.value
                drawCircle(IriBlue.copy(alpha = 0.55f * (1f - ripple.value)), r, pos.value, style = Stroke(3.dp.toPx() * (1f - ripple.value) + 0.5f))
                drawCircle(IriBlue.copy(alpha = 0.18f * (1f - ripple.value)), r * 0.7f, pos.value)
            }
            // Scroll hint: a short trail under the cursor in the scroll direction.
            if (aim?.kind == Iridium.Kind.SCROLL) {
                val a = arrive.value
                for (i in 1..3) drawCircle(Color.White.copy(alpha = 0.35f * a / i), (5 - i).dp.toPx(), pos.value + Offset(0f, 14.dp.toPx() * i))
            }
        }

        // Cursor + label (only once Nebula has somewhere to point).
        if (aim != null) {
            val press = if (ripple.value < 1f) 1f - 0.12f * sin(ripple.value * Math.PI.toFloat()) else 1f
            Box(Modifier.offset { IntOffset(pos.value.x.roundToInt(), pos.value.y.roundToInt()) }) {
                Canvas(Modifier.size(28.dp).graphicsLayer { scaleX = press; scaleY = press; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f) }) {
                    val u = size.width / 24f
                    val arrow = Path().apply {
                        moveTo(1f * u, 1f * u); lineTo(1f * u, 19f * u); lineTo(6f * u, 14.5f * u)
                        lineTo(9.6f * u, 22f * u); lineTo(12.6f * u, 20.6f * u); lineTo(9.1f * u, 13.4f * u)
                        lineTo(15.6f * u, 13.4f * u); close()
                    }
                    translate(1.2f * u, 1.6f * u) { drawPath(arrow, Color.Black.copy(alpha = 0.28f)) }
                    drawPath(arrow, IriInk)
                    drawPath(arrow, Color.White, style = Stroke(1.6f * u, join = StrokeJoin.Round))
                }
                Text("Iridium", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    modifier = Modifier.offset(16.dp, 22.dp).clip(RoundedCornerShape(50)).background(IriBlue)
                        .padding(horizontal = 8.dp, vertical = 3.dp))
            }
        }

        // Command pill at the top: what you asked, then what Nebula is doing.
        CommandPill(s, t, Modifier.align(Alignment.TopCenter).padding(top = 40.dp))
    }
}

@Composable
private fun CommandPill(s: Iridium.State, t: Float, modifier: Modifier) {
    val conf = LocalConfiguration.current
    Column(modifier.widthIn(max = minOf(560, conf.screenWidthDp - 32).dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xF0101116))
            .border(1.dp, Color(0xFF2A2B36), RoundedCornerShape(50))) {
            // Thin living edge underneath, from the Liquid Engine palette.
            Canvas(Modifier.matchParentSize()) {
                val h = 2.dp.toPx(); val n = 24
                for (i in 0 until n) {
                    val x0 = size.width * i / n
                    drawRect(LiquidEngine.colorAt(t * 0.25f, i / n.toFloat()).copy(alpha = 0.75f), Offset(x0, size.height - h), Size(size.width / n + 1f, h))
                }
            }
            Row(Modifier.padding(start = 12.dp, end = 14.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NebulaLogoMark(18.dp)
                AnimatedContent(s.command.ifBlank { "Working on your screen" }, label = "cmd",
                    transitionSpec = { (fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 3 }) togetherWith fadeOut(tween(160)) }) { c ->
                    Text(c, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = (minOf(560, conf.screenWidthDp - 32) - 90).dp))
                }
                Dots(t)
            }
        }
        Spacer(Modifier.height(6.dp))
        AnimatedContent(s.step, label = "step",
            transitionSpec = { (fadeIn(tween(200)) + slideInVertically(tween(220)) { -it / 2 }) togetherWith (fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 2 }) }) { st ->
            if (st.isNotBlank()) Text(st, color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xCC101116)).padding(horizontal = 10.dp, vertical = 4.dp))
        }
    }
}

/** Three soft dots that breathe while Nebula works. */
@Composable
private fun Dots(t: Float) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until 3) {
            val a = 0.35f + 0.65f * ((sin(t * 5f - i * 0.9f) + 1f) / 2f)
            Box(Modifier.size(5.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = a)))
        }
    }
}
