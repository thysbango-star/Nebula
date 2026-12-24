package com.nebula.assistant.voice

import android.app.ActivityManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.exp
import kotlin.math.min

/**
 * Nebula Underlight — the light that lives in the lower edge of Nebula's glass.
 *
 * Every capsule Nebula draws (the call-up pill, the notch, the Live pill) is dark glass with light *inside* its lower
 * rim: brightest right at the edge, following the whole lower curve up into the rounded ends, falling off softly into
 * the dark glass above, and flowing slowly from left to right. It isn't a border or a drop shadow: the light is built
 * from nested strokes of the capsule's own outline (so it bends with the curve at any size, mid-morph included), coloured
 * by a moving horizontal gradient, then faded upward with a mask inside one offscreen layer.
 *
 * Built only from Canvas, Paint, LinearGradient, RadialGradient and a DST_IN layer mask, so it renders the same on
 * Android 8 (API 26) as on Android 15, hardware-accelerated, with no blur APIs. Paints, paths, matrices and shaders are
 * reused; shaders are only rebuilt when the size or the (quantised) colours change.
 */
object Underlight {
    /** A state's light: three colours (deep → bright → hot core) and how strongly and fast it glows. */
    data class Tone(val deep: Color, val mid: Color, val hot: Color, val intensity: Float, val speed: Float)

    private val Royal = Color(0xFF1A3BDB)
    private val Electric = Color(0xFF2E6BFF)
    private val Ice = Color(0xFFBFE0FF)

    val Idle = Tone(Royal, Electric, Ice, 0.45f, 0.10f)
    val Listening = Tone(Royal, Electric, Ice, 1f, 0.22f)
    val Thinking = Tone(Color(0xFF3A2BD8), Color(0xFF7B5CF6), Color(0xFFD9CCFF), 0.8f, 0.55f)
    val Speaking = Tone(Royal, Color(0xFF22B8EE), Color(0xFFE3F6FF), 1f, 0.32f)
    val Processing = Tone(Color(0xFF1C2FB8), Color(0xFF4F7BFF), Color(0xFFC9D8FF), 0.7f, 0.7f)
    val Message = Tone(Color(0xFF1C4FD0), Color(0xFF3FA2FF), Color(0xFFD6ECFF), 0.75f, 0.14f)
    val Call = Tone(Color(0xFF0E7A4E), Color(0xFF2FD38A), Color(0xFFCFFBE6), 0.85f, 0.16f)
    val Volume = Tone(Color(0xFF3A3F55), Color(0xFF9AA6C8), Color(0xFFF2F5FF), 0.6f, 0.08f)
    val Bluetooth = Tone(Color(0xFF1546C8), Color(0xFF2F8BFF), Color(0xFFCFE6FF), 0.75f, 0.12f)
    val Task = Tone(Color(0xFF9A4A0A), Color(0xFFF59E0B), Color(0xFFFFE8B8), 0.75f, 0.18f)
    val Error = Tone(Color(0xFF8A1520), Color(0xFFE5484D), Color(0xFFFFD2D4), 0.8f, 0.12f)

    /** A tone built from any accent (album art, a live activity's colour). */
    fun of(accent: Color, intensity: Float = 0.75f, speed: Float = 0.14f) =
        Tone(lerp(accent, Color.Black, 0.45f), accent, lerp(accent, Color.White, 0.72f), intensity, speed)

    /**
     * Lighter effects: fewer light layers and no reflection, for Android 8 phones and low-memory devices (and anyone
     * who turns it on). Read once; Settings can override it.
     */
    /**
     * Lighter effects by default only where the phone needs them: low-RAM phones and phones under 3 GB. Android 8–9
     * phones with the memory get the full Nebula, since the Liquid Engine now runs on their GPU (OpenGL ES).
     */
    fun defaultLite(ctx: Context): Boolean {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        if (am.isLowRamDevice) return true
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return mem.totalMem in 1 until 3L * 1024 * 1024 * 1024
    }
}

/** One surface's light, eased towards its tone every frame — colours, intensity and speed never jump. */
class UnderlightState {
    var deep = Underlight.Idle.deep; internal set
    var mid = Underlight.Idle.mid; internal set
    var hot = Underlight.Idle.hot; internal set
    var intensity = 0f; internal set
    var phase = 0f; internal set
    var level = 0f; internal set
    var tick by mutableIntStateOf(0)
    internal val renderer = UnderlightRenderer()
}

