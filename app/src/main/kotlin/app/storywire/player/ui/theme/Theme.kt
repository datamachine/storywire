package app.storywire.player.ui.theme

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

private val Paper = Color(0xFFFFFDFC)
private val Midnight = Color(0xFF0E1122)
private val Navy = Color(0xFF131735)
private val Cobalt = Color(0xFF2F66FF)
private val Coral = Color(0xFFFF4D3D)

private val LightColors = lightColorScheme(
    primary = Navy,
    onPrimary = Paper,
    primaryContainer = Color(0xFFD9E8FF),
    onPrimaryContainer = Color(0xFF12386E),
    secondary = Color(0xFF214DD2),
    onSecondary = Paper,
    secondaryContainer = Color(0xFFD6E7FF),
    onSecondaryContainer = Navy,
    tertiary = Color(0xFFA8291D),
    onTertiary = Paper,
    tertiaryContainer = Color(0xFFFFE2DC),
    onTertiaryContainer = Color(0xFF561109),
    background = Paper,
    onBackground = Navy,
    surface = Paper,
    onSurface = Navy,
    surfaceVariant = Color(0xFFE9EFF5),
    onSurfaceVariant = Color(0xFF2B2D42),
    surfaceTint = Navy,
    outline = Color(0xFF707C8F),
    outlineVariant = Color(0xFFC9D0DA),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6F8FB),
    surfaceContainer = Color(0xFFEEF3F9),
    surfaceContainerHigh = Color(0xFFE5ECF6),
    surfaceContainerHighest = Color(0xFFD8E2EF),
    surfaceDim = Color(0xFFD7E0ED),
    surfaceBright = Paper,
    inverseSurface = Navy,
    inverseOnSurface = Paper,
    inversePrimary = Color(0xFFACCDFF),
)

private val DarkColors = darkColorScheme(
    primary = Coral,
    onPrimary = Midnight,
    primaryContainer = Color(0xFF173C79),
    onPrimaryContainer = Color(0xFFD6E7FF),
    secondary = Color(0xFF96BDFF),
    onSecondary = Midnight,
    secondaryContainer = Color(0xFF1C395C),
    onSecondaryContainer = Color(0xFFCFE6FF),
    tertiary = Color(0xFFF59E0B),
    onTertiary = Midnight,
    tertiaryContainer = Color(0xFF573400),
    onTertiaryContainer = Color(0xFFFFE5B4),
    background = Midnight,
    onBackground = Paper,
    surface = Midnight,
    onSurface = Paper,
    surfaceVariant = Color(0xFF242C44),
    onSurfaceVariant = Color(0xFFC4C8D6),
    surfaceTint = Cobalt,
    outline = Color(0xFF959CAF),
    outlineVariant = Color(0xFF3A435B),
    surfaceContainerLowest = Color(0xFF090D1A),
    surfaceContainerLow = Navy,
    surfaceContainer = Color(0xFF191E39),
    surfaceContainerHigh = Color(0xFF202642),
    surfaceContainerHighest = Color(0xFF2B314F),
    surfaceDim = Midnight,
    surfaceBright = Color(0xFF30384F),
    inverseSurface = Paper,
    inverseOnSurface = Navy,
    inversePrimary = Color(0xFF214DD2),
)

@Composable
fun StorywireTheme(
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
