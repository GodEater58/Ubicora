package com.officinastock.app

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density

// 4.10: every colour follows UiPrefs.light (dark = original Ubicora look, light = bright workshop).
private fun pick(dark: Long, light: Long) = Color(if (UiPrefs.light) light else dark)
val Ink: Color get() = pick(0xFF000000, 0xFFF2F2F7)
val PanelBg: Color get() = pick(0xFF1C1C1E, 0xFFFFFFFF)
val Surface2: Color get() = pick(0xFF2C2C2E, 0xFFE5E5EA)
val Mint: Color get() = pick(0xFFC8FF3E, 0xFF3D7A00)
val Sky: Color get() = pick(0xFF64D2FF, 0xFF0A6FB3)
val TextPrimary: Color get() = pick(0xFFF5F5F7, 0xFF1C1C1E)
val TextSecondary: Color get() = pick(0xFF98989F, 0xFF6C6C70)
val Amber: Color get() = pick(0xFFFFB547, 0xFFA45F0A)
val Danger: Color get() = pick(0xFFFF6961, 0xFFC4353C)
/**
 * 4.28 «Nucleo»: titles and big numbers in Unbounded (one weight: wide letters need no bold), everything else in Manrope.
 * Unbounded is about 15% wider than the old Space Grotesk: titles get the same room by being a size smaller.
 */
val Display = FontFamily(Font(R.font.unbounded_semibold, FontWeight.SemiBold), Font(R.font.unbounded_semibold, FontWeight.Bold))
val Body = FontFamily(Font(R.font.manrope_medium, FontWeight.Normal), Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_bold, FontWeight.SemiBold), Font(R.font.manrope_bold, FontWeight.Bold), Font(R.font.manrope_extrabold, FontWeight.ExtraBold))
private fun TextStyle.display() = copy(fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = fontSize * .88f)
private fun TextStyle.body() = copy(fontFamily = Body)
private val VetrinaType = Typography().let { t -> t.copy(
    displayLarge = t.displayLarge.display(), displayMedium = t.displayMedium.display(), displaySmall = t.displaySmall.display(),
    headlineLarge = t.headlineLarge.display(), headlineMedium = t.headlineMedium.display(), headlineSmall = t.headlineSmall.display(),
    titleLarge = t.titleLarge.display(), titleMedium = t.titleMedium.body(), titleSmall = t.titleSmall.body(),
    bodyLarge = t.bodyLarge.body(), bodyMedium = t.bodyMedium.body(), bodySmall = t.bodySmall.body(),
    labelLarge = t.labelLarge.body(), labelMedium = t.labelMedium.body(), labelSmall = t.labelSmall.body()) }
/** Thin borders and tracks: light on the dark theme, dark on the light one. */
val Hairline: Color get() = if (UiPrefs.light) Color.Black else Color.White
/** Text and icons drawn on a Mint (lime) background. */
val OnMint: Color get() = if (UiPrefs.light) Color.White else Color(0xFF0A0B0D)
val HeroBrush: Brush get() = if (UiPrefs.light)
    Brush.linearGradient(listOf(Color(0xFFE6F3D6), Color(0xFFE8EEF6), Color(0xFFF2F2F7)))
    else Brush.linearGradient(listOf(Color(0xFF103A44), Color(0xFF101827), Color(0xFF1B1A3A)))
/** 4.28: the glass of cards and bars: a whisper of white over the background, with a hairline edge. */
val GlassFill: Color get() = if (UiPrefs.light) Color.White.copy(alpha = .86f) else Color.White.copy(alpha = .07f)
val GlassEdge: Color get() = if (UiPrefs.light) Color.Black.copy(alpha = .06f) else Color.White.copy(alpha = .12f)

@Composable fun StockTheme(content: @Composable () -> Unit) {
    val scheme = if (UiPrefs.light) lightColorScheme(
        primary = Mint, onPrimary = OnMint, secondary = Sky, onSecondary = Color.White,
        background = Ink, onBackground = TextPrimary, surface = PanelBg, onSurface = TextPrimary,
        surfaceVariant = Surface2, onSurfaceVariant = TextSecondary,
        secondaryContainer = Color(0xFFE3F0D2), onSecondaryContainer = TextPrimary,
        primaryContainer = Color(0xFFE3F0D2), onPrimaryContainer = TextPrimary,
        // 4.19.3: dialogs, menus and switches use the surface containers; without them Material shows its grey-purple.
        surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF7F7FA), surfaceContainer = Color(0xFFF2F2F7),
        surfaceContainerHigh = Color(0xFFFFFFFF), surfaceContainerHighest = Color(0xFFE5E5EA),
        surfaceBright = Color(0xFFFFFFFF), surfaceDim = Color(0xFFD8D8DE),
        inverseSurface = Color(0xFF1C1C1E), inverseOnSurface = Color(0xFFF5F5F7), inversePrimary = Color(0xFFC8FF3E),
        outline = Color(0xFFC6C6C8), outlineVariant = Color(0xFFE5E5EA), error = Danger
    ) else darkColorScheme(
        primary = Mint, onPrimary = OnMint, secondary = Sky, onSecondary = Ink,
        background = Ink, onBackground = TextPrimary, surface = PanelBg, onSurface = TextPrimary,
        surfaceVariant = Surface2, onSurfaceVariant = TextSecondary,
        // 4.16.2: without these Material falls back to its default purple (seen on the gear and on the selected tab).
        primaryContainer = Color(0xFF2A3510), onPrimaryContainer = TextPrimary,
        secondaryContainer = Color(0xFF1E2A33), onSecondaryContainer = TextPrimary,
        tertiary = Amber, onTertiary = Ink, tertiaryContainer = Color(0xFF3A2C12), onTertiaryContainer = TextPrimary,
        // 4.19.3: dialogs (PIN, structure), menus (sort) and switches use the surface containers.
        surfaceContainerLowest = Color(0xFF000000), surfaceContainerLow = Color(0xFF0F0F10), surfaceContainer = Color(0xFF161618),
        surfaceContainerHigh = Color(0xFF1C1C1E), surfaceContainerHighest = Color(0xFF2C2C2E),
        surfaceBright = Color(0xFF3A3A3C), surfaceDim = Color(0xFF000000),
        inverseSurface = Color(0xFFF2F2F7), inverseOnSurface = Color(0xFF1C1C1E), inversePrimary = Color(0xFF3D7A00),
        outline = Color(0xFF48484A), outlineVariant = Color(0xFF2C2C2E), error = Danger
    )
    // Glove mode: everything a bit larger, so buttons are easier to hit with gloves or dirty hands.
    val base = LocalDensity.current
    val density = if (UiPrefs.glove) Density(base.density * 1.15f, (base.fontScale * 1.1f).coerceAtMost(2f)) else base
    CompositionLocalProvider(LocalDensity provides density) {
        MaterialTheme(colorScheme = scheme, typography = VetrinaType, content = content)
    }
}
