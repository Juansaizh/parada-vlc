package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val LightFallbackColorScheme = lightColorScheme(
    primary = TransitRedLight,
    onPrimary = OnTransitRedLight,
    primaryContainer = TransitRedContainerLight,
    onPrimaryContainer = OnTransitRedContainerLight,
    secondary = MediterraneanSlateLight,
    onSecondary = OnMediterraneanSlateLight,
    secondaryContainer = MediterraneanSlateContainerLight,
    onSecondaryContainer = OnMediterraneanSlateContainerLight,
    tertiary = WarmTerracottaLight,
    onTertiary = OnWarmTerracottaLight,
    tertiaryContainer = WarmTerracottaContainerLight,
    onTertiaryContainer = OnWarmTerracottaContainerLight,
    background = AlabasterBackground,
    onBackground = OnAlabasterSurface,
    surface = AlabasterBackground,
    onSurface = OnAlabasterSurface,
    surfaceVariant = SurfaceContainerHighLight,
    onSurfaceVariant = OutlineLight,
    surfaceContainerLowest = SurfaceContainerLowestLight,
    surfaceContainerLow = SurfaceContainerLowLight,
    surfaceContainer = SurfaceContainerLight,
    surfaceContainerHigh = SurfaceContainerHighLight,
    surfaceContainerHighest = SurfaceContainerHighestLight,
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight
)

private val DarkFallbackColorScheme = darkColorScheme(
    primary = MidnightPrimaryDark,
    onPrimary = OnMidnightPrimaryDark,
    primaryContainer = MidnightPrimaryContainerDark,
    onPrimaryContainer = OnMidnightPrimaryContainerDark,
    secondary = MidnightSecondaryDark,
    onSecondary = OnMidnightSecondaryDark,
    secondaryContainer = MidnightSecondaryContainerDark,
    onSecondaryContainer = OnMidnightSecondaryContainerDark,
    tertiary = ExpressiveRoseDark,
    onTertiary = OnExpressiveRoseDark,
    tertiaryContainer = ExpressiveRoseContainerDark,
    onTertiaryContainer = OnExpressiveRoseContainerDark,
    error = ExpressiveErrorDark,
    onError = OnExpressiveErrorDark,
    errorContainer = ExpressiveErrorContainerDark,
    onErrorContainer = OnExpressiveErrorContainerDark,
    background = MidnightBackground,
    onBackground = OnMidnightSurface,
    surface = MidnightBackground,
    onSurface = OnMidnightSurface,
    surfaceVariant = SurfaceContainerHighDark,
    onSurfaceVariant = OutlineDark,
    surfaceContainerLowest = SurfaceContainerLowestDark,
    surfaceContainerLow = SurfaceContainerLowDark,
    surfaceContainer = SurfaceContainerDark,
    surfaceContainerHigh = SurfaceContainerHighDark,
    surfaceContainerHighest = SurfaceContainerHighestDark,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark
)

val ParadaVlcShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

val LocalIsDarkTheme = androidx.compose.runtime.compositionLocalOf { false }

private fun tuneMidnightDynamicDark(base: ColorScheme): ColorScheme {
    // Infuse dynamic Material You dark surfaces with Google Clock's layered deep midnight indigo depth
    return base.copy(
        background = lerp(base.background, MidnightBackground, 0.72f),
        surface = lerp(base.surface, MidnightBackground, 0.72f),
        surfaceContainerLowest = lerp(base.surfaceContainerLowest, SurfaceContainerLowestDark, 0.72f),
        surfaceContainerLow = lerp(base.surfaceContainerLow, SurfaceContainerLowDark, 0.72f),
        surfaceContainer = lerp(base.surfaceContainer, SurfaceContainerDark, 0.74f),
        surfaceContainerHigh = lerp(base.surfaceContainerHigh, SurfaceContainerHighDark, 0.76f),
        surfaceContainerHighest = lerp(base.surfaceContainerHighest, SurfaceContainerHighestDark, 0.76f),
        surfaceVariant = lerp(base.surfaceVariant, SurfaceContainerHighDark, 0.68f),
        outlineVariant = lerp(base.outlineVariant, OutlineVariantDark, 0.65f)
    )
}

@Composable
fun ParadaVlcTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) {
                tuneMidnightDynamicDark(dynamicDarkColorScheme(context))
            } else {
                dynamicLightColorScheme(context)
            }
        }
        darkTheme -> DarkFallbackColorScheme
        else -> LightFallbackColorScheme
    }

    androidx.compose.runtime.CompositionLocalProvider(LocalIsDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = ParadaVlcShapes,
            content = content
        )
    }
}
