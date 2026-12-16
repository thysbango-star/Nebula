package com.nebula.assistant.voice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Room around the pill for its glow to spill into (the island's window is exactly this much bigger). */
const val ISLAND_GLOW_DP = 22f

/**
 * The call-up island, Gemini's layout in Nebula's own material: the liquid glass pill at the bottom,
 * Nebula's answer in a glass card above it, and "Share screen with Live" on top.
 * The pill's light follows the real conversation: your mic while listening, Nebula's voice while speaking.
 */
@Composable
fun CallIsland(onPlus: () -> Unit, onLive: (screen: Boolean) -> Unit, liveReady: Boolean) {
    val s by VoiceState.session.collectAsState()
    val blurOn by Glass.blur.collectAsState()
    val blur by animateFloatAsState(if (blurOn) 1f else 0f, spring(stiffness = Spring.StiffnessLow), label = "clarity")
    val reduced = rememberReducedMotion()
    val show = s.active && !s.gaming
    // Calm springs: settle without wobble. Reduced motion: a plain fade.
    val grow = spring<Float>(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
    val shrink = spring<Float>(dampingRatio = 1f, stiffness = Spring.StiffnessMedium)
    AnimatedVisibility(show,
        enter = if (reduced) fadeIn() else fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) +
            scaleIn(grow, initialScale = 0.82f, transformOrigin = TransformOrigin(0.5f, 1f)),
        exit = if (reduced) fadeOut() else fadeOut(shrink) +
            scaleOut(shrink, targetScale = 0.7f, transformOrigin = TransformOrigin(0.5f, 1f))) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = ISLAND_GLOW_DP.dp, bottom = ISLAND_GLOW_DP.dp)) {
            AnimatedVisibility(liveReady, enter = fadeIn(spring(stiffness = Spring.StiffnessLow)) +
                slideInVertically(spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessLow)) { it / 2 }) {
                Row(Modifier.padding(bottom = 10.dp).glassSurface(blur, 50.dp).clickable { onLive(true) }
                    .padding(horizontal = 15.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ScreenShare, null, tint = Color.White, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Share screen with Live", color = Color.White, fontSize = 14.sp)
                }
            }
            val answer = s.reply.takeIf { it.isNotBlank() && (s.phase == VoiceState.Phase.SPEAKING || s.phase == VoiceState.Phase.DONE || s.phase == VoiceState.Phase.ERROR) }
            AnimatedVisibility(answer != null,
                enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) + expandVertically(spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)),
                exit = fadeOut(spring(stiffness = Spring.StiffnessMedium)) + shrinkVertically(spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium))) {
                Text(answer.orEmpty(), color = Color.White, fontSize = 15.sp, lineHeight = 21.sp, maxLines = 6, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 10.dp).fillMaxWidth().glassSurface(blur, 26.dp)
                        .padding(horizontal = 18.dp, vertical = 16.dp))
            }

            val mood = s.phase.mood()
            LiquidGlassPill(mood, s.level, height = ISLAND_HEIGHT_DP.dp) { engine ->
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onPlus), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Add, "Open Nebula", tint = Color.White, modifier = Modifier.size(26.dp))
                }
                Box(Modifier.weight(1f).padding(start = 4.dp), contentAlignment = Alignment.CenterStart) {
                    when {
                        // Listening and you're talking but no words yet: show the voice itself.
                        mood == PillMood.LISTENING && s.transcript.isBlank() && s.level > 0.08f -> PillMeter(engine)
                        mood == PillMood.SPEAKING -> Row(verticalAlignment = Alignment.CenterVertically) {
                            PillMeter(engine, bars = 5); Spacer(Modifier.width(10.dp))
                            Text("Speaking", color = Color.White, fontSize = 17.sp)
                        }
                        else -> Text(when {
                            mood == PillMood.LISTENING && s.transcript.isNotBlank() -> s.transcript
                            mood == PillMood.PROCESSING -> s.transcript.ifBlank { "Just a sec…" }
                            mood == PillMood.LISTENING -> if (s.followUp) "Listening…" else "Ask Nebula"
                            else -> "Ask Nebula"
                        }, color = Color.White, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                val listening = mood == PillMood.LISTENING
                val ring by animateFloatAsState(if (listening) 1f + s.level.coerceIn(0f, 1f) * 0.35f else 1f,
                    spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium), label = "ring")
                val lit by animateFloatAsState(if (listening) 1f else 0f, spring(stiffness = Spring.StiffnessMediumLow), label = "lit")
                Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                    if (lit > 0.01f) Box(Modifier.size((40 * ring).dp).clip(CircleShape).background(Color(0xFF3D73FF).copy(alpha = 0.28f * lit)))
                    Box(Modifier.size(40.dp).clip(CircleShape)
                        .drawBehind {
                            // a lit glass bead while listening; just the icon otherwise
                            drawCircle(Brush.radialGradient(
                                0f to Color(0xFFB4CCFF).copy(alpha = lit), 0.45f to Color(0xFF4B84FF).copy(alpha = lit), 1f to Color(0xFF1F43C2).copy(alpha = lit),
                                center = Offset(size.width * 0.36f, size.height * 0.3f), radius = size.width * 0.85f))
                        }
                        .clickable { if (listening) VoiceState.onStop?.invoke() else VoiceState.onAgain?.invoke() }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Mic, if (listening) "Stop" else "Ask again", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                }
                if (liveReady) Box(Modifier.size(44.dp).clip(CircleShape).clickable { onLive(false) }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.GraphicEq, "Nebula Live", tint = Color.White, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.width(6.dp))
            }
        }
    }
}
