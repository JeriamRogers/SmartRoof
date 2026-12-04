package com.smartroof.iot.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Day = lightColorScheme(
    primary = Petrol, onPrimary = Color.White, primaryContainer = Color(0xFFB8F3E9),
    onPrimaryContainer = Navy, secondary = Navy, secondaryContainer = Color(0xFFD7ECEB),
    onSecondaryContainer = Navy, background = Mist, onBackground = Navy,
    surface = Color.White, onSurface = Navy, onSurfaceVariant = Slate, outline = Slate
)

private val Night = darkColorScheme(
    primary = Aqua, onPrimary = Navy, primaryContainer = Color(0xFF004F51),
    onPrimaryContainer = Color.White, secondary = Color(0xFFA2CED9),
    secondaryContainer = Color(0xFF234450), onSecondaryContainer = Color.White,
    background = Color(0xFF0C1B26), onBackground = Color.White,
    surface = Color(0xFF172D39), onSurface = Color.White, onSurfaceVariant = Color(0xFFB7C9CF)
)

@Composable
fun SmartRoofTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Night else Day,
        typography = Typography, content = content)
}
