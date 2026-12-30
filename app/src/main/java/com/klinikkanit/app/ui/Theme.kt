package com.klinikkanit.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import com.klinikkanit.app.domain.Agreement

private val Light = lightColorScheme(
    primary = Color(0xFF0B5C6B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCBE9EF),
    onPrimaryContainer = Color(0xFF00323B),
    secondary = Color(0xFF4A6268),
    secondaryContainer = Color(0xFFD5E5E9),
    onSecondaryContainer = Color(0xFF0B1F24),
    background = Color(0xFFF7FAFB),
    surface = Color(0xFFF7FAFB),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEDF3F4),
    surfaceContainerHigh = Color(0xFFE6EEF0),
    surfaceContainerHighest = Color(0xFFDFE8EA),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF86D2E1),
    onPrimary = Color(0xFF00363F),
    primaryContainer = Color(0xFF114B57),
    onPrimaryContainer = Color(0xFFCBE9EF),
    secondary = Color(0xFFB2CACF),
    secondaryContainer = Color(0xFF2B4045),
    onSecondaryContainer = Color(0xFFD5E5E9),
    background = Color(0xFF0E1416),
    surface = Color(0xFF0E1416),
    surfaceContainerLow = Color(0xFF161D1F),
    surfaceContainer = Color(0xFF1B2326),
    surfaceContainerHigh = Color(0xFF232C2F),
    surfaceContainerHighest = Color(0xFF2D373A),
)

@Composable
fun AppTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

/** Mutabakat durumu renkleri; durum her zaman metinle de yazılır, renk tek başına anlam taşımaz. */
@Composable
@ReadOnlyComposable
fun Agreement.color(): Color {
    val dark = MaterialTheme.colorScheme.background.red < 0.5f
    return when (this) {
        Agreement.CONSENSUS -> if (dark) Color(0xFF7FD99A) else Color(0xFF1B6E37)
        Agreement.CONFLICT -> if (dark) Color(0xFFFFB4AB) else Color(0xFFB3261E)
        Agreement.PARTIAL, Agreement.MAJORITY -> if (dark) Color(0xFFF2C46D) else Color(0xFF7A5200)
        Agreement.SINGLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}
