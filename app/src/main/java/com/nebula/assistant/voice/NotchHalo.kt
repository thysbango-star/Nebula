package com.nebula.assistant.voice

import android.graphics.RectF
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The notch halo: particles of light that rise from below the camera cut-out, hug its rim, and dissipate,
 * over a soft multi-lobe liquid gradient that breathes with the voice.
 *
 * The cut-out is a capsule signed-distance field: particles never enter it (d < 0 is pushed out) and are
 * repelled inside a 10 px buffer. Each particle lives three stages — RISE (from 90–190 px below, ±180 px across,
 * steered toward the rim), HUG (held at 18–26 px from the rim, moving round it), DISSIPATE (shrinks 1 → 0.15,
 * fades and drifts outward; 3.5× faster once Nebula goes quiet). Colours follow the state: listening cyan/blue,
 * thinking a violet swirl, speaking brighter with magenta on the peaks.
 *
 * A fixed pool of 140 particles in flat arrays: nothing is allocated per frame. dt is capped at 50 ms.
 * With "Remove animations" on, only a still, soft glow is shown.
 */
@Composable
fun NotchHalo() {
    val s by VoiceState.session.collectAsState()
    val edgeOn by Glass.edgeLight.collectAsState()
    val reduced = rememberReducedMotion()
    val view = LocalView.current
    val density = LocalDensity.current.density

    val sim = remember { HaloSim(140) }
    var frame by remember { mutableIntStateOf(0) }
    val phaseNow by rememberUpdatedState(if (s.active && edgeOn) s.phase else null)
    val levelNow by rememberUpdatedState(s.level)

    LaunchedEffect(s.active, edgeOn, reduced) {
        if (reduced) { sim.clear(); frame++; return@LaunchedEffect }
        var last = 0L
        while (true) {
            val more = withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
                sim.step(dt, phaseNow, levelNow, density)
                frame++
                phaseNow != null || sim.alive > 0 || sim.mesh > 0.005f
            }
            if (!more) break
        }
    }

    Canvas(Modifier.fillMaxSize()) {
        frame
        if (sim.notch.isEmpty) sim.locate(view, size.width, density)
        val n = sim.notch
        val cx = n.centerX(); val cy = n.centerY()
        val pal = sim.palette

        // Liquid mesh: four blurred lobes around the cut-out, breathing with the voice.
        val mesh = if (reduced) (if (phaseNow != null) 0.7f else 0f) else sim.mesh
        if (mesh > 0.005f) {
            val r0 = (32f + 16f * sim.level) * density * 2.2f
            for (i in 0 until 4) {
                val ang = sim.clock * (0.5f + i * 0.13f) + i * 1.5708f
                val ox = cos(ang) * n.width() * 0.45f; val oy = sin(ang) * 6f * density + n.height() * 0.4f
                val c = pal[i]
                drawCircle(Brush.radialGradient(0f to c.copy(alpha = 0.34f * mesh), 0.55f to c.copy(alpha = 0.10f * mesh), 1f to Color.Transparent,
                    center = Offset(cx + ox, cy + oy), radius = r0), radius = r0, center = Offset(cx + ox, cy + oy))
            }
        }

        // Particles
        for (i in 0 until sim.size) {
            if (sim.life[i] <= 0f) continue
            val a = sim.alpha[i]; if (a <= 0.01f) continue
            val r = sim.radius[i] * sim.scale[i] * density
            val c = lerp(pal[sim.hue[i]], Color.White, sim.bright[i])
            drawCircle(c.copy(alpha = a * 0.18f), radius = r * 3.2f, center = Offset(sim.x[i], sim.y[i]))
            drawCircle(c.copy(alpha = a), radius = r, center = Offset(sim.x[i], sim.y[i]))
        }
    }
}

private const val RISE = 0
private const val HUG = 1
private const val FADE = 2

private class HaloSim(val size: Int) {
    val x = FloatArray(size); val y = FloatArray(size)
    val vx = FloatArray(size); val vy = FloatArray(size)
    val life = FloatArray(size); val age = FloatArray(size); val hold = FloatArray(size)
    val stage = IntArray(size); val dir = FloatArray(size); val target = FloatArray(size)
    val scale = FloatArray(size); val alpha = FloatArray(size); val radius = FloatArray(size)
    val hue = IntArray(size); val bright = FloatArray(size)
    var alive = 0; private set
    var mesh = 0f; private set
    var level = 0f; private set
    var clock = 0f; private set
    private var spawnDebt = 0f
    val notch = RectF()
    var palette = LISTEN; private set
    private val rnd = Random(7)

    fun clear() { life.fill(0f); alive = 0; mesh = 0f }

    /** The camera cut-out at the top of the screen; a small virtual one at top centre if the phone has none. */
    fun locate(view: android.view.View, w: Float, d: Float) {
        val rects = runCatching {
            if (Build.VERSION.SDK_INT >= 29) view.display?.cutout?.boundingRects
            else view.rootWindowInsets?.displayCutout?.boundingRects
        }.getOrNull().orEmpty()
        val top = rects.filter { it.top < 200 * d && it.width() < w * 0.6f }.minByOrNull { it.top }
        if (top != null) notch.set(top.left.toFloat(), top.top.toFloat(), top.right.toFloat(), top.bottom.toFloat())
        else notch.set(w / 2f - 13f * d, 10f * d, w / 2f + 13f * d, 36f * d)
    }

