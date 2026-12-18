package com.nebula.assistant.live

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.animateContentSize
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
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin

/** Nebula's gradient, used for the voice light in Live. */
val LiveColors = listOf(Color(0xFF1D5CE0), Color(0xFF9CC6F6), Color(0xFFFAF7F2), Color(0xFFDE975E), Color(0xFFF0631A))

/** Live's mood for the Liquid Engine, from what Nebula is doing. */
@Composable
fun liveMood(): com.nebula.assistant.voice.LiquidEngine.Mood {
    val coin by com.nebula.assistant.rovian.Coin.state.collectAsState()
    return when (coin) {
        com.nebula.assistant.rovian.CoinState.THINKING, com.nebula.assistant.rovian.CoinState.TOOL_EXECUTION -> com.nebula.assistant.voice.LiquidEngine.Mood.THINKING
        com.nebula.assistant.rovian.CoinState.RESPONDING -> com.nebula.assistant.voice.LiquidEngine.Mood.SPEAKING
        else -> com.nebula.assistant.voice.LiquidEngine.Mood.LISTENING
    }
}

/**
 * The voice light at the heart of the Live bar: a dark, matte glass capsule with the Nebula Liquid Engine flowing
 * inside it, filling from the bottom and rising and brightening with the voice (yours, then Nebula's).
 */
@Composable
fun VoiceBlob(level: Float, mic: Float, modifier: Modifier = Modifier) {
    val lv = maxOf(level, mic * 0.8f).coerceIn(0f, 1f)
    val liquid = com.nebula.assistant.voice.rememberLiquid(liveMood(), lv, fill = 0.42f + 0.3f * lv)
    Box(modifier.clip(CircleShape).background(Brush.verticalGradient(listOf(Color(0xFF24262E), Color(0xFF14161C), Color(0xFF0C0D12))))) {
        com.nebula.assistant.voice.LiquidSurface(liquid, Modifier.matchParentSize())
        // matte glass on top: a soft reflection along the upper edge
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.08f), 0.22f to Color.Transparent)))
    }
}

/** Live wants to send a message or call: your yes is needed. Say "yes" or tap. */
@Composable
fun ApprovalCard(modifier: Modifier = Modifier) {
    val a by Live.approval.collectAsState()
    val ap = a ?: return
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0xF21E1E22)).border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp)).padding(16.dp)) {
        Text(ap.question, color = Color.White, fontSize = 15.sp, lineHeight = 21.sp)
        Text("Say \u201Cyes\u201D or tap", color = Color.White.copy(alpha = 0.55f), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(ap.yes, color = Color.Black, fontSize = 15.sp, modifier = Modifier.clip(CircleShape).background(Color.White).clickable { Live.answer(true) }.padding(horizontal = 20.dp, vertical = 10.dp))
            Text("Cancel", color = Color.White, fontSize = 15.sp, modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable { Live.answer(false) }.padding(horizontal = 20.dp, vertical = 10.dp))
        }
    }
}

/**
 * Floating Live bar over other apps, laid out like Gemini's: separate floating round buttons around a tall liquid
 * capsule (+ open Nebula · share screen · the voice light · mute · end), with what was just said in a card above.
 */
@Composable
fun LiveMiniBar(onOpen: () -> Unit, onShare: () -> Unit) {
    val lines by Live.lines.collectAsState()
    val level by Live.level.collectAsState()
    val mic by Live.mic.collectAsState()
    val muted by Live.muted.collectAsState()
    val source by Live.source.collectAsState()
    val last = lines.lastOrNull()?.text?.takeLast(160)
    val none = remember { MutableInteractionSource() }
    // Arrives like the call-up pill: rises a little, widens and fades in on a spring, each time it's shown.
    val shownNow by Live.minimized.collectAsState()
    val appear = remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(shownNow) {
        if (shownNow) { appear.snapTo(0f); kotlinx.coroutines.delay(40); appear.animateTo(1f, spring(dampingRatio = 0.76f, stiffness = 360f)) }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).graphicsLayer {
            val a = appear.value
            alpha = (a * 3f).coerceAtMost(1f); translationY = (1f - a) * 10.dp.toPx()
        }, horizontalAlignment = Alignment.CenterHorizontally) {
        ApprovalCard(Modifier.padding(bottom = 8.dp))
        androidx.compose.animation.AnimatedVisibility(!last.isNullOrBlank(),
            enter = androidx.compose.animation.fadeIn(tween(220)) + androidx.compose.animation.expandVertically(spring(dampingRatio = 0.85f, stiffness = 420f), expandFrom = Alignment.Bottom),
            exit = androidx.compose.animation.fadeOut(tween(160)) + androidx.compose.animation.shrinkVertically(tween(200), shrinkTowards = Alignment.Bottom)) {
            Text(last.orEmpty(), color = Color.White, fontSize = 15.sp, lineHeight = 21.sp,
                fontStyle = if (lines.lastOrNull()?.who?.startsWith("you") == true) FontStyle.Italic else FontStyle.Normal,
                modifier = Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xF2141418))
                    .animateContentSize(spring(dampingRatio = 0.9f, stiffness = 500f)).padding(horizontal = 18.dp, vertical = 14.dp))
        }
        // Morph from the call-up pill: the capsule starts at the pill's width and narrows while the round buttons
        // spring out from behind it, the inner ones first.
        val a = appear.value
        fun Modifier.out(slot: Float) = graphicsLayer {
            val k = (a * 1.15f - kotlin.math.abs(slot) * 0.08f).coerceIn(0f, 1f)
            translationX = -slot * (1f - k) * 64.dp.toPx(); alpha = k; scaleX = 0.6f + 0.4f * k; scaleY = 0.6f + 0.4f * k
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MiniBtn(Icons.Rounded.Add, "Open Nebula", false, Modifier.out(-2f), onOpen)
            MiniBtn(if (source == Live.Source.SCREEN) Icons.Rounded.StopScreenShare else Icons.Rounded.ScreenShare, "Share screen", source == Live.Source.SCREEN, Modifier.out(-1f)) {
                if (source == Live.Source.SCREEN) Live.setSource(Live.Source.NONE) else onShare()
            }
            VoiceBlob(level, if (muted) 0f else mic, Modifier.weight(1f).height(68.dp)
                .graphicsLayer { scaleX = 1f + 0.85f * (1f - a) }.clickable(none, null, onClick = onOpen))
            MiniBtn(if (muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, if (muted) "Unmute" else "Mute", muted, Modifier.out(1f)) { Live.setMuted(!muted) }
            MiniBtn(Icons.Rounded.Close, "End Live", false, Modifier.out(2f)) { Live.stop() }
        }
    }
}

/** Gemini's floating round button: near-black glass with a faint indigo rim; white when switched on. */
@Composable
private fun MiniBtn(icon: ImageVector, label: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val bg by androidx.compose.animation.animateColorAsState(if (on) Color.White else Color(0xFF08080E), tween(200), label = "bg")
    val fg by androidx.compose.animation.animateColorAsState(if (on) Color.Black else Color.White, tween(200), label = "fg")
    Box(modifier.size(52.dp).clip(CircleShape).background(bg)
        .background(Brush.radialGradient(listOf(Color.Transparent, Color(0xFF2E2B4A).copy(alpha = if (on) 0f else 0.9f)), radius = 90f))
        .clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = fg, modifier = Modifier.size(26.dp))
    }
}
