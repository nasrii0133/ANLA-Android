package com.nasrii0133.anla.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.nasrii0133.anla.settings.AppThemeMode

internal val AnlaDarkColorScheme: ColorScheme = darkColorScheme(
    primary = AnlaTealDark,
    onPrimary = AnlaOnTealDark,
    primaryContainer = AnlaMintContainerDark,
    onPrimaryContainer = AnlaOnMintContainerDark,
    secondary = AnlaNavyButtonDark,
    onSecondary = AnlaOnNavyButtonDark,
    secondaryContainer = AnlaLavenderContainerDark,
    onSecondaryContainer = AnlaOnLavenderContainerDark,
    tertiary = AnlaTealAccentDark,
    onTertiary = AnlaOnTealDark,
    background = AnlaBackgroundDark,
    onBackground = AnlaTextPrimaryDark,
    surface = AnlaSurfaceDark,
    onSurface = AnlaTextBodyDark,
    surfaceVariant = AnlaSurfaceVariantDark,
    onSurfaceVariant = AnlaTextSecondaryDark,
    outline = AnlaOutlineDark,
    outlineVariant = AnlaOutlineVariantDark,
    error = AnlaErrorDark,
    onError = AnlaOnErrorDark,
    errorContainer = AnlaErrorContainerDark,
    onErrorContainer = AnlaOnErrorContainerDark
)

internal val AnlaLightColorScheme: ColorScheme = lightColorScheme(
    primary = AnlaTealLight,
    onPrimary = AnlaOnTealLight,
    primaryContainer = AnlaMintContainerLight,
    onPrimaryContainer = AnlaOnMintContainerLight,
    secondary = AnlaNavyLight,
    onSecondary = AnlaOnNavyLight,
    secondaryContainer = AnlaLavenderContainerLight,
    onSecondaryContainer = AnlaOnLavenderContainerLight,
    tertiary = AnlaTealLight,
    onTertiary = AnlaOnTealLight,
    background = AnlaBackgroundLight,
    onBackground = AnlaTextPrimaryLight,
    surface = AnlaSurfaceLight,
    onSurface = AnlaTextBodyLight,
    surfaceVariant = AnlaSurfaceVariantLight,
    onSurfaceVariant = AnlaTextSecondaryLight,
    outline = AnlaOutlineLight,
    outlineVariant = AnlaOutlineVariantLight,
    error = AnlaErrorLight,
    onError = AnlaOnErrorLight,
    errorContainer = AnlaErrorContainerLight,
    onErrorContainer = AnlaOnErrorContainerLight
)

val LocalAnlaExtendedColors = staticCompositionLocalOf { AnlaLightExtendedColors }

object AnlaThemeTokens {
    val colors: AnlaExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalAnlaExtendedColors.current
}

/**
 * Uygulama içi tema tercihini (SYSTEM / LIGHT / DARK) cihazın sistem koyu tema
 * durumundan bağımsız ve deterministik biçimde çözer.
 */
internal fun resolveDarkTheme(
    themeMode: AppThemeMode,
    systemInDarkTheme: Boolean
): Boolean = when (themeMode) {
    AppThemeMode.SYSTEM -> systemInDarkTheme
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK -> true
}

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

        darkTheme -> AnlaDarkColorScheme
        else -> AnlaLightColorScheme
    }
    val extendedColors = if (darkTheme) AnlaDarkExtendedColors else AnlaLightExtendedColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalAnlaExtendedColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = AnlaShapes,
            content = content
        )
    }
}
