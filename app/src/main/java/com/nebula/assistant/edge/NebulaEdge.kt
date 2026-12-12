package com.nebula.assistant.edge

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nebula.assistant.data.Source
import com.nebula.assistant.notch.Body
import com.nebula.assistant.notch.Display
import com.nebula.assistant.voice.VoiceState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What the edge asks of whoever hosts it (the overlay service, or the film stage). */
interface EdgeEvents {
    /** Tap the orb while Nebula listens: "I'm done talking". */
    fun finishTalking()
    /** Tap outside, or swipe a shape back into its edge. */
    fun close()
    fun again()
    fun openUrl(url: String)
    fun circleStart()
    fun circling(points: List<Offset>)
    fun circleEnd(points: List<Offset>)
    fun openResult()
    fun search(r: DcafResult)
    fun copy(r: DcafResult)
    /** Open the task Nebula just did, with every verified step. */
    fun openTask(taskId: String)
}

/** Motion tokens, from the reference (fast, liquid, content holds still). */
internal object EdgeMotion {
    val quickOut = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    const val GROW = 170
    const val SHRINK = 240
    const val ORB = 250
    const val WORD = 80
    fun <T> liquid() = spring<T>(dampingRatio = 1f, stiffness = 520f)
    fun <T> button() = spring<T>(dampingRatio = 0.62f, stiffness = 520f)
    /**
     * Fluid motion pass (Dec 2026). Shapes that grow out of the edge overshoot a little and settle, like liquid,
     * instead of stopping dead. Anything that returns to zero stays critically damped, so it never dips below
     * the edge or fades past invisible.
     */
    fun liquidTo(target: Float) = if (target <= 0.5f) spring<Float>(dampingRatio = 1f, stiffness = 560f)
        else spring<Float>(dampingRatio = 0.74f, stiffness = 420f)
    /** The screen takes a breath when Nebula is called: it shrinks a touch past 94 % and settles. */
    fun squish() = spring<Float>(dampingRatio = 0.72f, stiffness = 360f)
    /** Letting go: quick and clean, no undershoot. */
    fun release() = spring<Float>(dampingRatio = 1f, stiffness = 520f)
    /** The orb pops into being, then settles. */
    fun pop() = spring<Float>(dampingRatio = 0.6f, stiffness = 520f)
    fun grow() = spring<Float>(dampingRatio = 0.8f, stiffness = 620f)
    fun glide() = spring<Float>(dampingRatio = 0.76f, stiffness = 420f)
}

/**
 * Nebula 3.0: the black edge of the screen is the assistant.
 *
 * When Nebula is called the screen (a frozen picture of it) shrinks to 94 % and takes the display's corner radius.
 * The black margin that appears reads as one piece with the bezel, and every shape grows out of it:
 *  - Voice: the top edge drips into a notch holding the orb; as you talk it widens into a panel, your words appear,
 *    then the answer streams in word by word. Light runs along the content's edge while you speak.
 *  - Circle to find (DCAF): draw a loop on the screen and the orb rides your finger; the loop closes into a glass
 *    lens; a bump swells on the far edge with Nebula's best guess beside it; tap it and the bump grows into a panel
 *    while the orb stretches into the answer card.
 * Tap outside or swipe a shape back into its edge to close.
 */
