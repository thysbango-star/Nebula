package com.nebula.assistant.edge

import android.graphics.Matrix
import android.graphics.RectF
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/*
 * Drawing kit for the Nebula Edge.
 *
 *  - Liquid shapes: every shape is joined to one edge of the content (the shrunk screen) with concave fillets, so it
 *    reads as the black edge itself flowing in, never as a card laid on top.
 *  - The orb: a glossy glass ring (Ember → peach → Violet) that can be a drop, a ring, a capsule or a button.
 *  - Liquid Glass over content: the edge holds a frozen picture of the screen, so glass pieces really bend (lens) and
 *    frost (a soft copy of the picture) what is behind them, with a light rim on the edge facing the light.
 */

internal val EdgeEmber = Color(0xFFF2A31B)
internal val EdgePeach = Color(0xFFFFC9A8)
internal val EdgeViolet = Color(0xFF9B7BFF)
internal val EdgeLavender = Color(0xFFC9B8FF)
internal val EdgeInk = Color(0xFF0B0B0D)
internal val EdgeDim = Color(0xFF9A9AA0)

/** Which edge of the content a shape grows from. */
enum class Side { TOP, BOTTOM, LEFT, RIGHT }

/**
 * One liquid shape. [anchor] is its centre along the edge, [along] its length along the edge, [depth] how far it
 * reaches into the content, [corner] the radius of its two outer corners and [fillet] the concave curve where it
 * meets the edge. All in pixels.
 */
data class EdgeShape(val side: Side, val anchor: Float, val along: Float, val depth: Float, val corner: Float, val fillet: Float) {
    /** The shape's body (without fillets) in screen pixels. */
    fun body(c: Rect): Rect {
        val h = along / 2
        return when (side) {
            Side.TOP -> Rect(anchor - h, c.top, anchor + h, c.top + depth)
            Side.BOTTOM -> Rect(anchor - h, c.bottom - depth, anchor + h, c.bottom)
            Side.LEFT -> Rect(c.left, anchor - h, c.left + depth, anchor + h)
            Side.RIGHT -> Rect(c.right - depth, anchor - h, c.right, anchor + h)
        }
    }
}

internal class ShapeBuilder {
    private val local = android.graphics.Path()
    private val out = android.graphics.Path()
    private val m = Matrix()
    private val r = RectF()

    /** The shape as a Compose path, or null when it has no size yet. */
    fun build(s: EdgeShape, c: Rect): Path? {
        val d = s.depth
        if (d < 0.5f || s.along < 1f) return null
        val half = s.along / 2
        val f = s.fillet.coerceAtMost(d * 0.5f).coerceAtMost(half).coerceAtLeast(0f)
        val rr = s.corner.coerceAtMost(d - f).coerceAtMost(half).coerceAtLeast(0f)
        val xl = -half; val xr = half
        local.reset()
        // Local frame: x runs along the edge, y runs into the content. Start just inside the black margin.
        local.moveTo(xl - f, -3f)
        local.lineTo(xl - f, 0f)
        if (f > 0f) { r.set(xl - 2 * f, 0f, xl, 2 * f); local.arcTo(r, 270f, 90f, false) }
        local.lineTo(xl, d - rr)
        if (rr > 0f) { r.set(xl, d - 2 * rr, xl + 2 * rr, d); local.arcTo(r, 180f, -90f, false) }
        local.lineTo(xr - rr, d)
        if (rr > 0f) { r.set(xr - 2 * rr, d - 2 * rr, xr, d); local.arcTo(r, 90f, -90f, false) }
        local.lineTo(xr, f)
        if (f > 0f) { r.set(xr, 0f, xr + 2 * f, 2 * f); local.arcTo(r, 180f, 90f, false) }
        local.lineTo(xr + f, -3f)
        local.close()
        // x' = a·x + b·y + c ; y' = d·x + e·y + f
        when (s.side) {
            Side.TOP -> m.setValues(floatArrayOf(1f, 0f, s.anchor, 0f, 1f, c.top, 0f, 0f, 1f))
            Side.BOTTOM -> m.setValues(floatArrayOf(1f, 0f, s.anchor, 0f, -1f, c.bottom, 0f, 0f, 1f))
            Side.LEFT -> m.setValues(floatArrayOf(0f, 1f, c.left, 1f, 0f, s.anchor, 0f, 0f, 1f))
            Side.RIGHT -> m.setValues(floatArrayOf(0f, -1f, c.right, 1f, 0f, s.anchor, 0f, 0f, 1f))
        }
        out.reset()
        local.transform(m, out)
        return out.asComposePath()
    }
}

