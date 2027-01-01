package com.nebula.assistant.notch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import kotlin.math.pow
import kotlin.math.sin

/**
 * The island animation, in Beam. What you send pours into the island: a wave rolls down from the camera, the photo
 * pinches into a hanging drop, then drains up into the island. What you receive springs back out of it as a card.
 * Same timing as "Wallpaper into the island". Android 13 and newer (it needs the GPU shader); older phones keep the
 * notch views only. It never takes touches, and it takes itself away when it's done.
 */
object DropOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var showing: View? = null

    /** The first photo or video frame of what's being sent, pouring into the island. */
    fun pour(ctx: Context, uri: Uri?) = play(ctx, uri, receive = false)

    /** A received photo springing out of the island. */
    fun arrive(ctx: Context, uri: Uri?) = play(ctx, uri, receive = true)

    private fun play(ctx: Context, uri: Uri?, receive: Boolean) {
        if (Build.VERSION.SDK_INT < 33 || uri == null) return
        val host: Context = com.nebula.assistant.device.NebulaAccessibility.instance ?: return
        val reduced = runCatching { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
        if (reduced) return
        Thread {
            val bmp = runCatching { load(ctx, uri) }.getOrNull() ?: return@Thread
            main.post { show(host, bmp, receive) }
        }.start()
    }

    @RequiresApi(33)
    private fun load(ctx: Context, uri: Uri): Bitmap? {
        val type = ctx.contentResolver.getType(uri).orEmpty()
        if (type.startsWith("video/")) return runCatching {
            android.media.MediaMetadataRetriever().use { r -> r.setDataSource(ctx, uri); r.getScaledFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 1080, 1920) }
        }.getOrNull()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1080 && bounds.outHeight / (sample * 2) >= 1080) sample *= 2
        return ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }

    @RequiresApi(33)
    private fun show(host: Context, bmp: Bitmap, receive: Boolean) {
        val wm = host.getSystemService(WindowManager::class.java) ?: return
        showing?.let { runCatching { wm.removeView(it) } }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "Nebula Beam drop"
        }
        lateinit var v: View
        v = PourView(host, bmp, receive) { main.post { runCatching { wm.removeView(v) }; if (showing === v) showing = null } }
        runCatching { wm.addView(v, lp); showing = v }
    }

    // ------------------------------------------------------------------ the look at time t (from "Wallpaper into the island")

    private class Look { var tip = 2f; var p = 10f; var q = .5f; var morph = 0f; var dome = 0f; var warp = 0f; var rise = 0f; var glow = 0f; var vis = 1f; var wave = 0f; var wamp = 0f }

    private fun clamp(x: Float, a: Float = 0f, b: Float = 1f) = x.coerceIn(a, b)
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun ss(a: Float, b: Float, x: Float): Float { val t = clamp((x - a) / (b - a)); return t * t * (3 - 2 * t) }
    private fun inOut(t: Float) = if (t < .5f) 4 * t * t * t else 1 - (-2 * t + 2).pow(3) / 2
    private fun outCubic(t: Float) = 1 - (1 - t).pow(3)

    private fun at(t: Float): Look {
        val L = Look()
        if (t > -.24f && t < .75f) { val w = t + .24f; L.wave = 1.32f * w + .1f * w * w; L.wamp = .026f * ss(0f, .13f, w) * (1 - ss(.72f, 1.12f, L.wave)) }
        if (t <= 0f) return L
        val a = clamp((t - .08f) / .25f); val b = clamp((t - .33f) / .3f); val r = clamp((t - 1.25f) / .54f)
        var tip = if (t < .08f) 1.06f else if (t < .33f) lerp(1.06f, .66f, inOut(a)) else lerp(.66f, .90f, outCubic(b))
        if (t >= .62f) tip = .90f + .008f * sin((t - .62f) * 5.2f)
        if (r > 0) tip *= 1 - r.pow(1.45f)
        L.tip = tip; L.p = lerp(40f, 4.5f, inOut(a)); L.q = lerp(.5f, .6f, inOut(a)); L.morph = inOut(b); L.dome = ss(0f, .35f, r)
        L.warp = if (t < .33f) .5f * inOut(a) else lerp(.5f, 1f, outCubic(b))
        L.glow = ss(.18f, .6f, t) * (1 - ss(.3f, .7f, r)); L.rise = r; L.vis = 1 - ss(.78f, 1f, r)
        return L
    }

    @RequiresApi(33)
    private class PourView(ctx: Context, private val photo: Bitmap, private val receive: Boolean, private val done: () -> Unit) : View(ctx) {
        private val shader = RuntimeShader(AGSL)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val plain = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val start = SystemClock.uptimeMillis()
        private var ready = false
        private val end = if (receive) 1.7f else 2.15f

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            if (w <= 0 || h <= 0) return
            // Cover the screen with the photo, centred, for both the sharp and the soft (blurred) copies.
            val s = maxOf(w / photo.width.toFloat(), h / photo.height.toFloat())
            val m = Matrix().apply { setScale(s, s); postTranslate((w - photo.width * s) / 2f, (h - photo.height * s) / 2f) }
            val sharp = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m); filterMode = BitmapShader.FILTER_MODE_LINEAR }
            val small = Bitmap.createScaledBitmap(photo, 28, maxOf(1, 28 * photo.height / photo.width), true)
            val ks = photo.width / 28f
            val m2 = Matrix(m).apply { preScale(ks, ks) }
            val soft = BitmapShader(small, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m2); filterMode = BitmapShader.FILTER_MODE_LINEAR }
            shader.setInputShader("img", sharp); shader.setInputShader("soft", soft)
            shader.setFloatUniform("res", w.toFloat(), h.toFloat())
            paint.shader = shader
            ready = true
        }

        override fun onDraw(c: Canvas) {
            val t = (SystemClock.uptimeMillis() - start) / 1000f
            if (ready) { if (receive) spring(c, t) else drain(c, t) }
            if (t < end) postInvalidateOnAnimation() else done()
        }

        /** Sending: fade in, the wave, the pinch, the hang, the drain into the island, then gone. */
        private fun drain(c: Canvas, t: Float) {
            val L = at(t - .42f)
            val fade = ss(0f, .18f, t) * (1f - ss(end - .3f, end, t))
            shader.setFloatUniform("tip", L.tip); shader.setFloatUniform("P", L.p); shader.setFloatUniform("Q", L.q)
            shader.setFloatUniform("morph", L.morph); shader.setFloatUniform("dome", L.dome); shader.setFloatUniform("warp", L.warp)
            shader.setFloatUniform("rise", L.rise); shader.setFloatUniform("glow", L.glow); shader.setFloatUniform("vis", L.vis)
            shader.setFloatUniform("wave", L.wave); shader.setFloatUniform("wamp", L.wamp); shader.setFloatUniform("fade", fade)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }

        /** Receiving: the photo springs out of the island as a card (70% to full in a quarter second), holds, then goes. */
        private fun spring(c: Canvas, t: Float) {
            val w = width.toFloat(); val h = height.toFloat()
            val dim = ss(0f, .15f, t) * (1f - ss(end - .3f, end, t))
            c.drawColor(android.graphics.Color.argb((dim * 200).toInt(), 0, 0, 0))
            val k = clamp(t / .26f)
            val scale = lerp(.70f, 1f, k.pow(1.2f)) * (1f - .06f * ss(end - .3f, end, t))
            val alpha = clamp((k - .05f) / .5f) * (1f - ss(end - .3f, end, t))
            val cw = w * .86f; val ch = minOf(h * .62f, cw * photo.height / photo.width.toFloat())
            val cx = w / 2f; val top = h * .08f + (1f - k) * -h * .05f
            c.save(); c.translate(cx, top); c.scale(scale, scale); c.translate(-cw / 2f, 0f)
            val r = RectF(0f, 0f, cw, ch)
            val path = android.graphics.Path().apply { addRoundRect(r, 56f, 56f, android.graphics.Path.Direction.CW) }
            c.clipPath(path)
            plain.alpha = (alpha * 255).toInt()
            val s = maxOf(cw / photo.width, ch / photo.height)
            val dst = RectF((cw - photo.width * s) / 2f, (ch - photo.height * s) / 2f, (cw + photo.width * s) / 2f, (ch + photo.height * s) / 2f)
            c.drawBitmap(photo, null, dst, plain)
            c.restore()
        }
    }

    private const val AGSL = """
uniform shader img;
uniform shader soft;
uniform float2 res;
uniform float tip;
uniform float P;
uniform float Q;
uniform float morph;
uniform float dome;
uniform float warp;
uniform float rise;
uniform float glow;
uniform float vis;
uniform float wave;
uniform float wamp;
uniform float fade;

half3 tx(float2 u, float lod) {
    float2 p = clamp(u, 0.0, 1.0) * res;
    half3 a = img.eval(p).rgb;
    half3 b = soft.eval(p).rgb;
    return mix(a, b, half(clamp(lod / 4.0, 0.0, 1.0)));
}
float hw(float s) {
    s = clamp(s, 0.0, 1.0);
    float box = pow(max(1.0 - pow(s, P), 0.0), Q);
    float sm = 0.52;
    float lemon = s < sm ? mix(0.55, 1.0, pow(sin(1.5708 * s / sm), 0.7)) : pow(max(cos(1.5708 * (s - sm) / (1.0 - sm)), 0.0), 0.78);
    float domed = pow(max(1.0 - pow(s, 2.4), 0.0), 0.55);
    return 0.5 * mix(mix(box, lemon, morph), domed, dome);
}
float mapY(float s) { return pow(clamp(s, 0.0, 1.0), 1.0 + 0.22 * warp * (1.0 - dome)) * (1.0 - 0.2 * warp); }
half3 sat(half3 c, float k) { half l = dot(c, half3(0.3, 0.55, 0.15)); return max(mix(half3(l), c, half(k)), half3(0.0)); }
float ringF(float x) { return sin(2.7 * x) * exp(-x * x * 0.75); }
float2 ripple(float2 u, float k) {
    float2 p = float2((u.x - 0.5) * res.x / res.y, u.y - 0.02);
    float d = length(p);
    float2 dp = p / max(d, 0.0001) * ringF((d - wave) / 0.058) * wamp * k;
    return u - float2(dp.x * res.y / res.x, dp.y);
}
float ringLit(float2 u) {
    float2 p = float2((u.x - 0.5) * res.x / res.y, u.y - 0.02);
    float x = (length(p) - wave) / 0.058;
    return (2.7 * cos(2.7 * x) - 1.5 * x * sin(2.7 * x)) * exp(-x * x * 0.75) * wamp / 0.026;
}
half3 shine(half3 c, float lit) {
    half l = dot(c, half3(0.3, 0.55, 0.15));
    return c * half(1.0 + 0.07 * lit) + half3(0.75, 0.88, 1.0) * half(pow(max(lit, 0.0) / 2.7, 3.0) * 0.1 * smoothstep(0.02, 0.3, float(l)));
}
half4 main(float2 fc) {
    float2 uv0 = fc / res;
    float lit = wamp > 0.0 ? ringLit(uv0) : 0.0;
    float2 uv = wamp > 0.0 ? ripple(uv0, 1.0) : uv0;
    if (tip > 1.5) {
        half3 c0 = half3(tx(uv, 0.0).r, tx(ripple(uv0, 1.14), 0.0).g, tx(ripple(uv0, 1.28), 0.0).b);
        return half4(shine(c0, lit) * half(fade), half(fade));
    }
    float s = uv.y / max(tip, 0.001);
    float h = hw(s);
    float dx = (h - abs(uv.x - 0.5)) * res.x;
    float dy = (tip - uv.y) * res.y;
    float d = min(dx, dy);
    float e = mix(2.0, 40.0, warp) + rise * 50.0;
    float m = smoothstep(-e * 0.45, e, d);
    float nx = clamp((uv.x - 0.5) / max(h, 0.001), -1.0, 1.0);
    nx *= 1.0 - 0.16 * warp * (1.0 - nx * nx);
    float2 src = float2(0.5 + 0.5 * nx, mapY(s));
    float near = 1.0 - smoothstep(0.0, 56.0, d);
    float drain = smoothstep(tip - 0.55, tip, uv.y) * 7.0 * smoothstep(0.0, 0.4, rise) + rise * 2.5;
    float lod = warp * 3.2 * near + drain + warp * 3.4 * (1.0 - smoothstep(0.06, 0.4, uv.y)) * (1.0 - dome);
    float ca = (warp * 0.007 * near + rise * 0.012) * nx;
    half3 col = half3(tx(src + float2(ca, 0.0), lod).r, tx(src, lod).g, tx(src - float2(ca, 0.0), lod).b);
    if (rise > 0.0) {
        half3 acc = half3(0.0);
        for (int k = 1; k <= 6; k++) { acc += tx(src - float2(0.0, float(k) * 0.022 * rise), lod + 1.0); }
        col = mix(col, acc / 6.0, half(smoothstep(0.0, 0.3, rise) * 0.7));
    }
    float vio = clamp(drain / 6.0, 0.0, 1.0);
    col = mix(col, sat(col, 1.35) * half3(0.85, 0.72, 1.2) + half3(0.03, 0.01, 0.08), half(vio * 0.7));
    float below = smoothstep(0.7, 1.0, s);
    float2 aSrc = float2(mix(0.5 + 0.5 * clamp((uv.x - 0.5) / max(h, 0.08), -1.0, 1.0), uv.x, below), mapY(clamp(s, 0.0, 1.0)));
    float out1 = max(-d, 0.0);
    half3 aura = sat(tx(aSrc, 4.0), 1.45) * half(exp(-out1 / (24.0 + 50.0 * rise)) * (0.1 + 0.55 * warp));
    half3 sky = sat(tx(float2(0.5 + (uv.x - 0.5) * 0.8, uv.y * 0.5), 4.0), 1.3) * half((1.0 - smoothstep(0.0, 0.45, uv.y)) * warp * 0.3);
    half3 base = sat(tx(float2(uv.x, 0.9), 4.0), 1.5) * half(smoothstep(0.55, 1.1, uv.y) * 0.42 * glow);
    half3 outside = (aura + sky + base) * half(1.0 - 0.4 * rise);
    half3 c2 = mix(outside, col, half(m)) * half(vis);
    return half4(shine(c2, lit) * half(fade), half(fade));
}
"""
}
