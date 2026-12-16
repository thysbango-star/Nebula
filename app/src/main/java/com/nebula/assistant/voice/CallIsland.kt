package com.nebula.assistant.voice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Room around the surface for its glow to spill into (the island's window is exactly this much bigger). */
const val ISLAND_GLOW_DP = 22f

/**
 * Nebula Adaptive Presence: one glass surface that changes shape with what Nebula is doing.
 *  - COMPACT      a small capsule (minimised): the Nebula light, a few live bars and one word. Tap or swipe up to expand.
 *  - ACTIVATION   "Hey Nebula": the pill widens to full width as it arrives. "Ask Nebula".
 *  - LISTENING    bars follow your microphone; the mic is a lit bead.
 *  - PROCESSING   the bars draw together into one breathing light; a highlight travels along the glass.
 *  - RESPONDING   the pill grows upward into a panel holding the answer; the bars follow Nebula's voice.
 * Talking over Nebula flashes the glass and drops straight back to LISTENING.
 */
enum class Presence { HIDDEN, COMPACT, ACTIVATION, LISTENING, PROCESSING, RESPONDING }

object PresenceState {
    /** The user minimised Nebula to its compact capsule (cleared when the conversation ends). */
    val minimised = MutableStateFlow(false)
    /** What's showing right now, for the edge light and the window owner. */
    val current = MutableStateFlow(Presence.HIDDEN)
}

fun presenceOf(s: VoiceState.Session, minimised: Boolean, arriving: Boolean): Presence = when {
    !s.active || s.gaming -> Presence.HIDDEN
    minimised -> Presence.COMPACT
    s.phase == VoiceState.Phase.LISTENING && arriving && s.transcript.isBlank() -> Presence.ACTIVATION
    s.phase == VoiceState.Phase.LISTENING -> Presence.LISTENING
    s.phase == VoiceState.Phase.THINKING -> Presence.PROCESSING
    else -> Presence.RESPONDING
}

private fun Presence.mood(phase: VoiceState.Phase) = when (this) {
    Presence.ACTIVATION, Presence.LISTENING -> PillMood.LISTENING
    Presence.PROCESSING -> PillMood.PROCESSING
    Presence.RESPONDING -> if (phase == VoiceState.Phase.SPEAKING) PillMood.SPEAKING else PillMood.IDLE
    Presence.COMPACT -> phase.mood()
    Presence.HIDDEN -> PillMood.IDLE
}

/** Expand 400 ms, contract 350 ms, dismiss 250 ms — springs, so it has a little physical weight. */
private fun <T> motion(from: Presence, to: Presence, reduced: Boolean): FiniteAnimationSpec<T> = when {
    reduced -> snap()
    to == Presence.HIDDEN -> spring(dampingRatio = 1f, stiffness = 900f)
    to == Presence.COMPACT -> spring(dampingRatio = 0.92f, stiffness = 520f)
    from == Presence.HIDDEN || from == Presence.COMPACT -> spring(dampingRatio = 0.8f, stiffness = 330f)
    else -> spring(dampingRatio = 0.9f, stiffness = 420f)
}

@Composable
fun CallIsland(onPlus: () -> Unit, onLive: (screen: Boolean) -> Unit, liveReady: Boolean) {
    val s by VoiceState.session.collectAsState()
    val minimised by PresenceState.minimised.collectAsState()
    val style by Glass.style.collectAsState()
    val pal = style.palette
    val reduced = rememberReducedMotion()
    val blurOn by Glass.blur.collectAsState()
    val clarity by animateFloatAsState(if (blurOn) 1f else 0f, spring(stiffness = Spring.StiffnessLow), label = "clarity")

    // ACTIVATION: the first moment after "Hey Nebula", until you start talking.
    var arriving by remember { mutableStateOf(false) }
    LaunchedEffect(s.active, s.startedAt) {
        if (s.active) { arriving = true; delay(900); arriving = false }
        else { arriving = false; PresenceState.minimised.value = false }
    }
    LaunchedEffect(s.level > 0.22f) { if (s.level > 0.22f) arriving = false }
    var actions by remember { mutableStateOf(false) }
    val presence = presenceOf(s, minimised, arriving)
    LaunchedEffect(presence) { PresenceState.current.value = presence; if (presence == Presence.HIDDEN || presence == Presence.COMPACT) actions = false }

    val ts = remember { MutableTransitionState(Presence.HIDDEN) }
    ts.targetState = presence
    if (ts.isIdle && ts.currentState == Presence.HIDDEN) return
    val tr = rememberTransition(ts, label = "presence")

    val full = (LocalConfiguration.current.screenWidthDp - 48).dp
    val width by tr.animateDp({ motion(initialState, targetState, reduced) }, label = "w") {
        when (it) { Presence.HIDDEN -> full * 0.58f; Presence.COMPACT -> 184.dp; else -> full }
    }
    val band by tr.animateDp({ motion(initialState, targetState, reduced) }, label = "band") { if (it == Presence.COMPACT) 46.dp else ISLAND_HEIGHT_DP.dp }
    val corner by tr.animateDp({ motion(initialState, targetState, reduced) }, label = "corner") { if (it == Presence.RESPONDING) 28.dp else 32.dp }
    val shown by tr.animateFloat({ if (reduced) tween(150) else motion(initialState, targetState, false) }, label = "alpha") { if (it == Presence.HIDDEN) 0f else 1f }
    val lift by tr.animateFloat({ motion(initialState, targetState, reduced) }, label = "lift") { when (it) { Presence.HIDDEN -> 0f; Presence.COMPACT -> 0.55f; else -> 1f } }

    val engine = rememberPillEngine(presence.mood(s.phase), s.level, reduced)
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    val dismissAt = with(density) { 56.dp.toPx() }

    Column(Modifier.padding(horizontal = ISLAND_GLOW_DP.dp).padding(top = ISLAND_GLOW_DP.dp, bottom = ISLAND_GLOW_DP.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        // Above the pill: "Share screen with Live" (like Gemini), or the actions row from +.
        Above(Modifier.width(width), actions, liveReady && (presence == Presence.ACTIVATION || presence == Presence.LISTENING), liveReady, pal, clarity,
            onOpen = { actions = false; onPlus() }, onLive = { screen -> actions = false; onLive(screen) },
            onMinimise = { actions = false; PresenceState.minimised.value = true }, onClose = { actions = false; VoiceState.onStop?.invoke() })

        LiquidGlass(engine, pal, corner, band, lift = lift * shown, modifier = Modifier
            .graphicsLayer {
                alpha = shown
                translationY = drag.value + (1f - shown) * 18.dp.toPx()
                scaleY = 0.9f + 0.1f * shown
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
            }
            .width(width)
            .pointerInput(presence) {
                // Swipe down to dismiss; on the compact capsule, swipe up to expand.
                detectVerticalDragGestures(
                    onDragEnd = {
                        val d = drag.value
                        when {
                            d > dismissAt -> VoiceState.onStop?.invoke()
                            d < -dismissAt / 2 && presence == Presence.COMPACT -> PresenceState.minimised.value = false
                        }
                        scope.launch { drag.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f)) }
                    },
                    onDragCancel = { scope.launch { drag.animateTo(0f, spring(stiffness = 500f)) } },
                ) { change, dy -> change.consume(); scope.launch { drag.snapTo((drag.value + dy * if (drag.value < 0) 0.4f else 1f).coerceIn(-80f, 400f)) } }
            }
            .semantics { contentDescription = "Nebula, ${presence.name.lowercase()}" },
        ) {
            Column {
                // RESPONDING: the pill has grown into a panel; the answer lives inside the same glass.
                val answer = s.reply.takeIf { it.isNotBlank() && presence == Presence.RESPONDING }
                AnimatedVisibility(answer != null,
                    enter = fadeIn(spring(stiffness = 400f)) + expandVertically(spring(dampingRatio = 0.85f, stiffness = 330f), expandFrom = Alignment.Bottom),
                    exit = fadeOut(spring(stiffness = 700f)) + shrinkVertically(spring(dampingRatio = 1f, stiffness = 520f), shrinkTowards = Alignment.Bottom)) {
                    Text(answer.orEmpty(), color = pal.ink, fontSize = 16.sp, lineHeight = 23.sp, maxLines = 7, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 2.dp))
                }
                // Swap contents only once the glass is mostly its new width, so nothing looks squeezed mid-morph.
                val compactness = ((full - width) / (full - 184.dp)).coerceIn(0f, 1f)
                if ((presence == Presence.COMPACT || ts.currentState == Presence.COMPACT) && compactness > 0.5f) {
                    CompactRow(engine, pal, s, band) { PresenceState.minimised.value = false }
                } else {
                    PillRow(engine, pal, s, presence, band, liveReady, onActions = { actions = !actions }, onLive = { onLive(false) })
                }
            }
            // the handle: says "this can be dragged"
            if (presence != Presence.COMPACT) Box(Modifier.align(Alignment.TopCenter).padding(top = 6.dp).size(width = 30.dp, height = 3.dp)
                .clip(CircleShape).background(pal.inkSoft.copy(alpha = 0.35f)))
        }
    }
}

