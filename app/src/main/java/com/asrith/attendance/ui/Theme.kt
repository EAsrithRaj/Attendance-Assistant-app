package com.asrith.attendance.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Light = lightColorScheme(
    primary = Color(0xFF146747), onPrimary = Color.White,
    primaryContainer = Color(0xFFDAF1E5), onPrimaryContainer = Color(0xFF08432D),
    secondary = Color(0xFF476353), secondaryContainer = Color(0xFFE6F0E9), onSecondaryContainer = Color(0xFF183D2A),
    tertiary = Color(0xFF704E00), tertiaryContainer = Color(0xFFFFDEAA), onTertiaryContainer = Color(0xFF392700),
    error = Color(0xFFB4271F), onError = Color.White,
    errorContainer = Color(0xFFFFDAD5), onErrorContainer = Color(0xFF410001),
    background = Color(0xFFF5F7F5), onBackground = Color(0xFF19231F),
    surface = Color.White, onSurface = Color(0xFF19231F),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF0F4F1),
    surfaceContainerHighest = Color(0xFFE1E9E3), surfaceTint = Color(0xFF146747),
    surfaceContainer = Color(0xFFEBF0EC), surfaceContainerHigh = Color(0xFFE4EAE6),
    surfaceVariant = Color(0xFFE5EBE6), onSurfaceVariant = Color(0xFF495750),
    outline = Color(0xFF6D7B73), outlineVariant = Color(0xFFD5DED7),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8CDAB0), onPrimary = Color(0xFF063922),
    primaryContainer = Color(0xFF1F5039), onPrimaryContainer = Color(0xFFD3F6E3),
    secondary = Color(0xFFB5CEBE), secondaryContainer = Color(0xFF31483A), onSecondaryContainer = Color(0xFFE3F3E9),
    tertiary = Color(0xFFF1BE65), tertiaryContainer = Color(0xFF5F4100), onTertiaryContainer = Color(0xFFFFDEAA),
    error = Color(0xFFFFB4AA), onError = Color(0xFF690003),
    errorContainer = Color(0xFF78251F), onErrorContainer = Color(0xFFFFDAD5),
    background = Color(0xFF101512), onBackground = Color(0xFFE1EBE4),
    surface = Color(0xFF19211D), onSurface = Color(0xFFE1EBE4),
    surfaceContainerLowest = Color(0xFF0B100D), surfaceContainerLow = Color(0xFF161D19),
    surfaceContainerHighest = Color(0xFF303B34), surfaceTint = Color(0xFF8CDAB0),
    surfaceContainer = Color(0xFF1B241F), surfaceContainerHigh = Color(0xFF25302A),
    surfaceVariant = Color(0xFF29352E), onSurfaceVariant = Color(0xFFBCCAC1),
    outline = Color(0xFF909E94), outlineVariant = Color(0xFF37433C),
)

private val AppTypography = Typography(
    displayLarge = TextStyle(fontSize = 40.sp, lineHeight = 46.sp, letterSpacing = (-1.8).sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, letterSpacing = (-0.4).sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium),
)

internal object Space {
    val compact = 4.dp
    val item = 8.dp
    val group = 12.dp
    val inset = 16.dp
    val section = 20.dp
    val contentWidth = 680.dp
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(20.dp),
)

@Composable fun AttendanceTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
