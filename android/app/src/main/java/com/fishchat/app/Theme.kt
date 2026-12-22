package com.fishchat.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF2F6FED),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE8FF),
    onPrimaryContainer = Color(0xFF0B2B66),
    secondary = Color(0xFF5B6B88),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE1E8F5),
    onSecondaryContainer = Color(0xFF18233A),
    background = Color(0xFFF4F7FC),
    onBackground = Color(0xFF151B26),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF151B26),
    surfaceVariant = Color(0xFFE8EEF8),
    onSurfaceVariant = Color(0xFF4B5568),
    outline = Color(0xFFB8C1D1),
    error = Color(0xFFC62828),
    onError = Color.White,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9DBBFF),
    onPrimary = Color(0xFF0B2B66),
    primaryContainer = Color(0xFF1F3D7A),
    onPrimaryContainer = Color(0xFFDCE8FF),
    secondary = Color(0xFFB6C2DC),
    onSecondary = Color(0xFF1F2A3D),
    secondaryContainer = Color(0xFF2A3549),
    onSecondaryContainer = Color(0xFFDCE8FF),
    background = Color(0xFF10141B),
    onBackground = Color(0xFFE6EAF2),
    surface = Color(0xFF171C25),
    onSurface = Color(0xFFE6EAF2),
    surfaceVariant = Color(0xFF2A3140),
    onSurfaceVariant = Color(0xFFB8C2D4),
    outline = Color(0xFF5A657A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF680005),
)

@Composable
fun FishChatTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
