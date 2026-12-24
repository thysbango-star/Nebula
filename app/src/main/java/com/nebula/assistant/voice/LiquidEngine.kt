package com.nebula.assistant.voice

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.exp
import kotlin.math.sin

/**
 * Nebula Liquid Engine — the one place Nebula's living light is made.
 *
 * It renders a continuous liquid gradient that flows left to right: royal blue, electric blue, cyan, violet and a
 * touch of magenta, blended by drifting noise so it never repeats like a looping background, with a luminous crest
 * and a fine frosted grain so it reads as liquid under matte glass. It's an independent engine: each surface that
 * shows it (the Live pill, the voice orb, the call-up light, the edges of the screen) drives one [LiquidState], and
 * the state's mood sets speed, glow, colour balance and how high the liquid sits — always eased, never jumping.
 *
 * Android 13+: a GPU shader (AGSL). Android 8–12: the same shader on OpenGL ES 2.0. Software canvases, or a GPU that
 * fails: a lighter drawn fallback with the same flow.
 */
object LiquidEngine {
    val Royal = Color(0xFF1A3BDB)
    val Electric = Color(0xFF2973FF)
    val Cyan = Color(0xFF22D3EE)
    val Violet = Color(0xFF8B5CF6)
    val Magenta = Color(0xFFEC4899)
    val palette = listOf(Royal, Electric, Cyan, Electric, Violet, Magenta, Royal)

    enum class Mood { IDLE, LISTENING, THINKING, SPEAKING }

    /** Android 8–12 run the engine's shader on OpenGL ES 2.0 (every Android 8 phone has it). */
    val gpuOnOldAndroid: Boolean get() = Build.VERSION.SDK_INT in 26..32 && !GlLiquid.broken

    /** The colour at a point of the flow (for glows drawn outside a surface, e.g. around the pill). */
    fun colorAt(phase: Float, x: Float): Color {
        val u = ((x * 0.55f - phase * 0.12f) % 1f + 1f) % 1f * (palette.size - 1)
        val i = u.toInt().coerceIn(0, palette.size - 2)
        return lerp(palette[i], palette[i + 1], u - i)
    }

    internal const val AGSL = """
uniform float2 res;
uniform float t;
uniform float fill;
uniform float glow;
uniform float level;
uniform float violet;
uniform float magenta;
uniform float alphaMul;
uniform float grain;

float hash(float2 p) { return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453); }
float noise(float2 p) {
    float2 i = floor(p); float2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
    float a = hash(i); float b = hash(i + float2(1.0, 0.0)); float c = hash(i + float2(0.0, 1.0)); float d = hash(i + float2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}
float fbm(float2 p) {
    float v = 0.0; float a = 0.5;
    for (int k = 0; k < 4; k++) { v += a * noise(p); p = p * 2.03 + float2(1.7, 9.2); a *= 0.5; }
    return v;
}
half4 main(float2 fc) {
    float2 uv = fc / res;
    float aspect = res.x / max(res.y, 1.0);
    float2 p = float2(uv.x * aspect, uv.y);
    // the flow: the field slides right; two layers of warped noise keep it organic, never a loop
    float2 q = float2(p.x * 1.1 - t * 0.35, p.y * 1.6);
    float w = fbm(q + float2(0.0, t * 0.05));
    float w2 = fbm(q * 1.7 + float2(w * 1.5, -t * 0.08));
    float s1 = smoothstep(0.25, 0.75, fbm(q * 0.8 + float2(3.1, 0.0)));
    float s2 = smoothstep(0.45, 0.85, w2);
    float s3 = smoothstep(0.50, 0.90, fbm(q * 0.9 + float2(7.0, -t * 0.1)));
    float s4 = smoothstep(0.60, 0.95, fbm(q * 1.2 + float2(-4.0, t * 0.07)));
    float3 royal = float3(0.10, 0.23, 0.86);
    float3 electric = float3(0.16, 0.45, 1.00);
    float3 cyan = float3(0.13, 0.83, 0.93);
    float3 vio = float3(0.55, 0.36, 0.96);
    float3 mag = float3(0.93, 0.29, 0.60);
    float3 col = mix(royal, electric, s1);
    col = mix(col, cyan, s2 * 0.75);
    col = mix(col, vio, s3 * (0.30 + 0.70 * violet));
    col = mix(col, mag, s4 * (0.10 + 0.60 * magenta));
    // the liquid's surface (fill = how high it sits, 1 = full), rolling with the voice
    float surf = 1.0 - fill + (sin(p.x * 5.0 + t * 2.0) * 0.05 + (w - 0.5) * 0.18) * (0.5 + level);
    float body = smoothstep(surf - 0.10, surf + 0.16, uv.y);
    float d = (uv.y - surf) / 0.07;
    float crest = exp(-d * d);
    col = col * (0.72 + 0.5 * glow) + crest * float3(0.55, 0.75, 1.0) * (0.30 + 0.50 * glow);
    // frosted glass: a fine grain and a soft darkening under the glass
    col += (hash(fc + t) - 0.5) * grain;
    float a = clamp(body * (0.55 + 0.45 * glow) + crest * 0.40 * glow, 0.0, 1.0) * alphaMul;
    return half4(half3(clamp(col, 0.0, 1.0) * a), half(a));
}
"""
}

