package ch.rolfwalker.travelbuddy.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import ch.rolfwalker.travelbuddy.R

// Design tokens of direction B «Ticket» (docs/DESIGN.md), mapped onto a Material 3 color scheme.

data class TBColors(
    val bg: Color, val surface: Color, val surface2: Color, val line: Color, val ink: Color, val mute: Color,
    val accent: Color, val onAccent: Color, val positive: Color, val negative: Color, val dark: Boolean,
) {
    /** Dark hero surface (today, live notification), dark in both modes. */
    val hero = Color(0xFF1D1B18)
    val heroInk = Color(0xFFFBF8F1)
    val heroAccent = Color(0xFFFFB347)

    /** Type color from the catalog (`color` in event-types.json). */
    fun type(key: String?): Color = typeColor(key, dark)

    /** 8 stable participant colors. */
    fun avatar(index: Int): Color = type(listOf("ship", "air", "stay", "car", "ticket", "rail", "activity", "food")[((index % 8) + 8) % 8])
}

fun typeColor(key: String?, dark: Boolean): Color {
    fun c(l: Long, d: Long) = Color(if (dark) d else l)
    return when (key) {
        "air" -> c(0xFFD8452B, 0xFFF0653F)
        "ship" -> c(0xFF1F4E5F, 0xFF5FA3B8)
        "stay" -> c(0xFFB48A2B, 0xFFD6B04E)
        "car" -> c(0xFF5B8C5A, 0xFF7FB47E)
        "rail" -> c(0xFF3C6E8F, 0xFF6FA3C4)
        "transfer" -> c(0xFF7A5C99, 0xFFA68BC4)
        "activity" -> c(0xFFC46A2D, 0xFFE08F55)
        "food" -> c(0xFFA8433F, 0xFFD97671)
        "ticket" -> c(0xFF8A6F9E, 0xFFB59BC7)
        "safety" -> c(0xFF3F7A8C, 0xFF6FA9BB)
        else -> c(0xFF6F675A, 0xFFA59C8B)
    }
}

private val Light = TBColors(
    bg = Color(0xFFECE5D7), surface = Color(0xFFFBF8F1), surface2 = Color(0xFFF1EBDD), line = Color(0xFFD4C9B4),
    ink = Color(0xFF1D1B18), mute = Color(0xFF6F675A), accent = Color(0xFFD8452B), onAccent = Color.White,
    positive = Color(0xFF2F7D4F), negative = Color(0xFFB3261E), dark = false,
)

private val Dark = TBColors(
    bg = Color(0xFF151412), surface = Color(0xFF1F1D1A), surface2 = Color(0xFF2A2723), line = Color(0xFF3A362F),
    ink = Color(0xFFF1EBDD), mute = Color(0xFFA59C8B), accent = Color(0xFFF0653F), onAccent = Color(0xFF1A0E0A),
    positive = Color(0xFF6FCF97), negative = Color(0xFFF28B82), dark = true,
)

val LocalTB = staticCompositionLocalOf { Light }

/** Access to the palette: `TB.colors.accent`. */
object TB {
    val colors: TBColors @Composable @ReadOnlyComposable get() = LocalTB.current
    val cardRadius = 12.dp
    val fieldRadius = 8.dp
}

val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_bold, FontWeight.Bold),
)

val BarlowCondensed = FontFamily(
    Font(R.font.barlowsc_medium, FontWeight.Normal),
    Font(R.font.barlowsc_medium, FontWeight.Medium),
    Font(R.font.barlowsc_semibold, FontWeight.SemiBold),
    Font(R.font.barlowsc_bold, FontWeight.Bold),
)

val PlexMono = FontFamily(
    Font(R.font.plexmono_regular, FontWeight.Normal),
    Font(R.font.plexmono_medium, FontWeight.Medium),
    Font(R.font.plexmono_semibold, FontWeight.SemiBold),
    Font(R.font.plexmono_semibold, FontWeight.Bold),
)

