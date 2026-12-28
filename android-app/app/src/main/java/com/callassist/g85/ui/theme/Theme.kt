package com.callassist.g85.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val BrandBlue = Color(0xFF0F4C81)
private val BrandTeal = Color(0xFF00897B)
private val BrandAccent = Color(0xFFFF8F00)

private val LightColors = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E6F7),
    onPrimaryContainer = Color(0xFF072540),
    secondary = BrandTeal,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDEEE9),
    onSecondaryContainer = Color(0xFF00332D),
    tertiary = BrandAccent,
    background = Color(0xFFF5F7FA),
    surface = Color.White,
    surfaceVariant = Color(0xFFE9EEF4),
    error = Color(0xFFC62828)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8ABCF0),
    onPrimary = Color(0xFF062540),
    primaryContainer = Color(0xFF0F4C81),
    onPrimaryContainer = Color(0xFFD6E6F7),
    secondary = Color(0xFF6DD4C7),
    onSecondary = Color(0xFF00332D),
    secondaryContainer = Color(0xFF005B52),
    onSecondaryContainer = Color(0xFFCDEEE9),
    tertiary = Color(0xFFFFB74D),
    background = Color(0xFF0E141B),
    surface = Color(0xFF151E28),
    surfaceVariant = Color(0xFF1F2A36),
    error = Color(0xFFEF5350)
)

@Composable
fun CallAssistTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