/** One surface's living state: eased towards its mood, the flow's phase always moving forward. */
class LiquidState {
    var phase = 0f; internal set
    var speed = 0.3f; internal set
    var glow = 0.4f; internal set
    var violet = 0.2f; internal set
    var magenta = 0.05f; internal set
    var level = 0f; internal set
    var fill = 0.5f; internal set
    var tick by mutableIntStateOf(0)
}

/**
 * Runs a [LiquidState] on the frame clock. [mood] sets the character; [level] is the live voice (0..1); [fill] how
 * high the liquid sits (1 = fills the surface). With "Remove animations" on, the flow all but stops.
 */
@Composable
fun rememberLiquid(mood: LiquidEngine.Mood, level: Float, fill: Float = 1f): LiquidState {
    val st = remember { LiquidState() }
    val reduced = rememberReducedMotion()
    val m by rememberUpdatedState(mood)
    val lv by rememberUpdatedState(level)
    val fl by rememberUpdatedState(fill)
    LaunchedEffect(reduced) {
        var last = 0L
        while (true) withFrameNanos { now ->
            val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
            val v = lv.coerceIn(0f, 1f)
            val (sp, gl, vi, mg) = when (m) {
                LiquidEngine.Mood.IDLE -> listOf(0.25f, 0.38f, 0.20f, 0.05f)
                LiquidEngine.Mood.LISTENING -> listOf(0.45f, 0.55f + 0.45f * v, 0.15f, 0.05f)
                LiquidEngine.Mood.THINKING -> listOf(0.95f, 0.62f, 0.85f, 0.20f)
                LiquidEngine.Mood.SPEAKING -> listOf(0.60f, 0.75f + 0.25f * v, 0.30f, 0.25f + 0.60f * v)
            }
            val k = 1f - exp(-dt / 0.35f)
            st.speed += ((if (reduced) 0.03f else sp) - st.speed) * k
            st.glow += (gl - st.glow) * k
            st.violet += (vi - st.violet) * k
            st.magenta += (mg - st.magenta) * k
            st.level += (v - st.level) * (1f - exp(-dt * if (v > st.level) 14f else 4f))
            st.fill += (fl - st.fill) * (1f - exp(-dt / 0.25f))
            st.phase += st.speed * dt
            st.tick++
        }
    }
    return st
}

/**
 * Draws the engine into the current area. [alpha] scales the whole surface; [grain] the frosted texture; [soft]
 * feathers it (0..1) where Android 12+ would blur the light and older Android can't.
 *
 * Android 13+: AGSL. Android 8–12: the same shader on OpenGL ES 2.0 ([GlLiquidView]). Anything else, or a phone
 * whose GPU path fails: the drawn fallback.
 */
