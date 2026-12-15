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
    primary = Color(0xFF0F5C6E), onPrimary = Color.White,
    primaryContainer = Color(0xFFCDE8F0), onPrimaryContainer = Color(0xFF001F27),
    secondary = Color(0xFF4A6269), secondaryContainer = Color(0xFFDBEAF0), onSecondaryContainer = Color(0xFF173640),
    tertiary = Color(0xFF704E00), tertiaryContainer = Color(0xFFFFDEAA), onTertiaryContainer = Color(0xFF392700),
    error = Color(0xFFB4271F), onError = Color.White,
    errorContainer = Color(0xFFFFDAD5), onErrorContainer = Color(0xFF410001),
    background = Color(0xFFF4F7F8), onBackground = Color(0xFF121D22),
    surface = Color.White, onSurface = Color(0xFF121D22),
    surfaceContainer = Color(0xFFEDF2F4), surfaceContainerHigh = Color(0xFFE3EBEF),
    surfaceVariant = Color(0xFFDBE4E8), onSurfaceVariant = Color(0xFF40484B),
    outline = Color(0xFF70787C), outlineVariant = Color(0xFFC4CFD4),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF90D0E5), onPrimary = Color(0xFF003642),
    primaryContainer = Color(0xFF004E5E), onPrimaryContainer = Color(0xFFDBF5FF),
    secondary = Color(0xFFB1CBD3), secondaryContainer = Color(0xFF294450), onSecondaryContainer = Color(0xFFE6F3F9),
    tertiary = Color(0xFFF1BE65), tertiaryContainer = Color(0xFF5F4100), onTertiaryContainer = Color(0xFFFFDEAA),
    error = Color(0xFFFFB4AA), onError = Color(0xFF690003),
    errorContainer = Color(0xFF78251F), onErrorContainer = Color(0xFFFFDAD5),
    background = Color(0xFF09151A), onBackground = Color(0xFFE7F0F4),
    surface = Color(0xFF121D22), onSurface = Color(0xFFE7F0F4),
    surfaceContainer = Color(0xFF162126), surfaceContainerHigh = Color(0xFF202C31),
    surfaceVariant = Color(0xFF28363C), onSurfaceVariant = Color(0xFFBFC8CC),
    outline = Color(0xFF899296), outlineVariant = Color(0xFF35454C),
)

private val AppTypography = Typography(
    displayLarge = TextStyle(fontSize = 48.sp, lineHeight = 54.sp, letterSpacing = (-1.8).sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
    titleLarge = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.4).sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp),
)

@Composable fun AttendanceTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
