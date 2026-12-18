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

/**
 * The voice light at the heart of the Live bar, shaped like Gemini's: a tall dark glass capsule with Nebula's
 * liquid light filling it from the bottom. The surface rolls as a soft wave, rises and brightens with the voice
 * (yours while you talk, Nebula's while it speaks), with a cream gloss along the crest; the edges are feathered.
 */
@Composable
fun VoiceBlob(level: Float, mic: Float, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "blob")
    val k by t.animateFloat(0f, 6.2832f, infiniteRepeatable(tween(4200, easing = LinearEasing)), label = "k")
    val lv by animateFloatAsState(maxOf(level, mic * 0.8f).coerceIn(0f, 1f), spring(dampingRatio = 0.6f, stiffness = 260f), label = "lv")
    val path = remember { androidx.compose.ui.graphics.Path() }
    Canvas(modifier.clip(CircleShape).background(Brush.verticalGradient(listOf(Color(0xFF24262E), Color(0xFF14161C), Color(0xFF0C0D12))))) {
        val w = size.width; val h = size.height
        val liquid = Brush.horizontalGradient(LiveColors.map { it })
        // feathered layers: wide and faint first, then the body
        for (layer in 0 until 9) {
            val lift = (8 - layer) * h * 0.022f
            val crest = h * (0.62f - 0.26f * lv) - lift
            path.reset(); path.moveTo(0f, h)
            var x = 0f
            while (x <= w + 4f) {
                val u = x / w
                val y = crest + sin(u * 6.2832f * 0.9f + k + layer * 0.4f) * h * (0.06f + 0.06f * lv) +
                    sin(u * 6.2832f * 1.7f - k * 1.6f) * h * 0.035f
                path.lineTo(x, y); x += w / 48f
            }
            path.lineTo(w, h); path.close()
            drawPath(path, liquid, alpha = if (layer == 8) 0.9f else 0.07f + 0.01f * layer)
        }
        // gloss: light along the crest and a cream core where the wave is highest
        val crest = h * (0.62f - 0.26f * lv)
        drawRect(Brush.verticalGradient(0f to Color.Transparent, ((crest - h * 0.08f) / h).coerceIn(0f, 1f) to Color.Transparent,
            (crest / h + 0.04f).coerceIn(0f, 1f) to Color(0xFFFAF7F2).copy(alpha = 0.32f + 0.25f * lv), 1f to Color.Transparent))
        drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.18f + 0.2f * lv), Color.Transparent),
            Offset(w * (0.5f + 0.18f * sin(k)), crest + h * 0.1f), w * 0.4f))
        // top reflection on the glass
        drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.07f), 0.18f to Color.Transparent))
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
            alpha = (a * 2f).coerceAtMost(1f); translationY = (1f - a) * 24.dp.toPx()
            scaleX = 0.9f + 0.1f * a; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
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
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MiniBtn(Icons.Rounded.Add, "Open Nebula", false, onOpen)
            MiniBtn(if (source == Live.Source.SCREEN) Icons.Rounded.StopScreenShare else Icons.Rounded.ScreenShare, "Share screen", source == Live.Source.SCREEN) {
                if (source == Live.Source.SCREEN) Live.setSource(Live.Source.NONE) else onShare()
            }
            VoiceBlob(level, if (muted) 0f else mic, Modifier.weight(1f).height(68.dp).clickable(none, null, onClick = onOpen))
            MiniBtn(if (muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, if (muted) "Unmute" else "Mute", muted) { Live.setMuted(!muted) }
            MiniBtn(Icons.Rounded.Close, "End Live", false) { Live.stop() }
        }
    }
}

/** Gemini's floating round button: near-black glass with a faint indigo rim; white when switched on. */
@Composable
private fun MiniBtn(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val bg by androidx.compose.animation.animateColorAsState(if (on) Color.White else Color(0xFF08080E), tween(200), label = "bg")
    val fg by androidx.compose.animation.animateColorAsState(if (on) Color.Black else Color.White, tween(200), label = "fg")
    Box(Modifier.size(52.dp).clip(CircleShape).background(bg)
        .background(Brush.radialGradient(listOf(Color.Transparent, Color(0xFF2E2B4A).copy(alpha = if (on) 0f else 0.9f)), radius = 90f))
        .clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = fg, modifier = Modifier.size(26.dp))
    }
}
