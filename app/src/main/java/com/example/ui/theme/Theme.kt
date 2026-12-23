package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val BharatLiveDarkColorScheme = darkColorScheme(
    primary = MagentaSeed,
    onPrimary = Color.White,
    primaryContainer = MagentaContainer,
    onPrimaryContainer = OnMagentaContainer,
    secondary = AmberGold,
    onSecondary = Color(0xFF281600),
    secondaryContainer = AmberContainer,
    onSecondaryContainer = OnAmberContainer,
    tertiary = TealLive,
    onTertiary = Color(0xFF002D22),
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceCard,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = SurfaceDark,
    surfaceContainer = SurfaceCard,
    surfaceContainerHigh = SurfaceCardElevated,
    surfaceContainerHighest = SurfaceBorder,
    outline = SurfaceBorder,
    outlineVariant = Color(0xFF2F2038),
    error = ErrorCoral,
    onError = Color(0xFF3E050B),
    errorContainer = ErrorContainer,
    onErrorContainer = Color(0xFFFFDAD9),
)

val BharatLiveShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun BharatLiveProTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = BharatLiveDarkColorScheme,
        typography = AppTypography,
        shapes = BharatLiveShapes,
        content = content
    )
}
