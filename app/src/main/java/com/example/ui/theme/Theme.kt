package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val PremiumLightColorScheme = lightColorScheme(
    primary = BlueAccent,
    onPrimary = Color.White,
    primaryContainer = BlueAccentSoft,
    onPrimaryContainer = BlueOnContainer,
    secondary = VioletAccent,
    onSecondary = Color.White,
    secondaryContainer = VioletAccentSoft,
    onSecondaryContainer = VioletOnContainer,
    tertiary = CyanAccent,
    onTertiary = Color.White,
    tertiaryContainer = CyanAccentSoft,
    onTertiaryContainer = CyanOnContainer,
    background = IvoryBg,
    onBackground = InkPrimary,
    surface = IvorySurface,
    onSurface = InkPrimary,
    surfaceVariant = IvorySurfaceSoft,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = IvorySurface,
    surfaceContainerLow = Color(0xFFFCFBFA),
    surfaceContainer = IvorySurface,
    surfaceContainerHigh = IvorySurfaceSoft,
    surfaceContainerHighest = Color(0xFFEEEAE3),
    outline = IvoryBorder,
    outlineVariant = IvoryBorderSubtle,
    error = CoralAccent,
    onError = Color.White,
    errorContainer = CoralAccentSoft,
    onErrorContainer = CoralOnContainer,
)

val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun SmartwatchAiTheme(
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = false,
    @Suppress("UNUSED_PARAMETER") useSystemTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = true
            insetsController.isAppearanceLightNavigationBars = true
        }
    }

    MaterialTheme(
        colorScheme = PremiumLightColorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
