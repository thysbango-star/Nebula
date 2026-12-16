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
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Nebula's liquid glass — the material of its presence.
 *
 * Drawn live every frame from the conversation itself (no images, no video), back to front:
 *   1. a soft shadow, so the glass sits above the screen;
 *   2. a diffuse glow spilling past its edges;
 *   3. the glass (see-through over a really blurred screen where Android allows it, denser where it doesn't);
 *   4. five light fields drifting on their own paths;
 *   5. light pooled along the lower edge, its rippling top edge carrying the voice;
 *   6. a travelling highlight while Nebula works something out, and a flash when you interrupt it;
 *   7. fine reflections along the top edge.
 * All of it is placed relative to the bottom band (the pill's own height), so the same glass can be a small capsule,
 * the full-width pill, or a tall answer panel — and morph between them without changing material.
 */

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

const val BARS = 13

/**
 * The motion state of one surface. Every value eases toward its target each frame, so any change of state —
 * including one halfway through another — flows instead of jumping. Waveform bars ride on near-critically-damped
 * springs: they follow the voice closely without jitter or overshoot.
 */
class PillEngine {
    /** Bumped every frame; drawing reads it so only the drawing redoes, nothing recomposes. */
    var tick by mutableIntStateOf(0)
        private set
    var time = 0f          // the light fields' clock; runs faster or slower, never jumps
        private set
    var clock = 0f         // real seconds, for rhythms that shouldn't speed up (the 2 s breathing)
        private set
    var sweep = 0f         // travelling highlight, 0..1 across the glass
        private set
    var level = 0f         // voice level: quick to rise, slow to fall, like a VU needle
        private set
    var energy = 0.2f      // how bright and big the light fields are
        private set
    var glow = 0.22f       // how far light spills outside the glass
        private set
    var think = 0f         // processing look: bars gather into one breathing light
        private set
    var wave = 0f          // ripple height of the lower edge
        private set
    var pulse = 0f         // short swells on syllables while Nebula speaks
        private set
    var flash = 0f         // the moment you cut Nebula off
        private set
    val bars = FloatArray(BARS)
    private val vel = FloatArray(BARS)
    private var speed = 0.25f
    private var lastRaw = 0f
    private var lastMood = PillMood.IDLE

    fun step(dt: Float, mood: PillMood, raw: Float, reduced: Boolean) {
        val l = raw.coerceIn(0f, 1f)
        level = ease(level, l, if (l > level) 16f else 5f, dt)
        val onset = (l - lastRaw).coerceAtLeast(0f); lastRaw = l
        pulse = maxOf(pulse * exp(-5f * dt), if (mood == PillMood.SPEAKING) (onset * 2.2f).coerceAtMost(0.6f) else 0f)
        // Interrupted: Nebula was speaking and is suddenly listening again.
        if (lastMood == PillMood.SPEAKING && mood == PillMood.LISTENING) {
            flash = 1f
            for (i in 0 until BARS) vel[i] += 2.4f * (1f - abs(i - (BARS - 1) / 2f) / (BARS / 2f))
        }
        lastMood = mood
        flash *= exp(-3.2f * dt)
        val (tEnergy, tSpeed, tGlow) = when (mood) {
            PillMood.IDLE -> Triple(0.2f, 0.22f, 0.2f)
            PillMood.LISTENING -> Triple(0.3f + level * 0.7f, 0.4f + level * 1.4f, 0.3f + level * 0.6f)
            PillMood.PROCESSING -> Triple(0.58f, 1.25f, 0.48f)
            PillMood.SPEAKING -> Triple(0.34f + level * 0.5f, 0.5f + level * 0.9f, 0.32f + level * 0.45f + pulse * 0.4f)
        }
        energy = ease(energy, tEnergy + flash * 0.3f, 4f, dt)
        glow = ease(glow, tGlow + flash * 0.4f, 5f, dt)
        speed = ease(speed, tSpeed, 2.5f, dt)
        think = ease(think, if (mood == PillMood.PROCESSING) 1f else 0f, 3.5f, dt)
        wave = ease(wave, if (mood == PillMood.LISTENING || mood == PillMood.SPEAKING) level else 0f, 9f, dt)
        clock += dt
        if (!reduced) {
            time += dt * speed
            sweep = (sweep + dt * (0.32f + 0.2f * think)) % 1f
        }
        // waveform bars: a gentle idle ripple in silence, the voice's shape when there is one
        val voiced = if (mood == PillMood.LISTENING || mood == PillMood.SPEAKING) level else 0f
        val k = 220f; val c = 2f * sqrt(k) * 0.92f
        for (i in 0 until BARS) {
            val x = (i - (BARS - 1) / 2f) / ((BARS - 1) / 2f)
            val shape = 0.32f + 0.68f * (1f - abs(x).pow(1.6f))
            val vary = if (reduced) 0.8f else 0.55f + 0.45f * abs(sin(clock * (4.7f + i * 0.41f) + i * 1.9f)) * (0.7f + 0.3f * sin(clock * 1.3f + i))
            val idle = if (reduced) 0.12f else 0.11f + 0.05f * sin(clock * 2.1f + i * 0.62f)
            val target = idle + voiced * shape * vary * 0.95f
            val f = -k * (bars[i] - target) - c * vel[i]
            vel[i] += f * dt; bars[i] = (bars[i] + vel[i] * dt).coerceIn(0.04f, 1.1f)
        }
        tick++
    }

    private fun ease(v: Float, target: Float, rate: Float, dt: Float) = v + (target - v) * (1f - exp(-rate * dt))

    // drawing scratch, reused every frame (no per-frame allocation for the heavy parts)
    internal val wavePath = Path()
    internal val shape = Path()
    internal var built = Size.Zero
    internal var builtCorner = -1f
    internal var builtFor: GlassPalette? = null
    internal val matrix = Matrix()
    internal var density = 0f
    internal val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal var glowShader: LinearGradient? = null
}

private class Field(
    val y0: Float, val r0: Float, val stretch: Float, val alpha: Float,
    // two incommensurate sine paths per axis, so no field ever moves in step with another
    val ax: Float, val fx: Float, val px: Float, val bx: Float, val gx: Float, val qx: Float,
    val ay: Float, val fy: Float, val py: Float, val fr: Float,
)

private val FIELDS = listOf(
    Field(0.78f, 1.25f, 2.1f, 0.85f, 0.34f, 0.71f, 0.0f, 0.10f, 1.37f, 2.0f, 0.10f, 0.93f, 1.1f, 0.61f),
    Field(0.55f, 1.45f, 2.5f, 0.95f, 0.30f, 0.47f, 2.1f, 0.12f, 1.13f, 0.4f, 0.14f, 0.67f, 2.9f, 0.43f),
    Field(0.92f, 0.95f, 1.9f, 0.70f, 0.38f, 0.89f, 4.2f, 0.08f, 1.71f, 3.3f, 0.08f, 1.19f, 0.3f, 0.77f),
    Field(0.40f, 1.05f, 2.2f, 0.42f, 0.28f, 0.59f, 5.3f, 0.09f, 1.29f, 1.1f, 0.12f, 0.83f, 4.4f, 0.52f),
    Field(1.00f, 0.85f, 2.6f, 0.55f, 0.36f, 1.03f, 1.6f, 0.07f, 1.91f, 5.0f, 0.06f, 1.41f, 3.6f, 0.90f),
)

/** Runs one engine on the frame clock for as long as the surface is on screen. */
@Composable
fun rememberPillEngine(mood: PillMood, level: Float, reduced: Boolean): PillEngine {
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
    return engine
}

/**
 * The glass surface. [corner] rounds it (capped at half its height, so a short one is always a capsule);
 * [band] is the height of the bottom band the light lives in; [lift] scales shadow and glow (lower when compact).
 */
@Composable
fun LiquidGlass(
    engine: PillEngine,
    palette: GlassPalette,
    corner: Dp,
    band: Dp,
    modifier: Modifier = Modifier,
    lift: Float = 1f,
    content: @Composable BoxScope.() -> Unit,
) {
    val reduced = rememberReducedMotion()
    val blurOn by Glass.blur.collectAsState()
    val clarity by animateFloatAsState(if (blurOn) 1f else 0f, spring(stiffness = Spring.StiffnessLow), label = "clarity")
    Box(
        modifier
            .drawBehind { engine.tick; drawLiquidGlass(engine, palette, clarity, reduced, corner.toPx(), band.toPx(), lift) }
            .clip(RoundedCornerShape(corner))
            .drawWithContent { drawContent(); drawReflections(engine, palette, corner.toPx()) },
        content = content,
    )
}

private fun DrawScope.drawLiquidGlass(e: PillEngine, pal: GlassPalette, clarity: Float, reduced: Boolean, cornerPx: Float, bandPx: Float, lift: Float) {
    val w = size.width; val h = size.height
    if (w < 2f || h < 2f) return
    val r = cornerPx.coerceAtMost(h / 2f)
    val band = bandPx.coerceAtMost(h)
    val top = h - band                       // where the light band starts
    if (e.built != size || e.density != density || e.builtCorner != r || e.builtFor !== pal) {
        e.built = size; e.density = density; e.builtCorner = r; e.builtFor = pal
        e.shape.reset(); e.shape.addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(r)))
        e.shadowPaint.maskFilter = BlurMaskFilter(18.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
        e.glowPaint.maskFilter = BlurMaskFilter(24.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
        e.edgePaint.maskFilter = BlurMaskFilter(5.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
        val g = pal.glow
        e.glowShader = LinearGradient(0f, 0f, w * 1.2f, 0f,
            intArrayOf(g[0].toArgb(), g[1].toArgb(), g[2].toArgb(), g[3].toArgb(), g[0].toArgb()),
            floatArrayOf(0f, 0.28f, 0.52f, 0.78f, 1f), Shader.TileMode.MIRROR)
        e.edgePaint.shader = LinearGradient(0f, top + band * 0.42f, 0f, h,
            intArrayOf(pal.pool.copy(alpha = 0f).toArgb(), pal.pool.copy(alpha = 0.5f).toArgb(), pal.poolHi.copy(alpha = 0.78f).toArgb()),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
    }
    val t = e.time
    drawIntoCanvas { c ->
        val nc = c.nativeCanvas
        // 1. shadow: the glass is lifted off the screen
        e.shadowPaint.color = android.graphics.Color.argb((pal.shadow * lift * 255).toInt().coerceIn(0, 255), 0, 0, 10)
        nc.drawRoundRect(6.dp.toPx(), top + band * 0.3f, w - 6.dp.toPx(), h + 12.dp.toPx() * lift, r, r, e.shadowPaint)
        // 2. diffuse glow, colours slowly sliding along it, brightest below
        e.matrix.setTranslate(-(t * 0.18f % 1f) * w * 2.4f, 0f)
        e.glowShader?.setLocalMatrix(e.matrix)
        e.glowPaint.shader = e.glowShader
        val g = (e.glow * pal.glowStrength * lift).coerceIn(0f, 1f)
        e.glowPaint.alpha = (g * 0.85f * 255).toInt()
        nc.drawRoundRect(-2.dp.toPx(), top + band * 0.35f, w + 2.dp.toPx(), h + 10.dp.toPx(), r, r, e.glowPaint)
        e.glowPaint.alpha = (g * 0.3f * 255).toInt()
        nc.drawRoundRect(0f, -2.dp.toPx(), w, h, r, r, e.glowPaint)
    }
    clipPath(e.shape) {
        // 3. the glass: clearer over a blurred screen; denser (with a faint frost at the top) where blur isn't available
        drawRect(Brush.verticalGradient(listOf(lerp(pal.solidTop, pal.clearTop, clarity), lerp(pal.solidBottom, pal.clearBottom, clarity))))
        drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.06f * (1f - clarity)), (band / h).coerceAtMost(1f) * 0.5f to Color.Transparent))

        // 4. light fields in the bottom band, each on its own drifting path
        val blend = if (pal.additive) BlendMode.Plus else BlendMode.SrcOver
        FIELDS.forEachIndexed { i, f ->
            val col = pal.fields[i % pal.fields.size]
            val x = w * (0.5f + f.ax * sin(t * f.fx + f.px) + f.bx * sin(t * f.gx + f.qx))
            val y = top + band * (f.y0 + f.ay * sin(t * f.fy + f.py))
            val rad = band * (f.r0 + 0.18f * sin(t * f.fr + f.px)) * (0.8f + e.energy * 0.6f)
            val a = (f.alpha * e.energy * pal.fieldStrength).coerceIn(0f, 1f)
            scale(f.stretch, 1f, pivot = Offset(x, y)) {
                drawCircle(Brush.radialGradient(
                    0f to col.copy(alpha = a), 0.45f to col.copy(alpha = a * 0.38f), 1f to Color.Transparent,
                    center = Offset(x, y), radius = rad), radius = rad, center = Offset(x, y), blendMode = blend)
            }
        }

        // 6. processing: a highlight travelling along the bottom; interrupted: a flash rising from it
        if (e.think > 0.01f) {
            val sx = (-0.2f + (if (reduced) 0.5f else e.sweep) * 1.4f) * w
            val rad = band * 0.62f; val cy = top + band * 0.82f
            scale(3.2f, 1f, pivot = Offset(sx, cy)) {
                drawCircle(Brush.radialGradient(
                    0f to pal.poolHi.copy(alpha = 0.5f * e.think), 0.35f to pal.pool.copy(alpha = 0.32f * e.think), 1f to Color.Transparent,
                    center = Offset(sx, cy), radius = rad), radius = rad, center = Offset(sx, cy), blendMode = blend)
            }
        }
        if (e.flash > 0.02f) {
            val rad = band * (0.6f + 2.4f * (1f - e.flash))
            scale(2.4f, 1f, pivot = Offset(w / 2f, h)) {
                drawCircle(Brush.radialGradient(0f to pal.poolHi.copy(alpha = 0.55f * e.flash), 1f to Color.Transparent,
                    center = Offset(w / 2f, h), radius = rad), radius = rad, center = Offset(w / 2f, h), blendMode = blend)
            }
        }

        // 5. light pooled at the bottom; its rippling top edge carries the voice
        val amp = (0.04f + e.wave * 0.2f) * (if (reduced) 0.45f else 1f) * band
        val base = top + band * (0.74f - 0.08f * e.energy)
        val p = e.wavePath; p.reset(); p.moveTo(0f, h)
        val n = 28
        val tau = 2f * PI.toFloat()
        for (i in 0..n) {
            val u = i / n.toFloat()
            val y = base - amp * (0.5f * sin(u * tau * 1.3f + t * 2.1f) + 0.3f * sin(u * tau * 2.7f - t * 1.6f + 1f) + 0.2f * sin(u * tau * 4.1f + t * 3.3f + 2f))
            p.lineTo(u * w, y)
        }
        p.lineTo(w, h); p.close()
        drawIntoCanvas { c ->
            e.edgePaint.alpha = ((0.5f + 0.5f * e.glow + e.pulse * 0.3f + e.flash * 0.3f).coerceIn(0f, 1f) * pal.poolStrength * 255).toInt()
            c.nativeCanvas.drawPath(p.asAndroidPath(), e.edgePaint)
        }
    }
}

/** 7. Reflections: light catching the curved top of the glass, and a soft streak that drifts slowly. */
private fun DrawScope.drawReflections(e: PillEngine, pal: GlassPalette, cornerPx: Float) {
    val w = size.width; val h = size.height
    val r = cornerPx.coerceAtMost(h / 2f)
    val inset = 0.75.dp.toPx()
    val reach = (28.dp.toPx() / h).coerceIn(0.1f, 0.55f)
    drawRoundRect(
        Brush.verticalGradient(0f to pal.rimColor.copy(alpha = 0.34f * pal.rim), reach * 0.5f to pal.rimColor.copy(alpha = 0.08f * pal.rim), reach to Color.Transparent),
        topLeft = Offset(inset, inset), size = Size(w - inset * 2, h - inset * 2), cornerRadius = CornerRadius((r - inset).coerceAtLeast(0f)),
        style = Stroke(1.dp.toPx()))
    val cx = w * (0.32f + 0.06f * sin(e.time * 0.35f))
    drawRoundRect(
        Brush.horizontalGradient(0f to Color.Transparent, 0.5f to pal.rimColor.copy(alpha = 0.16f * pal.rim), 1f to Color.Transparent,
            startX = cx - w * 0.28f, endX = cx + w * 0.28f),
        topLeft = Offset(cx - w * 0.28f, 2.5.dp.toPx()), size = Size(w * 0.56f, 2.5.dp.toPx()), cornerRadius = CornerRadius(2.dp.toPx()))
    if (!pal.additive) {
        // pale glass needs a quiet lower edge to stay a shape on light screens
        drawRoundRect(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.10f)),
            topLeft = Offset(inset, inset), size = Size(w - inset * 2, h - inset * 2), cornerRadius = CornerRadius((r - inset).coerceAtLeast(0f)),
            style = Stroke(1.dp.toPx()))
    }
}

