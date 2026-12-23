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
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Where the call-up island sits, shared with [CallIsland]'s window. */
const val ISLAND_BOTTOM_DP = 40f
const val ISLAND_HEIGHT_DP = 80f

/**
 * The full-screen layer under Nebula's presence (never touchable): the V2 pixel engine.
 * The screen settles under a soft wash with darker corners, a rim of light runs up the sides of the screen and falls
 * back, pixels rise out of the pill as a dome and fade (see [V2]). V2 Lite on Android 8–9, low-memory phones or with
 * "Lighter effects" on. Edge light can be switched off in Settings; with "Remove animations" on, only the wash shows.
 */
@Composable
fun GlowOverlay() {
    val s by VoiceState.session.collectAsState()
    val presence by PresenceState.current.collectAsState()
    val edgeOn by Glass.edgeLight.collectAsState()
    val reduced = rememberReducedMotion()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    val lite = remember { com.nebula.assistant.data.NebulaPrefs(ctx).lighterEffects }
    val renderer = remember { V2Renderer() }

    val open = presence != Presence.HIDDEN && presence != Presence.COMPACT
    val shade = remember { Animatable(0f) }
    val fade = remember { Animatable(0f) }
    LaunchedEffect(open) { shade.animateTo(if (open) 1f else 0f, tween(if (open) 300 else 260, easing = androidx.compose.animation.core.CubicBezierEasing(0.22f, 1f, 0.36f, 1f))) }
    LaunchedEffect(open) { fade.animateTo(if (open) 1f else 0f, tween(if (open) 120 else 280)) }
    val ambientTarget = when {
        !open || !edgeOn || reduced -> 0f
        presence == Presence.PROCESSING -> 0.8f
        presence == Presence.RESPONDING && s.phase == VoiceState.Phase.SPEAKING -> 0.35f + 0.65f * s.level
        else -> 0f
    }
    // The V2 clock: runs from each call-up through the intro, and afterwards only while there's ambient glow.
    var t by remember { mutableFloatStateOf(V2.DURATION) }
    var phase by remember { mutableFloatStateOf(0f) }
    var ambient by remember { mutableFloatStateOf(0f) }
    val amb by rememberUpdatedState(ambientTarget)
    LaunchedEffect(s.active, s.startedAt, edgeOn, reduced) {
        if (!s.active || !edgeOn || reduced) { t = V2.DURATION; return@LaunchedEffect }
        t = 0f
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
                t += dt; phase += dt * 0.35f
                ambient += (amb - ambient) * (1f - exp(-dt / 0.4f))
            }
            if (t > V2.DURATION && amb == 0f && ambient < 0.01f) { ambient = 0f; break }
        }
    }
    LaunchedEffect(ambientTarget > 0f) {
        // ambient can come back after the intro (thinking, speaking): restart the clock for it
        if (ambientTarget > 0f && t >= V2.DURATION) {
            var last = 0L
            while (true) {
                withFrameNanos { now ->
                    val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
                    phase += dt * 0.35f; ambient += (amb - ambient) * (1f - exp(-dt / 0.4f))
                }
                if (amb == 0f && ambient < 0.01f) { ambient = 0f; break }
            }
        }
    }
    val corner = remember(view) { screenCorner(view) }

    Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        val sh = shade.value
        val pillY = h - (ISLAND_BOTTOM_DP + ISLAND_HEIGHT_DP / 2f).dp.toPx()
        if (sh > 0.01f) {
            drawRect(Color(0xFF16161B).copy(alpha = 0.22f * sh))
            // the corners fade away, so the screen seems to lift
            drawRect(Brush.radialGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.40f * sh),
                center = Offset(w / 2f, h * 0.55f), radius = kotlin.math.hypot(w, h) * 0.62f))
            // a soft dark smoke around the pill, so it sits in its own pocket of shade
            drawRect(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.34f * sh), Color.Transparent),
                center = Offset(w / 2f, pillY), radius = w * 0.62f))
        }
        val f = fade.value
        if (f > 0.005f && (t < V2.DURATION || ambient > 0.01f)) {
            drawIntoCanvas { renderer.draw(it.nativeCanvas, w, h, density, corner.toFloat(), pillY, t, f, ambient, phase, lite) }
        }
    }
}

/** The display's corner radius (px). Android 12+ reports it; older phones get a typical rounded corner. */
private fun screenCorner(v: android.view.View): Int {
    val fallback = (22f * v.resources.displayMetrics.density).toInt()
    if (android.os.Build.VERSION.SDK_INT < 31) return fallback
    return runCatching { Corners.radius(v) }.getOrNull()?.takeIf { it > 0 } ?: fallback
}

/** API 31+ only (RoundedCorner doesn't exist on older Android, so it must never be loaded there). */
@androidx.annotation.RequiresApi(31)
private object Corners {
    fun radius(v: android.view.View): Int =
        v.rootWindowInsets?.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_LEFT)?.radius ?: 0
}
