package com.nebula.assistant.edge

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nebula.assistant.data.NebulaTask
import com.nebula.assistant.notch.Body
import com.nebula.assistant.voice.VoiceState
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class Orb27 { CLOSED, LISTEN, THINK, ANSWER }

/**
 * Nebula's voice, the iOS 27 way. The live screen stays where it is. A dark Liquid Glass orb drops out of the
 * camera cut-out like a bead of liquid (a neck of glass pulls away from the cut-out, the orb stretches as it falls
 * and squashes as it lands), pulses with your voice while a multicolour waveform follows you in real time, shrinks
 * into a turning ring while Nebula thinks (with the task's real progress round it when one is running), then opens
 * into a dark, frosted card for the answer. Tap outside, or flick the card up, to send it back into the cut-out.
 *
 * Replaces the screen-edge glow for voice. Circle to find still uses the edge ([NebulaEdge]).
 */
@Composable
fun NebulaVoice27(
    voice: VoiceState.Session,
    soft: ImageBitmap?,
    cutoutBottomPx: Float,
    events: EdgeEvents,
    onHidden: () -> Unit,
    task: NebulaTask? = null,
) {
    val dens = LocalDensity.current
    fun dp(v: Float) = v * dens.density
    val want = voice.active && !voice.gaming
    val phase = voice.phase
    val target = when {
        !want -> Orb27.CLOSED
        phase == VoiceState.Phase.THINKING -> Orb27.THINK
        phase == VoiceState.Phase.SPEAKING || phase == VoiceState.Phase.DONE -> Orb27.ANSWER
        else -> Orb27.LISTEN
    }
    val colours = listOf(EdgeEmber, Color(0xFFFF5FA8), EdgeViolet, Color(0xFF3FD0FF))

    // ---- clock and a smoothed voice level
    var t by remember { mutableFloatStateOf(0f) }
    val level = remember { floatArrayOf(0f) }
    val latest by rememberUpdatedState(voice)
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            t = (now - start) / 1e9f
            val goal = if (latest.phase == VoiceState.Phase.LISTENING) latest.level else 0f
            level[0] += (goal - level[0]) * 0.2f
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val W = constraints.maxWidth.toFloat()
        val H = constraints.maxHeight.toFloat()
        val islandW = dp(96f)
        val islandH = dp(30f)
        val islandY = (cutoutBottomPx - islandH - dp(2f)).coerceAtLeast(dp(4f))
        val cardW = W - dp(24f)

        // ---- answer text, measured so the card opens to exactly its size
        val measurer = rememberTextMeasurer(cacheSize = 8)
        val replyStyle = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 24.sp, color = Color.White)
        val askedStyle = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp, color = EdgeDim)
        val reply = remember(voice.reply) { bold(voice.reply) }
        val textW = (cardW - dp(40f)).roundToInt().coerceAtLeast(1)
        val replyH = if (reply.isEmpty()) 0f else measurer.measure(reply, replyStyle, constraints = Constraints(maxWidth = textW)).size.height.toFloat()
        val askedH = if (voice.transcript.isEmpty()) 0f else measurer.measure(voice.transcript, askedStyle, maxLines = 2, constraints = Constraints(maxWidth = textW)).size.height.toFloat()
        val chipsH = if (voice.sources.isNotEmpty() || phase == VoiceState.Phase.DONE || voice.taskId != null) dp(44f) else 0f
        val answerH = (dp(40f) + askedH + dp(10f) + replyH + chipsH).coerceIn(dp(120f), H * 0.62f)

        // ---- geometry, all springs (interruptible, keep their speed)
        val w = remember { Animatable(islandW) }
        val h = remember { Animatable(islandH) }
        val y = remember { Animatable(islandY) }
        val shown = remember { Animatable(0f) }
        val dim = remember { Animatable(0f) }
        val drag = remember { Animatable(0f) }
        var closing by remember { mutableStateOf(false) }
        LaunchedEffect(target, answerH, W) {
            val (tw, th, ty) = when (target) {
                Orb27.CLOSED -> Triple(islandW, islandH, islandY)
                Orb27.LISTEN -> Triple(min(dp(260f), W - dp(48f)), dp(72f), cutoutBottomPx + dp(14f))
                Orb27.THINK -> Triple(dp(64f), dp(64f), cutoutBottomPx + dp(18f))
                Orb27.ANSWER -> Triple(cardW, answerH, cutoutBottomPx + dp(12f))
            }
            if (target == Orb27.CLOSED) {
                closing = true
                launch { dim.animateTo(0f, tween(220)) }
                launch { w.animateTo(tw, spring(dampingRatio = 0.9f, stiffness = 520f)) }
                launch { h.animateTo(th, spring(dampingRatio = 0.9f, stiffness = 520f)) }
                launch { drag.animateTo(0f, spring(dampingRatio = 1f, stiffness = 520f)) }
                y.animateTo(ty, spring(dampingRatio = 0.9f, stiffness = 520f))
                shown.animateTo(0f, tween(140))
                closing = false
                onHidden()
            } else {
                closing = false
                if (shown.value < 0.01f) { w.snapTo(islandW); h.snapTo(islandH); y.snapTo(islandY); drag.snapTo(0f) }
                launch { shown.animateTo(1f, tween(140)) }
                launch { dim.animateTo(if (target == Orb27.ANSWER) 0.28f else 0.08f, tween(320)) }
                // Size on a lively spring; the fall a touch looser, so the bead overshoots its place and settles.
                launch { w.animateTo(tw, spring(dampingRatio = 0.8f, stiffness = 420f)) }
                launch { h.animateTo(th, spring(dampingRatio = 0.8f, stiffness = 420f)) }
                y.animateTo(ty, spring(dampingRatio = 0.7f, stiffness = 300f))
            }
        }

        val a = shown.value
        if (a <= 0.005f && target == Orb27.CLOSED) return@BoxWithConstraints
        val cx = W / 2f
        val top = y.value + drag.value
        val stretch = (y.velocity / 2600f).coerceIn(-0.14f, 0.14f)
        val talk = level[0]
        val pulse = 1f + (if (target == Orb27.LISTEN) 0.035f * talk else 0f) + 0.006f * sin(t * 1.7f)
        val ow = w.value * (1f - abs(stretch) * 0.6f) * pulse
        val oh = h.value * (1f + abs(stretch)) * pulse
        val rect = Rect(cx - ow / 2f, top, cx + ow / 2f, top + oh)
        val corner = min(min(ow, oh) / 2f, dp(34f))
        val scope = rememberCoroutineScope()
        val tracker = remember { VelocityTracker() }

        // ---- the screen dims a little behind the answer; tap outside closes, flick the card up to close
        Box(Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = dim.value * a))
            .pointerInput(target) {
                detectTapGestures { p ->
                    if (rect.contains(p)) { if (target == Orb27.LISTEN) events.finishTalking() } else events.close()
                }
            }
            .pointerInput(target) {
                detectVerticalDragGestures(
                    onDragStart = { tracker.resetTracking() },
                    onVerticalDrag = { change, dy ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        val next = drag.value + dy
                        // Up follows the finger; down stretches like rubber.
                        val shownDrag = if (next > 0f) next * 0.35f else next
                        scope.launch { drag.snapTo(shownDrag) }
                    },
                    onDragEnd = {
                        val v = tracker.calculateVelocity().y
                        val rest = drag.value + (v / 1000f) * 0.998f / 0.002f * 0.2f
                        if (rest < -oh * 0.35f || v < -1400f) events.close()
                        else scope.launch { drag.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 420f), initialVelocity = v) }
                    },
                )
            })

        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = a }) {
            // A neck of glass while the orb is still close to the cut-out.
            val gap = top - (islandY + islandH)
            if (!closing && target != Orb27.CLOSED && gap in 0f..dp(46f) && h.value < dp(120f)) {
                val neck = (1f - gap / dp(46f)).coerceIn(0f, 1f)
                val nTop = islandY + islandH * 0.5f
                val half = dp(24f) * neck
                val pinch = dp(5f) * neck
                val p = Path().apply {
                    moveTo(cx - half, nTop)
                    cubicTo(cx - pinch, nTop + (top - nTop) * 0.45f, cx - pinch, nTop + (top - nTop) * 0.55f, cx - half * 0.8f, top + dp(6f))
                    lineTo(cx + half * 0.8f, top + dp(6f))
                    cubicTo(cx + pinch, nTop + (top - nTop) * 0.55f, cx + pinch, nTop + (top - nTop) * 0.45f, cx + half, nTop)
                    close()
                }
                drawPath(p, Color(0xFF0B0C10))
            }
            orb27(rect, corner, target, talk, t, colours, soft, task)
        }

        // ---- the answer, once the card has opened
        if (target == Orb27.ANSWER || (closing && voice.reply.isNotEmpty())) {
            val open = ((h.value - dp(120f)) / (answerH - dp(120f)).coerceAtLeast(1f)).coerceIn(0f, 1f)
            Column(
                Modifier
                    .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                    .size(with(dens) { IntSize(rect.width.roundToInt(), rect.height.roundToInt()).let { androidx.compose.ui.unit.DpSize(it.width.toDp(), it.height.toDp()) } })
                    .clip(RoundedCornerShape(with(dens) { corner.toDp() }))
                    .graphicsLayer { alpha = open * a; translationY = (1f - open) * dp(14f) }
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (voice.transcript.isNotEmpty()) Text(voice.transcript, style = askedStyle, maxLines = 2)
                Text(reply, style = replyStyle)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    voice.sources.take(3).forEach { s -> Chip27(s.title) { events.openUrl(s.url) } }
                    voice.taskId?.let { id -> Chip27("Details") { events.openTask(id) } }
                    if (phase == VoiceState.Phase.DONE) Chip27("Ask again") { events.again() }
                }
            }
        }
    }
}

