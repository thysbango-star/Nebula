package com.nebula.assistant.voice

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.util.Log
import android.view.TextureView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * The Liquid Engine on OpenGL ES 2.0, for Android 8–12 (AGSL, the shader language Nebula uses on Android 13, isn't
 * there before 13). It is the same shader, line for line, so the liquid looks and moves the same on every phone,
 * and it runs on the GPU on its own thread: the UI thread only hands over a few numbers each frame.
 *
 * It draws at half resolution (the liquid is soft, and that's a quarter of the work); TextureView scales it up.
 * [soft] feathers the edges and the surface, for places where Android 12+ blurs the light (there's no blur on 8–11).
 */
internal object GlLiquid {
    /** Set when the GPU path fails on this phone once, so every surface uses the drawn fallback from then on. */
    @Volatile var broken = false

    const val VERTEX = "attribute vec2 pos;\nvoid main() { gl_Position = vec4(pos, 0.0, 1.0); }\n"

    const val FRAGMENT = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform vec2 res;
uniform float t;
uniform float fill;
uniform float glow;
uniform float level;
uniform float violet;
uniform float magenta;
uniform float alphaMul;
uniform float grain;
uniform float soft;

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float noise(vec2 p) {
    vec2 i = floor(p); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
    float a = hash(i); float b = hash(i + vec2(1.0, 0.0)); float c = hash(i + vec2(0.0, 1.0)); float d = hash(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}
float fbm(vec2 p) {
    float v = 0.0; float a = 0.5;
    for (int k = 0; k < 4; k++) { v += a * noise(p); p = p * 2.03 + vec2(1.7, 9.2); a *= 0.5; }
    return v;
}
void main() {
    vec2 fc = vec2(gl_FragCoord.x, res.y - gl_FragCoord.y);
    vec2 uv = fc / res;
    float aspect = res.x / max(res.y, 1.0);
    vec2 p = vec2(uv.x * aspect, uv.y);
    vec2 q = vec2(p.x * 1.1 - t * 0.35, p.y * 1.6);
    float w = fbm(q + vec2(0.0, t * 0.05));
    float w2 = fbm(q * 1.7 + vec2(w * 1.5, -t * 0.08));
    float s1 = smoothstep(0.25, 0.75, fbm(q * 0.8 + vec2(3.1, 0.0)));
    float s2 = smoothstep(0.45, 0.85, w2);
    float s3 = smoothstep(0.50, 0.90, fbm(q * 0.9 + vec2(7.0, -t * 0.1)));
    float s4 = smoothstep(0.60, 0.95, fbm(q * 1.2 + vec2(-4.0, t * 0.07)));
    vec3 royal = vec3(0.10, 0.23, 0.86);
    vec3 electric = vec3(0.16, 0.45, 1.00);
    vec3 cyan = vec3(0.13, 0.83, 0.93);
    vec3 vio = vec3(0.55, 0.36, 0.96);
    vec3 mag = vec3(0.93, 0.29, 0.60);
    vec3 col = mix(royal, electric, s1);
    col = mix(col, cyan, s2 * 0.75);
    col = mix(col, vio, s3 * (0.30 + 0.70 * violet));
    col = mix(col, mag, s4 * (0.10 + 0.60 * magenta));
    float surf = 1.0 - fill + (sin(p.x * 5.0 + t * 2.0) * 0.05 + (w - 0.5) * 0.18) * (0.5 + level);
    float spread = 1.0 + 2.5 * soft;
    float body = smoothstep(surf - 0.10 * spread, surf + 0.16 * spread, uv.y);
    float d = (uv.y - surf) / (0.07 * spread);
    float crest = exp(-d * d);
    col = col * (0.72 + 0.5 * glow) + crest * vec3(0.55, 0.75, 1.0) * (0.30 + 0.50 * glow);
    col += (hash(fc + t) - 0.5) * grain;
    float a = clamp(body * (0.55 + 0.45 * glow) + crest * 0.40 * glow, 0.0, 1.0) * alphaMul;
    float edge = smoothstep(0.0, 0.32, min(uv.x, 1.0 - uv.x)) * smoothstep(0.0, 0.45, min(uv.y, 1.0 - uv.y));
    a *= mix(1.0, edge, soft);
    gl_FragColor = vec4(clamp(col, 0.0, 1.0) * a, a);
}
"""
}

/** One liquid surface on the GPU. Hand it the state each frame with [set]; it draws on its own thread. */
internal class GlLiquidView(context: Context, private val onFailed: () -> Unit) : TextureView(context), TextureView.SurfaceTextureListener {
    private val lock = Object()
    private val u = FloatArray(10)          // phase, fill, glow, level, violet, magenta, alpha, grain, soft, (spare)
    private var dirty = true
    private var renderer: Renderer? = null

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun set(st: LiquidState, alpha: Float, grain: Float, soft: Float) {
        synchronized(lock) {
            u[0] = st.phase; u[1] = st.fill; u[2] = st.glow; u[3] = st.level; u[4] = st.violet; u[5] = st.magenta
            u[6] = alpha.coerceIn(0f, 1f); u[7] = grain; u[8] = soft.coerceIn(0f, 1f)
            dirty = true
            lock.notifyAll()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isHardwareAccelerated) fail("window isn't hardware accelerated")
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        val w = (width / 2).coerceAtLeast(1); val h = (height / 2).coerceAtLeast(1)
        surface.setDefaultBufferSize(w, h)
        renderer = Renderer(surface, w, h).also { it.start() }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        val w = (width / 2).coerceAtLeast(1); val h = (height / 2).coerceAtLeast(1)
        surface.setDefaultBufferSize(w, h)
        synchronized(lock) { renderer?.resize(w, h); dirty = true; lock.notifyAll() }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        renderer?.let { r -> synchronized(lock) { r.running = false; lock.notifyAll() }; runCatching { r.join(500) } }
        renderer = null
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}

    private fun fail(why: String) {
        if (GlLiquid.broken) return
        Log.w("NebulaLiquid", "GPU liquid off: $why")
        GlLiquid.broken = true
        post { onFailed() }
    }

    private inner class Renderer(private val surface: SurfaceTexture, @Volatile var w: Int, @Volatile var h: Int) : Thread("NebulaLiquidGL") {
        @Volatile var running = true
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var context: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

        fun resize(nw: Int, nh: Int) { w = nw; h = nh }

        override fun run() {
            try {
                setUp()
                val program = program()
                val pos = GLES20.glGetAttribLocation(program, "pos")
                val loc = arrayOf("res", "t", "fill", "glow", "level", "violet", "magenta", "alphaMul", "grain", "soft").map { GLES20.glGetUniformLocation(program, it) }
                val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                    .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }
                val v = FloatArray(10)
                GLES20.glDisable(GLES20.GL_DEPTH_TEST)
                while (running) {
                    synchronized(lock) {
                        while (running && !dirty) lock.wait(250)
                        if (!running) return@synchronized
                        System.arraycopy(u, 0, v, 0, u.size)
                        dirty = false
                    }
                    if (!running) break
                    GLES20.glViewport(0, 0, w, h)
                    GLES20.glClearColor(0f, 0f, 0f, 0f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                    GLES20.glUseProgram(program)
                    GLES20.glUniform2f(loc[0], w.toFloat(), h.toFloat())
                    for (i in 0 until 9) GLES20.glUniform1f(loc[i + 1], v[i])
                    GLES20.glEnableVertexAttribArray(pos)
                    GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, quad)
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    if (!EGL14.eglSwapBuffers(display, eglSurface)) {
                        val err = EGL14.eglGetError()
                        if (err == EGL14.EGL_BAD_SURFACE || err == EGL14.EGL_BAD_NATIVE_WINDOW) break
                    }
                }
            } catch (e: Throwable) {
                fail(e.message ?: e.javaClass.simpleName)
            } finally {
                tearDown()
            }
        }

        private fun setUp() {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(display != EGL14.EGL_NO_DISPLAY) { "no EGL display" }
            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL init failed" }
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1); val count = IntArray(1)
            check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0) { "no RGBA8888 ES2 config" }
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            check(context != EGL14.EGL_NO_CONTEXT) { "no EGL context" }
            eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(eglSurface != EGL14.EGL_NO_SURFACE) { "no window surface" }
            check(EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) { "makeCurrent failed" }
        }

        private fun program(): Int {
            fun shader(type: Int, src: String): Int {
                val s = GLES20.glCreateShader(type)
                GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
                val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
                check(ok[0] != 0) { "shader didn't compile: " + GLES20.glGetShaderInfoLog(s) }
                return s
            }
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, GlLiquid.VERTEX))
            GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, GlLiquid.FRAGMENT))
            GLES20.glLinkProgram(p)
            val ok = IntArray(1); GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { "program didn't link: " + GLES20.glGetProgramInfoLog(p) }
            return p
        }

        private fun tearDown() {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()   // not eglTerminate: the display is shared with Android's own renderer
            }
            display = EGL14.EGL_NO_DISPLAY; context = EGL14.EGL_NO_CONTEXT; eglSurface = EGL14.EGL_NO_SURFACE
        }
    }
}
