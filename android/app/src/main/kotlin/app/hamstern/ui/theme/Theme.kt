package app.hamstern.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Corn = Color(0xFFFFC93C)
private val Ink = Color(0xFF231A0E)

private val Light = lightColorScheme(
    primary = Color(0xFF6A4200),
    onPrimary = Color.White,
    primaryContainer = Corn,
    onPrimaryContainer = Ink,
    secondary = Color(0xFF5E5A50),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE9AE),
    onSecondaryContainer = Ink,
    tertiary = Color(0xFF2E6B4F),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCDEBDB),
    onTertiaryContainer = Color(0xFF0B2A1C),
    background = Color(0xFFF5F5F2),
    onBackground = Ink,
    surface = Color(0xFFF5F5F2),
    onSurface = Ink,
    surfaceVariant = Color(0xFFE7E6E0),
    onSurfaceVariant = Color(0xFF5B564B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFFBFBF9),
    surfaceContainerHigh = Color(0xFFEFEEEA),
    surfaceContainerHighest = Color(0xFFE7E6E0),
    outline = Color(0xFF8A8579),
    outlineVariant = Color(0xFFDAD8D0),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Corn,
    onPrimary = Ink,
    primaryContainer = Corn,
    onPrimaryContainer = Ink,
    secondary = Color(0xFFCFC9BA),
    onSecondary = Color(0xFF2B2820),
    secondaryContainer = Color(0xFF4F3F14),
    onSecondaryContainer = Color(0xFFFFE9AE),
    tertiary = Color(0xFF8FD3B0),
    onTertiary = Color(0xFF0B2A1C),
    tertiaryContainer = Color(0xFF1F4A37),
    onTertiaryContainer = Color(0xFFCDEBDB),
    background = Color(0xFF171511),
    onBackground = Color(0xFFEDE9E0),
    surface = Color(0xFF171511),
    onSurface = Color(0xFFEDE9E0),
    surfaceVariant = Color(0xFF3A372F),
    onSurfaceVariant = Color(0xFFB8B2A4),
    surfaceContainerLowest = Color(0xFF211F1A),
    surfaceContainerLow = Color(0xFF211F1A),
    surfaceContainer = Color(0xFF252319),
    surfaceContainerHigh = Color(0xFF2E2B24),
    surfaceContainerHighest = Color(0xFF3A372F),
    outline = Color(0xFF8E887A),
    outlineVariant = Color(0xFF3F3C33),
    error = Color(0xFFFFB4AB),
)

private val Type = Typography().run {
    fun TextStyle.heavy(size: Int = 0) = copy(
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.3).sp,
        fontSize = if (size > 0) size.sp else fontSize,
    )
    copy(
        headlineLarge = headlineLarge.heavy(32),
        headlineMedium = headlineMedium.heavy(26),
        headlineSmall = headlineSmall.heavy(22),
        titleLarge = titleLarge.heavy(21),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 17.sp),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.Bold),
    )
}

/** Farbpaar für ein Icon-Kästchen. */
data class Tint(val background: Color, val icon: Color)

private val LightTints = listOf(
    Tint(Color(0xFFDDF0CF), Color(0xFF356B16)), // Obst und Gemüse
    Tint(Color(0xFFFBE3C4), Color(0xFF8A4D08)), // Backwaren
    Tint(Color(0xFFFFEDB0), Color(0xFF7A5B00)), // Teigwaren
    Tint(Color(0xFFFBD9D5), Color(0xFF9B2C20)), // Fleisch und Fisch
    Tint(Color(0xFFDCE9FA), Color(0xFF1F4F92)), // Kühlregal
    Tint(Color(0xFFD3F0F5), Color(0xFF0D6274)), // Tiefkühl
    Tint(Color(0xFFF3DDC9), Color(0xFF7B431B)), // Vorräte
    Tint(Color(0xFFD9E3FF), Color(0xFF3446A5)), // Getränke
    Tint(Color(0xFFF9DAEA), Color(0xFF96286A)), // Snacks
    Tint(Color(0xFFD5F0E6), Color(0xFF126149)), // Haushalt
    Tint(Color(0xFFE9E0D3), Color(0xFF65502F)), // Tier
    Tint(Color(0xFFE2E2EA), Color(0xFF43435E)), // Elektronik
    Tint(Color(0xFFE9DDF8), Color(0xFF5F3796)), // Kleidung
)
private val DarkTints = LightTints.map { Tint(it.icon.copy(alpha = 0.45f), it.background) }

val LocalTints = staticCompositionLocalOf { LightTints }

/** Neutral für alles ohne Kategorie. */
@Composable
fun neutralTint() = Tint(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun HamsternTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTints provides if (dark) DarkTints else LightTints) {
        MaterialTheme(
            colorScheme = if (dark) Dark else Light,
            typography = Type,
            shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp)),
            content = content,
        )
    }
}