@Composable
private fun Chip27(label: String, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(label, style = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Color.White))
    }
}

/** **bold** spans from the model's reply. */
private fun bold(s: String): AnnotatedString = buildAnnotatedString {
    s.split("**").forEachIndexed { i, part ->
        if (i % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part) } else append(part)
    }
}

/** The orb itself: dark Liquid Glass, frosted from a soft copy of the screen when it opens into a card. */
private fun DrawScope.orb27(
    r: Rect, corner: Float, state: Orb27, talk: Float, t: Float, colours: List<Color>,
    soft: ImageBitmap?, task: NebulaTask?,
) {
    if (r.width < 1f || r.height < 1f) return
    val rr = RoundRect(r, CornerRadius(corner))
    val shape = Path().apply { addRoundRect(rr) }
    // Soft shadow so it floats.
    drawRoundRect(Color.Black.copy(alpha = 0.28f), r.topLeft + Offset(0f, 8f * density), r.size, CornerRadius(corner))
    clipPath(shape) {
        if (soft != null && r.height > 110f * density) {
            drawImage(soft, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt()), alpha = 0.55f)
        }
        drawRect(Brush.radialGradient(listOf(Color(0xFF262830).copy(alpha = 0.92f), Color(0xFF0A0B0F).copy(alpha = 0.94f)),
            center = Offset(r.center.x, r.top + r.height * 0.15f), radius = maxOf(r.width, r.height) * 0.9f), r.topLeft, r.size)
        when (state) {
            Orb27.LISTEN, Orb27.CLOSED -> {
                drawRect(Brush.radialGradient(listOf(colours[0].copy(alpha = 0.10f + 0.25f * talk), Color.Transparent),
                    center = Offset(r.center.x, r.bottom), radius = r.width * 0.55f), r.topLeft, r.size)
                wave27(r, colours, talk, t, state == Orb27.LISTEN)
            }
            Orb27.THINK -> {
                val rad = min(r.width, r.height) / 2f
                drawCircle(Brush.radialGradient(listOf(colours[2].copy(alpha = 0.22f + 0.1f * sin(t * 2.3f)), Color.Transparent), r.center, rad), rad, r.center)
                val turn = (t * 2.3f + 0.6f * sin(t * 0.9f)) * 57.3f
                rotate(turn, r.center) {
                    drawCircle(Brush.sweepGradient(colours + colours.first(), r.center), rad - 5f * density, r.center,
                        style = Stroke(3f * density, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
                }
            }
            Orb27.ANSWER -> drawRect(Brush.verticalGradient(listOf(colours[2].copy(alpha = 0.12f), Color.Transparent), r.top, r.top + r.height * 0.5f), r.topLeft, r.size)
        }
        // Glass highlight across the top.
        drawOval(Color.White.copy(alpha = 0.07f), Offset(r.left + r.width * 0.12f, r.top + r.height * 0.04f), Size(r.width * 0.76f, min(r.height * 0.32f, 60f * density)))
    }
    // The light rim of Liquid Glass.
    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.06f)), r.top, r.bottom),
        r.topLeft, r.size, CornerRadius(corner), style = Stroke(1f * density))
    // A running task's real progress, round the thinking orb.
    if (state == Orb27.THINK && task != null) {
        val pr = min(r.width, r.height) / 2f + 6f * density
        val c = r.center
        drawArc(Color.White.copy(alpha = 0.14f), 0f, 360f, false, c - Offset(pr, pr), Size(pr * 2, pr * 2), style = Stroke(2f * density))
        drawArc(Brush.sweepGradient(colours + colours.first(), c), -90f, 360f * task.progress.coerceIn(0.02f, 1f), false,
            c - Offset(pr, pr), Size(pr * 2, pr * 2), style = Stroke(2f * density, cap = StrokeCap.Round))
    }
}

/** Four layered waves that taper to the orb's ends; their height follows your voice. */
private fun DrawScope.wave27(r: Rect, colours: List<Color>, talk: Float, t: Float, live: Boolean) {
    val w = r.width
    val mid = r.center.y
    val amp = r.height * 0.30f * (if (live) 0.14f + 0.86f * talk else 0.06f)
    colours.forEachIndexed { i, c ->
        val path = Path()
        val k = (1.6f + i * 0.45f) * PI.toFloat() / w * 2f
        val phase = t * (2.2f + i * 0.7f) + i * 1.3f
        val wobble = 0.75f + 0.25f * sin(t * 1.1f + i * 2f)
        var x = 0f
        while (x <= w) {
            val env = sin(PI.toFloat() * x / w).coerceAtLeast(0f).pow(1.6f)
            val yy = mid + amp * wobble * env * sin(k * x + phase)
            if (x == 0f) path.moveTo(r.left + x, yy) else path.lineTo(r.left + x, yy)
            x += 2f
        }
        drawPath(path, c.copy(alpha = 0.22f), style = Stroke(7f * density, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
        drawPath(path, c.copy(alpha = 0.9f), style = Stroke(2f * density, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
    }
}
