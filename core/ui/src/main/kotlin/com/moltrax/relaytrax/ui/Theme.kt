package com.moltrax.relaytrax.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import com.moltrax.relaytrax.domain.ThemeMode

/** Whether the dark scheme applies for [mode]; SYSTEM follows the device. */
@Composable
fun isDarkFor(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/** Material 3 theme with the system default typography, which scales with the font setting. */
@Composable
fun RelayTraxTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (isDarkFor(mode)) darkColorScheme() else lightColorScheme(),
        content = content,
    )
}
