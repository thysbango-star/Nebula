package com.nebula.assistant.ui.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nebula.assistant.data.TaskStatus
import kotlin.math.cos
import kotlin.math.sin

val Pal: NebulaPalette @Composable get() = LocalPalette.current

/** Springy press feedback for anything tappable. */
fun Modifier.pressable(onClick: () -> Unit, enabled: Boolean = true): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.96f else 1f, spring(dampingRatio = 0.55f, stiffness = 600f), label = "press")
    this.graphicsLayer { scaleX = s; scaleY = s }.clickable(source, indication = null, enabled = enabled, onClick = onClick)
}

/** Liquid Glass: a soft shadow, a fill that is brighter at the top, and light catching the top edge. */
fun Modifier.glass(shape: Shape, elevation: Dp = 10.dp): Modifier = composed {
    val p = Pal
    this.shadow(elevation, shape, ambientColor = Color.Black.copy(alpha = if (p.dark) 0.5f else 0.10f),
        spotColor = Color.Black.copy(alpha = if (p.dark) 0.6f else 0.16f))
        .clip(shape)
        .background(Brush.verticalGradient(listOf(p.glassTop, p.glassBottom)))
        .border(1.dp, Brush.verticalGradient(listOf(p.edgeTop, p.edgeBottom)), shape)
}

/** The breathing glow behind Nebula's onboarding (now in the orb's blues). */
@Composable
fun EmberGlow(modifier: Modifier, intensity: Float = 1f, energy: Float = 0f) {
    val t = rememberInfiniteTransition(label = "glow")
    val a by t.animateFloat(0f, 6.2832f, infiniteRepeatable(tween(16000, easing = LinearEasing)), label = "a")
    val breathe by t.animateFloat(0.92f, 1.06f, infiniteRepeatable(tween(4200), RepeatMode.Reverse), label = "b")
    val p = Pal
    Canvas(modifier) {
        val c = Offset(size.width / 2, size.height / 2)
        val r = size.minDimension * 0.62f * breathe * (1f + 0.15f * energy)
        fun blob(color: Color, dx: Float, dy: Float, rad: Float, alpha: Float) {
            val o = c + Offset(dx, dy)
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = alpha * intensity), color.copy(alpha = 0f)), o, rad), rad, o)
        }
        blob(p.ruby, cos(a) * r * 0.22f, sin(a * 1.3f) * r * 0.18f + r * 0.08f, r * 1.0f, 0.75f)
        blob(p.flame, cos(a + 2f) * r * 0.25f, sin(a + 1f) * r * 0.2f, r * 0.85f, 0.85f)
        blob(p.ember, cos(a * 0.7f + 4f) * r * 0.2f, sin(a * 0.9f + 3f) * r * 0.22f - r * 0.1f, r * 0.62f, 0.9f)
        blob(p.gold, cos(a * 1.2f + 1f) * r * 0.12f, -r * 0.18f + sin(a) * r * 0.08f, r * 0.34f, 0.8f)
    }
}

/** Nebula's mark: the electric-blue orb, its sheen turning (fast while Nebula works). */
@Composable
fun NebulaMark(size: Dp, modifier: Modifier = Modifier, spinning: Boolean = false) {
    val t = rememberInfiniteTransition(label = "mark")
    val rot by t.animateFloat(0f, 360f, infiniteRepeatable(tween(if (spinning) 1400 else 9000, easing = LinearEasing)), label = "r")
    Canvas(modifier.size(size)) { drawOrb(rot) }
}

