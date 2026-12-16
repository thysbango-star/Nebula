package com.nebula.assistant.voice

import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The Rovian Glass system: the materials Nebula's presence is made of.
 * Each style is a complete material — glass, the light inside it, the light around it, reflections and ink —
 * tuned so text stays readable on it. Forma can set the style through the same preference (`glass_style`).
 */
enum class GlassStyle(val id: String, val label: String, val note: String) {
    OBSIDIAN("obsidian", "Obsidian", "Black glass, blue light"),
    PEARL("pearl", "Pearl", "Frosted white, silver reflections"),
    AURORA("aurora", "Aurora", "Purple and blue atmosphere"),
    MATTED("matted", "Matted", "Smoky grey, restrained");

    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: OBSIDIAN }
}

class GlassPalette(
    /** glass over a really blurred screen */
    val clearTop: Color, val clearBottom: Color,
    /** denser glass where blur isn't available */
    val solidTop: Color, val solidBottom: Color,
    /** the five light fields inside the glass */
    val fields: List<Color>,
    /** how strong the inside light is, and whether it adds like light (dark glass) or tints (pale glass) */
    val fieldStrength: Float, val additive: Boolean,
    /** light pooled along the lower edge: body colour and its brightest point */
    val pool: Color, val poolHi: Color, val poolStrength: Float,
    /** the diffuse glow around the glass */
    val glow: List<Color>, val glowStrength: Float,
    /** reflections on the top edge, and the soft shadow under the glass */
    val rim: Float, val rimColor: Color, val shadow: Float,
    /** text and icons */
    val ink: Color, val inkSoft: Color,
    /** the lit microphone bead */
    val beadHi: Color, val bead: Color, val beadLo: Color,
    /** colours for the light round the screen edge */
    val edge: List<Color>,
)

val GlassStyle.palette: GlassPalette get() = when (this) {
    GlassStyle.OBSIDIAN -> GlassPalette(
        clearTop = Color(0x85161A30), clearBottom = Color(0xB30A0C1A),
        solidTop = Color(0xE61A1E34), solidBottom = Color(0xF5090B17),
        fields = listOf(Color(0xFF2F6BFF), Color(0xFF1F3FD6), Color(0xFF3FD8FF), Color(0xFF7B5CFF), Color(0xFF2F6BFF)),
        fieldStrength = 1f, additive = true,
        pool = Color(0xFF3FD8FF), poolHi = Color(0xFFE6FBFF), poolStrength = 1f,
        glow = listOf(Color(0xFF1F3FD6), Color(0xFF3FD8FF), Color(0xFF2F6BFF), Color(0xFF7B5CFF)), glowStrength = 1f,
        rim = 1f, rimColor = Color.White, shadow = 0.42f,
        ink = Color.White, inkSoft = Color(0xB3FFFFFF),
        beadHi = Color(0xFFB4CCFF), bead = Color(0xFF4B84FF), beadLo = Color(0xFF1F43C2),
        edge = listOf(Color(0xFF5B8CFF), Color(0xFF3FD8FF), Color(0xFF7B5CFF), Color(0xFF2F6BFF)),
    )
    GlassStyle.PEARL -> GlassPalette(
        clearTop = Color(0xB3FFFFFF), clearBottom = Color(0xC7EEF1F7),
        solidTop = Color(0xF5FAFBFD), solidBottom = Color(0xFAE6E9F0),
        fields = listOf(Color(0xFF9DB8FF), Color(0xFFC3D2F2), Color(0xFF9FE6F7), Color(0xFFD6C8FF), Color(0xFFB4C9FF)),
        fieldStrength = 0.55f, additive = false,
        pool = Color(0xFFBFEFFF), poolHi = Color(0xFFFFFFFF), poolStrength = 0.9f,
        glow = listOf(Color(0xFF9DB8FF), Color(0xFFCFE0FF), Color(0xFFB9F0FF), Color(0xFFD9CCFF)), glowStrength = 0.55f,
        rim = 1f, rimColor = Color.White, shadow = 0.22f,
        ink = Color(0xFF15171E), inkSoft = Color(0xFF5A6070),
        beadHi = Color(0xFFB4CCFF), bead = Color(0xFF3F78FF), beadLo = Color(0xFF1F43C2),
        edge = listOf(Color(0xFFDDE7FF), Color(0xFFB9F0FF), Color(0xFFE8DDFF), Color(0xFFFFFFFF)),
    )
    GlassStyle.AURORA -> GlassPalette(
        clearTop = Color(0x851A1230), clearBottom = Color(0xB30C0820),
        solidTop = Color(0xE61E1636), solidBottom = Color(0xF50B0819),
        fields = listOf(Color(0xFF8A5CFF), Color(0xFF4B3BFF), Color(0xFFD45CFF), Color(0xFF3F7BFF), Color(0xFF5FD0FF)),
        fieldStrength = 0.95f, additive = true,
        pool = Color(0xFFC79BFF), poolHi = Color(0xFFF6EEFF), poolStrength = 0.95f,
        glow = listOf(Color(0xFF6A3BFF), Color(0xFFC25CFF), Color(0xFF3F7BFF), Color(0xFF8A5CFF)), glowStrength = 1f,
        rim = 0.9f, rimColor = Color.White, shadow = 0.42f,
        ink = Color.White, inkSoft = Color(0xB3FFFFFF),
        beadHi = Color(0xFFD9C4FF), bead = Color(0xFF7B5CFF), beadLo = Color(0xFF3B23B8),
        edge = listOf(Color(0xFF8A5CFF), Color(0xFFD45CFF), Color(0xFF3F7BFF), Color(0xFF5FD0FF)),
    )
    GlassStyle.MATTED -> GlassPalette(
        clearTop = Color(0x992A2B30), clearBottom = Color(0xC717181B),
        solidTop = Color(0xF02C2D32), solidBottom = Color(0xF816171A),
        fields = listOf(Color(0xFF6E7686), Color(0xFF4E5566), Color(0xFF8A93A6), Color(0xFF5D6478), Color(0xFF70798C)),
        fieldStrength = 0.6f, additive = true,
        pool = Color(0xFFC9CED8), poolHi = Color(0xFFF2F4F8), poolStrength = 0.55f,
        glow = listOf(Color(0xFF5D6478), Color(0xFF8A93A6), Color(0xFF6E7686), Color(0xFF4E5566)), glowStrength = 0.4f,
        rim = 0.6f, rimColor = Color.White, shadow = 0.38f,
        ink = Color(0xFFECEDEF), inkSoft = Color(0xA6ECEDEF),
        beadHi = Color(0xFFDADFE8), bead = Color(0xFF8A93A6), beadLo = Color(0xFF4E5566),
        edge = listOf(Color(0xFFB8BECA), Color(0xFF8A93A6), Color(0xFFD5D9E1), Color(0xFF9AA2B2)),
    )
}

/** Live settings for the overlays, set from preferences by the notch controller. */
object Glass {
    /** Is the screen behind the glass really blurred right now? */
    val blur = MutableStateFlow(false)
    val style = MutableStateFlow(GlassStyle.OBSIDIAN)
    /** Light round the screen edge (optional). */
    val edgeLight = MutableStateFlow(true)
}
