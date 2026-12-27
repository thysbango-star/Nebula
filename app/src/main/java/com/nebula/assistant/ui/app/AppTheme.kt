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

/** Nebula colour tokens: the Rovian signature, warm white (or near-black) with electric blue. */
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
) {
    // The orb's blues, light to deep. The names stay from the ember era so every screen picks them up.
    val gold = Color(0xFFA8C6FF)
    val ember = Color(0xFF5C93FF)
    /** Electric blue: buttons, links and the active state (darker on light grounds so text reads). */
    val flame = if (dark) Color(0xFF3D7FFF) else Color(0xFF1A5CE6)
    val ruby = Color(0xFF0B2C96)
    val vivid = Color(0xFF1F6BFF)
    val ok = Color(0xFF2FB36B)
    val warn = Color(0xFFF2A31B)
    val bad = Color(0xFFE5484D)
    val violet = Color(0xFF9B6BFF)
    val pink = Color(0xFFEC5FA0)
    val orange = Color(0xFFF59E4B)
    val teal = Color(0xFF26A99A)
    val blue = Color(0xFF4C8DF6)
    /** Soft tints behind status chips and icon tiles, with readable text colours on them. */
    val blueTint = if (dark) Color(0x2E5C93FF) else Color(0x1F1F6BFF)
    val blueInk = if (dark) Color(0xFF8FB4FF) else Color(0xFF1A5CE6)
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
    val p = if (dark) DarkPalette else LightPalette
    val scheme = if (dark) darkColorScheme(primary = p.flame, onPrimary = Color.White, background = p.bg, surface = p.surface,
        onBackground = p.text, onSurface = p.text, surfaceVariant = p.surface2, outline = p.line)
    else lightColorScheme(primary = p.flame, onPrimary = Color.White, background = p.bg, surface = p.surface,
        onBackground = p.text, onSurface = p.text, surfaceVariant = p.surface2, outline = p.line)
    MaterialTheme(colorScheme = scheme, typography = Type) {
        CompositionLocalProvider(LocalPalette provides p, LocalContentColor provides p.text, content = content)
    }
}