/** Above the glass: "Share screen with Live" (like Gemini), or the actions row from +. */
@Composable
private fun Above(modifier: Modifier, actions: Boolean, share: Boolean, liveReady: Boolean, pal: GlassPalette, clarity: Float,
                  onOpen: () -> Unit, onLive: (Boolean) -> Unit, onMinimise: () -> Unit, onClose: () -> Unit) {
    Box(modifier) {
        AnimatedVisibility(actions, enter = fadeIn(spring(stiffness = 500f)) + slideInVertically(spring(dampingRatio = 0.85f, stiffness = 500f)) { it / 2 },
            exit = fadeOut(spring(stiffness = 900f)) + slideOutVertically(spring(stiffness = 900f)) { it / 3 }) {
            Row(Modifier.padding(bottom = 10.dp).horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(Icons.Rounded.OpenInNew, "Open", pal, clarity, onClick = onOpen)
                if (liveReady) Chip(Icons.Rounded.GraphicEq, "Live", pal, clarity) { onLive(false) }
                Chip(Icons.Rounded.CloseFullscreen, "Minimise", pal, clarity, onClick = onMinimise)
                Chip(Icons.Rounded.Close, "Close", pal, clarity, onClick = onClose)
            }
        }
        AnimatedVisibility(!actions && share,
            enter = fadeIn(spring(stiffness = Spring.StiffnessLow)) + slideInVertically(spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessLow)) { it / 2 },
            exit = fadeOut(spring(stiffness = 900f))) {
            Chip(Icons.Rounded.ScreenShare, "Share screen with Live", pal, clarity, Modifier.padding(bottom = 10.dp)) { onLive(true) }
        }
    }
}

