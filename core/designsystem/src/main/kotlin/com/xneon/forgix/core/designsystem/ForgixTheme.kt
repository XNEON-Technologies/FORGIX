package com.xneon.forgix.core.designsystem

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import com.xneon.forgix.core.model.AccentColor
import com.xneon.forgix.core.model.ForgixSettings
import com.xneon.forgix.core.model.InterfaceDensity
import com.xneon.forgix.core.model.ThemeMode

@Immutable
data class ForgixSpacing(
    val screenHorizontal: Dp = 16.dp,
    val sectionGap: Dp = 20.dp,
    val cardPadding: Dp = 16.dp,
    val itemGap: Dp = 12.dp,
    val compactGap: Dp = 8.dp,
    val microGap: Dp = 4.dp
)

@Immutable
data class ForgixSemanticColors(
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val border: Color,
    val codeSurface: Color
)

val LocalForgixSpacing = staticCompositionLocalOf { ForgixSpacing() }
val LocalForgixSemanticColors = staticCompositionLocalOf {
    ForgixSemanticColors(
        success = Color(0xFF2DC67A),
        successContainer = Color(0xFF102A20),
        warning = Color(0xFFF2A93B),
        warningContainer = Color(0xFF2E2211),
        info = Color(0xFF4DA3FF),
        infoContainer = Color(0xFF112338),
        border = Color(0xFF283242),
        codeSurface = Color(0xFF0A0D12)
    )
}
val LocalForgixMotionEnabled = staticCompositionLocalOf { true }
val LocalForgixDensity = staticCompositionLocalOf { InterfaceDensity.COMFORTABLE }

data class AccentPalette(
    val darkPrimary: Color,
    val darkOnPrimary: Color,
    val darkPrimaryContainer: Color,
    val darkOnPrimaryContainer: Color,
    val lightPrimary: Color,
    val lightOnPrimary: Color,
    val lightPrimaryContainer: Color,
    val lightOnPrimaryContainer: Color,
    val swatch: Color
)

fun accentPaletteFor(accent: AccentColor): AccentPalette = when (accent) {
    AccentColor.XNEON_ORANGE -> AccentPalette(
        darkPrimary = Color(0xFFFF7A2F),
        darkOnPrimary = Color(0xFF1C0C02),
        darkPrimaryContainer = Color(0xFF3E1D0A),
        darkOnPrimaryContainer = Color(0xFFFFCAA8),
        lightPrimary = Color(0xFFD94E04),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFFFE5D5),
        lightOnPrimaryContainer = Color(0xFF4A1800),
        swatch = Color(0xFFFF6B1A)
    )
    AccentColor.BLUE -> AccentPalette(
        darkPrimary = Color(0xFF56A6FF),
        darkOnPrimary = Color(0xFF031D38),
        darkPrimaryContainer = Color(0xFF102C4D),
        darkOnPrimaryContainer = Color(0xFFC9E3FF),
        lightPrimary = Color(0xFF0C5EC4),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFDCEBFF),
        lightOnPrimaryContainer = Color(0xFF042B5E),
        swatch = Color(0xFF2B82F6)
    )
    AccentColor.PURPLE -> AccentPalette(
        darkPrimary = Color(0xFFA98CFF),
        darkOnPrimary = Color(0xFF1E0B4A),
        darkPrimaryContainer = Color(0xFF2D1E57),
        darkOnPrimaryContainer = Color(0xFFE3D9FF),
        lightPrimary = Color(0xFF6338D9),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFEDE5FF),
        lightOnPrimaryContainer = Color(0xFF2A0F70),
        swatch = Color(0xFF8B5CF6)
    )
    AccentColor.GREEN -> AccentPalette(
        darkPrimary = Color(0xFF3FD187),
        darkOnPrimary = Color(0xFF032112),
        darkPrimaryContainer = Color(0xFF0F3322),
        darkOnPrimaryContainer = Color(0xFFC2F5DA),
        lightPrimary = Color(0xFF0F7F48),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFD5F5E4),
        lightOnPrimaryContainer = Color(0xFF03381E),
        swatch = Color(0xFF16A360)
    )
    AccentColor.RED -> AccentPalette(
        darkPrimary = Color(0xFFFF6B6B),
        darkOnPrimary = Color(0xFF380707),
        darkPrimaryContainer = Color(0xFF471818),
        darkOnPrimaryContainer = Color(0xFFFFD0D0),
        lightPrimary = Color(0xFFC62828),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFFFDFDF),
        lightOnPrimaryContainer = Color(0xFF4F0A0A),
        swatch = Color(0xFFE53935)
    )
}