@Composable
fun NebulaEdge(
    voice: VoiceState.Session,
    dcaf: Dcaf,
    live: Boolean,
    shot: ImageBitmap?,
    soft: ImageBitmap?,
    cutoutBottomPx: Float,
    events: EdgeEvents,
    onHidden: () -> Unit,
    /** The task Nebula is running, for live progress in the notch. */
    task: com.nebula.assistant.data.NebulaTask? = null,
) {
    val dens = LocalDensity.current
    fun dp(v: Float) = v * dens.density
    val want = (voice.active && !voice.gaming) || dcaf !is Dcaf.Idle
    val frozen = shot != null && !live

    // ---- clocks
    var t by remember { mutableFloatStateOf(0f) }
    var nowMs by remember { mutableLongStateOf(0L) }
    val open = remember { Animatable(0f) }
    val shrink = remember { Animatable(0f) }
    val panelW = remember { Animatable(0f) }
    val panelD = remember { Animatable(0f) }
    /** The black band that drops from the top edge when the panel holds words (content keeps rounded corners below it). */
    val bandD = remember { Animatable(0f) }
    val panelR = remember { Animatable(0f) }
    val sideA = remember { Animatable(0f) }
    val sideD = remember { Animatable(0f) }
    val sideR = remember { Animatable(0f) }
    val sideF = remember { Animatable(0f) }
    val sideAnchor = remember { Animatable(0f) }
    val morph = remember { Animatable(0f) }
    val orbX = remember { Animatable(Float.NaN) }
    val orbY = remember { Animatable(Float.NaN) }
    val orbS = remember { Animatable(0f) }
    val lensA = remember { Animatable(0f) }
    LaunchedEffect(want) {
        if (want) {
            coroutineScope {
                launch { open.animateTo(1f, tween(EdgeMotion.SHRINK, easing = EdgeMotion.quickOut)) }
                val start = withFrameNanos { it }
                while (true) withFrameNanos { t = (it - start) / 1e9f; nowMs = it / 1_000_000 }
            }
        } else if (open.value > 0f) {
            coroutineScope {
                val start = withFrameNanos { it } - (t * 1e9f).toLong()
                val clock = launch { while (true) withFrameNanos { t = (it - start) / 1e9f; nowMs = it / 1_000_000 } }
                // Close in order: the shapes flow back into the edge first, then the screen grows back.
                withTimeoutOrNull(520) { snapshotFlow { panelD.value < dp(2f) && bandD.value < dp(2f) && sideD.value < dp(2f) }.first { it } }
                launch { shrink.animateTo(0f, EdgeMotion.release()) }
                open.animateTo(0f, tween(EdgeMotion.SHRINK, easing = EdgeMotion.quickOut))
                clock.cancel()
            }
            onHidden()
        }
    }
    LaunchedEffect(want, frozen) { if (want) shrink.animateTo(if (frozen) 1f else 0f, if (frozen) EdgeMotion.squish() else EdgeMotion.release()) }

    // ---- type
    val measurer = rememberTextMeasurer(cacheSize = 24)
    val bodyStyle = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 24.sp, color = Color.White)
    val labelStyle = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 16.sp, color = EdgeDim)
    val chipStyle = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Color.White)
    val guessStyle = TextStyle(fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = Color.White,
        shadow = Shadow(Color.Black.copy(alpha = 0.2f), Offset(0f, 2f), 8f))
    val titleStyle = TextStyle(fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 22.sp, color = EdgeInk)
    val answerStyle = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp, color = EdgeInk.copy(alpha = 0.78f))

    // ---- voice: what the panel says
    val phase = voice.phase
    val listening = phase == VoiceState.Phase.LISTENING
    val bodyText: String = when (phase) {
        VoiceState.Phase.LISTENING -> if (voice.transcript.isBlank() && voice.followUp) "" else voice.transcript
        VoiceState.Phase.THINKING -> voice.transcript
        VoiceState.Phase.SPEAKING, VoiceState.Phase.DONE, VoiceState.Phase.ERROR -> voice.reply
        else -> ""
    }
    val streaming = phase == VoiceState.Phase.SPEAKING || phase == VoiceState.Phase.DONE || phase == VoiceState.Phase.ERROR
    val label = when (phase) {
        VoiceState.Phase.LISTENING -> if (voice.followUp) "Anything else?" else if (voice.transcript.isBlank()) "Listening" else "Listening…"
        VoiceState.Phase.THINKING -> task?.let { tk ->
            val step = tk.steps.lastOrNull()?.label?.takeIf { it.isNotBlank() && it.length < 48 } ?: tk.title
            "$step · ${(tk.progress * 100).toInt().coerceIn(0, 99)}%"
        } ?: "Working on it"
        VoiceState.Phase.ERROR -> "Something went wrong"
        else -> voice.transcript.ifBlank { "Nebula" }
    }
    // Answers stream in word by word (80 ms apart, a whole reply within ~1.4 s).
    val revealKey = if (streaming) voice.reply else ""
    var revealAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(revealKey) { revealAt = if (revealKey.isEmpty()) 0L else withFrameNanos { it / 1_000_000 } }
    val chips: List<Pair<String, () -> Unit>> = buildList {
        if (phase != VoiceState.Phase.LISTENING && phase != VoiceState.Phase.THINKING) {
            voice.taskId?.let { id -> add("Details" to { events.openTask(id) }) }
            voice.sources.take(2).forEach { s: Source -> add(s.title.take(22) to { events.openUrl(s.url) }) }
            if (phase == VoiceState.Phase.DONE || phase == VoiceState.Phase.ERROR) add("Ask again" to { events.again() })
        }
    }

    val smooth = remember { floatArrayOf(0f) }
    val flow = remember { floatArrayOf(0f, 0f) }

    val top = remember { ShapeBuilder() }
    val side = remember { ShapeBuilder() }
    val hits = remember { Hits() }
    val ev by rememberUpdatedState(events)
    val voiceNow by rememberUpdatedState(voice)
    val dcafNow by rememberUpdatedState(dcaf)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val W = constraints.maxWidth.toFloat()
        val H = constraints.maxHeight.toFloat()
        val screenCorner = dp(36f)

        // Content rect: the screen, shrunk to 94 % when frozen.
        val k = shrink.value
        val c = Rect(W * 0.03f * k, H * 0.03f * k, W - W * 0.03f * k, H - H * 0.03f * k)
        val cr = screenCorner * k
        val rowTop = max(c.top + dp(10f), cutoutBottomPx + dp(6f))
        val voiceOn = voice.active && !voice.gaming

        // ---- top panel targets
        val fullAlong = c.width - dp(24f)
        val textW = (fullAlong - dp(40f)).toInt().coerceAtLeast(1)
        val words = remember(bodyText) { splitWords(bodyText) }
        val shownWords = if (streaming && revealAt > 0L) {
            val step = min(EdgeMotion.WORD.toLong(), 1400L / words.size.coerceAtLeast(1))
            ((nowMs - revealAt) / step.coerceAtLeast(1)).toInt() + 1
        } else words.size
        val status = live && phase == VoiceState.Phase.THINKING
        val bodyLayout: TextLayoutResult? = if (bodyText.isBlank() || status) null else measurer.measure(
            styled(words, shownWords, if (phase == VoiceState.Phase.THINKING) 0.62f else 1f),
            bodyStyle, constraints = Constraints(maxWidth = textW), maxLines = 12, overflow = TextOverflow.Ellipsis,
        )
        val hasText = bodyLayout != null
        val chipsH = if (chips.isNotEmpty() && hasText) dp(48f) else 0f
        val labelLayout = measurer.measure(AnnotatedString(label), labelStyle, constraints = Constraints(maxWidth = (fullAlong - dp(110f)).toInt().coerceAtLeast(1)), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val notchAlong = dp(124f)
        val textFillet = dp(14f)
        // With words in it, the whole top edge drops as one black band and the content keeps rounded corners under
        // it (no slivers where corners meet). The notch widens to a safe inset inside that band, so the change is liquid.
        val bandCorner = max(cr, dp(28f))
        val targetAlong = if (!voiceOn) dp(80f) else if (hasText) c.width - 2 * (bandCorner + textFillet) else if (status) (labelLayout.size.width + dp(80f)).coerceIn(dp(200f), c.width - dp(48f)) else notchAlong
        val headDepth = (rowTop - c.top) + dp(40f)
        val targetDepth = if (!voiceOn) 0f else if (hasText) headDepth + dp(6f) + bodyLayout!!.size.height + dp(18f) + chipsH else headDepth + dp(6f)
        val targetCorner = if (hasText) dp(34f) else dp(23f)
        LaunchedEffect(targetAlong, targetDepth, targetCorner) {
            launch { panelW.animateTo(targetAlong, EdgeMotion.liquidTo(targetAlong)) }
            launch { panelD.animateTo(targetDepth, EdgeMotion.liquidTo(targetDepth)) }
            launch { val bd = if (hasText) targetDepth else 0f; bandD.animateTo(bd, EdgeMotion.liquidTo(bd)) }
            launch { panelR.animateTo(targetCorner, EdgeMotion.liquidTo(targetCorner)) }
        }

        // ---- DCAF targets
        val found = dcaf as? Dcaf.Found
        val dSide = found?.let { if (it.bounds.center.x < c.center.x) Side.RIGHT else Side.LEFT } ?: Side.RIGHT
        val bumpDepth = dp(46f)
        val sideOpen = found?.open == true
        val sAlongT = if (found == null) dp(60f) else if (sideOpen) c.height * 0.62f else bumpDepth * 1.85f
        val sDepthT = if (found == null) 0f else if (sideOpen) c.width * 0.64f else bumpDepth
        val sCornerT = if (sideOpen) dp(40f) else bumpDepth / 2
        val sFilletT = if (sideOpen) dp(18f) else bumpDepth * 0.5f
        val sAnchorT = if (found == null) c.center.y else if (sideOpen) c.top + c.height * 0.44f
            else found.bounds.center.y.coerceIn(c.top + dp(130f), c.bottom - dp(130f))
        LaunchedEffect(sAlongT, sDepthT, sAnchorT, sCornerT) {
            if (sideAnchor.value == 0f) sideAnchor.snapTo(sAnchorT)
            launch { sideA.animateTo(sAlongT, if (sideOpen) EdgeMotion.grow() else EdgeMotion.liquidTo(sAlongT)) }
            launch { sideD.animateTo(sDepthT, if (sideOpen) EdgeMotion.grow() else EdgeMotion.liquidTo(sDepthT)) }
            launch { sideR.animateTo(sCornerT, EdgeMotion.liquidTo(sCornerT)) }
            launch { sideF.animateTo(sFilletT, EdgeMotion.liquidTo(sFilletT)) }
            launch { sideAnchor.animateTo(sAnchorT, EdgeMotion.glide()) }
        }
        LaunchedEffect(sideOpen) { morph.animateTo(if (sideOpen) 1f else 0f, if (sideOpen) spring(dampingRatio = 0.86f, stiffness = 420f) else EdgeMotion.release()) }
        LaunchedEffect(found != null) { lensA.animateTo(if (found != null) 1f else 0f, tween(EdgeMotion.ORB)) }

        // ---- orb targets
        val circling = dcaf as? Dcaf.Circling
        val sideShape = EdgeShape(dSide, sideAnchor.value, sideA.value, sideD.value, sideR.value, sideF.value)
        val topShape = EdgeShape(Side.TOP, c.center.x, panelW.value, panelD.value, panelR.value, if (hasText) textFillet else dp(10f))
        val topBody = topShape.body(c)
        val banded = bandD.value > dp(4f)
        val panelLeft = if (banded) c.left else max(topBody.left, c.left)
        val panelRight = if (banded) c.right else min(topBody.right, c.right)
        val expand = ((panelW.value - notchAlong) / (dp(200f) - notchAlong)).coerceIn(0f, 1f)
        // The orb sits in the voice notch (placed directly, so it rides the panel as it widens), rides your finger
        // while you circle, then flows into the bump on the far edge.
        val voiceOrb = Offset(lerpF(c.center.x, panelLeft + dp(32f), expand), rowTop + dp(18f))
        val dcafOrb: Offset? = when {
            circling != null && circling.points.isNotEmpty() -> circling.points.last()
            found != null -> {
                val b = sideShape.body(c)
                Offset(if (dSide == Side.RIGHT) b.right - bumpDepth * 0.52f else b.left + bumpDepth * 0.52f, sideAnchor.value)
            }
            else -> null
        }
        val orbSize = when { circling != null -> dp(34f); found != null -> dp(28f); voiceOn -> dp(28f); else -> 0f }
        LaunchedEffect(orbSize) { orbS.animateTo(orbSize, if (orbSize > 0f) EdgeMotion.pop() else EdgeMotion.release()) }
        LaunchedEffect(dcafOrb?.x, dcafOrb?.y) {
            val tg = dcafOrb ?: return@LaunchedEffect
            if (orbX.value.isNaN() || circling != null && circling.points.size <= 2) { orbX.snapTo(if (orbX.value.isNaN()) tg.x else orbX.value); orbY.snapTo(if (orbY.value.isNaN()) tg.y else orbY.value) }
            val follow = circling != null
            launch { orbX.animateTo(tg.x, if (follow) spring(1f, Spring.StiffnessHigh) else EdgeMotion.glide()) }
            launch { orbY.animateTo(tg.y, if (follow) spring(1f, Spring.StiffnessHigh) else EdgeMotion.glide()) }
        }
        LaunchedEffect(dcafOrb == null) { if (dcafOrb == null) { orbX.snapTo(voiceOrb.x); orbY.snapTo(voiceOrb.y) } }

        // ---- DCAF texts
        val r = found?.result
        val guessText = when {
            found == null -> ""
            found.error != null -> found.error.orEmpty()
            r == null -> "Looking…"
            else -> r.guess
        }
        val guessLayout = if (guessText.isBlank()) null else measurer.measure(AnnotatedString(guessText), guessStyle, constraints = Constraints(maxWidth = (c.width * 0.6f).toInt()), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val cardInnerW = (c.width * 0.64f - dp(32f) - dp(36f)).toInt().coerceAtLeast(1)
        val titleLayout = measurer.measure(AnnotatedString(r?.title ?: "Looking…"), titleStyle, constraints = Constraints(maxWidth = cardInnerW), maxLines = 2, overflow = TextOverflow.Ellipsis)
        val answerLayout = r?.answer?.takeIf { it.isNotBlank() }?.let {
            measurer.measure(AnnotatedString(it), answerStyle, constraints = Constraints(maxWidth = cardInnerW), maxLines = 9, overflow = TextOverflow.Ellipsis)
        }
        val searchLayout = measurer.measure(AnnotatedString("Search"), chipStyle)
        val copyLayout = measurer.measure(AnnotatedString("Copy"), chipStyle)
        val chipLayouts = chips.map { measurer.measure(AnnotatedString(it.first), chipStyle, maxLines = 1) }

        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = down.position
                    var dragging = false
                    val pts = ArrayList<Offset>().apply { add(start) }
                    val inTop = hits.top.contains(start)
                    val inSide = hits.side.contains(start)
                    val canCircle = hits.frozen && !inTop && !inSide && dcafNow.let { it is Dcaf.Idle || (it is Dcaf.Found && !it.open) }
                    while (true) {
                        val e = awaitPointerEvent()
                        val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        if (!dragging && (ch.position - start).getDistance() > viewConfiguration.touchSlop) {
                            dragging = true
                            if (canCircle) ev.circleStart()
                        }
                        if (dragging) {
                            ch.consume()
                            if (canCircle && (ch.position - pts.last()).getDistance() > 3f) { pts.add(ch.position); ev.circling(pts.toList()) }
                            else if (!canCircle) pts.add(ch.position)
                        }
                    }
                    val end = pts.last()
                    when {
                        dragging && canCircle -> ev.circleEnd(pts.toList())
                        // Swipe a shape back into its edge to close it.
                        dragging && inTop && end.y - start.y < -40f * density -> ev.close()
                        dragging && inSide && hits.sideRight && end.x - start.x > 50f * density -> ev.close()
                        dragging && inSide && !hits.sideRight && end.x - start.x < -50f * density -> ev.close()
                        dragging -> {}
                        else -> {
                            val chip = hits.chips.indexOfFirst { it.contains(start) }
                            when {
                                chip >= 0 -> hits.chipActions.getOrNull(chip)?.invoke()
                                hits.search.contains(start) -> (dcafNow as? Dcaf.Found)?.result?.let { ev.search(it) }
                                hits.copy.contains(start) -> (dcafNow as? Dcaf.Found)?.result?.let { ev.copy(it) }
                                hits.guess.contains(start) || (inSide && (dcafNow as? Dcaf.Found)?.open == false) ->
                                    if ((dcafNow as? Dcaf.Found)?.error != null) ev.close() else ev.openResult()
                                inTop -> if (voiceNow.phase == VoiceState.Phase.LISTENING) ev.finishTalking()
                                inSide -> {}
                                else -> ev.close()
                            }
                        }
                    }
                }
            },
        ) {
            val a = open.value
            hits.clear(); hits.frozen = frozen && want
            if (a <= 0.005f) return@Canvas

            // 1. Black behind, the frozen screen inside.
            if (shot != null && shrink.value > 0.001f) {
                drawRect(Color.Black, alpha = (shrink.value * 1.6f).coerceAtMost(1f))
                drawContent(shot, c, cr)
            }

            // 2. Light along the content's edge while Nebula listens or speaks.
            val target = when (phase) {
                VoiceState.Phase.LISTENING -> voice.level
                VoiceState.Phase.SPEAKING -> 0.35f + 0.2f * ((sin(t * 7.3f) + sin(t * 3.1f)) / 2f)
                VoiceState.Phase.THINKING -> 0.25f
                else -> 0.1f
            }
            smooth[0] += (target - smooth[0]) * 0.18f
            val smoothLevel = smooth[0]
            // The light flows faster when you speak louder and drifts on layered waves, so it never loops visibly.
            val dt = (t - flow[1]).coerceIn(0f, 0.05f); flow[1] = t
            val baseSpeed = if (phase == VoiceState.Phase.THINKING) 150f else 38f
            flow[0] = (flow[0] + dt * baseSpeed * (0.6f + 1.3f * smoothLevel) + dt * 22f * sin(t * 0.83f)) % 360f
            if (voiceOn && shrink.value > 0.01f) edgeLight(c, cr, smoothLevel, flow[0], (a * shrink.value).coerceIn(0f, 1f))

            // 3. DCAF: the trail while circling, then the glass lens round what you circled.
            if (circling != null && circling.points.size > 1) {
                val trail = Path().apply { moveTo(circling.points[0].x, circling.points[0].y); circling.points.drop(1).forEach { lineTo(it.x, it.y) } }
                drawPath(trail, Color.White.copy(alpha = 0.14f), style = Stroke(dp(16f), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(trail, Brush.linearGradient(listOf(EdgePeach, EdgeLavender)), alpha = 0.85f, style = Stroke(dp(3f), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            if (found != null || lensA.value > 0.01f) {
                val b = (found?.bounds ?: hits.lastLens)
                if (b != null) {
                    hits.lastLens = b
                    val pad = dp(6f)
                    val lens = Rect(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad)
                    val lr = min(dp(26f), min(lens.width, lens.height) / 3f)
                    val la = lensA.value
                    val clip = Path().apply { addRoundRect(RoundRect(lens, CornerRadius(lr))) }
                    if (shot != null) clipPath(clip) {
                        withTransform({ scale(1f + 0.05f * la, 1f + 0.05f * la, lens.center) }) { drawContent(shot, c, cr) }
                    }
                    val sw = dp(1.5f)
                    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.95f), Color.White.copy(alpha = 0.25f), Color.White.copy(alpha = 0.6f)), lens.top, lens.bottom),
                        lens.topLeft, lens.size, CornerRadius(lr), alpha = la, style = Stroke(sw))
                    drawRoundRect(Color.Black.copy(alpha = 0.10f * la), lens.topLeft + Offset(0f, dp(2f)), lens.size, CornerRadius(lr), style = Stroke(dp(4f)))
                }
            }

            // 4. The liquid shapes: black, joined to the edge.
            top.build(topShape, c)?.let { drawPath(it, Color.Black) }
            val bd = bandD.value
            if (bd > 0.5f) {
                val band = Path().apply { addRect(Rect(c.left - dp(2f), c.top - dp(60f), c.right + dp(2f), c.top + bd + bandCorner)) }
                val below = Path().apply { addRoundRect(RoundRect(Rect(c.left, c.top + bd, c.right, c.top + bd + bandCorner * 4), CornerRadius(bandCorner))) }
                drawPath(Path().apply { op(band, below, PathOperation.Difference) }, Color.Black)
            }
            if (voiceOn) hits.top = if (banded) Rect(c.left, c.top, c.right, c.top + bd) else topBody
            side.build(sideShape, c)?.let { drawPath(it, Color.Black) }
            if (found != null) { hits.side = sideShape.body(c); hits.sideRight = dSide == Side.RIGHT }

            // 5. Voice panel contents.
            if (voiceOn && panelD.value > dp(8f)) {
                val la = ((panelD.value - dp(20f)) / dp(20f)).coerceIn(0f, 1f) * a
                if (expand > 0.6f) drawText(labelLayout, color = if (phase == VoiceState.Phase.ERROR) Color(0xFFFF8A80) else EdgeDim,
                    topLeft = Offset(panelLeft + dp(56f), rowTop + dp(18f) - labelLayout.size.height / 2f), alpha = la * ((expand - 0.6f) / 0.4f))
                if (bodyLayout != null) {
                    val ta = ((panelD.value - headDepth) / dp(30f)).coerceIn(0f, 1f) * a
                    drawText(bodyLayout, topLeft = Offset(panelLeft + dp(20f), c.top + headDepth + dp(6f)), alpha = ta)
                    if (chips.isNotEmpty()) {
                        var x = panelLeft + dp(20f)
                        val y = c.top + headDepth + dp(6f) + bodyLayout.size.height + dp(12f)
                        chipLayouts.forEachIndexed { i, l ->
                            val w = l.size.width + dp(28f); val h = dp(34f)
                            val rect = Rect(x, y, x + w, y + h)
                            if (rect.right <= panelRight - dp(16f)) {
                                drawRoundRect(Color.White.copy(alpha = 0.12f * ta), rect.topLeft, rect.size, CornerRadius(h / 2))
                                drawRoundRect(Color.White.copy(alpha = 0.18f * ta), rect.topLeft, rect.size, CornerRadius(h / 2), style = Stroke(dp(1f)))
                                drawText(l, topLeft = Offset(x + dp(14f), y + (h - l.size.height) / 2f), alpha = ta)
                                hits.chips += rect; hits.chipActions += chips[i].second
                            }
                            x += w + dp(8f)
                        }
                    }
                }
            }

            // 6. DCAF guess beside the bump, then the answer card inside the panel.
            if (found != null) {
                val sb = sideShape.body(c)
                val m = morph.value.coerceIn(0f, 1f)
                if (guessLayout != null && m < 0.99f) {
                    val gh = dp(44f); val gw = guessLayout.size.width + dp(36f)
                    val gx = if (dSide == Side.RIGHT) sb.left - dp(12f) - gw else sb.right + dp(12f)
                    val gy = sideAnchor.value - gh / 2
                    val g = Rect(gx, gy, gx + gw, gy + gh)
                    val shimmer = if (r == null && found.error == null) 0.55f + 0.45f * ((sin(t * 5.2f) + 1f) / 2f) else 1f
                    glassOver(g, gh / 2, soft, c, alpha = (1f - m) * a * lensA.value)
                    drawText(guessLayout, topLeft = Offset(gx + dp(18f), gy + (gh - guessLayout.size.height) / 2f), alpha = (1f - m) * a * shimmer * lensA.value)
                    hits.guess = g
                }
                if (m > 0.01f) {
                    val pad = dp(18f)
                    val inner = Rect(sb.left + pad, sb.top + pad + dp(6f), sb.right - pad, sb.bottom - pad)
                    val thumbH = if (shot != null) min(dp(104f), (inner.width - dp(16f)) * found.bounds.height / found.bounds.width.coerceAtLeast(1f)).coerceAtLeast(dp(56f)) else 0f
                    val textH = titleLayout.size.height + (answerLayout?.let { dp(8f) + it.size.height } ?: 0f)
                    val cardH = min(inner.height - dp(64f), textH + dp(36f) + (if (thumbH > 0f) thumbH + dp(8f) else 0f))
                    val card = Rect(inner.left, inner.top, inner.right, inner.top + cardH)
                    val ox = if (orbX.value.isNaN()) card.left else orbX.value; val oy = if (orbY.value.isNaN()) card.top else orbY.value
                    val from = Rect(ox - dp(14f), oy - dp(14f), ox + dp(14f), oy + dp(14f))
                    val now = lerpRect(from, card, m)
                    resultCard(now, lerpF(dp(14f), min(card.height * 0.22f, dp(28f)), m), alpha = a * m)
                    if (m > 0.6f) {
                        val ta = ((m - 0.6f) / 0.4f) * a
                        val shimmer = if (r == null) 0.5f + 0.5f * ((sin(t * 5.2f) + 1f) / 2f) else 1f
                        // What you circled, as the card's picture.
                        if (shot != null && thumbH > 0f) {
                            val th = Rect(card.left + dp(8f), card.top + dp(8f), card.right - dp(8f), card.top + dp(8f) + thumbH)
                            val bb = found.bounds
                            val sx = shot.width / c.width; val sy = shot.height / c.height
                            val srcW = (bb.width * sx).coerceAtLeast(1f); val srcH = (bb.height * sy).coerceAtLeast(1f)
                            // Crop to the thumbnail's shape, centred on what you circled.
                            val aspect = th.width / th.height
                            val cw = if (srcW / srcH > aspect) srcH * aspect else srcW
                            val ch = if (srcW / srcH > aspect) srcH else srcW / aspect
                            val cx0 = ((bb.center.x - c.left) * sx - cw / 2).coerceIn(0f, (shot.width - cw).coerceAtLeast(0f))
                            val cy0 = ((bb.center.y - c.top) * sy - ch / 2).coerceIn(0f, (shot.height - ch).coerceAtLeast(0f))
                            clipPath(Path().apply { addRoundRect(RoundRect(th, CornerRadius(dp(18f)))) }) {
                                drawImage(shot, srcOffset = androidx.compose.ui.unit.IntOffset(cx0.toInt(), cy0.toInt()), srcSize = androidx.compose.ui.unit.IntSize(cw.toInt().coerceAtLeast(1), ch.toInt().coerceAtLeast(1)),
                                    dstOffset = androidx.compose.ui.unit.IntOffset(th.left.toInt(), th.top.toInt()), dstSize = androidx.compose.ui.unit.IntSize(th.width.toInt().coerceAtLeast(1), th.height.toInt().coerceAtLeast(1)), alpha = ta)
                            }
                        }
                        val ty = card.top + dp(18f) + (if (shot != null && thumbH > 0f) thumbH + dp(4f) else 0f)
                        drawText(titleLayout, topLeft = Offset(card.left + dp(18f), ty), alpha = ta * shimmer)
                        answerLayout?.let { drawText(it, topLeft = Offset(card.left + dp(18f), ty + titleLayout.size.height + dp(8f)), alpha = ta) }
                        if (r != null) {
                            val bh = dp(40f); val y = card.bottom + dp(12f)
                            val s = Rect(card.left, y, card.left + searchLayout.size.width + dp(36f), y + bh)
                            val cp = Rect(s.right + dp(8f), y, s.right + dp(8f) + copyLayout.size.width + dp(36f), y + bh)
                            listOf(s to searchLayout, cp to copyLayout).forEach { (rect, l) ->
                                drawRoundRect(Color.White.copy(alpha = 0.13f * ta), rect.topLeft, rect.size, CornerRadius(bh / 2))
                                drawRoundRect(Color.White.copy(alpha = 0.22f * ta), rect.topLeft, rect.size, CornerRadius(bh / 2), style = Stroke(dp(1f)))
                                drawText(l, topLeft = Offset(rect.left + dp(18f), rect.top + (bh - l.size.height) / 2f), alpha = ta)
                            }
                            hits.search = s; hits.copy = cp
                        }
                    }
                }
            }

            // 7. The orb, last, above everything. It hides inside the card once the answer is open.
            val orbAt = if (dcafOrb == null) voiceOrb else Offset(orbX.value, orbY.value)
            if (!orbAt.x.isNaN() && orbS.value > 0.5f) {
                val s = orbS.value
                val oa = a * (1f - morph.value.coerceIn(0f, 1f))
                val thinking = voiceOn && phase == VoiceState.Phase.THINKING && circling == null && found == null
                val talk = if (voiceOn && listening && circling == null && found == null) smoothLevel else 0f
                // Breathing on two layered waves (not one sine), and a soft liquid jiggle that follows your voice.
                val breathe = if (thinking) (0.5f + 0.32f * sin(t * 5.2f) + 0.18f * sin(t * 8.3f + 1f)).coerceIn(0f, 1f) else 0f
                val jiggle = 0.05f * talk * sin(t * 9.1f)
                val w = s * (1f + 0.22f * talk + jiggle) * (1f + 0.30f * breathe)
                val h = s * (1f + 0.22f * talk - jiggle) * (1f - 0.18f * breathe)
                val band = if (thinking) lerpF(s * 0.25f, min(w, h) / 2f, 0.4f + 0.4f * breathe) else s * 0.25f * (1f + 0.3f * talk)
                // Live progress round the orb while a task runs (an honest number, as the label says).
                if (thinking && task != null) {
                    val pr = s / 2f + dp(5f)
                    drawArc(Color.White.copy(alpha = 0.14f * oa), 0f, 360f, false, orbAt - Offset(pr, pr), androidx.compose.ui.geometry.Size(pr * 2, pr * 2), style = Stroke(dp(2f)))
                    drawArc(Brush.sweepGradient(listOf(EdgeEmber, EdgePeach, EdgeViolet, EdgeEmber), orbAt), -90f, 360f * task.progress.coerceIn(0.02f, 1f), false,
                        orbAt - Offset(pr, pr), androidx.compose.ui.geometry.Size(pr * 2, pr * 2), alpha = oa, style = Stroke(dp(2f), cap = StrokeCap.Round))
                }
                glassOrb(orbAt, w, h, band, t, alpha = oa,
                    tint = if (voiceOn && phase == VoiceState.Phase.ERROR) Color(0xFFEF4444) else null,
                    lens = if (circling != null) shot else null, content = c)
            }
        }
    }
}

