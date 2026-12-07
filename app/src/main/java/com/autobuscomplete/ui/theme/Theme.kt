package com.autobuscomplete.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp

val CafeCanvas = Color(0xFF12100E)
val CafeSurface = Color(0xFF1C1815)
val CafeSurfaceElevated = Color(0xFF26201C)
val CafeBorder = Color(0xFF3A322B)
val CafeAmber = Color(0xFFF59E0B)
val CafeTeal = Color(0xFF14B8A6)
val CafeCrimson = Color(0xFFEF4444)
val CafeTextPrimary = Color(0xFFF5EFE6)
val CafeTextMuted = Color(0xFFA89F94)

private val CafeDarkColorScheme = darkColorScheme(
    primary = CafeAmber,
    onPrimary = Color(0xFF12100E),
    primaryContainer = Color(0xFF3E2A0D),
    onPrimaryContainer = Color(0xFFFDE68A),
    secondary = CafeTeal,
    onSecondary = Color(0xFF042F2E),
    secondaryContainer = Color(0xFF123632),
    onSecondaryContainer = Color(0xFF99F6E4),
    background = CafeCanvas,
    onBackground = CafeTextPrimary,
    surface = CafeSurface,
    onSurface = CafeTextPrimary,
    surfaceVariant = CafeSurfaceElevated,
    onSurfaceVariant = CafeTextMuted,
    outline = CafeBorder,
    error = CafeCrimson,
    onError = Color.White
)

private val CafeTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Black,
        fontSize = 36.sp,
        lineHeight = 46.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 24.sp,
        lineHeight = 32.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    )
)

@Composable
fun AutobusCompleteTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = CafeDarkColorScheme,
            typography = CafeTypography,
            content = content
        )
    }
}
