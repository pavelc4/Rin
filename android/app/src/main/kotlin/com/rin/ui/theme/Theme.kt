package com.rin.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.unit.dp

private val FallbackDarkScheme = darkColorScheme(
    primary = Color(0xFF81C784),
    onPrimary = Color(0xFF00391C),
    primaryContainer = Color(0xFF2E7D32).copy(alpha = 0.55f),
    onPrimaryContainer = Color(0xFFC8E6C9),
    secondary = Color(0xFF81C784),
    secondaryContainer = Color(0xFF2E7D32).copy(alpha = 0.4f),
    onSecondaryContainer = Color(0xFFC8E6C9),
    background = Color(0xFF111413),
    onBackground = Color(0xFFE1E3DF),
    surface = Color(0xFF111413),
    onSurface = Color(0xFFE1E3DF),
    surfaceVariant = Color(0xFF414943),
    onSurfaceVariant = Color(0xFFC1C9C1),
    surfaceContainerLowest = Color(0xFF0C0F0E),
    surfaceContainerLow = Color(0xFF191C1B),
    surfaceContainer = Color(0xFF1D201F),
    surfaceContainerHigh = Color(0xFF282B29),
    surfaceContainerHighest = Color(0xFF333634),
)

private val FallbackLightScheme = lightColorScheme(
    primary = Color(0xFF2E7D32),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC8E6C9),
    onPrimaryContainer = Color(0xFF00391C),
    secondary = Color(0xFF4C662B),
    secondaryContainer = Color(0xFFCDE9A1),
    onSecondaryContainer = Color(0xFF142100),
    background = Color(0xFFF7FAF3),
    surface = Color(0xFFF7FAF3),
    surfaceVariant = Color(0xFFDEE5D9),
    onSurfaceVariant = Color(0xFF424940),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F4EE),
    surfaceContainer = Color(0xFFEBEEE8),
    surfaceContainerHigh = Color(0xFFE5E9E2),
    surfaceContainerHighest = Color(0xFFDFE3DD),
)

val RinShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

fun rinColorScheme(context: android.content.Context, darkTheme: Boolean): ColorScheme {
    val base = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> FallbackDarkScheme
        else -> FallbackLightScheme
    }
    if (!darkTheme) return base.copy(surfaceContainer = base.surfaceContainerLowest)
    return base.copy(
        surfaceContainerLowest = base.surfaceContainer,
        surfaceContainerLow = base.surfaceContainerHigh,
        surfaceContainer = base.surfaceContainerHighest,
        surfaceContainerHigh = base.surfaceBright,
    )
}

@Composable
fun RinTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    MaterialTheme(
        colorScheme = rinColorScheme(LocalContext.current, darkTheme),
        typography = RinTypography,
        shapes = RinShapes,
        motionScheme = MotionScheme.expressive(),
        content = content
    )
}
