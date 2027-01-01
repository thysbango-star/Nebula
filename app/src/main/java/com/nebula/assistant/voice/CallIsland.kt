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
import androidx.compose.ui.draw.blur
import androidx.compose.foundation.interaction.collectIsPressedAsState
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

    val full = (LocalConfiguration.current.screenWidthDp - 64).dp
    val width by tr.animateDp({ motion(initialState, targetState, reduced) }, label = "w") {
        when (it) { Presence.HIDDEN -> full * 0.58f; Presence.COMPACT -> 184.dp; else -> full }
    }
    val band by tr.animateDp({ motion(initialState, targetState, reduced) }, label = "band") { if (it == Presence.COMPACT) 46.dp else ISLAND_HEIGHT_DP.dp }
    val corner by tr.animateDp({ motion(initialState, targetState, reduced) }, label = "corner") { if (it == Presence.RESPONDING) 34.dp else 42.dp }
    val shown by tr.animateFloat({ if (reduced) tween(150) else motion(initialState, targetState, false) }, label = "alpha") { if (it == Presence.HIDDEN) 0f else 1f }
    val lift by tr.animateFloat({ motion(initialState, targetState, reduced) }, label = "lift") { when (it) { Presence.HIDDEN -> 0f; Presence.COMPACT -> 0.55f; else -> 1f } }

    // Opening, timed from Gemini's call-up (measured frame by frame): the pill arrives at ~58% width, slightly low and
    // soft-focus, and springs out to full width in ~150 ms; the chip follows ~240 ms later, the blue mic after it.
    val enter = remember { Animatable(0f) }
    LaunchedEffect(s.active, s.startedAt) {
        if (s.active) {
            enter.snapTo(0f)
            delay(40)   // let the window be shown and laid out first
            if (reduced) enter.snapTo(1f) else enter.animateTo(1f, spring(dampingRatio = 0.74f, stiffness = 360f))
        }
    }
    val e = enter.value

    val engine = rememberPillEngine(presence.mood(s.phase), s.level, reduced)
    // The Nebula Liquid Engine in and around the pill: it lights up while Nebula listens, thinks and speaks.
    val liquidMood = when (presence) {
        Presence.ACTIVATION, Presence.LISTENING -> LiquidEngine.Mood.LISTENING
        Presence.PROCESSING -> LiquidEngine.Mood.THINKING
        Presence.RESPONDING -> if (s.phase == VoiceState.Phase.SPEAKING) LiquidEngine.Mood.SPEAKING else LiquidEngine.Mood.IDLE
        else -> LiquidEngine.Mood.IDLE
    }
    val liquid = rememberLiquid(liquidMood, s.level, fill = 0.22f + 0.12f * s.level)
    // The underlight: the light inside the pill's lower edge, by state.
    val tone = when {
        s.phase == VoiceState.Phase.ERROR -> Underlight.Error
        presence == Presence.ACTIVATION || presence == Presence.LISTENING -> Underlight.Listening
        presence == Presence.PROCESSING -> Underlight.Thinking
        presence == Presence.RESPONDING && s.phase == VoiceState.Phase.SPEAKING -> Underlight.Speaking
        else -> Underlight.Idle
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val under = rememberUnderlight(tone, s.level, reduced)
    val lite = remember { com.nebula.assistant.data.NebulaPrefs(ctx).lighterEffects }
    // The clouds inside the pill, in the theme's colours (Android 13+; the shader is light enough to keep with Lighter effects).
    val cloudMood = when {
        presence == Presence.ACTIVATION || presence == Presence.LISTENING -> CloudMood.LISTENING
        presence == Presence.PROCESSING -> CloudMood.THINKING
        presence == Presence.RESPONDING && s.phase == VoiceState.Phase.SPEAKING -> CloudMood.SPEAKING
        else -> CloudMood.IDLE
    }
    val cloud = rememberCloud(cloudMood, s.level, reduced)
    val cloudTheme = remember { com.nebula.assistant.ui.app.Themes.load(ctx) }.let { com.nebula.assistant.ui.app.Themes.selected.value }
    // The redesign: no clouds behind the words any more. Solid dark glass, and the light runs round the edge instead.
    val clouds: CloudLayer? = null
    val glowAmt by animateFloatAsState(when (liquidMood) { LiquidEngine.Mood.IDLE -> 0.25f; LiquidEngine.Mood.THINKING -> 0.75f; else -> 1f } *
        (if (presence == Presence.COMPACT) 0.5f else 1f), tween(450), label = "glow")
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    val dismissAt = with(density) { 56.dp.toPx() }

    Column(Modifier.fillMaxWidth().padding(horizontal = ISLAND_GLOW_DP.dp).padding(top = ISLAND_GLOW_DP.dp, bottom = ISLAND_GLOW_DP.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        // Above the pill: "Share screen with Live" (like Gemini), or the actions row from +.
        Above(Modifier.width(width), false, e > 0.98f && liveReady && !actions && (presence == Presence.ACTIVATION || presence == Presence.LISTENING), liveReady, pal, clarity,
            onOpen = { actions = false; onPlus() }, onLive = { screen -> actions = false; onLive(screen) },
            onMinimise = { actions = false; PresenceState.minimised.value = true }, onClose = { actions = false; VoiceState.onStop?.invoke() })

        val sheet by animateFloatAsState(if (actions) 1f else 0f, spring(dampingRatio = 0.86f, stiffness = 420f), label = "sheet")
        Box(contentAlignment = Alignment.BottomCenter) {
        // the engine's light spilling out beneath and around the pill
        // Android 12+ blurs this light; Android 8–11 draw it on the GPU too, feathered by the shader instead.
        if (!lite && (android.os.Build.VERSION.SDK_INT >= 31 || LiquidEngine.gpuOnOldAndroid)) LiquidSurface(liquid, Modifier.width(width * (0.58f + 0.42f * e) * 0.92f).height(band)
            .graphicsLayer { translationY = drag.value + 12.dp.toPx() + (1f - e) * 26.dp.toPx(); alpha = shown * e }
            .then(if (android.os.Build.VERSION.SDK_INT >= 31) Modifier.blur(22.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded) else Modifier),
            alpha = 0.75f * glowAmt * (1f - sheet), grain = 0f, soft = if (android.os.Build.VERSION.SDK_INT >= 31) 0f else 1f)
        val spin = when (presence) { Presence.PROCESSING -> 257f; Presence.RESPONDING -> 150f; Presence.COMPACT -> 60f; else -> 112f }
        // How bright the rim is, and how much the voice adds to it (read live while drawing).
        val (rimBase, rimVoice) = when (presence) {
            Presence.PROCESSING -> 0.95f to 0f
            Presence.RESPONDING -> if (s.phase == VoiceState.Phase.SPEAKING) 0.55f to 0.45f else 0.45f to 0f
            Presence.COMPACT -> 0.4f to 0f
            else -> 0.55f to 0.45f
        }
        val dim = if (s.phase == VoiceState.Phase.ERROR) 0.35f else 1f
        NightPill(corner, lift = sheet, light = under, lite = lite, clouds = clouds, sweep = if (e < 0.995f) -0.25f + e * 1.5f else -1f,
            rim = engine, spin = spin, rimBase = rimBase * dim, rimVoice = rimVoice * dim, modifier = Modifier
            .graphicsLayer {
                alpha = shown * (e * 2.2f).coerceAtMost(1f)
                translationY = drag.value + (1f - shown) * 18.dp.toPx() + (1f - e) * 26.dp.toPx()
                scaleY = 0.9f + 0.1f * shown
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
            }
            .then(if (android.os.Build.VERSION.SDK_INT >= 31 && e < 0.99f && !reduced) Modifier.blur(((1f - e) * 14f).coerceAtLeast(0f).dp) else Modifier)
            .width(width * (0.58f + 0.42f * e))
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
                // + : like Gemini, the pill grows upward into a sheet holding what you can do next.
                AnimatedVisibility(actions,
                    enter = fadeIn(tween(180, delayMillis = 60)) + expandVertically(spring(dampingRatio = 0.86f, stiffness = 420f), expandFrom = Alignment.Bottom),
                    exit = fadeOut(tween(120)) + shrinkVertically(spring(dampingRatio = 1f, stiffness = 600f), shrinkTowards = Alignment.Bottom)) {
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 22.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Tile(Icons.Rounded.OpenInNew, "Open", Modifier.weight(1f)) { actions = false; onPlus() }
                        if (liveReady) Tile(Icons.Rounded.GraphicEq, "Live", Modifier.weight(1f)) { actions = false; onLive(false) }
                        if (liveReady) Tile(Icons.Rounded.ScreenShare, "Screen", Modifier.weight(1f)) { actions = false; onLive(true) }
                        Tile(Icons.Rounded.CloseFullscreen, "Minimise", Modifier.weight(1f)) { actions = false; PresenceState.minimised.value = true }
                    }
                }
                // RESPONDING: the pill has grown into a panel; the answer lives inside the same glass.
                val answer = s.reply.takeIf { it.isNotBlank() && presence == Presence.RESPONDING }
                AnimatedVisibility(answer != null,
                    enter = fadeIn(spring(stiffness = 400f)) + expandVertically(spring(dampingRatio = 0.85f, stiffness = 330f), expandFrom = Alignment.Bottom),
                    exit = fadeOut(spring(stiffness = 700f)) + shrinkVertically(spring(dampingRatio = 1f, stiffness = 520f), shrinkTowards = Alignment.Bottom)) {
                    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 2.dp)) {
                        if (s.transcript.isNotBlank()) Text(s.transcript, color = Color(0xFF8F96A6), fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 6.dp))
                        Text(answer.orEmpty(), color = Color.White, fontSize = 18.sp, lineHeight = 25.sp, maxLines = 8, overflow = TextOverflow.Ellipsis,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                    }
                }
                // Swap contents only once the glass is mostly its new width, so nothing looks squeezed mid-morph.
                val compactness = ((full - width) / (full - 184.dp)).coerceIn(0f, 1f)
                if ((presence == Presence.COMPACT || ts.currentState == Presence.COMPACT) && compactness > 0.5f) {
                    CompactRow(engine, s, band) { PresenceState.minimised.value = false }
                } else {
                    PillRow(engine, s, presence, band, liveReady, onActions = { actions = !actions }, onLive = { onLive(false) })
                }
            }
            // the handle: says "this can be dragged"
            if (presence != Presence.COMPACT) Box(Modifier.align(Alignment.TopCenter).padding(top = 7.dp).size(width = 34.dp, height = 3.dp)
                .clip(CircleShape).background(Color(0xFF4D4C51)))
        }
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
            enter = fadeIn(tween(220, delayMillis = 200)) + slideInVertically(spring(dampingRatio = 0.85f, stiffness = 420f)) { it / 3 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 4 }) {
            Chip(Icons.Rounded.ScreenShare, "Share screen with Live", pal, clarity, Modifier.padding(bottom = 10.dp)) { onLive(true) }
        }
    }
}

