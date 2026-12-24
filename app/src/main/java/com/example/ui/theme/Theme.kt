package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val LightColorScheme = lightColorScheme(
    primary = EmeraldPrimary,
    onPrimary = EmeraldOnPrimary,
    primaryContainer = MintPrimaryContainer,
    onPrimaryContainer = MintOnPrimaryContainer,
    secondary = SageSecondary,
    onSecondary = Color.White,
    secondaryContainer = SageSecondaryContainer,
    onSecondaryContainer = SageOnSecondaryContainer,
    tertiary = DeletePillText,
    onTertiary = Color.White,
    tertiaryContainer = DeletePillBackground,
    onTertiaryContainer = DeletePillText,
    background = SoftMintBackground,
    onBackground = CharcoalText,
    surface = CrispWhiteSurface,
    onSurface = CharcoalText,
    surfaceVariant = SoftMintSurfaceLow,
    onSurfaceVariant = MutedSageText,
    surfaceContainerLowest = CrispWhiteSurface,
    surfaceContainerLow = SoftMintSurfaceLow,
    surfaceContainer = SoftMintBackground,
    surfaceContainerHigh = Color(0xFFE4F0E3),
    surfaceContainerHighest = Color(0xFFD9E8D8),
    outline = MintBorder,
    outlineVariant = Color(0xFFE1EDE0),
    error = DeletePillText,
    onError = Color.White,
    errorContainer = DeletePillBackground,
    onErrorContainer = DeletePillText,
)

private val DarkColorScheme = darkColorScheme(
    primary = DarkPrimaryGreen,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSecondarySage,
    onSecondary = Color(0xFF17351B),
    secondaryContainer = Color(0xFF28422B),
    onSecondaryContainer = Color(0xFFC5ECC8),
    tertiary = DarkTertiaryRose,
    onTertiary = Color(0xFF5F1123),
    tertiaryContainer = Color(0xFF4B1E25),
    onTertiaryContainer = Color(0xFFFFD9DE),
    background = DarkSurface,
    onBackground = DarkTextPrimary,
    surface = DarkSurfaceVariant,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceHigh,
    onSurfaceVariant = DarkTextSecondary,
    surfaceContainerLowest = Color(0xFF0A100B),
    surfaceContainerLow = DarkSurfaceVariant,
    surfaceContainer = DarkSurfaceVariant,
    surfaceContainerHigh = DarkSurfaceHigh,
    surfaceContainerHighest = Color(0xFF2B3A2F),
    outline = DarkBorder,
    outlineVariant = Color(0xFF233126),
    error = DarkTertiaryRose,
    onError = Color(0xFF680014),
    errorContainer = Color(0xFF4B1E25),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun YardExpensesTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    // Use exact brand light/dark palette instead of dynamic colors for fidelity to the Stitch design
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = AppShapes,
            content = content,
        )
    }
}
