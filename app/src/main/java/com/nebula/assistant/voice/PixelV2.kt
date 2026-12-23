package com.nebula.assistant.voice

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

/**
 * V2 — Nebula's pixel engine: the call-up light, measured frame by frame from Gemini's call-up.
 *
 *  0.00–0.45 s  a rim of light runs from the bottom centre up both sides of the screen to the top, following the
 *               display's rounded corners; the bottom of the screen takes a soft blue-violet haze
 *  0.00–1.20 s  a fine grid of pixels rises out of the pill as a dome, brightest at its leading edge
 *  0.90–1.80 s  the rim falls back down the sides to the bottom and fades; the dome falls and the pixels fade
 *  after        only the pill (and, while Nebula thinks or speaks, a faint glow along the bottom edge)
 *
 * V2 Lite (Android 8–9, low-memory phones, or "Lighter effects"): a coarser pixel grid, fewer rim layers, same timing.
 * Everything is plain Canvas: points batched by brightness into a few drawPoints calls, nested strokes of the screen
 * outline, LinearGradient/SweepGradient shaders. No blur, no RuntimeShader, so it's identical on API 26.
 * Paints, paths and buffers are reused; nothing is allocated per frame once sized.
 */
object V2 {
    const val DURATION = 1.85f        // the intro's length; after it only the ambient glow can redraw
    private val Lavender = Color(0xFFB9B2FF)
    private val Ice = Color(0xFFDCE8FF)
    internal val palette = intArrayOf(0xFF1A3BDB.toInt(), 0xFF2E6BFF.toInt(), 0xFF22D3EE.toInt(), 0xFF8B5CF6.toInt(), 0xFFEC4899.toInt(), 0xFF2E6BFF.toInt(), 0xFF1A3BDB.toInt())
    internal val dotTint = intArrayOf(lerp(Lavender, Ice, 0f).toArgb(), Ice.toArgb(), lerp(Lavender, Color.White, 0.4f).toArgb(), Lavender.toArgb(), Ice.toArgb())

    internal fun ease(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).let { it * it * it }
    internal fun smooth(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }
}

/** One overlay's renderer. Draw with [draw] on the overlay's native canvas each frame. */
internal class V2Renderer {
    private val rim = Path(); private val seg = Path(); private val measure = PathMeasure()
    private var rimLen = 0f
    private val rect = RectF()
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val wash = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val m = Matrix()
    private var w = -1f; private var h = -1f; private var corner = -1f; private var lite = false
    private var sweep: Shader? = null
    private var dotShader: Shader? = null
    private val buckets = 6
    private var pts: Array<FloatArray> = Array(buckets) { FloatArray(0) }
    private val counts = IntArray(buckets)

