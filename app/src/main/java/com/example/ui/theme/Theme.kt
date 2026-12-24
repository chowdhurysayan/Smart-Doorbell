package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = TealBright,
    onPrimary = SlateInk,
    primaryContainer = TealContainerDark,
    onPrimaryContainer = TealOnContainerDark,
    secondary = TealGlow,
    onSecondary = SlateInk,
    secondaryContainer = SoftTealContainerDark,
    onSecondaryContainer = SoftTealOnContainerDark,
    tertiary = CyanAccentDark,
    onTertiary = SlateInk,
    tertiaryContainer = CyanContainerDark,
    onTertiaryContainer = CyanOnContainerDark,
    background = SlateInk,
    onBackground = TextPrimaryDark,
    surface = SlateSurfaceDark,
    onSurface = TextPrimaryDark,
    surfaceVariant = SlateCardDark,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = SlateInk,
    surfaceContainerLow = SlateSurfaceDark,
    surfaceContainer = SlateCardDark,
    surfaceContainerHigh = SlateCardHighDark,
    surfaceContainerHighest = SlateBorderDark,
    outline = SlateBorderDark,
    outlineVariant = SlateCardHighDark,
    error = CoralBright,
    onError = Color.White,
    errorContainer = CoralContainerDark,
    onErrorContainer = CoralOnContainerDark
)

private val LightColorScheme = lightColorScheme(
    primary = TealSignal,
    onPrimary = Color.White,
    primaryContainer = TealContainerLight,
    onPrimaryContainer = TealOnContainerLight,
    secondary = TealDeep,
    onSecondary = Color.White,
    secondaryContainer = SoftTealContainerLight,
    onSecondaryContainer = SoftTealOnContainerLight,
    tertiary = CyanAccentLight,
    onTertiary = Color.White,
    tertiaryContainer = CyanContainerLight,
    onTertiaryContainer = CyanOnContainerLight,
    background = IvoryCanvas,
    onBackground = TextPrimaryLight,
    surface = PureSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = MistContainer,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = PureSurface,
    surfaceContainerLow = MistSurfaceLow,
    surfaceContainer = MistContainer,
    surfaceContainerHigh = MistContainerHigh,
    surfaceContainerHighest = SlateOutline,
    outline = SlateOutline,
    outlineVariant = MistContainer,
    error = CoralDecline,
    onError = Color.White,
    errorContainer = CoralContainerLight,
    onErrorContainer = CoralOnContainerLight
)

val DoorbellShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun QRDoorbellTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = DoorbellShapes,
        content = content
    )
}
