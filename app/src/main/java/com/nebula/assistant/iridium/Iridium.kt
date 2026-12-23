package com.nebula.assistant.iridium

import android.graphics.Rect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Iridium — Nebula's Skydive. When Nebula works the screen for you, you see it happen: a labelled cursor
 * glides to each button or field *before* Nebula acts on it, fields light up while it types, and a pill at
 * the top shows what you asked and what it's doing now. Say or type something mid-task ("actually make it
 * blue") and it changes course without starting over (see TaskEngine.steer).
 *
 * Only real actions move the cursor: it never animates on its own or pretends to work.
 */
object Iridium {
    enum class Kind { TAP, TYPE, SCROLL }

    /** Where the cursor is heading. [box] is the target's on-screen bounds; [seq] changes every action. */
    data class Aim(val x: Float, val y: Float, val box: Rect?, val kind: Kind, val label: String, val seq: Int)

    data class State(
        val active: Boolean = false,
        val command: String = "",
        val step: String = "",
        val aim: Aim? = null,
        /** Bumps each time Nebula actually taps, so the overlay can ripple at the tip. */
        val taps: Int = 0,
        /** A change of course the user just gave, shown briefly in the pill. */
        val steer: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Set by the Notch: shows/hides the overlay window. */
    @Volatile var onShow: ((Boolean) -> Unit)? = null
    @Volatile var enabled = true

    private var seq = 0
    private var command = ""
    /** True while a chat/voice task owns Iridium (it ends it). Otherwise (Live), Iridium fades after a quiet spell. */
    @Volatile private var held = false
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val idleEnd = Runnable { if (!held) end() }
    private fun touch() { runCatching { main.removeCallbacks(idleEnd); if (!held) main.postDelayed(idleEnd, 5000) } }

    /** Glide time before acting — long enough to follow by eye, short enough not to slow tasks down. */
    const val GLIDE_MS = 520L

    /** What the user asked; shown in the pill once Nebula starts working the screen. */
    fun request(text: String) { held = true; command = text.trim(); if (_state.value.active) _state.value = _state.value.copy(command = command) }

    private fun ensureActive() {
        if (!enabled || _state.value.active) return
        _state.value = State(active = true, command = command)
        onShow?.invoke(true)
    }

    /** Move the cursor to [box] and wait for it to arrive. Called right before a real tap, type or scroll. */
    suspend fun glide(box: Rect, kind: Kind, label: String) {
        if (!enabled) return
        ensureActive()
        seq++
        val x = if (kind == Kind.TYPE) (box.left + minOf(box.width() * 0.18f, 64f)) else box.exactCenterX()
        val y = box.exactCenterY()
        _state.value = _state.value.copy(
            aim = Aim(x, y, Rect(box), kind, label, seq),
            step = when (kind) { Kind.TAP -> "Tapping “${label.take(40)}”"; Kind.TYPE -> "Typing"; Kind.SCROLL -> "Scrolling" },
        )
        touch()
        delay(GLIDE_MS)
    }

    fun tapped() { _state.value = _state.value.copy(taps = _state.value.taps + 1) }

    fun typing(text: String) { if (_state.value.active) _state.value = _state.value.copy(step = "Typing “${text.take(40)}”") }

    fun status(text: String) { if (_state.value.active) _state.value = _state.value.copy(step = text) }

    fun steered(text: String) {
        if (!_state.value.active) return
        command = text.trim()
        _state.value = _state.value.copy(steer = command, command = command, step = "Changing course…")
    }

    /** Task over (done, paused for you, stopped or failed): the cursor fades out. */
    fun end() {
        held = false
        if (!_state.value.active) return
        _state.value = _state.value.copy(active = false, steer = null)
        onShow?.invoke(false)
    }

    /** Test hook for the film. */
    internal fun preview(s: State) { _state.value = s }
}