/** The big orb on Home: floats, breathes and glows. */
@Composable
fun HomeOrb(size: Dp, modifier: Modifier = Modifier, energy: Float = 0f) {
    val p = Pal
    val t = rememberInfiniteTransition(label = "orb")
    val rot by t.animateFloat(0f, 360f, infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "rot")
    val breathe by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2500), RepeatMode.Reverse), label = "breathe")
    val float by t.animateFloat(0f, 1f, infiniteRepeatable(tween(3000), RepeatMode.Reverse), label = "float")
    Box(modifier.size(size * 1.6f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size * 1.6f).graphicsLayer {
            val s = 1f + 0.08f * breathe + 0.1f * energy; scaleX = s; scaleY = s; alpha = 0.85f + 0.15f * breathe
        }) {
            val c = Offset(this.size.width / 2, this.size.height / 2)
            val r = this.size.minDimension / 2
            drawCircle(Brush.radialGradient(listOf(p.vivid.copy(alpha = if (p.dark) 0.45f else 0.26f), p.vivid.copy(alpha = 0f)), c, r), r, c)
        }
        Canvas(Modifier.size(size).graphicsLayer { translationY = -6.dp.toPx() * float }) { drawOrb(rot) }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawOrb(rot: Float) {
    val c = Offset(size.width / 2, size.height / 2)
    val r = size.minDimension / 2
    drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFA8C6FF), Color(0xFF1F6BFF), Color(0xFF0B2C96)),
        c + Offset(-r * 0.32f, -r * 0.44f), r * 1.55f), r, c)
    // The sheen: a slow sweep of light across the sphere.
    rotate(rot, c) {
        drawCircle(Brush.sweepGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.30f), Color.Transparent,
            Color(0xFF8CB4FF).copy(alpha = 0.32f), Color.Transparent), c), r, c)
    }
    // Depth at the lower right, and the specular highlight at the upper left.
    drawCircle(Brush.radialGradient(listOf(Color.Transparent, Color(0xFF041250).copy(alpha = 0.45f)), c + Offset(-r * 0.2f, -r * 0.25f), r * 1.2f), r, c)
    val h = c + Offset(-r * 0.36f, -r * 0.5f)
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.6f), Color.White.copy(alpha = 0f)), h, r * 0.34f), r * 0.34f, h)
}

@Composable
fun NCard(modifier: Modifier = Modifier, color: Color = Pal.surface, radius: Dp = 26.dp, onClick: (() -> Unit)? = null, content: @Composable BoxScope.() -> Unit) {
    val p = Pal
    val shape = RoundedCornerShape(radius)
    val glassy = color == p.surface || color == p.raised
    Box(modifier.then(if (onClick != null) Modifier.pressable(onClick) else Modifier)
        .then(if (glassy) Modifier.glass(shape) else Modifier.clip(shape).background(color).border(1.dp, p.line, shape)), content = content)
}

@Composable
fun Chip(label: String, selected: Boolean = false, icon: ImageVector? = null, onClick: () -> Unit) {
    val p = Pal
    val fg by animateColorAsState(if (selected) Color.White else p.text, tween(250), label = "chipFg")
    val shape = CircleShape
    Row(Modifier.pressable(onClick).heightIn(min = 40.dp)
        .then(if (selected) Modifier.shadow(8.dp, shape, spotColor = p.vivid.copy(alpha = 0.6f)).clip(shape).background(p.vivid) else Modifier.glass(shape, 6.dp))
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, tint = if (selected) Color.White else p.flame, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)) }
        Text(label, color = fg, style = MaterialTheme.typography.labelLarge)
    }
}

/** A small status pill: In progress (blue), Needs you (amber), Done (green), Failed (red). */
@Composable
fun StatusChip(status: TaskStatus) {
    val p = Pal
    val (bg, fg) = when (status) {
        TaskStatus.IN_PROGRESS -> p.blueTint to p.blueInk
        TaskStatus.REQUIRES_INPUT -> p.amberTint to p.amberInk
        TaskStatus.COMPLETED -> p.greenTint to p.greenInk
        TaskStatus.FAILED -> p.redTint to p.redInk
        TaskStatus.CANCELLED -> p.surface2 to p.dim
    }
    val label = if (status == TaskStatus.COMPLETED) "Done" else statusLabel(status)
    Text(label, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = fg,
        modifier = Modifier.clip(CircleShape).background(bg).padding(horizontal = 10.dp, vertical = 5.dp))
}

