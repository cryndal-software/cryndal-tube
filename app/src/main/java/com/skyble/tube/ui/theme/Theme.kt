package com.skyble.tube.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.skyble.tube.R
import com.skyble.tube.data.AppThemeMode

@Immutable
data class StudioPalette(
    val isDark: Boolean,
    val bg: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceMuted: Color,
    val ink: Color,
    val muted: Color,
    val subtle: Color,
    val line: Color,
    val brand: Color,
    val brandDeep: Color,
    val brandGlow: Color,
    val brandSoft: Color,
    val sky: Color,
    val skySoft: Color,
    val emerald: Color,
    val emeraldSoft: Color,
    val amber: Color,
    val amberSoft: Color,
    val bad: Color,
    val badSoft: Color,
    val topBarTint: Color,
    val audioBgTop: Color,
    val audioBgBottom: Color
)

val DarkStudioPalette = StudioPalette(
    isDark = true,
    bg = Color(0xFF0A0D14),
    surface = Color(0xFF121722),
    surfaceElevated = Color(0xFF1A2130),
    surfaceMuted = Color(0xFF222B3D),
    ink = Color(0xFFF3F6FC),
    muted = Color(0xFF94A3B8),
    subtle = Color(0xFF64748B),
    line = Color(0xFF263044),
    brand = Color(0xFFE11D48),
    brandDeep = Color(0xFF9F1239),
    brandGlow = Color(0xFFFB7185),
    brandSoft = Color(0x33E11D48),
    sky = Color(0xFF38BDF8),
    skySoft = Color(0x2638BDF8),
    emerald = Color(0xFF10B981),
    emeraldSoft = Color(0x2610B981),
    amber = Color(0xFFF59E0B),
    amberSoft = Color(0x26F59E0B),
    bad = Color(0xFFF87171),
    badSoft = Color(0x26F87171),
    topBarTint = Color(0xFF1A0B14),
    audioBgTop = Color(0xFF1B0912),
    audioBgBottom = Color(0xFF06080D)
)

val LightCleanPalette = StudioPalette(
    isDark = false,
    bg = Color(0xFFF6F7FB),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFF0F2F8),
    surfaceMuted = Color(0xFFE4E8F1),
    ink = Color(0xFF0F172A),
    muted = Color(0xFF475569),
    subtle = Color(0xFF64748B),
    line = Color(0xFFDCE1EC),
    brand = Color(0xFFE11D48),
    brandDeep = Color(0xFF9F1239),
    brandGlow = Color(0xFFBE123C),
    brandSoft = Color(0x1FE11D48),
    sky = Color(0xFF0284C7),
    skySoft = Color(0x1A0284C7),
    emerald = Color(0xFF059669),
    emeraldSoft = Color(0x1A059669),
    amber = Color(0xFFD97706),
    amberSoft = Color(0x1AD97706),
    bad = Color(0xFFDC2626),
    badSoft = Color(0x1ADC2626),
    topBarTint = Color(0xFFFCE7F3),
    audioBgTop = Color(0xFFFCE7F3),
    audioBgBottom = Color(0xFFEEF2F7)
)

val LocalStudioPalette = staticCompositionLocalOf { DarkStudioPalette }

object SkybleColors {
    val isDark: Boolean @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.isDark
    val Bg: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.bg
    val Surface: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.surface
    val SurfaceElevated: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.surfaceElevated
    val SurfaceMuted: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.surfaceMuted
    val Ink: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.ink
    val Muted: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.muted
    val Subtle: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.subtle
    val Line: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.line

    val Brand: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.brand
    val BrandDeep: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.brandDeep
    val BrandGlow: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.brandGlow
    val BrandSoft: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.brandSoft

    val Sky: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.sky
    val SkySoft: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.skySoft
    val Emerald: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.emerald
    val EmeraldSoft: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.emeraldSoft
    val Amber: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.amber
    val AmberSoft: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.amberSoft
    val Bad: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.bad
    val BadSoft: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.badSoft

    val TopBarTint: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.topBarTint
    val AudioBgTop: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.audioBgTop
    val AudioBgBottom: Color @Composable @ReadOnlyComposable get() = LocalStudioPalette.current.audioBgBottom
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
fun SkybleTubeTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val palette = if (useDark) DarkStudioPalette else LightCleanPalette
    val colorScheme = if (useDark) {
        darkColorScheme(
            primary = palette.brand,
            onPrimary = Color.White,
            primaryContainer = palette.brandSoft,
            onPrimaryContainer = palette.brandGlow,
            secondary = palette.sky,
            onSecondary = Color(0xFF06131F),
            secondaryContainer = palette.skySoft,
            onSecondaryContainer = palette.sky,
            tertiary = palette.emerald,
            onTertiary = Color.White,
            background = palette.bg,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.muted,
            outline = palette.line,
            error = palette.bad,
            onError = Color.White
        )
    } else {
        lightColorScheme(
            primary = palette.brand,
            onPrimary = Color.White,
            primaryContainer = palette.brandSoft,
            onPrimaryContainer = palette.brandGlow,
            secondary = palette.sky,
            onSecondary = Color.White,
            secondaryContainer = palette.skySoft,
            onSecondaryContainer = palette.sky,
            tertiary = palette.emerald,
            onTertiary = Color.White,
            background = palette.bg,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.muted,
            outline = palette.line,
            error = palette.bad,
            onError = Color.White
        )
    }

    CompositionLocalProvider(LocalStudioPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SkybleTypography,
            content = content
        )
    }
}
