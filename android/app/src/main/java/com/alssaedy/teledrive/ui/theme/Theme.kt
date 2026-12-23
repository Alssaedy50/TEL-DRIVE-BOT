package com.alssaedy.teledrive.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val BrandBlue = Color(0xFF38BDF8)
val BrandTeal = Color(0xFF2DD4BF)
val AccentPillBg = Color(0xFF0E3446)
val AccentPillBorder = Color(0xFF1F5D78)
val SurfaceDark = Color(0xFF0C1016)
val CardDark = Color(0xFF131922)
val CardElevated = Color(0xFF1A222E)
val CardBorder = Color(0xFF232C3B)
val TextPrimary = Color(0xFFF1F5F9)
val TextSecondary = Color(0xFFCBD5E1)
val TextMuted = Color(0xFF8B99AE)
val StatusGreen = Color(0xFF22C55E)
val StatusAmber = Color(0xFFF59E0B)
val StatusRed = Color(0xFFF87171)

private val AppColorScheme = darkColorScheme(
    primary = BrandBlue,
    secondary = BrandTeal,
    background = SurfaceDark,
    surface = CardDark,
    surfaceVariant = CardElevated,
    onPrimary = Color(0xFF06131D),
    onSecondary = Color(0xFF06131D),
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    onSurfaceVariant = TextMuted,
    outline = CardBorder,
    error = StatusRed
)

private val RefinedTypography = Typography(
    titleLarge = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TextPrimary),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary),
    bodyMedium = TextStyle(fontSize = 13.5.sp, color = TextPrimary),
    bodySmall = TextStyle(fontSize = 12.sp, color = TextMuted),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun TeleDriveTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AppColorScheme,
        typography = RefinedTypography,
        content = content
    )
}
