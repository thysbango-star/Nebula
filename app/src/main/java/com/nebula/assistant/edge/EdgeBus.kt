package com.nebula.assistant.edge

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Shared state for the Nebula Edge (Nebula 3.0): the black edge of the screen that becomes the assistant.
 *
 * The edge opens while Nebula is listening, thinking or answering, and while you are circling something to find it
 * (DCAF). It closes when both are done.
 */
object EdgeBus {
    /** Circle to find: what you circled and what Nebula found. */
    val dcaf = MutableStateFlow<Dcaf>(Dcaf.Idle)

    /**
     * Nebula is working on the real screen (tapping, typing, scrolling). The edge stops freezing the screen and lets
     * touches through, so you watch it work and the taps land in the app, not on the edge.
     */
    val live = MutableStateFlow(false)

    /**
     * The frozen picture while the edge holds the screen still. Nothing can change underneath, so Nebula's own
     * "look at the screen" reuses it instead of taking a new screenshot (which would include the edge).
     */
    @Volatile var frozen: android.graphics.Bitmap? = null

    /** Hides the edge window for a moment so Nebula's own screenshots show the app, not the edge. */
    @Volatile var hideForShot: ((Boolean) -> Unit)? = null

    /** Called by screen control before it acts on the phone. */
    fun screenWork() { if (!live.value) live.value = true }

    fun reset() { dcaf.value = Dcaf.Idle; live.value = false }
}

/** Circle to find, step by step. Positions are in screen pixels. */
sealed interface Dcaf {
    data object Idle : Dcaf

    /** Your finger is drawing the loop; the orb rides it. */
    data class Circling(val points: List<Offset>) : Dcaf

    /**
     * The loop is closed into a lens around [bounds]. [result] is null while Nebula is still looking; [open] is true
     * once you tapped the guess and the answer panel grew out of the edge.
     */
    data class Found(
        val bounds: Rect,
        val points: List<Offset>,
        val result: DcafResult? = null,
        val error: String? = null,
        val open: Boolean = false,
    ) : Dcaf
}

/** What the vision model made of the circled area. */
data class DcafResult(
    /** Nebula's best guess at what you want, as a short action ("Find this place"). */
    val guess: String,
    val title: String,
    val answer: String,
    /** A web search that would go deeper. */
    val query: String,
    /** Words to copy (the text itself, when you circled text). */
    val copy: String = "",
)