@Composable
private fun PillRow(engine: PillEngine, pal: GlassPalette, s: VoiceState.Session, presence: Presence, band: Dp, liveReady: Boolean,
                    onActions: () -> Unit, onLive: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(band).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundIcon(Icons.Rounded.Add, "More", pal.ink, onActions)
        // The middle: words while there are words to read, otherwise the voice itself.
        val middle = when {
            presence == Presence.ACTIVATION -> "ask"
            presence == Presence.LISTENING && s.transcript.isNotBlank() -> "words"
            else -> "wave"
        }
        Crossfade(middle, Modifier.weight(1f), animationSpec = tween(200), label = "middle") { m ->
            Box(Modifier.fillMaxWidth(), contentAlignment = if (m == "wave") Alignment.Center else Alignment.CenterStart) {
                when (m) {
                    "ask" -> Text("Ask Nebula", color = pal.ink, fontSize = 18.sp, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
                    "words" -> Text(s.transcript, color = pal.ink, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp))
                    else -> PresenceWaveform(engine, pal)
                }
            }
        }
        // The mic: a lit bead while Nebula listens (200 ms), plain otherwise. Tap: "I'm done" / "ask again".
        val listening = presence == Presence.LISTENING || presence == Presence.ACTIVATION
        val lit by animateFloatAsState(if (listening) 1f else 0f, tween(200), label = "lit")
        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
            if (lit > 0.01f) Box(Modifier.size((40 * (1f + s.level.coerceIn(0f, 1f) * 0.32f * lit)).dp).clip(CircleShape).background(pal.bead.copy(alpha = 0.26f * lit)))
            Box(Modifier.size(40.dp).clip(CircleShape)
                .drawBehind {
                    drawCircle(Brush.radialGradient(
                        0f to pal.beadHi.copy(alpha = lit), 0.45f to pal.bead.copy(alpha = lit), 1f to pal.beadLo.copy(alpha = lit),
                        center = Offset(size.width * 0.36f, size.height * 0.3f), radius = size.width * 0.85f))
                }
                .clickable { VoiceState.onAgain?.invoke() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Mic, if (listening) "Done talking" else "Ask again",
                    tint = androidx.compose.ui.graphics.lerp(pal.ink, Color.White, lit), modifier = Modifier.size(22.dp))
            }
        }
        if (liveReady) RoundIcon(Icons.Rounded.GraphicEq, "Nebula Live", pal.ink, onLive)
        Spacer(Modifier.width(4.dp))
    }
}

@Composable
private fun CompactRow(engine: PillEngine, pal: GlassPalette, s: VoiceState.Session, band: Dp, onExpand: () -> Unit) {
    Row(Modifier.height(band).fillMaxWidth().clickable(onClickLabel = "Expand Nebula", onClick = onExpand).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        // the Nebula light: breathes with whatever is happening
        Box(Modifier.size(16.dp).drawBehind {
            engine.tick
            val r = size.minDimension / 2f * (0.82f + 0.18f * maxOf(engine.level, engine.think * (0.5f + 0.5f * kotlin.math.sin(engine.clock * Math.PI.toFloat()))))
            drawCircle(Brush.radialGradient(0f to pal.poolHi, 0.45f to pal.pool, 1f to pal.bead.copy(alpha = 0f), center = center, radius = r * 1.4f), r * 1.4f)
        })
        Spacer(Modifier.width(10.dp))
        PresenceWaveform(engine, pal, bars = 5, width = 40.dp)
        Spacer(Modifier.width(10.dp))
        Text(when (s.phase) {
            VoiceState.Phase.LISTENING -> "Listening"
            VoiceState.Phase.THINKING -> "Thinking"
            VoiceState.Phase.SPEAKING -> "Speaking"
            else -> "Ready"
        }, color = pal.inkSoft, fontSize = 14.sp, maxLines = 1)
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun Chip(icon: ImageVector, label: String, pal: GlassPalette, clarity: Float, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(modifier.glassSurface(clarity, 50.dp, pal).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = pal.ink, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(7.dp))
        Text(label, color = pal.ink, fontSize = 14.sp, maxLines = 1)
    }
}
