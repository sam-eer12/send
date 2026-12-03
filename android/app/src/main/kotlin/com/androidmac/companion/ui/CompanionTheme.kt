package com.androidmac.companion.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object KinColors {
    val Obsidian = Color(0xFF080A12)
    val Midnight = Color(0xFF0F1422)
    val GlassSurface = Color(0xFF141A2C)
    val GlassSurfaceElevated = Color(0xFF1A2238)
    val Cobalt = Color(0xFF4C7BFF)
    val Indigo = Color(0xFF6C5CE7)
    val Cyan = Color(0xFF00D8FF)
    val Emerald = Color(0xFF30D158)
    val Amber = Color(0xFFFF9F0A)
    val Rose = Color(0xFFFF453A)
    val InkPrimary = Color(0xFFF3F6FC)
    val InkSecondary = Color(0xFF9AA6C1)
    val InkMuted = Color(0xFF6B7794)
    val Hairline = Color(0x28FFFFFF)
}

private val KinDarkColors = darkColorScheme(
    primary = KinColors.Cobalt,
    onPrimary = Color.White,
    secondary = KinColors.Cyan,
    onSecondary = KinColors.Obsidian,
    tertiary = KinColors.Indigo,
    background = KinColors.Obsidian,
    onBackground = KinColors.InkPrimary,
    surface = KinColors.GlassSurface,
    onSurface = KinColors.InkPrimary,
    surfaceVariant = KinColors.GlassSurfaceElevated,
    onSurfaceVariant = KinColors.InkSecondary,
    outline = KinColors.Hairline,
    error = KinColors.Rose,
    onError = Color.White
)

private val KinTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.4).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun CompanionTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = KinDarkColors,
        typography = KinTypography,
        content = content
    )
}