/**
 * The waveform: [BARS] rounded bars following the voice (your mic while listening, Nebula's voice while responding).
 * While processing, the bars draw together into one breathing light — the three states read apart without a label.
 */
@Composable
fun PresenceWaveform(engine: PillEngine, palette: GlassPalette, modifier: Modifier = Modifier, bars: Int = BARS, width: Dp = 120.dp) {
    Box(modifier.size(width = width, height = 30.dp).drawBehind {
        engine.tick
        val n = bars.coerceIn(3, BARS)
        val off = (BARS - n) / 2
        val gap = size.width / n
        val bw = 3.dp.toPx()
        val g = engine.think
        val cx = size.width / 2f; val cy = size.height / 2f
        for (i in 0 until n) {
            val v = engine.bars[i + off]
            val x0 = gap * i + gap / 2f
            val x = x0 + (cx - x0) * g * 0.85f
            val hh = (bw + (size.height - bw) * v.coerceIn(0f, 1f)) * (1f - g * 0.8f)
            val mid = 1f - abs(i - (n - 1) / 2f) / ((n - 1) / 2f).coerceAtLeast(1f)
            drawRoundRect(palette.ink.copy(alpha = (0.5f + 0.5f * mid) * (1f - g * 0.9f)),
                Offset(x - bw / 2f, cy - hh / 2f), Size(bw, hh.coerceAtLeast(bw)), CornerRadius(bw / 2f))
        }
        if (g > 0.01f) {
            // the intelligence light: a two-second breath
            val breath = 0.5f + 0.5f * sin(engine.clock * PI.toFloat())
            val rad = size.height * (0.32f + 0.12f * breath)
            drawCircle(Brush.radialGradient(
                0f to palette.poolHi.copy(alpha = 0.95f * g), 0.35f to palette.pool.copy(alpha = 0.65f * g), 0.7f to palette.bead.copy(alpha = 0.35f * g), 1f to Color.Transparent,
                center = Offset(cx, cy), radius = rad * 1.9f), radius = rad * 1.9f, center = Offset(cx, cy))
        }
    })
}

