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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val DeepBlue = Color(0xFF1D3557)
private val Cream = Color(0xFFFFFDF9)
private val Midnight = Color(0xFF0D1121)
private val Navy = Color(0xFF151A2E)
private val Cobalt = Color(0xFF3A86FF)
private val Teal = Color(0xFF06D6A0)

private val LightColors = lightColorScheme(
    primary = DeepBlue,
    onPrimary = Cream,
    primaryContainer = Color(0xFFD9E8FF),
    onPrimaryContainer = Color(0xFF12386E),
    secondary = Color(0xFF1854AC),
    onSecondary = Cream,
    secondaryContainer = Color(0xFFD6E7FF),
    onSecondaryContainer = DeepBlue,
    tertiary = Color(0xFF00674D),
    onTertiary = Cream,
    tertiaryContainer = Color(0xFFC0F7E9),
    onTertiaryContainer = Color(0xFF003C30),
    background = Cream,
    onBackground = DeepBlue,
    surface = Cream,
    onSurface = DeepBlue,
    surfaceVariant = Color(0xFFE9EFF5),
    onSurfaceVariant = Color(0xFF2B2D42),
    surfaceTint = DeepBlue,
    outline = Color(0xFF707C8F),
    outlineVariant = Color(0xFFC9D0DA),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6F8FB),
    surfaceContainer = Color(0xFFEEF3F9),
    surfaceContainerHigh = Color(0xFFE5ECF6),
    surfaceContainerHighest = Color(0xFFD8E2EF),
    surfaceDim = Color(0xFFD7E0ED),
    surfaceBright = Cream,
    inverseSurface = DeepBlue,
    inverseOnSurface = Cream,
    inversePrimary = Color(0xFFACCDFF),
)

private val DarkColors = darkColorScheme(
    primary = Teal,
    onPrimary = Midnight,
    primaryContainer = Color(0xFF173C79),
    onPrimaryContainer = Color(0xFFD6E7FF),
    secondary = Color(0xFF96BDFF),
    onSecondary = Midnight,
    secondaryContainer = Color(0xFF1C395C),
    onSecondaryContainer = Color(0xFFCFE6FF),
    tertiary = Color(0xFF89E6D0),
    onTertiary = Midnight,
    tertiaryContainer = Color(0xFF004D42),
    onTertiaryContainer = Color(0xFFC0F7E9),
    background = Midnight,
    onBackground = Cream,
    surface = Midnight,
    onSurface = Cream,
    surfaceVariant = Color(0xFF242C44),
    onSurfaceVariant = Color(0xFFC4C8D6),
    surfaceTint = Cobalt,
    outline = Color(0xFF959CAF),
    outlineVariant = Color(0xFF3A435B),
    surfaceContainerLowest = Color(0xFF090D1A),
    surfaceContainerLow = Navy,
    surfaceContainer = Color(0xFF192137),
    surfaceContainerHigh = Color(0xFF20273D),
    surfaceContainerHighest = Color(0xFF2B3249),
    surfaceDim = Midnight,
    surfaceBright = Color(0xFF30384F),
    inverseSurface = Cream,
    inverseOnSurface = DeepBlue,
    inversePrimary = Color(0xFF1854AC),
)

@Composable
fun OmnitomeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = Typography().let { base -> base.copy(
            headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Bold),
            headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold),
            headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
        ) },
        shapes = Shapes(
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(24.dp),
        ),
        content = content,
    )
}
