package com.nebula.assistant.voice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The call-up island: Gemini puts its assistant in a dark pill at the bottom of the screen, and so does Nebula.
 *  + opens Nebula · what you're saying (or "Ask Nebula") · the mic · the voice light that switches to Live.
 * Nebula's answer appears in a card above it, and "Share screen with Live" sits on top, like Gemini.
 */
@Composable
fun CallIsland(onPlus: () -> Unit, onLive: (screen: Boolean) -> Unit, liveReady: Boolean) {
    val s by VoiceState.session.collectAsState()
    val show = s.active && !s.gaming
    AnimatedVisibility(show,
        enter = fadeIn(tween(160)) + scaleIn(spring(dampingRatio = 0.62f, stiffness = 420f), initialScale = 0.72f) + slideInVertically(spring(dampingRatio = 0.8f)) { it / 3 },
        exit = fadeOut(tween(220)) + scaleOut(tween(240), targetScale = 0.85f) + slideOutVertically(tween(240)) { it / 3 }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
            // Share screen with Live (Gemini shows this chip above the island)
            AnimatedVisibility(liveReady, enter = fadeIn(tween(300, delayMillis = 700)) + slideInVertically(tween(380, delayMillis = 700)) { it }) {
                Row(Modifier.padding(bottom = 10.dp).clip(CircleShape).background(Color(0xF2151519)).border(1.dp, Color.White.copy(alpha = 0.1f), CircleShape)
                    .clickable { onLive(true) }.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ScreenShare, null, tint = Color.White, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Share screen with Live", color = Color.White, fontSize = 14.sp)
                }
            }
            // Nebula's answer
            val answer = s.reply.takeIf { it.isNotBlank() && (s.phase == VoiceState.Phase.SPEAKING || s.phase == VoiceState.Phase.DONE || s.phase == VoiceState.Phase.ERROR) }
            AnimatedVisibility(answer != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                Text(answer.orEmpty(), color = Color.White, fontSize = 15.sp, lineHeight = 21.sp, maxLines = 6, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Color(0xF2151519))
                        .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(24.dp)).padding(horizontal = 18.dp, vertical = 14.dp))
            }
            // the island
            Row(Modifier.fillMaxWidth().height(ISLAND_HEIGHT_DP.dp).shadow(18.dp, CircleShape, ambientColor = Color(0xFF8B7CFF), spotColor = Color(0xFF8B7CFF))
                .clip(CircleShape).background(Color(0xFF111116)).border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onPlus), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Add, "Open Nebula", tint = Color.White, modifier = Modifier.size(26.dp))
                }
                val words = when {
                    s.phase == VoiceState.Phase.LISTENING && s.transcript.isNotBlank() -> s.transcript
                    s.phase == VoiceState.Phase.THINKING -> s.transcript.ifBlank { "Thinking…" }
                    s.phase == VoiceState.Phase.LISTENING -> if (s.followUp) "Listening…" else "Ask Nebula"
                    else -> "Ask Nebula"
                }
                Text(words, color = if (words == "Ask Nebula") Color.White else Color.White.copy(alpha = 0.92f), fontSize = 18.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 2.dp))
                val listening = s.phase == VoiceState.Phase.LISTENING
                val ring by animateFloatAsState(if (listening) 1f + s.level.coerceIn(0f, 1f) * 0.35f else 1f, spring(dampingRatio = 0.6f), label = "ring")
                Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                    if (listening) Box(Modifier.size((44 * ring).dp).clip(CircleShape).background(Color(0xFF3D7BFF).copy(alpha = 0.25f)))
                    Box(Modifier.size(42.dp).clip(CircleShape).background(if (listening) Color(0xFF3D7BFF) else Color.White.copy(alpha = 0.12f))
                        .clickable { if (listening) VoiceState.onStop?.invoke() else VoiceState.onAgain?.invoke() }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Mic, if (listening) "Stop" else "Ask again", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                }
                if (liveReady) Box(Modifier.size(44.dp).clip(CircleShape).clickable { onLive(false) }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.GraphicEq, "Nebula Live", tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}