/** The frozen screen drawn into the content rectangle with the display's corner radius. */
internal fun DrawScope.drawContent(shot: ImageBitmap, c: Rect, radius: Float) {
    val p = Path().apply { addRoundRect(RoundRect(c, CornerRadius(radius))) }
    clipPath(p) { drawImage(shot, dstOffset = IntOffset(c.left.toInt(), c.top.toInt()), dstSize = IntSize(c.width.toInt().coerceAtLeast(1), c.height.toInt().coerceAtLeast(1))) }
}

/**
 * Light that lives where the black edge meets the content while Nebula listens: a soft iridescent band just inside
 * the content's rounded edge, brighter when you speak, plus a crisp line on the boundary.
 */
internal fun DrawScope.edgeLight(c: Rect, radius: Float, level: Float, spin: Float, alpha: Float) {
    if (alpha <= 0.01f) return
    val clip = Path().apply { addRoundRect(RoundRect(c, CornerRadius(radius))) }
    val centre = c.center
    val colors = listOf(EdgeEmber, EdgePeach, EdgeViolet, Color(0xFF7AA8FF), EdgeEmber)
    val sweep = object : androidx.compose.ui.graphics.ShaderBrush() {
        override fun createShader(size: Size): android.graphics.Shader =
            android.graphics.SweepGradient(centre.x, centre.y, colors.map { it.toArgbCompat() }.toIntArray(), null)
                .apply { setLocalMatrix(Matrix().apply { setRotate(spin, centre.x, centre.y) }) }
    }
    val wide = 26f * density * (0.7f + 0.6f * level)
    clipPath(clip) {
        listOf(wide to 0.12f, wide * 0.36f to 0.30f).forEach { (w, a) ->
            drawRoundRect(sweep, c.topLeft, c.size, CornerRadius(radius), alpha = a * alpha * (0.55f + 0.45f * level), style = Stroke(w))
        }
    }
    drawRoundRect(sweep, c.topLeft, c.size, CornerRadius(radius), alpha = 0.85f * alpha, style = Stroke(1.4f * density))
}

private fun Color.toArgbCompat(): Int = android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

/**
 * The orb. [w]×[h] is its outer size; [band] its ring thickness (half the short side = a solid drop or capsule).
 * [lens] draws the frozen screen magnified inside the hole, so the ring is a real piece of glass over content.
 */
internal fun DrawScope.glassOrb(
    centre: Offset, w: Float, h: Float, band: Float, t: Float,
    alpha: Float = 1f, tint: Color? = null,
    lens: ImageBitmap? = null, content: Rect? = null,
) {
    if (alpha <= 0.01f || w < 1f || h < 1f) return
    val outer = Rect(centre.x - w / 2, centre.y - h / 2, centre.x + w / 2, centre.y + h / 2)
    val r = min(w, h) / 2
    val b = band.coerceIn(0f, r)
    val solid = b >= r - 0.5f
    val inner = Rect(outer.left + b, outer.top + b, outer.right - b, outer.bottom - b)
    val innerR = (r - b).coerceAtLeast(0f)

    // Soft glow under the glass.
    val g = r * 1.9f
    drawCircle(Brush.radialGradient(listOf((tint ?: EdgeViolet).copy(alpha = 0.34f * alpha), (tint ?: EdgeEmber).copy(alpha = 0.10f * alpha), Color.Transparent), centre, g), g, centre)

    // The hole is real glass: what's behind, slightly magnified.
    if (!solid && lens != null && content != null && innerR > 1f) {
        val hole = Path().apply { addRoundRect(RoundRect(inner, CornerRadius(innerR))) }
        clipPath(hole) {
            withTransform({ scale(1.32f, 1.32f, centre) }) {
                drawImage(lens, dstOffset = IntOffset(content.left.toInt(), content.top.toInt()), dstSize = IntSize(content.width.toInt().coerceAtLeast(1), content.height.toInt().coerceAtLeast(1)))
            }
            drawRect(Color.White.copy(alpha = 0.06f * alpha), inner.topLeft, inner.size)
        }
    }

    val ring = Path().apply {
        fillType = PathFillType.EvenOdd
        addRoundRect(RoundRect(outer, CornerRadius(r)))
        if (!solid) addRoundRect(RoundRect(inner, CornerRadius(innerR)))
    }
    // Iridescent body: the colours drift slowly round the ring.
    // The colours drift round the ring on layered waves rather than at one steady speed.
    val a = t * 0.6f + 0.45f * sin(t * 0.83f) + 0.25f * sin(t * 1.7f + 2f)
    val dx = cos(a) * w * 0.6f; val dy = sin(a) * h * 0.6f
    val body = if (tint != null) Brush.linearGradient(listOf(tint.copy(alpha = 0.9f), tint), centre - Offset(dx, dy), centre + Offset(dx, dy))
    else Brush.linearGradient(listOf(EdgeEmber, EdgePeach, EdgeViolet), centre - Offset(dx, dy), centre + Offset(dx, dy))
    drawPath(ring, body, alpha = alpha)
    clipPath(ring) {
        // Volume: lit from the top, a little shade underneath.
        drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.42f), 0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.22f), startY = outer.top, endY = outer.bottom),
            outer.topLeft, outer.size, alpha = alpha)
        // Specular highlight, top left.
        val hc = Offset(outer.left + w * 0.30f, outer.top + h * 0.24f)
        val hr = min(w, h) * 0.32f
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.9f), Color.Transparent), hc, hr), hr, hc, alpha = alpha)
    }
    // The light rim of Liquid Glass.
    val sw = (0.9f * density).coerceAtLeast(1f)
    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.75f), Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.35f)), outer.top, outer.bottom),
        outer.topLeft, outer.size, CornerRadius(r), alpha = alpha, style = Stroke(sw))
    if (!solid && innerR > 1f) drawRoundRect(Color.White.copy(alpha = 0.28f * alpha), inner.topLeft, inner.size, CornerRadius(innerR), style = Stroke(sw))
}

