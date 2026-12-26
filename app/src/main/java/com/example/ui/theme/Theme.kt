package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightInkPaperScheme = lightColorScheme(
    primary = TerracottaPrimary,
    onPrimary = Color.White,
    primaryContainer = TerracottaContainer,
    onPrimaryContainer = OnTerracottaContainer,
    secondary = SageSecondary,
    onSecondary = Color.White,
    secondaryContainer = SageContainer,
    onSecondaryContainer = OnSageContainer,
    tertiary = IndigoTertiary,
    onTertiary = Color.White,
    tertiaryContainer = IndigoContainer,
    onTertiaryContainer = OnIndigoContainer,
    background = StudioDeskLight,
    onBackground = InkCharcoal,
    surface = StudioCardSurface,
    onSurface = InkCharcoal,
    surfaceVariant = StudioDeskWarm,
    onSurfaceVariant = InkGraphite,
    outline = InkHairline,
    outlineVariant = StudioTrayBorder,
    error = CrimsonDestructive,
    onError = Color.White
)

private val DarkInkPaperScheme = darkColorScheme(
    primary = Color(0xFFE38264),
    onPrimary = Color(0xFF3E1306),
    primaryContainer = Color(0xFF5D2413),
    onPrimaryContainer = TerracottaContainer,
    secondary = Color(0xFF8EB098),
    onSecondary = Color(0xFF15291C),
    secondaryContainer = Color(0xFF284231),
    onSecondaryContainer = SageContainer,
    tertiary = Color(0xFF8FB1CC),
    onTertiary = Color(0xFF0E2131),
    tertiaryContainer = Color(0xFF233A4E),
    onTertiaryContainer = IndigoContainer,
    background = StudioDeskDark,
    onBackground = InkIvory,
    surface = StudioSurfaceDark,
    onSurface = InkIvory,
    surfaceVariant = StudioTrayDark,
    onSurfaceVariant = InkWarmSilver,
    outline = Color(0xFF474038),
    outlineVariant = Color(0xFF35302A),
    error = Color(0xFFE67A7A),
    onError = Color(0xFF4B1010)
)

val InkPaperShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun InkPaperTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    // Keep the tactile warm studio palette intentional across devices so paper tones stay true
    val colorScheme = if (darkTheme) DarkInkPaperScheme else LightInkPaperScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = InkPaperShapes,
        content = content
    )
}