@Composable
fun LiquidSurface(state: LiquidState, modifier: Modifier, alpha: Float = 1f, grain: Float = 0.03f, soft: Float = 0f) {
    // Held as Any: Android 8–12 can't load the RuntimeShader class at all, so it's only touched inside Agsl (API 33+).
    val shader: Any? = remember { if (Build.VERSION.SDK_INT >= 33) runCatching { Agsl.make() }.getOrNull() else null }
    var glFailed by remember { mutableStateOf(GlLiquid.broken) }
    if (shader == null && LiquidEngine.gpuOnOldAndroid && !glFailed) {
        androidx.compose.ui.viewinterop.AndroidView(
            factory = { GlLiquidView(it) { glFailed = true } },
            modifier = modifier,
            update = { v -> state.tick; v.set(state, alpha, grain, soft) },
        )
        return
    }
    Canvas(modifier) {
        state.tick
        val hw = runCatching { drawContext.canvas.nativeCanvas.isHardwareAccelerated }.getOrDefault(false)
        if (shader != null && hw && Build.VERSION.SDK_INT >= 33) {
            drawRect(Agsl.brush(shader, size.width, size.height, state, alpha.coerceIn(0f, 1f), grain))
        } else drawLiquidFallback(state, alpha)
    }
}

private val fallbackPath = Path()

/** The same flow without a GPU shader: a horizontal palette sliding right under a rolling, feathered surface. */
internal fun DrawScope.drawLiquidFallback(st: LiquidState, alpha: Float) {
    val w = size.width; val h = size.height
    if (w <= 0f || h <= 0f) return
    val shift = (st.phase * 0.35f % 1f) * w * 2f
    val flow = Brush.linearGradient(
        listOf(LiquidEngine.Royal, LiquidEngine.Electric, LiquidEngine.Cyan, lerp(LiquidEngine.Electric, LiquidEngine.Violet, st.violet),
            lerp(LiquidEngine.Violet, LiquidEngine.Magenta, 0.3f + 0.6f * st.magenta), LiquidEngine.Royal),
        start = Offset(shift - w * 2f, 0f), end = Offset(shift, 0f), tileMode = TileMode.Repeated)
    val a = alpha.coerceIn(0f, 1f) * (0.55f + 0.45f * st.glow)
    for (layer in 0 until 7) {
        val lift = (6 - layer) * h * 0.025f
        val surf = h * (1f - st.fill) - lift
        fallbackPath.reset(); fallbackPath.moveTo(0f, h)
        var x = 0f
        while (x <= w + 4f) {
            val u = x / w
            val y = surf + sin(u * 5f + st.phase * 2f + layer * 0.3f) * h * 0.05f * (0.5f + st.level) +
                sin(u * 9.4f - st.phase * 3.1f) * h * 0.025f
            fallbackPath.lineTo(x, y); x += w / 40f
        }
        fallbackPath.lineTo(w, h); fallbackPath.close()
        drawPath(fallbackPath, flow, alpha = a * if (layer == 6) 0.9f else 0.08f)
    }
    val surf = h * (1f - st.fill)
    drawRect(Brush.verticalGradient(0f to Color.Transparent, ((surf - h * 0.06f) / h).coerceIn(0f, 1f) to Color.Transparent,
        (surf / h + 0.04f).coerceIn(0f, 1f) to Color(0xFFBFD6FF).copy(alpha = (0.2f + 0.35f * st.glow) * alpha.coerceIn(0f, 1f)),
        ((surf / h) + 0.2f).coerceIn(0f, 1f) to Color.Transparent))
}


/** Everything that touches android.graphics.RuntimeShader lives here, so older Android never loads it. */
@androidx.annotation.RequiresApi(33)
private object Agsl {
    fun make(): Any = android.graphics.RuntimeShader(LiquidEngine.AGSL)
    fun brush(any: Any, w: Float, h: Float, st: LiquidState, alpha: Float, grain: Float): androidx.compose.ui.graphics.Brush {
        val shader = any as android.graphics.RuntimeShader
        shader.setFloatUniform("res", w, h)
        shader.setFloatUniform("t", st.phase)
        shader.setFloatUniform("fill", st.fill)
        shader.setFloatUniform("glow", st.glow)
        shader.setFloatUniform("level", st.level)
        shader.setFloatUniform("violet", st.violet)
        shader.setFloatUniform("magenta", st.magenta)
        shader.setFloatUniform("alphaMul", alpha)
        shader.setFloatUniform("grain", grain)
        return ShaderBrush(shader)
    }
}
