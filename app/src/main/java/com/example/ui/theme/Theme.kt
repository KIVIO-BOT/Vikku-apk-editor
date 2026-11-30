package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class ThemePreference(val label: String) {
    SYSTEM("System Default"),
    DARK("Dark (Studio)"),
    LIGHT("Light")
}

private val StudioDarkColorScheme = darkColorScheme(
    primary = LimeAccent,
    onPrimary = OnLimeDark,
    primaryContainer = LimeContainerDark,
    onPrimaryContainer = OnLimeContainerDark,
    secondary = LimeAccentMuted,
    onSecondary = OnLimeDark,
    secondaryContainer = StudioCardElevatedDark,
    onSecondaryContainer = StudioTextPrimaryDark,
    tertiary = StatusInfo,
    onTertiary = Color(0xFF061627),
    background = StudioBgDark,
    onBackground = StudioTextPrimaryDark,
    surface = StudioSurfaceDark,
    onSurface = StudioTextPrimaryDark,
    surfaceVariant = StudioCardDark,
    onSurfaceVariant = StudioTextSecondaryDark,
    surfaceContainerLowest = StudioBgDark,
    surfaceContainerLow = StudioSurfaceDark,
    surfaceContainer = StudioCardDark,
    surfaceContainerHigh = StudioCardElevatedDark,
    surfaceContainerHighest = Color(0xFF262C35),
    outline = StudioBorderDark,
    outlineVariant = Color(0xFF1E232B),
    error = StatusError,
    onError = Color(0xFF2B0B0D),
    errorContainer = StatusErrorBg,
    onErrorContainer = StatusError
)

private val StudioLightColorScheme = lightColorScheme(
    primary = LimePrimaryLight,
    onPrimary = Color.White,
    primaryContainer = LimeContainerLight,
    onPrimaryContainer = OnLimeContainerLight,
    secondary = Color(0xFF3F6212),
    onSecondary = Color.White,
    secondaryContainer = StudioCardElevatedLight,
    onSecondaryContainer = StudioTextPrimaryLight,
    tertiary = Color(0xFF2563EB),
    onTertiary = Color.White,
    background = StudioBgLight,
    onBackground = StudioTextPrimaryLight,
    surface = StudioSurfaceLight,
    onSurface = StudioTextPrimaryLight,
    surfaceVariant = StudioCardElevatedLight,
    onSurfaceVariant = StudioTextSecondaryLight,
    surfaceContainerLowest = StudioSurfaceLight,
    surfaceContainerLow = StudioBgLight,
    surfaceContainer = StudioCardLight,
    surfaceContainerHigh = StudioCardElevatedLight,
    surfaceContainerHighest = Color(0xFFE4E8EE),
    outline = StudioBorderLight,
    outlineVariant = Color(0xFFE6EAF0),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

val ApkStudioShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun ApkStudioTheme(
    themePreference: ThemePreference = ThemePreference.SYSTEM,
    content: @Composable () -> Unit
) {
    val useDarkTheme = when (themePreference) {
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
    }

    MaterialTheme(
        colorScheme = if (useDarkTheme) StudioDarkColorScheme else StudioLightColorScheme,
        typography = ApkStudioTypography,
        shapes = ApkStudioShapes,
        content = content
    )
}
