package com.nebula.assistant.ui.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.nebula.assistant.R

/**
 * Colour themes. Each is one family of five colours (deep, vivid, sky, mist and an accent) plus readable text shades;
 * the orb, its glow, the call-up pill and every accent in the app follow the chosen one.
 */
enum class NebulaTheme(val label: String, deep: Long, vivid: Long, sky: Long, mist: Long, acc: Long, inkL: Long, inkD: Long) {
    ELECTRIC("Electric", 0xFF0B2C96, 0xFF1F6BFF, 0xFF5C93FF, 0xFFA8C6FF, 0xFF22D3EE, 0xFF1A5CE6, 0xFF8FB4FF),
    AURORA("Aurora", 0xFF053B4A, 0xFF0EA5A0, 0xFF4FD8C4, 0xFFC2F5EA, 0xFF8B5CF6, 0xFF0B7A76, 0xFF6FE3D2),
    DUSK("Dusk", 0xFF2A1640, 0xFF7A45C0, 0xFFA97FDB, 0xFFE2D2F6, 0xFFF472B6, 0xFF6A35B0, 0xFFC9A8F0),
    EMBER("Ember", 0xFF5A1208, 0xFFE8531E, 0xFFF2A31B, 0xFFFFE0B0, 0xFFFFC23D, 0xFFB83A10, 0xFFFFB27A),
    ROSE("Rose", 0xFF5B0F2E, 0xFFE0457B, 0xFFF58FB1, 0xFFFFD7E6, 0xFFFFB4A2, 0xFFB82A5E, 0xFFFF9DC0),
    SILVER("Silver", 0xFF1C1D22, 0xFF5B616E, 0xFFA3A9B4, 0xFFE9ECF1, 0xFF9CC3FF, 0xFF4A505C, 0xFFC9CED8);

    val deep = Color(deep); val vivid = Color(vivid); val sky = Color(sky); val mist = Color(mist); val acc = Color(acc)
    val inkLight = Color(inkL); val inkDark = Color(inkD)

    companion object { fun of(name: String?) = values().firstOrNull { it.name == name } ?: ELECTRIC }
}

/** The chosen theme, read once from Nebula's settings and changed from Settings › Theme. */
object Themes {
    val selected = androidx.compose.runtime.mutableStateOf(NebulaTheme.ELECTRIC)
    private var loaded = false
    fun load(ctx: android.content.Context): NebulaTheme {
        if (!loaded) { selected.value = NebulaTheme.of(ctx.getSharedPreferences("nebula", android.content.Context.MODE_PRIVATE).getString("accent_theme", null)); loaded = true }
        return selected.value
    }
    fun set(ctx: android.content.Context, t: NebulaTheme) {
        selected.value = t; loaded = true
        ctx.getSharedPreferences("nebula", android.content.Context.MODE_PRIVATE).edit().putString("accent_theme", t.name).apply()
    }
}