/**
 * A Liquid Glass capsule or card over the frozen screen: frosted from a soft copy of the picture, bent a little at
 * its edge, lit along the top, with a faint shadow so it floats.
 */
internal fun DrawScope.glassOver(rect: Rect, radius: Float, soft: ImageBitmap?, content: Rect, alpha: Float = 1f) {
    if (alpha <= 0.01f) return
    val rr = RoundRect(rect, CornerRadius(radius))
    val p = Path().apply { addRoundRect(rr) }
    // Shadow so it floats above the content.
    drawRoundRect(Color.Black.copy(alpha = 0.18f * alpha), rect.topLeft + Offset(0f, 3f * density), rect.size, CornerRadius(radius))
    clipPath(p) {
        if (soft != null) withTransform({ scale(1.08f, 1.08f, rect.center) }) {
            drawImage(soft, dstOffset = IntOffset(content.left.toInt(), content.top.toInt()), dstSize = IntSize(content.width.toInt().coerceAtLeast(1), content.height.toInt().coerceAtLeast(1)), alpha = alpha)
        }
        drawRect(Color.White.copy(alpha = 0.16f * alpha), rect.topLeft, rect.size)
        drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.30f * alpha), 0.5f to Color.Transparent, 1f to Color.White.copy(alpha = 0.08f * alpha), startY = rect.top, endY = rect.bottom), rect.topLeft, rect.size)
    }
    val sw = 1f * density
    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.7f * alpha), Color.White.copy(alpha = 0.10f * alpha), Color.White.copy(alpha = 0.3f * alpha)), rect.top, rect.bottom),
        rect.topLeft + Offset(sw / 2, sw / 2), Size(rect.width - sw, rect.height - sw), CornerRadius(radius), style = Stroke(sw))
}

/** A white result card with Nebula's peach-to-lavender outline and a soft glow (as in the reference). */
internal fun DrawScope.resultCard(rect: Rect, radius: Float, alpha: Float, fill: Color = Color.White) {
    if (alpha <= 0.01f) return
    val glow = 10f * density
    drawRoundRect(Brush.linearGradient(listOf(EdgePeach.copy(alpha = 0.35f * alpha), EdgeLavender.copy(alpha = 0.35f * alpha)), rect.topLeft, rect.bottomRight),
        rect.topLeft - Offset(glow / 2, glow / 2), Size(rect.width + glow, rect.height + glow), CornerRadius(radius + glow / 2))
    drawRoundRect(fill.copy(alpha = fill.alpha * alpha), rect.topLeft, rect.size, CornerRadius(radius))
    val sw = 2f * density
    drawRoundRect(Brush.linearGradient(listOf(EdgePeach, EdgeLavender), rect.topLeft, rect.bottomRight), rect.topLeft + Offset(sw / 2, sw / 2),
        Size(rect.width - sw, rect.height - sw), CornerRadius(radius), alpha = alpha, style = Stroke(sw))
}

internal fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t
internal fun lerpRect(a: Rect, b: Rect, t: Float) = Rect(lerpF(a.left, b.left, t), lerpF(a.top, b.top, t), lerpF(a.right, b.right, t), lerpF(a.bottom, b.bottom, t))