/** Static glass for chips and small surfaces: the same material, without the moving light. */
fun Modifier.glassSurface(clarity: Float, radius: Dp, palette: GlassPalette = GlassStyle.OBSIDIAN.palette): Modifier = this
    .drawBehind {
        val r = radius.toPx()
        drawRoundRect(Color.Black.copy(alpha = palette.shadow * 0.65f), Offset(0f, 4.dp.toPx()), size, CornerRadius(r))
    }
    .clip(RoundedCornerShape(radius))
    .drawWithContent {
        val r = radius.toPx()
        drawRect(Brush.verticalGradient(listOf(lerp(palette.solidTop, palette.clearTop, clarity), lerp(palette.solidBottom, palette.clearBottom, clarity))))
        drawRect(Brush.verticalGradient(0.7f to Color.Transparent, 1f to palette.pool.copy(alpha = 0.14f)))
        drawContent()
        val inset = 0.75.dp.toPx()
        drawRoundRect(Brush.verticalGradient(0f to palette.rimColor.copy(alpha = 0.26f * palette.rim), 0.4f to Color.Transparent),
            topLeft = Offset(inset, inset), size = Size(size.width - inset * 2, size.height - inset * 2),
            cornerRadius = CornerRadius((r - inset).coerceAtLeast(0f)), style = Stroke(1.dp.toPx()))
    }