/**
 * Runs an [UnderlightState] on the frame clock while it's on screen (Compose stops the loop when it leaves). [level]
 * is the live voice (0..1): it lifts the light. With [still] (Android's "Remove animations") the flow stops.
 */
@Composable
fun rememberUnderlight(tone: Underlight.Tone, level: Float = 0f, still: Boolean = false): UnderlightState {
    val st = remember { UnderlightState() }
    val t by rememberUpdatedState(tone)
    val lv by rememberUpdatedState(level)
    // The loop only runs while there's light to show: an unlit surface never redraws.
    val on = tone.intensity > 0f
    LaunchedEffect(still, on) {
        var last = 0L
        while (true) {
            if (!on && st.intensity < 0.004f) { st.intensity = 0f; st.tick++; break }
            withFrameNanos { now ->
            val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
            val k = 1f - exp(-dt / 0.32f)
            st.deep = lerp(st.deep, t.deep, k); st.mid = lerp(st.mid, t.mid, k); st.hot = lerp(st.hot, t.hot, k)
            st.intensity += (t.intensity - st.intensity) * k
            val v = lv.coerceIn(0f, 1f)
            st.level += (v - st.level) * (1f - exp(-dt * if (v > st.level) 14f else 4f))
            if (!still) st.phase += t.speed * (1f + 0.8f * st.level) * dt
            st.tick++
            }
        }
    }
    return st
}

/**
 * Draws Nebula glass with its underlight into the whole draw area: a capsule (or rounded card) of corner [radius] px.
 * [glass] = 0 draws only the light (for surfaces that bring their own body), 1 the full dark glass.
 */
fun DrawScope.drawUnderlight(st: UnderlightState, radius: Float, glass: Float = 1f, lite: Boolean = false, alpha: Float = 1f) {
    st.tick
    if (size.width < 2f || size.height < 2f) return
    drawIntoCanvas { st.renderer.draw(it.nativeCanvas, size.width, size.height, radius, density, st, glass, lite, alpha) }
}

/** The allocation-free renderer. One per surface. */
internal class UnderlightRenderer {
    private val path = Path()
    private val rect = RectF()
    private val m = Matrix()
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val gloss = Paint(Paint.ANTI_ALIAS_FLAG)
    private val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val core = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pool = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val layer = Paint()

    private var w = -1f; private var h = -1f
    private var key = 0L
    private var flow: Shader? = null
    private var coreFlow: Shader? = null

    fun draw(c: Canvas, w: Float, h: Float, radius: Float, dp: Float, st: UnderlightState, glass: Float, lite: Boolean, alpha: Float) {
        val r = min(radius, h / 2f)
        val ref = min(h, 84f * dp)   // the light's depth is set by a capsule's height, never by a tall panel's
        if (w != this.w || h != this.h) { this.w = w; this.h = h; sizeShaders(w, h, ref); key = 0L }
        colourShaders(w, st)
        rect.set(0f, 0f, w, h)
        path.reset(); path.addRoundRect(rect, r, r, Path.Direction.CW)
        val a = alpha.coerceIn(0f, 1f)
        val i = (st.intensity * (0.8f + 0.35f * st.level)).coerceIn(0f, 1.2f) * a

        // 1. The glass body: near-black, a touch warmer at the bottom, slightly translucent.
        if (glass > 0f) {
            body.alpha = (255 * glass * a).toInt()
            c.drawPath(path, body)
        }

        // 2. The light, inside one layer clipped to the shape so it can never spill out of the glass.
        if (i > 0.01f) {
            val save = c.saveLayer(rect, layer)
            c.clipPath(path)
            // the flow slides left → right
            m.setTranslate(st.phase * w * 1.6f, 0f); flow?.setLocalMatrix(m); coreFlow?.setLocalMatrix(m)
            beam.shader = flow
            // nested strokes of the outline: wide and faint → narrow and strong = a soft falloff that bends with the curve
            val layers = if (lite) LITE else FULL
            for (k in layers.indices step 2) {
                beam.strokeWidth = ref * layers[k]
                beam.alpha = (255 * (layers[k + 1] * i).coerceIn(0f, 1f)).toInt()
                c.drawPath(path, beam)
            }
            // a pool of light along the bottom, drifting slowly so the brightest point travels
            if (!lite) {
                val px = w * (0.5f + 0.32f * kotlin.math.sin(st.phase * 2.1f))
                m.setScale(1f, 0.55f * ref / w * 2.2f, 0f, 0f); m.postTranslate(px, h + ref * 0.02f)
                // reuse: pool shader is unit radial scaled by the matrix
                poolShader.setLocalMatrix(m.apply { preScale(w * 0.5f, w * 0.5f) })
                pool.shader = poolShader
                pool.alpha = (255 * (0.85f * i).coerceIn(0f, 1f)).toInt()
                c.drawRect(rect, pool)
            }
            // the hot edge: a thin bright line right on the rim
            core.shader = coreFlow
            core.strokeWidth = 2.2f * dp
            core.alpha = (255 * (0.9f * i).coerceIn(0f, 1f)).toInt()
            c.drawPath(path, core)
            // fade everything upward: full at the bottom edge, gone by the upper third
            c.drawRect(rect, mask)
            c.restoreToCount(save)
        }

        // 3. Glass details: a bright top rim catching light, and a faint soft reflection across the top.
        if (glass > 0f) {
            rim.strokeWidth = 1f * dp
            rim.alpha = (255 * 0.9f * glass * a).toInt()
            c.drawPath(path, rim)
            if (!lite) {
                m.setScale(1f, 0.16f, 0f, 0f); m.postTranslate(w * 0.42f, h * 0.18f)
                glossShader.setLocalMatrix(m.apply { preScale(w * 0.42f, w * 0.42f) })
                gloss.shader = glossShader
                gloss.alpha = (255 * glass * a).toInt()
                val s = c.save(); c.clipPath(path); c.drawRect(rect, gloss); c.restoreToCount(s)
            }
        }
    }

