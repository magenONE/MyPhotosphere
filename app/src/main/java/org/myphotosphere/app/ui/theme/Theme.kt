package org.myphotosphere.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Un solo aspetto, sempre scuro: i colori non dipendono dallo sfondo del telefono.
private val AppColorScheme = darkColorScheme(
    primary = AppAqua,
    onPrimary = AppOnAqua,
    primaryContainer = AppPanelHigh,
    onPrimaryContainer = Color.White,
    secondary = AppAqua,
    onSecondary = AppOnAqua,
    secondaryContainer = AppPanelHigh,
    onSecondaryContainer = Color.White,
    tertiary = AppGold,
    onTertiary = AppNight,
    background = AppNight,
    onBackground = Color.White,
    surface = AppNight,
    onSurface = Color.White,
    surfaceVariant = AppPanel,
    onSurfaceVariant = AppTextSoft,
    surfaceContainer = AppPanel,
    surfaceContainerHigh = AppPanel,
    surfaceContainerHighest = AppPanelHigh,
    outline = Color(0xFF93A5C2),
    error = AppRed,
    onError = AppNight
)

@Composable
fun MyPhotosphereTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AppColorScheme,
        typography = Typography,
        content = content
    )
}
