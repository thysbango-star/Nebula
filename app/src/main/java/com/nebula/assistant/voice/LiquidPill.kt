package com.nebula.assistant.voice

import android.database.ContentObserver
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/*
 * Nebula's liquid glass pill.
 *
 * Everything is drawn live, every frame, from the conversation itself — no images, no video:
 *   1. a soft shadow underneath, so the pill sits above the screen;
 *   2. a diffuse coloured glow that spills past the pill's edges;
 *   3. dark frosted glass (see-through over a really blurred screen where Android allows it, denser where it doesn't);
 *   4. five light fields — electric blue, royal cobalt, cyan, a little violet — each drifting on its own paths;
 *   5. cyan-white light pooled along the bottom edge, its top boundary gently rippling (that ripple is the voice);
 *   6. a travelling highlight while Nebula is working something out;
 *   7. fine reflections along the top edge, like light catching curved glass.
 * Motion follows the voice session: slow at rest, moved by your voice, quickening while processing, pulsing with Nebula's voice.
 */

/** Is the screen behind the pill really blurred right now? Set by the overlay that owns the windows. */
object Glass {
    val blur = MutableStateFlow(false)
}

enum class PillMood { IDLE, LISTENING, PROCESSING, SPEAKING }

fun VoiceState.Phase.mood() = when (this) {
    VoiceState.Phase.LISTENING -> PillMood.LISTENING
    VoiceState.Phase.THINKING -> PillMood.PROCESSING
    VoiceState.Phase.SPEAKING -> PillMood.SPEAKING
    else -> PillMood.IDLE
}

/** Android's "Remove animations" (animator duration scale 0), followed live. */
@Composable
fun rememberReducedMotion(): Boolean {
    val ctx = LocalContext.current
    fun read() = Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    var reduced by remember { mutableStateOf(read()) }
    DisposableEffect(Unit) {
        val obs = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(self: Boolean) { reduced = read() } }
        ctx.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, obs)
        onDispose { ctx.contentResolver.unregisterContentObserver(obs) }
    }
    return reduced
}

/**
 * The motion state of one pill. Every value eases toward its target each frame (exponential approach),
 * so any change of state — including one halfway through another — flows instead of jumping.
 */
class PillEngine {
    /** Bumped every frame; drawing reads it so only the drawing redoes, nothing recomposes. */
    var tick by mutableIntStateOf(0)
        private set
    var time = 0f          // the light fields' clock; runs faster or slower, never jumps
        private set
    var sweep = 0f         // travelling highlight, 0..1 across the pill
        private set
    var level = 0f         // voice level: quick to rise, slow to fall, like a VU needle
        private set
    var energy = 0.2f      // how bright and big the light fields are
        private set
    var glow = 0.22f       // how far light spills outside the pill
        private set
    var think = 0f         // processing look
        private set
    var wave = 0f          // ripple height of the lower edge
        private set
    var pulse = 0f         // short swells on syllables while Nebula speaks
        private set
    private var speed = 0.25f
    private var lastRaw = 0f

    fun step(dt: Float, mood: PillMood, raw: Float, reduced: Boolean) {
        val l = raw.coerceIn(0f, 1f)
        level = ease(level, l, if (l > level) 16f else 5f, dt)
        val onset = (l - lastRaw).coerceAtLeast(0f); lastRaw = l
        pulse = maxOf(pulse * exp(-5f * dt), if (mood == PillMood.SPEAKING) (onset * 2.2f).coerceAtMost(0.6f) else 0f)
        val (tEnergy, tSpeed, tGlow) = when (mood) {
            PillMood.IDLE -> Triple(0.2f, 0.22f, 0.2f)
            PillMood.LISTENING -> Triple(0.3f + level * 0.7f, 0.4f + level * 1.4f, 0.3f + level * 0.6f)
            PillMood.PROCESSING -> Triple(0.58f, 1.25f, 0.48f)
            PillMood.SPEAKING -> Triple(0.34f + level * 0.5f, 0.5f + level * 0.9f, 0.32f + level * 0.45f + pulse * 0.4f)
        }
        energy = ease(energy, tEnergy, 4f, dt)
        glow = ease(glow, tGlow, 5f, dt)
        speed = ease(speed, tSpeed, 2.5f, dt)
        think = ease(think, if (mood == PillMood.PROCESSING) 1f else 0f, 3.5f, dt)
        wave = ease(wave, if (mood == PillMood.LISTENING || mood == PillMood.SPEAKING) level else 0f, 9f, dt)
        if (!reduced) {
            time += dt * speed
            sweep = (sweep + dt * (0.32f + 0.2f * think)) % 1f
        }
        tick++
    }