    private var poolShader = RadialGradient(0f, 0f, 1f, intArrayOf(0xCCFFFFFF.toInt(), 0x40FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    private val glossShader = RadialGradient(0f, 0f, 1f, intArrayOf(0x1AFFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)

    private fun sizeShaders(w: Float, h: Float, ref: Float) {
        body.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(0xF20A0B10.toInt(), 0xF20D0E15.toInt(), 0xF5141621.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        rim.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(0x38FFFFFF, 0x0AFFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.3f, 0.6f), Shader.TileMode.CLAMP)
        // upward fade: the light is strongest at the lower edge and gone by ~30% of the height
        // the light reaches up about 85% of a capsule's height from the bottom edge, then it's gone
        val top = (h - ref * 0.85f).coerceAtLeast(0f)
        mask.shader = LinearGradient(0f, top, 0f, h, intArrayOf(0x00000000, 0x30000000, 0x90000000.toInt(), 0xFF000000.toInt()), floatArrayOf(0f, 0.25f, 0.62f, 1f), Shader.TileMode.CLAMP)
    }

    /** Rebuilds the flow shaders only when the colours have really changed (quantised), so steady states allocate nothing. */
    private fun colourShaders(w: Float, st: UnderlightState) {
        val d = st.deep.toArgb(); val md = st.mid.toArgb(); val ht = st.hot.toArgb()
        val k = (q(d).toLong() shl 42) or (q(md).toLong() shl 21) or q(ht).toLong()
        if (k == key && flow != null) return
        key = k
        val span = w * 1.6f
        flow = LinearGradient(0f, 0f, span, 0f, intArrayOf(d, md, ht, md, d, md, d), floatArrayOf(0f, 0.18f, 0.32f, 0.46f, 0.64f, 0.82f, 1f), Shader.TileMode.REPEAT)
        val white = 0xFFFFFFFF.toInt()
        poolShader = RadialGradient(0f, 0f, 1f, intArrayOf(ht, md, md and 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        coreFlow = LinearGradient(0f, 0f, span, 0f, intArrayOf(md, ht, white, ht, md, ht, md), floatArrayOf(0f, 0.18f, 0.32f, 0.46f, 0.64f, 0.82f, 1f), Shader.TileMode.REPEAT)
    }

    private fun q(c: Int): Int = ((c shr 19 and 0x1F) shl 10) or ((c shr 11 and 0x1F) shl 5) or (c shr 3 and 0x1F) or (0 shl 15)

    private companion object {
        // stroke width (× height), alpha
        // many thin steps, so the falloff reads as one smooth glow rather than rings
        val FULL = FloatArray(32).also { a -> for (n in 0 until 16) { val u = n / 15f; a[n * 2] = 1.5f * (1f - u) * (1f - u) + 0.05f; a[n * 2 + 1] = 0.085f + 0.095f * u } }
        val LITE = floatArrayOf(1.0f, 0.32f, 0.5f, 0.42f, 0.18f, 0.6f)
    }
}
