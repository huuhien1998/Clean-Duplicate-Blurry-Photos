package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val LuminaLightColorScheme = lightColorScheme(
    primary = CobaltPrimary,
    onPrimary = CobaltOnPrimary,
    primaryContainer = CobaltContainer,
    onPrimaryContainer = CobaltOnContainer,
    secondary = EmeraldBest,
    onSecondary = EmeraldOnBest,
    secondaryContainer = EmeraldContainer,
    onSecondaryContainer = EmeraldOnContainer,
    tertiary = AmberWarning,
    onTertiary = CobaltOnPrimary,
    tertiaryContainer = AmberContainer,
    onTertiaryContainer = AmberOnContainer,
    error = CoralDanger,
    onError = CoralOnDanger,
    errorContainer = CoralContainer,
    onErrorContainer = CoralOnContainer,
    background = CanvasAlabaster,
    onBackground = InkPrimary,
    surface = SurfacePureWhite,
    onSurface = InkPrimary,
    surfaceVariant = SurfaceSoftMist,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = SurfacePureWhite,
    surfaceContainerLow = SurfaceContainerLow,
    surfaceContainer = SurfaceSoftMist,
    surfaceContainerHigh = SurfaceContainerHigh,
    outline = BorderHairline,
    outlineVariant = BorderHairline
)

private val LuminaDarkColorScheme = darkColorScheme(
    primary = DarkCobaltPrimary,
    onPrimary = InkPrimary,
    primaryContainer = DarkCobaltContainer,
    onPrimaryContainer = DarkCobaltOnContainer,
    secondary = EmeraldBest,
    onSecondary = CobaltOnPrimary,
    secondaryContainer = EmeraldOnContainer,
    onSecondaryContainer = EmeraldContainer,
    tertiary = AmberWarning,
    onTertiary = InkPrimary,
    tertiaryContainer = AmberOnContainer,
    onTertiaryContainer = AmberContainer,
    error = CoralDanger,
    onError = CoralOnDanger,
    errorContainer = CoralOnContainer,
    onErrorContainer = CoralContainer,
    background = DarkCanvas,
    onBackground = DarkInkPrimary,
    surface = DarkSurface,
    onSurface = DarkInkPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkInkSecondary,
    outline = DarkBorder,
    outlineVariant = DarkBorder
)

val LuminaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun LuminaCleanTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) LuminaDarkColorScheme else LuminaLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = LuminaTypography,
        shapes = LuminaShapes,
        content = content
    )
}
