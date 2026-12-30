package com.nebula.assistant.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.nebula.assistant.ui.app.NebulaTheme
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/*
 * Nebula's cloud engine: misty cloud that moves like real cloud, for the orb and the call-up pill.
 *
 * Real-looking cloud comes from domain warping (noise read at places other noise has moved, two levels deep),
 * soft density edges, light from the top left and darker thick cores. Colours come from the chosen theme
 * (deep, vivid, sky, mist and an accent), so the orb and the pill follow Settings › Theme.
 *
 * Android 13+ draws it with an AGSL shader. Android 10–12 get a drawn version: the same colours as soft blobs
 * drifting inside the sphere (the pill keeps its dark glass there). Remove animations freezes the drift; the voice
 * then only brightens it.
 */

enum class CloudMood { IDLE, LISTENING, THINKING, SPEAKING }

/** The clock and voice level the clouds are drawn from. */
class CloudState {
    var t by mutableFloatStateOf(0f); internal set        // drift, in noise units (runs faster with the voice)
    var clock by mutableFloatStateOf(0f); internal set    // real seconds, for ripples
    var level by mutableFloatStateOf(0f); internal set    // voice level: quick to rise, slow to fall
    var violet by mutableFloatStateOf(0f); internal set   // thinking tint
    var magenta by mutableFloatStateOf(0f); internal set  // speaking tint
    var still = false; internal set
}

@Composable
fun rememberCloud(mood: CloudMood, level: Float, reduced: Boolean): CloudState {
    val st = remember { CloudState() }
    val moodNow by rememberUpdatedState(mood)
    val levelNow by rememberUpdatedState(level)
    val reducedNow by rememberUpdatedState(reduced)
    LaunchedEffect(st) {
        var last = 0L
        while (true) withFrameNanos { now ->
            val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            val raw = levelNow.coerceIn(0f, 1f)
            st.level += (raw - st.level) * (1f - exp(-dt / if (raw > st.level) 0.06f else 0.25f))
            // Drift speed per mood, in noise units a second (0.06 is one unit of t).
            val speed = when (moodNow) {
                CloudMood.IDLE -> 0.06f
                CloudMood.LISTENING -> 0.12f + 0.25f * st.level
                CloudMood.THINKING -> 0.3f
                CloudMood.SPEAKING -> 0.18f + 0.35f * st.level
            }
            st.still = reducedNow
            if (!reducedNow) { st.t += dt * speed / 0.06f; st.clock += dt }
            st.violet += ((if (moodNow == CloudMood.THINKING) 1f else 0f) - st.violet) * (1f - exp(-dt / 0.4f))
            st.magenta += ((if (moodNow == CloudMood.SPEAKING) 1f else 0f) - st.magenta) * (1f - exp(-dt / 0.4f))
        }
    }
    return st
}