    private fun ease(v: Float, target: Float, rate: Float, dt: Float) = v + (target - v) * (1f - exp(-rate * dt))

    // drawing scratch, reused every frame (no per-frame allocation for the heavy parts)
    internal val wavePath = Path()
    internal val capsule = Path()
    internal var built = Size.Zero
    internal val matrix = Matrix()
    internal var density = 0f
    internal val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal var glowShader: LinearGradient? = null
}

private class Field(
    val color: Color, val alpha: Float,
    val y0: Float, val r0: Float, val stretch: Float,
    // two incommensurate sine paths per axis, so no field ever repeats in step with another
    val ax: Float, val fx: Float, val px: Float, val bx: Float, val gx: Float, val qx: Float,
    val ay: Float, val fy: Float, val py: Float, val fr: Float,
)

private val ELECTRIC = Color(0xFF2F6BFF)
private val COBALT = Color(0xFF1F3FD6)
private val CYAN = Color(0xFF3FD8FF)
private val VIOLET = Color(0xFF7B5CFF)
private val ICE = Color(0xFFE6FBFF)

private val FIELDS = listOf(
    Field(ELECTRIC, 0.85f, 0.78f, 1.25f, 2.1f, 0.34f, 0.71f, 0.0f, 0.10f, 1.37f, 2.0f, 0.10f, 0.93f, 1.1f, 0.61f),
    Field(COBALT, 0.95f, 0.55f, 1.45f, 2.5f, 0.30f, 0.47f, 2.1f, 0.12f, 1.13f, 0.4f, 0.14f, 0.67f, 2.9f, 0.43f),
    Field(CYAN, 0.7f, 0.92f, 0.95f, 1.9f, 0.38f, 0.89f, 4.2f, 0.08f, 1.71f, 3.3f, 0.08f, 1.19f, 0.3f, 0.77f),
    Field(VIOLET, 0.42f, 0.4f, 1.05f, 2.2f, 0.28f, 0.59f, 5.3f, 0.09f, 1.29f, 1.1f, 0.12f, 0.83f, 4.4f, 0.52f),
    Field(ELECTRIC, 0.55f, 1.0f, 0.85f, 2.6f, 0.36f, 1.03f, 1.6f, 0.07f, 1.91f, 5.0f, 0.06f, 1.41f, 3.6f, 0.9f),
)

/**
 * The pill. [level] is the live voice level (the mic while listening, Nebula's playback while speaking).
 * Content sits on the glass; [content] gets the engine so its own meters can move with the same light.
 */
@Composable
fun LiquidGlassPill(
    mood: PillMood,
    level: Float,
    modifier: Modifier = Modifier,
    height: Dp = 64.dp,
    content: @Composable RowScope.(PillEngine) -> Unit,
) {
    val reduced = rememberReducedMotion()
    val engine = remember { PillEngine() }
    val moodNow by rememberUpdatedState(mood)
    val levelNow by rememberUpdatedState(level)
    val reducedNow by rememberUpdatedState(reduced)
    LaunchedEffect(engine) {
        var last = 0L
        while (true) withFrameNanos { now ->
            val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            engine.step(dt, moodNow, levelNow, reducedNow)
        }
    }
    val blurOn by Glass.blur.collectAsState()
    val clarity by androidx.compose.animation.core.animateFloatAsState(if (blurOn) 1f else 0f, androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessLow), label = "clarity")
    Row(
        modifier.fillMaxWidth().height(height)
            .drawBehind { engine.tick; drawLiquidGlass(engine, clarity, reduced) }
            .clip(CircleShape)
            .drawWithContent { drawContent(); drawReflections(engine) },
        verticalAlignment = Alignment.CenterVertically,
    ) { content(engine) }
}

