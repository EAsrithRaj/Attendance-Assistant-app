package com.asrith.attendance.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF176747), onPrimary = Color.White,
    primaryContainer = Color(0xFFD1F1DE), onPrimaryContainer = Color(0xFF08291B),
    secondary = Color(0xFF486455), secondaryContainer = Color(0xFFDDEDE1),
    background = Color(0xFFF6F8F4), surface = Color(0xFFFBFDF9),
    onBackground = Color(0xFF17251D), onSurface = Color(0xFF17251D),
    surfaceVariant = Color(0xFFE3EAE2), onSurfaceVariant = Color(0xFF48554C),
    outline = Color(0xFF78857B), outlineVariant = Color(0xFFCBD5CC)
)
private val Dark = darkColorScheme(
    primary = Color(0xFF96D7B2), onPrimary = Color(0xFF063923),
    primaryContainer = Color(0xFF22563D), onPrimaryContainer = Color(0xFFC6F4D7),
    secondary = Color(0xFFB1CDB9), secondaryContainer = Color(0xFF344C3C),
    background = Color(0xFF131B16), surface = Color(0xFF17221B),
    onBackground = Color(0xFFE1E9E1), onSurface = Color(0xFFE1E9E1),
    surfaceVariant = Color(0xFF303D33), onSurfaceVariant = Color(0xFFB9C7BC),
    outline = Color(0xFF8C998F), outlineVariant = Color(0xFF394A3E)
)

@Composable fun AttendanceTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
