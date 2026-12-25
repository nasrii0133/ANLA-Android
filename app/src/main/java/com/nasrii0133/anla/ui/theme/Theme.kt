package com.nasrii0133.anla.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = AnlaTealDark,
    onPrimary = AnlaOnTealDark,
    primaryContainer = AnlaMintContainerDark,
    onPrimaryContainer = AnlaOnMintContainerDark,
    secondary = AnlaNavyButtonDark,
    onSecondary = AnlaOnNavyButtonDark,
    secondaryContainer = AnlaLavenderContainerDark,
    onSecondaryContainer = AnlaOnLavenderContainerDark,
    tertiary = AnlaTealAccentDark,
    background = AnlaBackgroundDark,
    onBackground = AnlaTextPrimaryDark,
    surface = AnlaSurfaceDark,
    onSurface = AnlaTextBodyDark,
    onSurfaceVariant = AnlaTextSecondaryDark,
    outline = AnlaOutlineDark,
    error = AnlaErrorDark,
    errorContainer = AnlaErrorContainerDark,
    onErrorContainer = AnlaOnErrorContainerDark
)

private val LightColorScheme = lightColorScheme(
    primary = AnlaTealLight,
    onPrimary = AnlaOnTealLight,
    primaryContainer = AnlaMintContainerLight,
    onPrimaryContainer = AnlaOnMintContainerLight,
    secondary = AnlaNavyLight,
    onSecondary = AnlaOnNavyLight,
    secondaryContainer = AnlaLavenderContainerLight,
    onSecondaryContainer = AnlaOnLavenderContainerLight,
    tertiary = AnlaTealLight,
    background = AnlaBackgroundLight,
    onBackground = AnlaTextPrimaryLight,
    surface = AnlaSurfaceLight,
    onSurface = AnlaTextBodyLight,
    onSurfaceVariant = AnlaTextSecondaryLight,
    outline = AnlaOutlineLight,
    error = AnlaErrorLight,
    errorContainer = AnlaErrorContainerLight,
    onErrorContainer = AnlaOnErrorContainerLight
)

@Composable
fun ANLATheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
