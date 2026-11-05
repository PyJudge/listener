package com.listener.presentation.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private fun ListenerColors.toColorScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = accentInk,
        primaryContainer = accentDim,
        onPrimaryContainer = accent,
        inversePrimary = accentInk,
        secondary = ink,
        onSecondary = ground,
        secondaryContainer = surfaceHigh,
        onSecondaryContainer = ink,
        tertiary = accent,
        onTertiary = accentInk,
        tertiaryContainer = surfaceHigh,
        onTertiaryContainer = ink,
        background = ground,
        onBackground = ink,
        surface = ground,
        onSurface = ink,
        surfaceVariant = surfaceHigh,
        onSurfaceVariant = inkMuted,
        surfaceTint = Color.Transparent,
        surfaceBright = surfaceHighest,
        surfaceDim = ground,
        surfaceContainerLowest = ground,
        surfaceContainerLow = surfaceLow,
        surfaceContainer = surfaceBase,
        surfaceContainerHigh = surfaceBase,
        surfaceContainerHighest = surfaceHigh,
        inverseSurface = ink,
        inverseOnSurface = ground,
        error = record,
        onError = ground,
        errorContainer = record.copy(alpha = 0.16f),
        onErrorContainer = record,
        outline = inkFaint,
        outlineVariant = hairline,
        scrim = Color(0x99000000)
    )
}

private val DarkScheme = SageDarkColors.toColorScheme()
private val LightScheme = PaperSageColors.toColorScheme()

// round 반경 계열: 컨트롤 10, 패널 16, 카드/시트 24
val ListenerShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun ListenerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) SageDarkColors else PaperSageColors
    val colorScheme = if (darkTheme) DarkScheme else LightScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            @Suppress("DEPRECATION")
            window.statusBarColor = colors.ground.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = colors.ground.toArgb()
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(LocalListenerColors provides colors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ListenerTypography,
            shapes = ListenerShapes,
            content = content
        )
    }
}