/** The ask bar: one glass pill. The blue button talks to Nebula, turns into Send as you type, and Stop while it works. */
@Composable
fun AskBar(
    value: String, onChange: (String) -> Unit, onSend: () -> Unit, onMic: () -> Unit,
    busy: Boolean, onStop: () -> Unit, placeholder: String = "Ask Nebula", modifier: Modifier = Modifier,
) {
    val p = Pal
    val shape = RoundedCornerShape(32.dp)
    Row(modifier.fillMaxWidth().heightIn(min = 64.dp).glass(shape, 14.dp).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
            if (value.isEmpty()) Text(placeholder, color = p.faint, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp))
            BasicTextField(value, onChange, textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.text, fontSize = 17.sp),
                cursorBrush = SolidColor(p.flame), maxLines = 5, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { onSend() }))
        }
        Spacer(Modifier.width(8.dp))
        val canSend = value.isNotBlank()
        val mode = when { busy -> 2; canSend -> 1; else -> 0 }
        val circle = CircleShape
        Box(Modifier.size(48.dp).pressable({ when (mode) { 2 -> onStop(); 1 -> onSend(); else -> onMic() } })
            .shadow(10.dp, circle, spotColor = p.vivid.copy(alpha = 0.7f)).clip(circle)
            .background(if (mode == 2) p.text else p.vivid), contentAlignment = Alignment.Center) {
            AnimatedContent(mode, transitionSpec = {
                (fadeIn(tween(160)) + scaleIn(initialScale = 0.6f)) togetherWith (fadeOut(tween(120)) + scaleOut(targetScale = 0.6f))
            }, label = "askBtn") { m ->
                Icon(when (m) { 2 -> Icons.Rounded.Stop; 1 -> Icons.Rounded.ArrowUpward; else -> Icons.Rounded.GraphicEq },
                    when (m) { 2 -> "Stop"; 1 -> "Send"; else -> "Talk to Nebula" },
                    tint = if (m == 2) p.bg else Color.White, modifier = Modifier.size(24.dp))
            }
        }
    }
}

data class KindStyle(val icon: ImageVector, val color: Color)

@Composable
fun kindStyle(kind: String): KindStyle {
    val p = Pal
    return when (kind) {
        "message" -> KindStyle(Icons.Rounded.Call, p.pink)
        "document" -> KindStyle(Icons.Rounded.Description, p.violet)
        "screen" -> KindStyle(Icons.Rounded.TouchApp, p.orange)
        "web" -> KindStyle(Icons.Rounded.Language, p.blue)
        "phone" -> KindStyle(Icons.Rounded.PhoneAndroid, p.teal)
        else -> KindStyle(Icons.Rounded.AutoAwesome, p.flame)
    }
}

@Composable
fun KindIcon(kind: String, size: Dp = 44.dp) {
    val s = kindStyle(kind)
    val p = Pal
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.35f)).background(p.blueTint), contentAlignment = Alignment.Center) {
        Icon(s.icon, null, tint = p.blueInk, modifier = Modifier.size(size * 0.5f))
    }
}

