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
 * The voice light at the heart of the Live bar: a capsule of Nebula's gradient that brightens and swells with the
 * voice (yours while you talk, Nebula's while it speaks), and rests as a soft glow.
 */
@Composable
fun VoiceBlob(level: Float, mic: Float, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "blob")
    val k by t.animateFloat(0f, 6.2832f, infiniteRepeatable(tween(5200, easing = LinearEasing)), label = "k")
    val lv by animateFloatAsState(maxOf(level, mic * 0.8f).coerceIn(0f, 1f), spring(dampingRatio = 0.65f, stiffness = 420f), label = "lv")
    Canvas(modifier.clip(CircleShape).background(Color(0xFF0B0B10))) {
        val w = size.width; val h = size.height
        val glow = 0.55f + lv * 0.45f
        LiveColors.forEachIndexed { i, c ->
            val x = w * (0.12f + i * 0.19f) + sin(k + i * 1.3f) * w * 0.06f
            val r = h * (0.9f + lv * 0.9f + 0.12f * sin(k * 2 + i))
            val o = Offset(x, h * (0.95f - lv * 0.35f))
            drawCircle(Brush.radialGradient(listOf(c.copy(alpha = glow), c.copy(alpha = glow * 0.35f), Color.Transparent), o, r), r, o)
        }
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

/** Floating Live bar over other apps (Gemini-style): what was just said, then share/stop, the voice light, mute, end. */
@Composable
fun LiveMiniBar(onOpen: () -> Unit, onShare: () -> Unit) {
    val lines by Live.lines.collectAsState()
    val level by Live.level.collectAsState()
    val mic by Live.mic.collectAsState()
    val muted by Live.muted.collectAsState()
    val source by Live.source.collectAsState()
    val last = lines.lastOrNull()?.text?.takeLast(160)
    val none = remember { MutableInteractionSource() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ApprovalCard(Modifier.padding(bottom = 8.dp))
        if (!last.isNullOrBlank()) {
            Text(last, color = Color.White, fontSize = 14.sp, lineHeight = 19.sp, fontStyle = if (lines.last().who.startsWith("you")) FontStyle.Italic else FontStyle.Normal,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0xF0141418)).border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp))
            Spacer(Modifier.height(8.dp))
        }
        Row(Modifier.fillMaxWidth().clip(CircleShape).background(Color(0xF0141418)).border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MiniBtn(if (source == Live.Source.SCREEN) Icons.Rounded.StopScreenShare else Icons.Rounded.ScreenShare, "Screen", source == Live.Source.SCREEN) {
                if (source == Live.Source.SCREEN) Live.setSource(Live.Source.NONE) else onShare()
            }
            VoiceBlob(level, if (muted) 0f else mic, Modifier.weight(1f).height(44.dp).clickable(none, null, onClick = onOpen))
            MiniBtn(if (muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, "Mute", muted) { Live.setMuted(!muted) }
            Box(Modifier.size(44.dp).clip(CircleShape).background(Color(0xFFE5484D)).clickable { Live.stop() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "End Live", tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
    }
}

@Composable
private fun MiniBtn(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).background(if (on) Color.White else Color.White.copy(alpha = 0.1f)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = if (on) Color.Black else Color.White, modifier = Modifier.size(22.dp))
    }
}