/** Text styles of the ticket design. */
object TBType {
    fun text(size: Int = 16, weight: FontWeight = FontWeight.Normal) = TextStyle(fontFamily = Barlow, fontSize = size.sp, fontWeight = weight)
    fun title(size: Int = 22, weight: FontWeight = FontWeight.SemiBold) = TextStyle(fontFamily = BarlowCondensed, fontSize = size.sp, fontWeight = weight, lineHeight = (size * 1.15).sp)
    fun mono(size: Int = 16, weight: FontWeight = FontWeight.Medium) = TextStyle(fontFamily = PlexMono, fontSize = size.sp, fontWeight = weight)
    /** UPPERCASE label with 0.08 em tracking. */
    fun label(size: Int = 12) = TextStyle(fontFamily = BarlowCondensed, fontSize = size.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.08.em)
}

private fun typography(): Typography {
    val base = Typography()
    fun TextStyle.b() = copy(fontFamily = Barlow)
    fun TextStyle.t() = copy(fontFamily = BarlowCondensed, fontWeight = FontWeight.SemiBold)
    return Typography(
        displayLarge = base.displayLarge.t(), displayMedium = base.displayMedium.t(), displaySmall = base.displaySmall.t(),
        headlineLarge = base.headlineLarge.t(), headlineMedium = base.headlineMedium.t(), headlineSmall = base.headlineSmall.t(),
        titleLarge = base.titleLarge.t(), titleMedium = base.titleMedium.copy(fontFamily = Barlow, fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.copy(fontFamily = Barlow, fontWeight = FontWeight.SemiBold),
        bodyLarge = base.bodyLarge.b(), bodyMedium = base.bodyMedium.b(), bodySmall = base.bodySmall.b(),
        labelLarge = base.labelLarge.copy(fontFamily = Barlow, fontWeight = FontWeight.SemiBold),
        labelMedium = base.labelMedium.copy(fontFamily = Barlow, fontWeight = FontWeight.SemiBold),
        labelSmall = base.labelSmall.copy(fontFamily = Barlow, fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun TravelBuddyTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val t = if (dark) Dark else Light
    val scheme = if (dark) darkColorScheme(
        primary = t.accent, onPrimary = t.onAccent, primaryContainer = Color(0xFF4A2016), onPrimaryContainer = Color(0xFFFFDBD1),
        secondary = Color(0xFFD6B04E), onSecondary = Color(0xFF1A1405), secondaryContainer = Color(0xFF3A3328), onSecondaryContainer = t.ink,
        tertiary = Color(0xFF6FA3C4), background = t.bg, onBackground = t.ink, surface = t.bg, onSurface = t.ink,
        surfaceVariant = t.surface2, onSurfaceVariant = t.mute, outline = t.line, outlineVariant = t.line,
        surfaceContainerLowest = Color(0xFF100F0D), surfaceContainerLow = t.surface, surfaceContainer = t.surface,
        surfaceContainerHigh = t.surface2, surfaceContainerHighest = Color(0xFF34302A), surfaceBright = t.surface2,
        error = t.negative, onError = Color(0xFF1A0E0A), inverseSurface = t.ink, inverseOnSurface = t.bg,
    ) else lightColorScheme(
        primary = t.accent, onPrimary = t.onAccent, primaryContainer = Color(0xFFFFDBD1), onPrimaryContainer = Color(0xFF3B0A02),
        secondary = Color(0xFFB48A2B), onSecondary = Color.White, secondaryContainer = Color(0xFFE9DFCB), onSecondaryContainer = t.ink,
        tertiary = Color(0xFF3C6E8F), background = t.bg, onBackground = t.ink, surface = t.bg, onSurface = t.ink,
        surfaceVariant = t.surface2, onSurfaceVariant = t.mute, outline = t.line, outlineVariant = t.line,
        surfaceContainerLowest = Color.White, surfaceContainerLow = t.surface, surfaceContainer = t.surface,
        surfaceContainerHigh = t.surface2, surfaceContainerHighest = Color(0xFFE6DDCB), surfaceBright = t.surface,
        error = t.negative, onError = Color.White, inverseSurface = t.ink, inverseOnSurface = t.bg,
    )
    CompositionLocalProvider(LocalTB provides t) {
        MaterialTheme(colorScheme = scheme, typography = typography(), content = content)
    }
}