private fun forgixDarkColorScheme(accent: AccentColor): ColorScheme {
    val p = accentPaletteFor(accent)
    return darkColorScheme(
        primary = p.darkPrimary,
        onPrimary = p.darkOnPrimary,
        primaryContainer = p.darkPrimaryContainer,
        onPrimaryContainer = p.darkOnPrimaryContainer,
        secondary = Color(0xFF9AA8BD),
        onSecondary = Color(0xFF111824),
        secondaryContainer = Color(0xFF222B39),
        onSecondaryContainer = Color(0xFFD9E2EF),
        tertiary = Color(0xFF6BC5D2),
        onTertiary = Color(0xFF032126),
        background = Color(0xFF0B0E13),
        onBackground = Color(0xFFE7ECF3),
        surface = Color(0xFF0F131A),
        onSurface = Color(0xFFE7ECF3),
        surfaceVariant = Color(0xFF19202B),
        onSurfaceVariant = Color(0xFF98A4B7),
        surfaceContainerLowest = Color(0xFF080A0E),
        surfaceContainerLow = Color(0xFF11161E),
        surfaceContainer = Color(0xFF151C26),
        surfaceContainerHigh = Color(0xFF1C2431),
        surfaceContainerHighest = Color(0xFF242E3E),
        outline = Color(0xFF334054),
        outlineVariant = Color(0xFF232C3B),
        error = Color(0xFFFF6E6E),
        onError = Color(0xFF3B0909),
        errorContainer = Color(0xFF451919),
        onErrorContainer = Color(0xFFFFD5D5)
    )
}

private fun forgixLightColorScheme(accent: AccentColor): ColorScheme {
    val p = accentPaletteFor(accent)
    return lightColorScheme(
        primary = p.lightPrimary,
        onPrimary = p.lightOnPrimary,
        primaryContainer = p.lightPrimaryContainer,
        onPrimaryContainer = p.lightOnPrimaryContainer,
        secondary = Color(0xFF4A596E),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFE3EAF2),
        onSecondaryContainer = Color(0xFF1B2738),
        tertiary = Color(0xFF0F6B7A),
        onTertiary = Color(0xFFFFFFFF),
        background = Color(0xFFF2F5F8),
        onBackground = Color(0xFF111722),
        surface = Color(0xFFF7F9FB),
        onSurface = Color(0xFF111722),
        surfaceVariant = Color(0xFFE6ECF2),
        onSurfaceVariant = Color(0xFF4E5C70),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF9FBFD),
        surfaceContainer = Color(0xFFFFFFFF),
        surfaceContainerHigh = Color(0xFFEEF2F6),
        surfaceContainerHighest = Color(0xFFE3E9F0),
        outline = Color(0xFFBDC7D4),
        outlineVariant = Color(0xFFD7E0EA),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002)
    )
}

private val ForgixShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

private fun forgixTypography(compact: Boolean): Typography {
    val scale = if (compact) 0.94f else 1.0f
    return Typography(
        displaySmall = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = (28 * scale).sp,
            lineHeight = (34 * scale).sp,
            letterSpacing = (-0.5).sp
        ),
        headlineMedium = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = (22 * scale).sp,
            lineHeight = (28 * scale).sp,
            letterSpacing = (-0.3).sp
        ),
        headlineSmall = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = (19 * scale).sp,
            lineHeight = (25 * scale).sp,
            letterSpacing = (-0.2).sp
        ),
        titleLarge = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = (17 * scale).sp,
            lineHeight = (23 * scale).sp
        ),
        titleMedium = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = (15 * scale).sp,
            lineHeight = (21 * scale).sp,
            letterSpacing = 0.05.sp
        ),
        titleSmall = TextStyle(
            fontWeight = FontWeight.Medium,
            fontSize = (13 * scale).sp,
            lineHeight = (18 * scale).sp,
            letterSpacing = 0.1.sp
        ),
        bodyLarge = TextStyle(
            fontWeight = FontWeight.Normal,
            fontSize = (15 * scale).sp,
            lineHeight = (22 * scale).sp
        ),
        bodyMedium = TextStyle(
            fontWeight = FontWeight.Normal,
            fontSize = (13.5 * scale).sp,
            lineHeight = (19.5 * scale).sp
        ),
        bodySmall = TextStyle(
            fontWeight = FontWeight.Normal,
            fontSize = (12 * scale).sp,
            lineHeight = (16.5 * scale).sp
        ),
        labelLarge = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = (13 * scale).sp,
            lineHeight = (18 * scale).sp,
            letterSpacing = 0.15.sp
        ),
        labelMedium = TextStyle(
            fontWeight = FontWeight.Medium,
            fontSize = (11.5 * scale).sp,
            lineHeight = (15 * scale).sp,
            letterSpacing = 0.25.sp
        ),
        labelSmall = TextStyle(
            fontWeight = FontWeight.Medium,
            fontSize = (10.5 * scale).sp,
            lineHeight = (13.5 * scale).sp,
            letterSpacing = 0.35.sp,
            fontFamily = FontFamily.SansSerif
        )
    )
}

@Composable
fun ForgixTheme(
    settings: ForgixSettings = ForgixSettings(),
    content: @Composable () -> Unit
) {
    ForgixTheme(
        themeMode = settings.themeMode,
        accentColor = settings.accentColor,
        dynamicColor = settings.dynamicColor,
        interfaceDensity = settings.interfaceDensity,
        animationsEnabled = settings.animationsEnabled,
        content = content
    )
}

