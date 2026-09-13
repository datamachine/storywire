package com.omnitome.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Typography
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

private val Ink = Color(0xFF1A1C1A)
private val InkSoft = Color(0xFF4A4E4A)
private val Paper = Color(0xFFF7F5F0)
private val PaperSoft = Color(0xFFFFFFFF)
private val Forest = Color(0xFF2E5A43)
private val ForestDark = Color(0xFF9BCBAE)
private val Amber = Color(0xFFC89A4B)
private val AmberDark = Color(0xFFE4BE7A)

private val LightColors = lightColorScheme(
    primary = Forest,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE8DC),
    onPrimaryContainer = Color(0xFF173C29),
    secondary = Amber,
    onSecondary = Ink,
    background = Paper,
    onBackground = Ink,
    surface = PaperSoft,
    onSurface = Ink,
    surfaceVariant = Color(0xFFEDEAE2),
    onSurfaceVariant = InkSoft,
    secondaryContainer = Color(0xFFEFE8DA),
    onSecondaryContainer = Ink,
    tertiary = Forest,
    tertiaryContainer = Color(0xFFEFE8DA),
    onTertiaryContainer = Ink,
    surfaceTint = Forest,
    outline = Color(0xFF777C71),
    outlineVariant = Color(0xFFD5D7CB),
    surfaceContainerLowest = Color(0xFFFFFDF7),
    surfaceContainerLow = Color(0xFFF2F0E8),
    surfaceContainer = Color(0xFFEDECE3),
    surfaceContainerHigh = Color(0xFFE7E7DC),
    surfaceContainerHighest = Color(0xFFE1E2D7),
)

private val DarkColors = darkColorScheme(
    primary = ForestDark,
    onPrimary = Color(0xFF0E2A1B),
    primaryContainer = Color(0xFF284A36),
    onPrimaryContainer = Color(0xFFDCE8DC),
    secondary = AmberDark,
    onSecondary = Ink,
    background = Color(0xFF111311),
    onBackground = Color(0xFFE4E6E2),
    surface = Color(0xFF181B18),
    onSurface = Color(0xFFE4E6E2),
    surfaceVariant = Color(0xFF232723),
    onSurfaceVariant = Color(0xFFB9BDB7),
    secondaryContainer = Color(0xFF2B2E2B),
    onSecondaryContainer = Color(0xFFE4E6E2),
    tertiary = AmberDark,
    tertiaryContainer = Color(0xFF413822),
    onTertiaryContainer = Color(0xFFEFE8DA),
    surfaceTint = ForestDark,
    outline = Color(0xFF92988B),
    outlineVariant = Color(0xFF42483D),
    surfaceContainerLowest = Color(0xFF10130F),
    surfaceContainerLow = Color(0xFF191D17),
    surfaceContainer = Color(0xFF20241D),
    surfaceContainerHigh = Color(0xFF292D26),
    surfaceContainerHighest = Color(0xFF34382F),
)

@Composable
fun OmnitomeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = Typography().let { base -> base.copy(
            headlineLarge = base.headlineLarge.copy(fontFamily = FontFamily.Serif),
            headlineMedium = base.headlineMedium.copy(fontFamily = FontFamily.Serif),
            headlineSmall = base.headlineSmall.copy(fontFamily = FontFamily.Serif),
            titleLarge = base.titleLarge.copy(fontFamily = FontFamily.Serif),
        ) },
        shapes = Shapes(
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(24.dp),
        ),
        content = content,
    )
}