// ------------------------------------------------------------------ the pill, measured from Gemini's call-up

private val PillTop = Color(0xFF030303)
private val PillBottom = Color(0xFF1E1D25)
private val PillRim = Color(0xFF33314A)
private val MicBlue = Color(0xFF1F6BFF)

/**
 * The call-up surface: an opaque near-black capsule (nothing behind shows through), pure black across the top,
 * warming to a dark graphite at the bottom, with a faint indigo rim on the sides and lower edge and a soft shadow.
 */
@Composable
private fun NightPill(corner: Dp, lift: Float = 0f, light: UnderlightState? = null, lite: Boolean = false, clouds: CloudLayer? = null, sweep: Float = -1f,
                      rim: PillEngine? = null, spin: Float = 112f, rimBase: Float = 0.6f, rimVoice: Float = 0f,
                      modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val shape = RoundedCornerShape(corner)
    val shader = remember { if (clouds != null) CloudEngine.make() else null }
    Box(modifier
        .drawBehind {
            val r = corner.toPx()
            // soft shadow under the capsule
            for (k in 1..4) drawRoundRect(Color.Black.copy(alpha = 0.10f), Offset(-k * 2f, k * 3f),
                androidx.compose.ui.geometry.Size(size.width + k * 4f, size.height + k * 2f), androidx.compose.ui.geometry.CornerRadius(r + k * 2f))
            // the light spilling out below the lower edge (no blur needed: a wide, flat radial pool)
            if (light != null && light.intensity > 0.01f) {
                light.tick
                val c = light.mid
                drawOval(Brush.radialGradient(listOf(c.copy(alpha = 0.55f * light.intensity * (1f - lift)), c.copy(alpha = 0.18f * light.intensity * (1f - lift)), Color.Transparent),
                    center = Offset(size.width / 2f, size.height), radius = size.width * 0.5f),
                    topLeft = Offset(size.width * 0.02f, size.height - size.width * 0.5f * 0.30f), size = androidx.compose.ui.geometry.Size(size.width * 0.96f, size.width * 0.5f * 0.62f))
            }
        }
        .clip(shape)
        .drawBehind {
            if (clouds != null && shader != null) {
                // Liquid Glass with clouds: the misty cloud is the pill's fill; the underlight's light sits on top of it.
                clouds.state.t; clouds.state.level
                drawRect(CloudEngine.brush(shader, size.width, size.height, 1, clouds.state, clouds.theme, sweep, 1f - lift, corner.toPx()))
                if (light != null) drawUnderlight(light, corner.toPx(), glass = 0f, lite = lite, alpha = (1f - lift) * 0.85f)
            } else {
                // Solid dark glass: a touch lighter at the top, deep at the bottom, so white text always reads.
                drawRect(Brush.verticalGradient(0f to Color(0xFF1A1D29), 0.6f to Color(0xFF0E1018), 1f to Color(0xFF0B0D14)))
                if (light != null) drawUnderlight(light, corner.toPx(), glass = 0f, lite = lite, alpha = (1f - lift) * 0.55f)
            }
            // the + sheet lifts to a graphite glass
            if (light == null || lift > 0f) {
                val top = androidx.compose.ui.graphics.lerp(PillTop, Color(0xFF26262B), lift)
                drawRect(Brush.verticalGradient(0f to top, 0.4f to top, 1f to androidx.compose.ui.graphics.lerp(PillBottom, Color(0xFF26262B), lift)),
                    alpha = if (light == null) 1f else lift)
            }
            drawRect(Brush.verticalGradient(0f to Color(0x24A9A6D6), 0.06f to Color.Transparent))
            // The rim light: electric blue into violet, running round the edge; faster while Nebula thinks,
            // brighter with the voice.
            if (rim != null && lift < 0.99f) {
                rim.tick
                val rimAlpha = (rimBase + rimVoice * rim.level.coerceIn(0f, 1f)).coerceIn(0f, 1f)
                val cx = size.width / 2f; val cy = size.height / 2f
                val sg = android.graphics.SweepGradient(cx, cy,
                    intArrayOf(0x005C93FF, 0xFF5C93FF.toInt(), 0xFF8B6CFF.toInt(), 0x008B6CFF, 0x005C93FF), floatArrayOf(0f, 0.2f, 0.33f, 0.5f, 1f))
                sg.setLocalMatrix(android.graphics.Matrix().apply { setRotate((rim.clock * spin) % 360f, cx, cy) })
                val sw = 1.6.dp.toPx(); val r = corner.toPx()
                drawRoundRect(androidx.compose.ui.graphics.ShaderBrush(sg), topLeft = Offset(sw / 2f, sw / 2f),
                    size = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius((r - sw / 2f).coerceAtLeast(0f)),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw), alpha = rimAlpha * (1f - lift))
                drawRoundRect(Color.White.copy(alpha = 0.06f), topLeft = Offset(sw / 2f, sw / 2f),
                    size = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius((r - sw / 2f).coerceAtLeast(0f)), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            }
        }) { content() }
}