private fun DrawScope.drawLiquidGlass(e: PillEngine, clarity: Float, reduced: Boolean) {
    val w = size.width; val h = size.height; val r = h / 2f
    if (e.built != size || e.density != density) {
        e.built = size; e.density = density
        e.capsule.reset(); e.capsule.addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(r)))
        e.shadowPaint.maskFilter = BlurMaskFilter(18.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
        e.glowPaint.maskFilter = BlurMaskFilter(24.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
        e.edgePaint.maskFilter = BlurMaskFilter(5.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
        e.glowShader = LinearGradient(0f, 0f, w * 1.2f, 0f,
            intArrayOf(COBALT.toArgb(), CYAN.toArgb(), ELECTRIC.toArgb(), VIOLET.toArgb(), COBALT.toArgb()),
            floatArrayOf(0f, 0.28f, 0.52f, 0.78f, 1f), Shader.TileMode.MIRROR)
        e.edgePaint.shader = LinearGradient(0f, h * 0.42f, 0f, h,
            intArrayOf(CYAN.copy(alpha = 0f).toArgb(), CYAN.copy(alpha = 0.5f).toArgb(), ICE.copy(alpha = 0.78f).toArgb()),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
    }
    val t = e.time
    drawIntoCanvas { c ->
        val nc = c.nativeCanvas
        // 1. shadow: the pill is lifted off the screen
        e.shadowPaint.color = android.graphics.Color.argb((0.42f * 255).toInt(), 0, 0, 10)
        nc.drawRoundRect(6.dp.toPx(), h * 0.3f, w - 6.dp.toPx(), h + 12.dp.toPx(), r, r, e.shadowPaint)
        // 2. diffuse glow, colours slowly sliding along it, brightest below the pill
        e.matrix.setTranslate(-(t * 0.18f % 1f) * w * 2.4f, 0f)
        e.glowShader?.setLocalMatrix(e.matrix)
        e.glowPaint.shader = e.glowShader
        e.glowPaint.alpha = (e.glow.coerceIn(0f, 1f) * 0.85f * 255).toInt()
        nc.drawRoundRect(-2.dp.toPx(), h * 0.35f, w + 2.dp.toPx(), h + 10.dp.toPx(), r, r, e.glowPaint)
        e.glowPaint.alpha = (e.glow.coerceIn(0f, 1f) * 0.35f * 255).toInt()
        nc.drawRoundRect(0f, -2.dp.toPx(), w, h, r, r, e.glowPaint)
    }
    clipPath(e.capsule) {
        // 3. frosted glass: see-through over a blurred screen; denser (with a faint frost at the top) where blur isn't available
        drawRect(Brush.verticalGradient(listOf(
            lerp(Color(0xFF1A1E34).copy(alpha = 0.9f), Color(0xFF161A30).copy(alpha = 0.52f), clarity),
            lerp(Color(0xFF090B17).copy(alpha = 0.96f), Color(0xFF0A0C1A).copy(alpha = 0.7f), clarity))))
        drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.06f * (1f - clarity)), 0.5f to Color.Transparent))

        // 4. light fields, each on its own drifting path; additive so they mix like light, not paint
        FIELDS.forEach { f ->
            val x = w * (0.5f + f.ax * sin(t * f.fx + f.px) + f.bx * sin(t * f.gx + f.qx))
            val y = h * (f.y0 + f.ay * sin(t * f.fy + f.py))
            val rad = h * (f.r0 + 0.18f * sin(t * f.fr + f.px)) * (0.8f + e.energy * 0.6f)
            val a = (f.alpha * e.energy).coerceIn(0f, 1f)
            scale(f.stretch, 1f, pivot = Offset(x, y)) {
                drawCircle(Brush.radialGradient(
                    0f to f.color.copy(alpha = a), 0.45f to f.color.copy(alpha = a * 0.38f), 1f to Color.Transparent,
                    center = Offset(x, y), radius = rad), radius = rad, center = Offset(x, y), blendMode = BlendMode.Plus)
            }
        }

        // 6. processing: a highlight travelling along the pill
        if (e.think > 0.01f) {
            val sx = (-0.2f + (if (reduced) 0.5f else e.sweep) * 1.4f) * w
            val rad = h * 0.62f
            scale(3.2f, 1f, pivot = Offset(sx, h * 0.82f)) {
                drawCircle(Brush.radialGradient(
                    0f to ICE.copy(alpha = 0.5f * e.think), 0.35f to CYAN.copy(alpha = 0.32f * e.think), 1f to Color.Transparent,
                    center = Offset(sx, h * 0.82f), radius = rad), radius = rad, center = Offset(sx, h * 0.82f), blendMode = BlendMode.Plus)
            }
        }

        // 5. cyan-white light pooled at the bottom; its rippling top edge carries the voice
        val amp = (0.04f + e.wave * 0.2f) * (if (reduced) 0.45f else 1f) * h
        val base = h * (0.74f - 0.08f * e.energy)
        val p = e.wavePath; p.reset(); p.moveTo(0f, h)
        val n = 28
        for (i in 0..n) {
            val u = i / n.toFloat()
            val y = base - amp * (0.5f * sin(u * 2f * PI.toFloat() * 1.3f + t * 2.1f) +
                0.3f * sin(u * 2f * PI.toFloat() * 2.7f - t * 1.6f + 1f) +
                0.2f * sin(u * 2f * PI.toFloat() * 4.1f + t * 3.3f + 2f))
            p.lineTo(u * w, y)
        }
        p.lineTo(w, h); p.close()
        drawIntoCanvas { c ->
            e.edgePaint.alpha = ((0.5f + 0.5f * e.glow + e.pulse * 0.3f).coerceIn(0f, 1f) * 255).toInt()
            c.nativeCanvas.drawPath(p.asAndroidPath(), e.edgePaint)
        }
    }
}