    /**
     * [t] seconds since the call-up began (≥ V2.DURATION: intro over). [open] 0..1 fades it all with the pill.
     * [ambient] 0..1 is the faint bottom glow while Nebula thinks or speaks. [phase] keeps the colours flowing.
     */
    fun draw(c: Canvas, w: Float, h: Float, dp: Float, corner: Float, pill: Float, t: Float, open: Float, ambient: Float, phase: Float, lite: Boolean) {
        if (w != this.w || h != this.h || corner != this.corner || lite != this.lite) size(w, h, corner, dp, lite)
        if (open <= 0.005f) return

        // ---- timeline
        val reveal = if (t < 0.9f) V2.ease(t / 0.45f) else 1f - V2.ease((t - 0.9f) / 0.8f)
        val rimA = (if (t < 0.9f) V2.smooth(0f, 0.12f, t) else 1f - V2.smooth(0.9f, 1.7f, t)) * open
        val dome = if (t < 1.2f) V2.ease(t / 1.2f) else 1f - 0.3f * V2.smooth(1.2f, 1.8f, t)          // rises, then falls back a little
        val dotA = (V2.smooth(0f, 0.25f, t) * (1f - V2.smooth(1.05f, 1.8f, t))) * open
        val washA = maxOf(rimA * 0.9f, ambient * 0.35f * open)

        // ---- the flowing colours, turned around the screen
        m.setRotate(phase * 40f, w / 2f, h / 2f); sweep?.setLocalMatrix(m)

        // bottom haze: soft blue-violet rising ~24% up the screen
        if (washA > 0.01f) {
            wash.alpha = (255 * 0.55f * washA).toInt().coerceIn(0, 255)
            c.drawRect(0f, h * 0.70f, w, h, wash)
        }

        // the rim: two segments growing from the bottom centre up each side (and retracting the same way)
        if (rimA > 0.01f && reveal > 0.002f) {
            seg.reset()
            val half = rimLen * 0.5f * reveal
            measure.getSegment(0f, half, seg, true)
            measure.getSegment(rimLen - half, rimLen, seg, true)
            rimPaint.shader = sweep
            val layers = if (lite) LITE else FULL
            for (k in layers.indices step 2) {
                rimPaint.strokeWidth = layers[k] * dp
                rimPaint.alpha = (255 * layers[k + 1] * rimA).toInt().coerceIn(0, 255)
                c.drawPath(seg, rimPaint)
            }
        }
        // ambient: a faint light along the bottom edge only, while Nebula thinks or speaks
        if (ambient > 0.01f && rimA < 0.3f) {
            seg.reset(); val a = rimLen * 0.16f
            measure.getSegment(0f, a, seg, true); measure.getSegment(rimLen - a, rimLen, seg, true)
            rimPaint.shader = sweep
            rimPaint.strokeWidth = 14f * dp; rimPaint.alpha = (255 * 0.16f * ambient * open).toInt().coerceIn(0, 255); c.drawPath(seg, rimPaint)
            rimPaint.strokeWidth = 3f * dp; rimPaint.alpha = (255 * 0.45f * ambient * open).toInt().coerceIn(0, 255); c.drawPath(seg, rimPaint)
        }

        // ---- the pixels: a dome rising out of the pill, brightest at its leading edge
        if (dotA > 0.01f) {
            val step = (if (lite) 6.5f else 3.6f) * dp
            val cx = w / 2f
            val rx = w * 0.78f
            val ry = (h * 0.40f * dome).coerceAtLeast(1f)
            counts.fill(0)
            val top = (pill - ry * 1.05f).coerceAtLeast(0f)
            var row = 0
            var y = top
            while (y < h) {
                var x = if (row and 1 == 1) step / 2f else 0f
                val above = pill - y
                while (x < w) {
                    val dx = (x - cx) / rx
                    val d = if (above > 0f) sqrt(dx * dx + (above / ry) * (above / ry)) else kotlin.math.abs(dx) * 0.7f
                    if (d < 1.02f) {
                        // a bright band at the front, a softer fill behind it, nothing beyond
                        val front = exp(-((d - 0.9f) / 0.11f).let { it * it })
                        val k = ((0.28f * (1f - d * 0.6f) + 0.85f * front) * dotA).coerceIn(0f, 1f)
                        if (k > 0.06f) {
                            val b = ((k - 0.06f) / 0.94f * buckets).toInt().coerceIn(0, buckets - 1)
                            val arr = pts[b]; val n = counts[b]
                            if (n + 2 <= arr.size) { arr[n] = x; arr[n + 1] = y; counts[b] = n + 2 }
                        }
                    }
                    x += step
                }
                y += step; row++
            }
            dot.shader = dotShader
            for (b in 0 until buckets) if (counts[b] > 0) {
                val u = b / (buckets - 1f)
                dot.strokeWidth = (if (lite) 1.6f else 1.0f + 1.5f * u) * dp
                dot.alpha = (255 * (0.22f + 0.70f * u)).toInt()
                c.drawPoints(pts[b], 0, counts[b], dot)
            }
        }
    }

    private fun size(w: Float, h: Float, corner: Float, dp: Float, lite: Boolean) {
        this.w = w; this.h = h; this.corner = corner; this.lite = lite
        // the screen's outline, starting at the bottom centre and running clockwise (left side first)
        val r = corner.coerceIn(0f, min(w, h) / 2f)
        rim.reset()
        rim.moveTo(w / 2f, h)
        rim.lineTo(r, h); rect.set(0f, h - 2 * r, 2 * r, h); if (r > 0f) rim.arcTo(rect, 90f, 90f)
        rim.lineTo(0f, r); rect.set(0f, 0f, 2 * r, 2 * r); if (r > 0f) rim.arcTo(rect, 180f, 90f)
        rim.lineTo(w - r, 0f); rect.set(w - 2 * r, 0f, w, 2 * r); if (r > 0f) rim.arcTo(rect, 270f, 90f)
        rim.lineTo(w, h - r); rect.set(w - 2 * r, h - 2 * r, w, h); if (r > 0f) rim.arcTo(rect, 0f, 90f)
        rim.lineTo(w / 2f, h)
        measure.setPath(rim, false); rimLen = measure.length
        sweep = SweepGradient(w / 2f, h / 2f, V2.palette, null)
        wash.shader = LinearGradient(0f, h * 0.70f, 0f, h, intArrayOf(0x00000000, 0x407A6CFF, 0xB06A7CFF.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        dotShader = LinearGradient(0f, 0f, w, 0f, V2.dotTint, null, Shader.TileMode.CLAMP)
        // point buffers sized for the densest frame (whole lower half at this grid)
        val step = (if (lite) 6.5f else 3.6f) * dp
        val maxPts = ((w / step + 2) * (h * 0.62f / step + 2)).toInt() * 2
        pts = Array(buckets) { FloatArray(maxPts) }
    }

    private companion object {
        // rim strokes (dp, alpha): wide soft bloom → bright thin line on the edge
        val FULL = floatArrayOf(34f, 0.10f, 22f, 0.14f, 13f, 0.20f, 7f, 0.30f, 3f, 0.55f, 1.4f, 0.85f)
        val LITE = floatArrayOf(18f, 0.22f, 3f, 0.7f)
    }
}