/**
 * Nebula's voice line: three soft ribbons of light that breathe with the real voice level — tapered at the ends,
 * fullest in the middle, flat and still when it's quiet, with a slow ripple running through while Nebula thinks.
 * (Same signature as the old bars, so every caller gets it.)
 */
@Composable
private fun BarWave(engine: PillEngine, bars: Int = 11, gap: Dp = 11.dp, maxH: Dp = 24.dp) {
    val path = remember { androidx.compose.ui.graphics.Path() }
    androidx.compose.foundation.Canvas(Modifier.width(gap * (bars - 1) + 4.dp).height(maxH)) {
        engine.tick
        val w = size.width; val mid = size.height / 2f; val amp = size.height * 0.46f
        val lv = engine.level.coerceIn(0f, 1f); val th = engine.think
        val strands = listOf(Triple(1.0f, 0f, 0.95f), Triple(0.7f, 2.1f, 0.55f), Triple(0.45f, 4.2f, 0.35f))
        for ((scale, off, a) in strands) {
            path.reset()
            val n = 40
            for (i in 0..n) {
                val u = i / n.toFloat()
                val env = kotlin.math.sin(u * Math.PI.toFloat()).let { it * it }        // tapered ends
                val voice = lv * (0.65f + 0.35f * kotlin.math.sin(engine.clock * 3.1f + off))
                val ripple = th * 0.35f
                val y = mid + amp * env * scale * (voice + ripple + 0.04f) *
                    kotlin.math.sin(u * 9.5f + engine.clock * (5.5f + off) + off)
                if (i == 0) path.moveTo(0f, y) else path.lineTo(u * w, y)
            }
            drawPath(path, Color.White.copy(alpha = a), style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = (2.4f - off * 0.25f).coerceAtLeast(1.2f).dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
    }
}

@Composable
private fun PillRow(engine: PillEngine, s: VoiceState.Session, presence: Presence, band: Dp, liveReady: Boolean,
                    onActions: () -> Unit, onLive: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(band).padding(start = 18.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundIcon(Icons.Rounded.Add, "More", Color.White, onActions)
        val middle = when {
            presence == Presence.ACTIVATION -> "ask"
            presence == Presence.LISTENING && s.transcript.isNotBlank() -> "words"
            else -> "wave"
        }
        Crossfade(middle, Modifier.weight(1f), animationSpec = tween(260, easing = androidx.compose.animation.core.CubicBezierEasing(0.22f, 1f, 0.36f, 1f)), label = "middle") { m ->
            Box(Modifier.fillMaxWidth(), contentAlignment = if (m == "wave") Alignment.Center else Alignment.CenterStart) {
                when (m) {
                    "ask" -> Text("Ask Nebula", color = Color.White, fontSize = 21.sp, maxLines = 1, modifier = Modifier.padding(start = 10.dp))
                    "words" -> Text(s.transcript, color = Color.White, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp))
                    else -> BarWave(engine)
                }
            }
        }
        // The mic: solid blue while Nebula listens, dark otherwise. Tap: "I'm done" / "ask again".
        val listening = presence == Presence.LISTENING || presence == Presence.ACTIVATION
        val lit by animateFloatAsState(if (listening) 1f else 0f, tween(260, delayMillis = if (listening) 180 else 0), label = "lit")
        Box(Modifier.size(48.dp).clip(CircleShape).background(androidx.compose.ui.graphics.lerp(Color(0xFF1A1A22), MicBlue, lit))
            .clickable { VoiceState.onAgain?.invoke() }, contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Mic, if (listening) "Done talking" else "Ask again", tint = Color.White, modifier = Modifier.size(24.dp))
        }
        // Like Gemini: the Live button sits beside the mic only while the pill first opens.
        androidx.compose.animation.AnimatedVisibility(liveReady && presence == Presence.ACTIVATION,
            enter = fadeIn(tween(200, delayMillis = 120)) + androidx.compose.animation.expandHorizontally(spring(dampingRatio = 0.9f, stiffness = 500f)),
            exit = fadeOut(tween(140)) + androidx.compose.animation.shrinkHorizontally(spring(dampingRatio = 1f, stiffness = 500f))) {
            Row { Spacer(Modifier.width(4.dp)); RoundIcon(Icons.Rounded.GraphicEq, "Nebula Live", Color.White, onLive) }
        }
    }
}

