package com.wifish.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val ColorErrorLight = Color(0xFFFCA5A5)
private val ColorEmeraldDark = Color(0xFF059669)
private val ColorAmberDark = Color(0xFFD97706)

private val WiFishDarkColors = darkColorScheme(
    primary = CyberCyan,
    onPrimary = CyberBackground,
    primaryContainer = CyberBlue.copy(alpha = 0.25f),
    onPrimaryContainer = CyberCyan,
    secondary = CyberEmerald,
    onSecondary = CyberBackground,
    secondaryContainer = CyberEmerald.copy(alpha = 0.18f),
    onSecondaryContainer = CyberEmerald,
    tertiary = CyberAmber,
    onTertiary = CyberBackground,
    tertiaryContainer = CyberAmber.copy(alpha = 0.18f),
    onTertiaryContainer = CyberAmber,
    error = CyberCrimson,
    onError = CyberTextPrimary,
    errorContainer = CyberCrimson.copy(alpha = 0.18f),
    onErrorContainer = ColorErrorLight,
    background = CyberBackground,
    onBackground = CyberTextPrimary,
    surface = CyberSurface,
    onSurface = CyberTextPrimary,
    surfaceVariant = CyberSurfaceVariant,
    onSurfaceVariant = CyberTextSecondary,
    outline = CyberOutline,
    outlineVariant = CyberOutline.copy(alpha = 0.6f)
)

private val WiFishLightColors = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = CyberCyan.copy(alpha = 0.18f),
    onPrimaryContainer = CyberBlue,
    secondary = ColorEmeraldDark,
    onSecondary = LightOnPrimary,
    tertiary = ColorAmberDark,
    onTertiary = LightOnPrimary,
    error = CyberCrimson,
    onError = LightOnPrimary,
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    outline = LightOutline
)

val ColorScheme.emeraldAccent: Color
    get() = if (this.background == CyberBackground) CyberEmerald else ColorEmeraldDark

val ColorScheme.amberAccent: Color
    get() = if (this.background == CyberBackground) CyberAmber else ColorAmberDark

val ColorScheme.crimsonAccent: Color
    get() = CyberCrimson

val ColorScheme.purpleAccent: Color
    get() = CyberPurple

@Composable
fun WiFishTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) WiFishDarkColors else WiFishLightColors
    MaterialTheme(
        colorScheme = colorScheme,
        typography = WiFishTypography,
        content = content
    )
}