    /** Signed distance to the cut-out capsule, and its outward normal into [n]. */
    private val n = FloatArray(2)
    private fun sdf(px: Float, py: Float): Float {
        val cx = notch.centerX(); val cy = notch.centerY()
        val r = min(notch.width(), notch.height()) / 2f
        val hx = max(0f, notch.width() / 2f - r); val hy = max(0f, notch.height() / 2f - r)
        val qx = px - cx; val qy = py - cy
        val ex = max(abs(qx) - hx, 0f) * (if (qx < 0) -1f else 1f)
        val ey = max(abs(qy) - hy, 0f) * (if (qy < 0) -1f else 1f)
        val len = sqrt(ex * ex + ey * ey)
        if (len < 1e-3f) { n[0] = 0f; n[1] = 1f } else { n[0] = ex / len; n[1] = ey / len }
        return len - r
    }

    fun step(dt: Float, phase: VoiceState.Phase?, lvl: Float, d: Float) {
        if (notch.isEmpty || dt <= 0f) return
        clock += dt
        level += (lvl - level) * (1f - exp(-dt * if (lvl > level) 14f else 4f))
        val on = phase != null && phase != VoiceState.Phase.DONE && phase != VoiceState.Phase.ERROR
        mesh += ((if (on) 0.55f + 0.45f * level else 0f) - mesh) * (1f - exp(-dt / 0.25f))
        palette = when (phase) { VoiceState.Phase.THINKING -> THINK; VoiceState.Phase.SPEAKING -> SPEAK; else -> LISTEN }
        val swirl = if (phase == VoiceState.Phase.THINKING) 2.2f else 1f

        // Spawn
        if (on) {
            spawnDebt += dt * when (phase) { VoiceState.Phase.SPEAKING -> 40f + 50f * level; VoiceState.Phase.THINKING -> 45f; else -> 30f + 40f * level }
            while (spawnDebt >= 1f) { spawnDebt -= 1f; spawn(d) }
        } else spawnDebt = 0f

        val fadeSpeed = if (on) 1f else 3.5f
        alive = 0
        for (i in 0 until size) {
            if (life[i] <= 0f) continue
            age[i] += dt
            val dist = sdf(x[i], y[i]); val nx = n[0]; val ny = n[1]
            val tx = -ny * dir[i]; val ty = nx * dir[i]
            when (stage[i]) {
                RISE -> {
                    // Head for the ring at d_target, then hand over to the hug.
                    val pull = (dist - target[i])
                    vx[i] += (-nx * pull * 3.2f + tx * 40f * d) * dt
                    vy[i] += (-ny * pull * 3.2f + ty * 40f * d) * dt
                    alpha[i] = min(1f, alpha[i] + dt * 3f)
                    if (abs(pull) < 12f * d || age[i] > 2.4f) { stage[i] = HUG; age[i] = 0f }
                    if (!on) { stage[i] = FADE; age[i] = 0f }
                }
                HUG -> {
                    val pull = dist - target[i]
                    val speed = (70f + 90f * level) * swirl * d
                    vx[i] += (-nx * pull * 9f + (tx * speed - vx[i]) * 2.5f) * dt
                    vy[i] += (-ny * pull * 9f + (ty * speed - vy[i]) * 2.5f) * dt
                    bright[i] = if (palette === SPEAK) (level * 0.6f).coerceIn(0f, 0.6f) else 0.12f
                    if (age[i] > hold[i] || !on) { stage[i] = FADE; age[i] = 0f }
                }
                else -> {
                    vx[i] += nx * 30f * d * dt; vy[i] += ny * 30f * d * dt
                    val k = dt * fadeSpeed / 0.9f
                    scale[i] = max(0.15f, scale[i] - k * 0.85f)
                    alpha[i] -= k
                    if (alpha[i] <= 0f) { life[i] = 0f; continue }
                }
            }
            // Exclusion: never inside the cut-out; pushed away within a 10 px buffer.
            if (dist < 10f * d) { val push = (10f * d - dist) * 14f; vx[i] += nx * push * dt; vy[i] += ny * push * dt }
            val damp = exp(-dt * 1.8f)
            vx[i] *= damp; vy[i] *= damp
            x[i] += vx[i] * dt; y[i] += vy[i] * dt
            val after = sdf(x[i], y[i]); if (after < 0f) { x[i] -= n[0] * after; y[i] -= n[1] * after }
            alive++
        }
    }

    private fun spawn(d: Float) {
        var slot = -1
        for (i in 0 until size) if (life[i] <= 0f) { slot = i; break }
        if (slot < 0) return
        val i = slot
        x[i] = notch.centerX() + (rnd.nextFloat() * 2f - 1f) * 180f * d * 0.5f
        y[i] = notch.bottom + (90f + rnd.nextFloat() * 100f) * d * 0.5f
        vx[i] = 0f; vy[i] = -(40f + rnd.nextFloat() * 40f) * d
        life[i] = 1f; age[i] = 0f; hold[i] = 1.2f + rnd.nextFloat() * 1.2f
        stage[i] = RISE; dir[i] = if (rnd.nextBoolean()) 1f else -1f
        target[i] = (18f + rnd.nextFloat() * 8f) * d * 0.5f
        scale[i] = 1f; alpha[i] = 0f; radius[i] = 1.1f + rnd.nextFloat() * 1.3f
        hue[i] = rnd.nextInt(4); bright[i] = 0.1f
    }

    companion object {
        // cobalt, violet, cyan, magenta — weighted per state
        val LISTEN = arrayOf(Color(0xFF22D3EE), Color(0xFF3B82F6), Color(0xFF22D3EE), Color(0xFF60A5FA))
        val THINK = arrayOf(Color(0xFF8B5CF6), Color(0xFFA78BFA), Color(0xFF3B82F6), Color(0xFF8B5CF6))
        val SPEAK = arrayOf(Color(0xFF3B82F6), Color(0xFFEC4899), Color(0xFF22D3EE), Color(0xFF8B5CF6))
    }
}