/** Nebula colour tokens: the Rovian signature, warm white (or near-black) with the theme's colour (electric blue by default). */
@Immutable
data class NebulaPalette(
    val dark: Boolean,
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val raised: Color,
    val text: Color,
    val dim: Color,
    val faint: Color,
    val line: Color,
    val theme: NebulaTheme = NebulaTheme.ELECTRIC,
) {
    // The theme's colours, light to deep. The names stay from earlier versions so every screen picks them up.
    val gold = theme.mist
    val ember = theme.sky
    /** The accent for links, cursors and active text (a darker shade on light grounds so it reads). */
    val flame = if (dark) theme.inkDark else theme.inkLight
    val ruby = theme.deep
    val vivid = theme.vivid
    val ok = Color(0xFF2FB36B)
    val warn = Color(0xFFF2A31B)
    val bad = Color(0xFFE5484D)
    val violet = Color(0xFF9B6BFF)
    val pink = Color(0xFFEC5FA0)
    val orange = Color(0xFFF59E4B)
    val teal = Color(0xFF26A99A)
    val blue = Color(0xFF4C8DF6)
    /** Soft tints behind status chips and icon tiles, with readable text colours on them. */
    val blueTint = vivid.copy(alpha = if (dark) 0.2f else 0.12f)
    val blueInk = flame
    val amberTint = if (dark) Color(0x2EFFA03C) else Color(0x26E67814)
    val amberInk = if (dark) Color(0xFFFFB46B) else Color(0xFF9A4A00)
    val greenTint = if (dark) Color(0x2E3CC878) else Color(0x24149650)
    val greenInk = if (dark) Color(0xFF6BDB9B) else Color(0xFF0F6B3A)
    val redTint = if (dark) Color(0x2EFF5A50) else Color(0x1FDC3228)
    val redInk = if (dark) Color(0xFFFF8A80) else Color(0xFFB42318)
    /** Liquid Glass: the fill runs from a brighter top to a softer bottom, with a light catching the top edge. */
    val glassTop = if (dark) Color(0xFF2A2927) else Color(0xFFFFFFFF)
    val glassBottom = if (dark) Color(0xFF1B1A19) else Color(0xFFF9F8F6)
    val edgeTop = if (dark) Color(0x4DFFFFFF) else Color(0xFFFFFFFF)
    val edgeBottom = if (dark) Color(0x14FFFFFF) else Color(0x14141312)
    val lens = if (dark) Color(0x29FFFFFF) else Color(0xFFFFFFFF)
    /** Translucent glass for surfaces drawn over pictures (kept from 3.6). */
    val glass: Color get() = if (dark) Color(0x2BFFFFFF) else Color(0xB3FFFFFF)
    val glassEdge: Color get() = if (dark) Color(0x38FFFFFF) else Color(0x14000000)
    val gradient: Brush get() = Brush.linearGradient(listOf(ember, vivid, ruby))
    val gradientSoft: Brush get() = Brush.linearGradient(listOf(gold.copy(alpha = 0.9f), vivid.copy(alpha = 0.9f)))
}

val LightPalette = NebulaPalette(false, Color(0xFFF2F1EF), Color(0xFFFBFAF9), Color(0xFFE7E5E1), Color(0xFFFFFFFF),
    Color(0xFF141312), Color(0xFF6B6560), Color(0xFF8E8781), Color(0x14141312))
val DarkPalette = NebulaPalette(true, Color(0xFF0D0C0B), Color(0xFF1A1918), Color(0xFF2A2826), Color(0xFF201E1C),
    Color(0xFFF5F2EF), Color(0xFFA39D97), Color(0xFF7A746E), Color(0x1AFFFFFF))

val LocalPalette = staticCompositionLocalOf { LightPalette }

@OptIn(ExperimentalTextApi::class)
private fun vf(res: Int, w: Int) = Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

/** Inter, the Rovian signature face (variable: one file, every weight). */
val Display = FontFamily(vf(R.font.inter, 400), vf(R.font.inter, 500), vf(R.font.inter, 600), vf(R.font.inter, 700))
/** The italic serif used for accent words, from the system's serif face (kept from 3.6). */
val Accent = FontFamily.Serif
val Body = FontFamily(vf(R.font.inter, 400), vf(R.font.inter, 500), vf(R.font.inter, 600), vf(R.font.inter, 700), vf(R.font.inter, 800))

private val Type = Typography(
    displayMedium = TextStyle(fontFamily = Display, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp, lineHeight = 40.sp),
    displaySmall = TextStyle(fontFamily = Display, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp, lineHeight = 36.sp),
    headlineSmall = TextStyle(fontFamily = Display, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontFamily = Display, fontSize = 19.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontFamily = Body, fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontFamily = Body, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontFamily = Body, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontFamily = Body, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodySmall = TextStyle(fontFamily = Body, fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
    labelLarge = TextStyle(fontFamily = Body, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontFamily = Body, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(fontFamily = Body, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
)

@Composable
fun NebulaAppTheme(theme: String, content: @Composable () -> Unit) {
    val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.remember { Themes.load(ctx) }
    val accent = Themes.selected.value
    val p = (if (dark) DarkPalette else LightPalette).copy(theme = accent)
    val scheme = if (dark) darkColorScheme(primary = p.vivid, onPrimary = Color.White, background = p.bg, surface = p.surface,
        onBackground = p.text, onSurface = p.text, surfaceVariant = p.surface2, outline = p.line)
    else lightColorScheme(primary = p.vivid, onPrimary = Color.White, background = p.bg, surface = p.surface,
        onBackground = p.text, onSurface = p.text, surfaceVariant = p.surface2, outline = p.line)
    MaterialTheme(colorScheme = scheme, typography = Type) {
        CompositionLocalProvider(LocalPalette provides p, LocalContentColor provides p.text, content = content)
    }
}
