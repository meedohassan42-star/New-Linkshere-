package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val ObsidianStudioColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = StudioObsidian,
    primaryContainer = ElectricCyanContainer,
    onPrimaryContainer = ElectricCyan,
    secondary = IrisIndigo,
    onSecondary = StudioObsidian,
    secondaryContainer = IrisIndigoContainer,
    onSecondaryContainer = IrisIndigo,
    tertiary = EmeraldLive,
    onTertiary = StudioObsidian,
    tertiaryContainer = EmeraldLiveContainer,
    onTertiaryContainer = EmeraldLive,
    error = CoralError,
    onError = StudioObsidian,
    errorContainer = CoralErrorContainer,
    onErrorContainer = CoralError,
    background = StudioObsidian,
    onBackground = TextPrimary,
    surface = StudioSurface,
    onSurface = TextPrimary,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = StudioObsidian,
    surfaceContainerLow = StudioSurface,
    surfaceContainer = StudioSurfaceElevated,
    surfaceContainerHigh = StudioSurfaceHighest,
    surfaceContainerHighest = StudioSurfaceHighest,
    outline = StudioOutline,
    outlineVariant = StudioOutlineSubtle
)

val StudioShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SiteForgeTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = ObsidianStudioColorScheme,
        typography = Typography,
        shapes = StudioShapes,
        content = content
    )
}
