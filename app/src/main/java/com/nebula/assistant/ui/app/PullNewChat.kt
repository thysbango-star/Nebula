package com.nebula.assistant.ui.app

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Pull up past the end of a chat to start a new one.
 *
 * Keep dragging up at the bottom of a conversation and a ring draws itself above the composer. Past the line it pops
 * into a filled pencil button and the phone ticks; let go there and a new chat starts. Let go before the line, or
 * drag back down, and it slips away with nothing changed. The pencil in the header does the same thing in one tap.
 *
 * The finger is tracked directly (with a little resistance); only the release animates.
 */
@Stable
class PullNewChatState internal constructor(internal val threshold: Float, private val scope: CoroutineScope) {
    /** How far past the end the chat has been pulled, in px (after resistance). */
    var pull by mutableFloatStateOf(0f)
        private set
    val progress: Float get() = if (threshold <= 0f) 0f else (pull / threshold).coerceIn(0f, 1f)
    val armed: Boolean get() = threshold > 0f && pull >= threshold

    internal var onCommit: () -> Unit = {}
    private var settle: Job? = null

    /** Finger moved up past the end by [dy] px (positive). Returns how much of it was used. */
    internal fun stretch(dy: Float): Float {
        settle?.cancel(); settle = null
        pull = (pull + dy * RESISTANCE).coerceAtMost(threshold * MAX_STRETCH)
        return dy
    }

    /** Finger moved back down by [dy] px (positive) while pulled. Returns how much of it was used. */
    internal fun relax(dy: Float): Float {
        if (pull <= 0f) return 0f
        settle?.cancel(); settle = null
        val before = pull
        pull = (pull - dy * RESISTANCE).coerceAtLeast(0f)
        return (before - pull) / RESISTANCE
    }

    /** Finger lifted: start a new chat if past the line, and let the ring go either way. Returns whether it started one. */
    internal fun release(animated: Boolean): Boolean {
        if (pull <= 0f) return false
        val commit = armed
        if (commit) onCommit()
        val from = pull
        settle?.cancel()
        if (!animated) pull = 0f
        else settle = scope.launch { animate(from, 0f, animationSpec = spring(dampingRatio = 0.9f, stiffness = 420f)) { v, _ -> pull = v } }
        return commit
    }

    internal val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            // Dragging back down while pulled: shrink the pull before the list scrolls.
            if (source != NestedScrollSource.UserInput || available.y <= 0f || pull <= 0f) return Offset.Zero
            return Offset(0f, relax(available.y))
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            // Up past the end (the list couldn't use it). Momentum from a fling never counts, only the finger.
            if (source != NestedScrollSource.UserInput || available.y >= 0f) return Offset.Zero
            return Offset(0f, -stretch(-available.y))
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (pull <= 0f) return Velocity.Zero
            release(animatedRelease)
            return available
        }
    }

    internal var animatedRelease = true

    companion object {
        const val RESISTANCE = 0.55f
        const val MAX_STRETCH = 1.35f
    }
}

@Composable
fun rememberPullNewChat(onNewChat: () -> Unit, reducedMotion: Boolean): PullNewChatState {
    val threshold = with(LocalDensity.current) { 76.dp.toPx() }
    val scope = rememberCoroutineScope()
    val state = remember(threshold) { PullNewChatState(threshold, scope) }
    val latest by rememberUpdatedState(onNewChat)
    state.onCommit = { latest() }
    state.animatedRelease = !reducedMotion
    return state
}

/** The ring above the composer: draws with the pull, then becomes the pencil button. Not focusable; the header has the real button. */
@Composable
fun PullNewChatIndicator(state: PullNewChatState, reducedMotion: Boolean, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    val armed = state.armed
    LaunchedEffect(armed) { if (armed) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    // The pop: a quick, springy overshoot when the line is crossed. With reduced motion it simply swaps.
    val fill by animateFloatAsState(if (armed) 1f else 0f,
        if (reducedMotion) tween(0) else spring(dampingRatio = 0.45f, stiffness = 700f), label = "fill")
    val p = state.progress
    if (state.pull <= 0.5f && fill < 0.01f) return
    Column(modifier
        .clearAndSetSemantics { }
        .graphicsLayer {
            alpha = (p * 1.6f).coerceIn(0f, 1f)
            translationY = if (reducedMotion) 0f else -state.pull * 0.35f
            val s = 0.7f + 0.3f * p; scaleX = s; scaleY = s
        }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(40.dp)) {
                val w = 2.5.dp.toPx()
                val r = size.minDimension / 2f - w
                drawCircle(Color.White.copy(alpha = 0.16f * (1f - fill)), r, style = Stroke(w))
                drawArc(Color.White.copy(alpha = 1f - fill), -90f, 360f * p, false,
                    topLeft = Offset(center.x - r, center.y - r), size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
                    style = Stroke(w, cap = StrokeCap.Round))
                // Overshoots past the ring on the pop, then settles to it.
                if (fill > 0f) drawCircle(GSend, (r + w / 2f) * fill)
            }
            if (fill > 0.05f) Icon(Icons.Rounded.Edit, null, tint = Color.White,
                modifier = Modifier.size(18.dp).graphicsLayer { alpha = fill.coerceIn(0f, 1f); scaleX = fill; scaleY = fill })
        }
        Spacer(Modifier.height(6.dp))
        Text("New chat", style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
            color = if (armed) Color.White else GHint, modifier = Modifier.padding(bottom = 4.dp))
    }
}