@Composable
private fun CompactRow(engine: PillEngine, s: VoiceState.Session, band: Dp, onExpand: () -> Unit) {
    Row(Modifier.height(band).fillMaxWidth().clickable(onClickLabel = "Expand Nebula", onClick = onExpand).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(if (s.phase == VoiceState.Phase.LISTENING) MicBlue else Color.White.copy(alpha = 0.8f)))
        Spacer(Modifier.width(10.dp))
        BarWave(engine, bars = 5, gap = 7.dp, maxH = 16.dp)
        Spacer(Modifier.width(10.dp))
        Text(when (s.phase) {
            VoiceState.Phase.LISTENING -> "Listening"
            VoiceState.Phase.THINKING -> "Thinking"
            VoiceState.Phase.SPEAKING -> "Speaking"
            else -> "Ready"
        }, color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp, maxLines = 1)
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    // Press: the button sinks a little and a soft light circle appears behind it (as Gemini's + does).
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    val k by animateFloatAsState(if (down) 1f else 0f, spring(dampingRatio = 0.7f, stiffness = 700f), label = "press")
    Box(Modifier.size(44.dp).graphicsLayer { scaleX = 1f - 0.08f * k; scaleY = 1f - 0.08f * k }.clip(CircleShape)
        .background(Color.White.copy(alpha = 0.16f * k)).clickable(src, null, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(28.dp))
    }
}

/** A tile in the + sheet (Gemini's Screen / Photos / Camera tiles). */
@Composable
private fun Tile(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(84.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF34343A)).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(8.dp))
        Text(label, color = Color.White, fontSize = 14.sp, maxLines = 1)
    }
}

/** Gemini's chip above the pill: black, a faint indigo rim, white label. */
@Composable
private fun Chip(icon: ImageVector, label: String, pal: GlassPalette, clarity: Float, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(26.dp)
    Row(modifier.clip(shape).drawBehind {
            drawRect(Brush.verticalGradient(0f to Color(0xFF07060C), 1f to Color(0xFF110F1C)))
            drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.8f to Color.Transparent, 1f to PillRim.copy(alpha = 0.8f)))
        }.clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = Color.White, fontSize = 16.sp, maxLines = 1)
    }
}

/** The cloud engine's state and colours for one pill. */
class CloudLayer(val state: CloudState, val theme: com.nebula.assistant.ui.app.NebulaTheme)