/** Hit areas, refreshed every frame from what was drawn. */
internal class Hits {
    var top = Rect.Zero
    var side = Rect.Zero
    var sideRight = true
    var guess = Rect.Zero
    var search = Rect.Zero
    var copy = Rect.Zero
    var frozen = false
    var lastLens: Rect? = null
    val chips = ArrayList<Rect>()
    val chipActions = ArrayList<() -> Unit>()
    fun clear() { top = Rect.Zero; side = Rect.Zero; guess = Rect.Zero; search = Rect.Zero; copy = Rect.Zero; chips.clear(); chipActions.clear() }
}

/** Words with their **bold** marks, for streaming. */
internal data class Word(val text: String, val bold: Boolean)

internal fun splitWords(s: String): List<Word> {
    if (s.isBlank()) return emptyList()
    val out = ArrayList<Word>()
    var bold = false
    s.split("**").forEachIndexed { i, part ->
        bold = i % 2 == 1
        Regex("\\s*\\S+\\s*").findAll(part).forEach { out += Word(it.value, bold) }
    }
    return out
}

/** The words shown so far; the newest fades in. Key words (bold in the reply) are set bold. */
internal fun styled(words: List<Word>, shown: Int, dim: Float): AnnotatedString = buildAnnotatedString {
    words.forEachIndexed { i, w ->
        val alpha = when {
            i < shown - 1 -> dim
            i == shown - 1 -> dim * 0.55f
            else -> 0f
        }
        pushStyle(SpanStyle(color = Color.White.copy(alpha = alpha), fontWeight = if (w.bold) FontWeight.Bold else null))
        append(w.text)
        pop()
    }
}

@Suppress("unused") private fun near(a: Float, b: Float) = abs(a - b) < 0.5f