object CloudEngine {
    /** The cloud shader. shape 0 = sphere (fills the smaller side), 1 = capsule pill (fills the whole rect). */
    const val AGSL = """
uniform float2 res;
uniform float shape;
uniform float t;
uniform float clock;
uniform float level;
uniform float warpLv;
uniform float3 deep;
uniform float3 vivid;
uniform float3 sky;
uniform float3 mist;
uniform float3 acc;
uniform float violet;
uniform float magenta;
uniform float sweep;
uniform float alphaMul;
uniform float corner;

float hsh(float2 p) { p = fract(p * float2(123.34, 456.21)); p += dot(p, p + 45.32); return fract(p.x * p.y); }
float nse(float2 p) {
    float2 i = floor(p); float2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hsh(i), hsh(i + float2(1.0, 0.0)), f.x), mix(hsh(i + float2(0.0, 1.0)), hsh(i + float2(1.0, 1.0)), f.x), f.y);
}
float fb3(float2 p) { float v = 0.0; float a = 0.5; for (int i = 0; i < 3; i++) { v += a * nse(p); p = p * 2.03 + float2(1.7, 9.2); a *= 0.5; } return v; }
float fb5(float2 p) { float v = 0.0; float a = 0.5; for (int i = 0; i < 5; i++) { v += a * nse(p); p = p * 2.03 + float2(8.3, 2.8); a *= 0.5; } return v; }
float sdCap(float2 p, float hw, float hh) { p.x = max(abs(p.x) - (hw - hh), 0.0); return length(p) - hh; }
// A rounded rectangle: the pill keeps its corner radius when it grows into a tall answer panel, instead of
// turning into a huge dome (a capsule's radius is half its height).
float sdRR(float2 p, float2 b, float r) { float2 q = abs(p) - b + r; return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r; }

half4 main(float2 fc) {
    float2 c = res * 0.5;
    float2 lp = float2(fc.x - c.x, c.y - fc.y);
    float3 vio = float3(0.55, 0.42, 1.0);
    float3 mag = float3(0.93, 0.37, 0.75);
    float a = 0.0; float z = 0.0; float2 p = float2(0.0); float yn = 0.0; float xn = 0.5; float edgeT = 0.0; float dist = 0.0; float r = 1.0;
    if (shape < 0.5) {
        r = min(res.x, res.y) * 0.5;
        float2 dp = lp / r; float rr0 = length(dp);
        a = 1.0 - smoothstep(0.965, 1.0, rr0);
        if (a <= 0.0) { return half4(0.0); }
        z = sqrt(max(1.0 - rr0 * rr0, 0.0));
        p = dp / (z + 0.6) * 1.7 + float2(3.1, 1.7);
        yn = clamp(0.5 + 0.55 * dot(normalize(float2(-0.55, 0.75)), dp), 0.0, 1.0);
        xn = 0.5; edgeT = z; dist = 0.0;
    } else {
        float hh = res.y * 0.5;
        float hw = res.x * 0.5;
        r = corner > 0.5 ? min(corner, hh) : hh;
        dist = sdRR(lp, float2(hw, hh), r);
        a = clamp(0.5 - dist, 0.0, 1.0);
        if (a <= 0.0) { return half4(0.0); }
        edgeT = clamp(-dist / r, 0.0, 1.0);
        z = edgeT;
        p = float2(lp.x / r * 0.5, lp.y / r * 0.85) + float2(3.1, 1.7) + float2(0.05 * t, 0.0);
        yn = lp.y / hh * 0.5 + 0.5; xn = lp.x / hw * 0.5 + 0.5;
    }
    float2 q = float2(fb3(p + 0.06 * t), fb3(p + float2(5.2, 1.3) - 0.06 * t));
    float2 rr = float2(fb3(p + 2.5 * q + float2(1.7, 9.2) + 0.12 * t), fb3(p + 2.5 * q + float2(8.3, 2.8) + 0.126 * t));
    float w = 2.5 * (1.0 + 0.8 * warpLv);
    float de = fb3(p + w * rr) * 0.72 + fb5(p * 1.7 + w * rr) * 0.28;
    float de2 = fb3(p + w * rr + float2(-0.02, 0.03)) * 0.72 + fb5(p * 1.7 + w * rr + float2(-0.02, 0.03)) * 0.28;
    float3 base = mix(deep, mix(vivid, sky, 0.35), shape < 0.5 ? yn : 0.15 + 0.5 * yn);
    base = mix(base, acc, clamp(length(q) - 0.55, 0.0, 1.0) * 0.25);
    base = mix(base, vio, rr.y * violet * 0.6);
    base = mix(base, mag, smoothstep(0.5, 0.9, rr.x) * magenta * 0.4);
    float cl = smoothstep(0.33, 0.6, de);
    float lit = clamp(0.55 + (de2 - de) * -9.0, 0.0, 1.0);
    float3 cc = mix(mist * 0.94, float3(1.0), smoothstep(0.48, 0.74, de));
    cc *= 0.78 + 0.32 * lit;
    cc *= mix(1.0, exp(-max(de - 0.62, 0.0) * 3.0), 0.45);
    float3 col = mix(base, cc, cl * (shape < 0.5 ? 0.86 : 0.5));
    float3 haze = mix(mist, float3(1.0), 0.45);
    float wi = smoothstep(0.55, 0.86, fb3(p * 1.9 + 3.2 * rr + float2(0.21, -0.13) * t)) * (1.0 - cl);
    col = mix(col, haze, wi * (shape < 0.5 ? 0.4 : 0.25));
    col = max(col, float3(0.03));
    col *= 1.0 + 0.25 * level;
    if (shape < 0.5) {
        col = mix(col, haze, pow(1.0 - z, 3.0) * 0.6);
        float2 hl = lp / r - float2(-0.36, 0.5);
        col += exp(-dot(hl, hl) * 12.0) * 0.45;
    } else {
        // The pill stays deep so its white icons and words read; gloss and a fine rim make it glass.
        col *= 0.82;
        float sw = (xn - sweep) / 0.07;
        col += exp(-sw * sw) * haze * 0.55;
        float ex = 1.0 - abs(xn - 0.5) * 2.0;
        col = mix(col, float3(1.0), smoothstep(0.5, 0.84, yn) * (1.0 - smoothstep(0.86, 0.97, yn)) * smoothstep(0.0, 0.12, ex) * 0.26);
        float rimD = dist / 1.6;
        col = mix(col, float3(1.0), exp(-rimD * rimD) * (0.35 + 0.5 * yn) * 0.7);
        col *= 1.0 - 0.22 * (1.0 - yn) * (1.0 - edgeT) * (1.0 - edgeT);
    }
    col += (hsh(fc + fract(clock)) - 0.5) * 0.016;
    float al = a * alphaMul;
    return half4(half3(clamp(col, 0.0, 1.0) * al), half(al));
}
"""