@Composable
fun ForgixTheme(
    themeMode: ThemeMode,
    accentColor: AccentColor,
    dynamicColor: Boolean,
    interfaceDensity: InterfaceDensity,
    animationsEnabled: Boolean,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val context = LocalContext.current
    val targetScheme = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (isDark) forgixDarkColorScheme(accentColor) else forgixLightColorScheme(accentColor)
    }

    val colorScheme = targetScheme.copy(
        primary = animateForgixColor(targetScheme.primary, animationsEnabled),
        onPrimary = animateForgixColor(targetScheme.onPrimary, animationsEnabled),
        primaryContainer = animateForgixColor(targetScheme.primaryContainer, animationsEnabled),
        onPrimaryContainer = animateForgixColor(targetScheme.onPrimaryContainer, animationsEnabled),
        background = animateForgixColor(targetScheme.background, animationsEnabled),
        onBackground = animateForgixColor(targetScheme.onBackground, animationsEnabled),
        surface = animateForgixColor(targetScheme.surface, animationsEnabled),
        onSurface = animateForgixColor(targetScheme.onSurface, animationsEnabled),
        surfaceVariant = animateForgixColor(targetScheme.surfaceVariant, animationsEnabled),
        onSurfaceVariant = animateForgixColor(targetScheme.onSurfaceVariant, animationsEnabled),
        surfaceContainerLowest = animateForgixColor(targetScheme.surfaceContainerLowest, animationsEnabled),
        surfaceContainerLow = animateForgixColor(targetScheme.surfaceContainerLow, animationsEnabled),
        surfaceContainer = animateForgixColor(targetScheme.surfaceContainer, animationsEnabled),
        surfaceContainerHigh = animateForgixColor(targetScheme.surfaceContainerHigh, animationsEnabled),
        surfaceContainerHighest = animateForgixColor(targetScheme.surfaceContainerHighest, animationsEnabled),
        outline = animateForgixColor(targetScheme.outline, animationsEnabled),
        outlineVariant = animateForgixColor(targetScheme.outlineVariant, animationsEnabled)
    )

    val targetSemantic = if (isDark) {
        ForgixSemanticColors(
            success = Color(0xFF3FD187),
            successContainer = Color(0xFF102A20),
            warning = Color(0xFFF3B144),
            warningContainer = Color(0xFF2E2210),
            info = Color(0xFF56A6FF),
            infoContainer = Color(0xFF10243A),
            border = Color(0xFF242E3E),
            codeSurface = Color(0xFF080B10)
        )
    } else {
        ForgixSemanticColors(
            success = Color(0xFF0F7F48),
            successContainer = Color(0xFFD8F5E6),
            warning = Color(0xFFA96200),
            warningContainer = Color(0xFFFFF0D4),
            info = Color(0xFF0D5DC2),
            infoContainer = Color(0xFFDDEBFF),
            border = Color(0xFFD5DEE8),
            codeSurface = Color(0xFFEDF1F5)
        )
    }

    val semanticColors = ForgixSemanticColors(
        success = animateForgixColor(targetSemantic.success, animationsEnabled),
        successContainer = animateForgixColor(targetSemantic.successContainer, animationsEnabled),
        warning = animateForgixColor(targetSemantic.warning, animationsEnabled),
        warningContainer = animateForgixColor(targetSemantic.warningContainer, animationsEnabled),
        info = animateForgixColor(targetSemantic.info, animationsEnabled),
        infoContainer = animateForgixColor(targetSemantic.infoContainer, animationsEnabled),
        border = animateForgixColor(targetSemantic.border, animationsEnabled),
        codeSurface = animateForgixColor(targetSemantic.codeSurface, animationsEnabled)
    )

    val compact = interfaceDensity == InterfaceDensity.COMPACT
    val spacing = if (compact) {
        ForgixSpacing(
            screenHorizontal = 12.dp,
            sectionGap = 14.dp,
            cardPadding = 12.dp,
            itemGap = 8.dp,
            compactGap = 6.dp,
            microGap = 3.dp
        )
    } else {
        ForgixSpacing()
    }

    CompositionLocalProvider(
        LocalForgixSpacing provides spacing,
        LocalForgixSemanticColors provides semanticColors,
        LocalForgixMotionEnabled provides animationsEnabled,
        LocalForgixDensity provides interfaceDensity
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = forgixTypography(compact),
            shapes = ForgixShapes,
            content = content
        )
    }
}

object ForgixThemeTokens {
    val spacing: ForgixSpacing
        @Composable get() = LocalForgixSpacing.current

    val semantic: ForgixSemanticColors
        @Composable get() = LocalForgixSemanticColors.current

    val motionEnabled: Boolean
        @Composable get() = LocalForgixMotionEnabled.current

    val monoFamily: FontFamily = FontFamily.Monospace
}
