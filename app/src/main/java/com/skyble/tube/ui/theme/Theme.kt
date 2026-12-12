package com.skyble.tube.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.skyble.tube.R

object SkybleColors {
    val Bg = Color(0xFF0A0D14)
    val Surface = Color(0xFF121722)
    val SurfaceElevated = Color(0xFF1A2130)
    val SurfaceMuted = Color(0xFF222B3D)
    val Ink = Color(0xFFF3F6FC)
    val Muted = Color(0xFF94A3B8)
    val Subtle = Color(0xFF64748B)
    val Line = Color(0xFF263044)

    val Brand = Color(0xFFE11D48)
    val BrandDeep = Color(0xFF9F1239)
    val BrandGlow = Color(0xFFFB7185)
    val BrandSoft = Color(0x33E11D48)

    val Sky = Color(0xFF38BDF8)
    val SkySoft = Color(0x2638BDF8)
    val Emerald = Color(0xFF10B981)
    val EmeraldSoft = Color(0x2610B981)
    val Amber = Color(0xFFF59E0B)
    val AmberSoft = Color(0x26F59E0B)
    val Bad = Color(0xFFF87171)
    val BadSoft = Color(0x26F87171)
}

val SpaceGroteskFamily = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Normal),
    Font(R.font.space_grotesk, FontWeight.Medium),
    Font(R.font.space_grotesk, FontWeight.SemiBold),
    Font(R.font.space_grotesk, FontWeight.Bold)
)

val PlusJakartaFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold)
)

private val SkybleDarkColorScheme = darkColorScheme(
    primary = SkybleColors.Brand,
    onPrimary = Color.White,
    primaryContainer = SkybleColors.BrandSoft,
    onPrimaryContainer = SkybleColors.BrandGlow,
    secondary = SkybleColors.Sky,
    onSecondary = Color(0xFF06131F),
    secondaryContainer = SkybleColors.SkySoft,
    onSecondaryContainer = SkybleColors.Sky,
    tertiary = SkybleColors.Emerald,
    onTertiary = Color.White,
    background = SkybleColors.Bg,
    onBackground = SkybleColors.Ink,
    surface = SkybleColors.Surface,
    onSurface = SkybleColors.Ink,
    surfaceVariant = SkybleColors.SurfaceElevated,
    onSurfaceVariant = SkybleColors.Muted,
    outline = SkybleColors.Line,
    error = SkybleColors.Bad,
    onError = Color.White
)

private val SkybleTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleLarge = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    titleMedium = TextStyle(
        fontFamily = PlusJakartaFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = PlusJakartaFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = PlusJakartaFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    labelLarge = TextStyle(
        fontFamily = PlusJakartaFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelSmall = TextStyle(
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.5.sp
    )
)

@Composable
fun SkybleTubeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SkybleDarkColorScheme,
        typography = SkybleTypography,
        content = content
    )
}