    /** True where the shader runs (Android 13+). */
    val gpu: Boolean get() = android.os.Build.VERSION.SDK_INT >= 33

    /** Holds the shader as Any so older Android never loads the RuntimeShader class. */
    fun make(): Any? = if (gpu) CloudAgsl.make() else null

    /** [corner]: the pill's corner radius in px (0 = a capsule, half the height). */
    fun brush(shader: Any, w: Float, h: Float, shape: Int, st: CloudState, theme: NebulaTheme, sweep: Float = -1f, alpha: Float = 1f, corner: Float = 0f): Brush =
        CloudAgsl.brush(shader, w, h, shape, st, theme, sweep, alpha, corner)
}

/** Android 10–12: the sphere drawn as a gradient with soft cloud blobs drifting in it. */
fun DrawScope.drawCloudSphereFallback(st: CloudState, theme: NebulaTheme) {
    val c = Offset(size.width / 2, size.height / 2)
    val r = size.minDimension / 2
    drawCircle(Brush.radialGradient(listOf(Color.White, theme.mist, theme.vivid, theme.deep), c + Offset(-r * 0.32f, -r * 0.44f), r * 1.55f), r, c)
    val t = st.t * 0.06f
    for (i in 0 until 6) {
        val ang = t * (0.6f + 0.15f * i) + i * 1.7f
        val o = c + Offset(cos(ang) * r * (0.25f + 0.08f * i % 3), sin(ang * 0.8f + i) * r * 0.35f)
        val rad = r * (0.42f + 0.05f * (i % 3)) * (1f + 0.1f * st.level)
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.5f), theme.mist.copy(alpha = 0.22f), Color.Transparent), o, rad), rad, o)
    }
    drawCircle(Brush.radialGradient(listOf(Color.Transparent, theme.deep.copy(alpha = 0.45f)), c + Offset(-r * 0.2f, -r * 0.25f), r * 1.2f), r, c)
    val h = c + Offset(-r * 0.36f, -r * 0.5f)
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.6f), Color.White.copy(alpha = 0f)), h, r * 0.34f), r * 0.34f, h)
}

/** Everything that touches android.graphics.RuntimeShader lives here, so older Android never loads it. */
@androidx.annotation.RequiresApi(33)
private object CloudAgsl {
    fun make(): Any = android.graphics.RuntimeShader(CloudEngine.AGSL)
    fun brush(any: Any, w: Float, h: Float, shape: Int, st: CloudState, theme: NebulaTheme, sweep: Float, alpha: Float, corner: Float = 0f): Brush {
        val s = any as android.graphics.RuntimeShader
        fun col(name: String, c: Color) = s.setFloatUniform(name, c.red, c.green, c.blue)
        s.setFloatUniform("res", w, h)
        s.setFloatUniform("shape", shape.toFloat())
        s.setFloatUniform("t", st.t)
        s.setFloatUniform("clock", st.clock)
        s.setFloatUniform("level", st.level)
        s.setFloatUniform("warpLv", if (st.still) 0f else st.level)
        col("deep", theme.deep); col("vivid", theme.vivid); col("sky", theme.sky); col("mist", theme.mist); col("acc", theme.acc)
        s.setFloatUniform("violet", st.violet)
        s.setFloatUniform("magenta", st.magenta)
        s.setFloatUniform("sweep", sweep)
        s.setFloatUniform("alphaMul", alpha)
        s.setFloatUniform("corner", corner)
        return ShaderBrush(s)
    }
}