/** 7. Reflections: light catching the curved top of the glass, and a soft streak that drifts slowly. */
private fun DrawScope.drawReflections(e: PillEngine) {
    val w = size.width; val h = size.height; val r = h / 2f
    val inset = 0.75.dp.toPx()
    drawRoundRect(
        Brush.verticalGradient(0f to Color.White.copy(alpha = 0.34f), 0.28f to Color.White.copy(alpha = 0.08f), 0.55f to Color.Transparent),
        topLeft = Offset(inset, inset), size = Size(w - inset * 2, h - inset * 2), cornerRadius = CornerRadius(r - inset),
        style = Stroke(1.dp.toPx()))
    val cx = w * (0.32f + 0.06f * sin(e.time * 0.35f))
    drawRoundRect(
        Brush.horizontalGradient(0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.16f), 1f to Color.Transparent,
            startX = cx - w * 0.28f, endX = cx + w * 0.28f),
        topLeft = Offset(cx - w * 0.28f, 2.5.dp.toPx()), size = Size(w * 0.56f, 2.5.dp.toPx()), cornerRadius = CornerRadius(2.dp.toPx()))
}

/** A small voice meter that moves with the pill's own smoothed level, for the middle of the pill. */
@Composable
fun PillMeter(engine: PillEngine, modifier: Modifier = Modifier, bars: Int = 9) {
    Box(modifier.size(width = (bars * 7).dp, height = 26.dp).drawBehind {
        engine.tick
        val gap = size.width / bars
        val bw = 3.dp.toPx()
        for (i in 0 until bars) {
            val mid = 1f - kotlin.math.abs(i - (bars - 1) / 2f) / ((bars - 1) / 2f)
            val hh = (4.dp.toPx() + engine.level * size.height * mid * (0.6f + 0.4f * kotlin.math.abs(sin(engine.time * 6f + i * 1.3f))))
                .coerceAtMost(size.height)
            val x = gap * i + gap / 2f - bw / 2f
            drawRoundRect(Color.White.copy(alpha = 0.55f + 0.45f * mid), Offset(x, (size.height - hh) / 2f), Size(bw, hh), CornerRadius(bw / 2f))
        }
    })
}

/** Static glass for the chips and the answer card: same material as the pill, without the moving light. */
fun Modifier.glassSurface(clarity: Float, radius: Dp): Modifier = this
    .drawBehind {
        val r = radius.toPx()
        drawRoundRect(Color.Black.copy(alpha = 0.28f), Offset(0f, 4.dp.toPx()), size, CornerRadius(r))
    }
    .clip(androidx.compose.foundation.shape.RoundedCornerShape(radius))
    .drawWithContent {
        val r = radius.toPx()
        drawRect(Brush.verticalGradient(listOf(
            lerp(Color(0xFF1C2036).copy(alpha = 0.93f), Color(0xFF181C32).copy(alpha = 0.62f), clarity),
            lerp(Color(0xFF0B0D1A).copy(alpha = 0.97f), Color(0xFF0B0D1B).copy(alpha = 0.78f), clarity))))
        drawRect(Brush.verticalGradient(0.7f to Color.Transparent, 1f to Color(0xFF3F7BFF).copy(alpha = 0.16f)))
        drawContent()
        val inset = 0.75.dp.toPx()
        drawRoundRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.26f), 0.4f to Color.Transparent),
            topLeft = Offset(inset, inset), size = Size(size.width - inset * 2, size.height - inset * 2),
            cornerRadius = CornerRadius((r - inset).coerceAtLeast(0f)), style = Stroke(1.dp.toPx()))
    }