/** Right-hand status mark on task rows: spinner, needs-you, done tick, failed cross. */
@Composable
fun StatusMark(status: TaskStatus, progress: Float, size: Dp = 26.dp) {
    val p = Pal
    val t = rememberInfiniteTransition(label = "status")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spin")
    val pulse by t.animateFloat(0.55f, 1f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "pulse")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        when (status) {
            TaskStatus.IN_PROGRESS -> Canvas(Modifier.size(size)) {
                val s = 2.5.dp.toPx()
                drawArc(p.line, 0f, 360f, false, style = Stroke(s))
                drawArc(p.gradient, -90f, 360f * progress.coerceAtLeast(0.08f), false, style = Stroke(s, cap = StrokeCap.Round))
                drawArc(p.flame.copy(alpha = 0.5f), spin, 50f, false, style = Stroke(s, cap = StrokeCap.Round))
            }
            TaskStatus.REQUIRES_INPUT -> Box(Modifier.size(size).graphicsLayer { scaleX = 0.9f + 0.1f * pulse; scaleY = 0.9f + 0.1f * pulse }
                .clip(CircleShape).background(p.warn), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PriorityHigh, "Needs you", tint = Color.White, modifier = Modifier.size(size * 0.6f))
            }
            TaskStatus.COMPLETED -> Box(Modifier.size(size).clip(CircleShape).background(p.text), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Check, "Completed", tint = p.bg, modifier = Modifier.size(size * 0.62f))
            }
            TaskStatus.FAILED -> Box(Modifier.size(size).clip(CircleShape).background(p.bad), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "Failed", tint = Color.White, modifier = Modifier.size(size * 0.6f))
            }
            TaskStatus.CANCELLED -> Box(Modifier.size(size).clip(CircleShape).border(2.dp, p.faint, CircleShape))
        }
    }
}

/** A step's mark: tick (verified), amber "!" (done but not confirmed), spinner, cross, or an empty ring. */
@Composable
fun StepMark(status: com.nebula.assistant.data.StepStatus, verified: Boolean, size: Dp = 24.dp) {
    val p = Pal
    val t = rememberInfiniteTransition(label = "step")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spin")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        when (status) {
            com.nebula.assistant.data.StepStatus.DONE -> Box(Modifier.size(size).clip(CircleShape).background(if (verified) p.greenTint else p.amberTint),
                contentAlignment = Alignment.Center) {
                Icon(if (verified) Icons.Rounded.Check else Icons.Rounded.PriorityHigh, if (verified) "Verified" else "Not confirmed",
                    tint = if (verified) p.greenInk else p.amberInk, modifier = Modifier.size(size * 0.6f))
            }
            com.nebula.assistant.data.StepStatus.FAILED -> Box(Modifier.size(size).clip(CircleShape).background(p.redTint), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "Failed", tint = p.redInk, modifier = Modifier.size(size * 0.6f))
            }
            com.nebula.assistant.data.StepStatus.RUNNING -> Canvas(Modifier.size(size * 0.84f)) {
                val w = 2.5.dp.toPx()
                drawArc(p.blueTint, 0f, 360f, false, style = Stroke(w))
                drawArc(p.blueInk, spin, 90f, false, style = Stroke(w, cap = StrokeCap.Round))
            }
            else -> Box(Modifier.size(size * 0.84f).clip(CircleShape).border(2.dp, p.line, CircleShape))
        }
    }
}

fun statusLabel(s: TaskStatus) = when (s) {
    TaskStatus.IN_PROGRESS -> "In progress"; TaskStatus.REQUIRES_INPUT -> "Needs you"; TaskStatus.COMPLETED -> "Completed"
    TaskStatus.FAILED -> "Failed"; TaskStatus.CANCELLED -> "Cancelled"
}

/** Three breathing dots for "thinking". */
@Composable
fun ThinkingDots(color: Color) {
    val t = rememberInfiniteTransition(label = "dots")
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val a by t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(520, delayMillis = i * 160), RepeatMode.Reverse), label = "d$i")
            Box(Modifier.size(7.dp).graphicsLayer { alpha = a; scaleX = 0.7f + 0.3f * a; scaleY = 0.7f + 0.3f * a }.clip(CircleShape).background(color))
        }
    }
}

@Composable
fun FadeScale(visible: Boolean, content: @Composable () -> Unit) =
    AnimatedVisibility(visible, enter = fadeIn(tween(220)) + scaleIn(initialScale = 0.9f), exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.9f)) { content() }
