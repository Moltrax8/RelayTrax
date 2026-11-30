package com.moltrax.relaytrax.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moltrax.relaytrax.domain.ThemeMode

/** Whether the dark scheme applies for [mode]; SYSTEM follows the device. */
@Composable
fun isDarkFor(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

private val RelayShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

/** System font (so it scales with the user's font setting) with heavier headings and a little tracking. */
private val RelayTypography = Typography().let { base ->
    fun TextStyle.heavy(weight: FontWeight, tracking: Float = 0f) =
        copy(fontWeight = weight, letterSpacing = tracking.sp)
    base.copy(
        headlineMedium = base.headlineMedium.heavy(FontWeight.Bold, -0.4f),
        headlineSmall = base.headlineSmall.heavy(FontWeight.SemiBold, -0.2f),
        titleLarge = base.titleLarge.heavy(FontWeight.SemiBold),
        titleMedium = base.titleMedium.heavy(FontWeight.SemiBold, 0.1f),
        labelLarge = base.labelLarge.heavy(FontWeight.SemiBold, 0.2f),
    )
}

@Composable
fun RelayTraxTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (isDarkFor(mode)) RelayDarkColors else RelayLightColors,
        typography = RelayTypography,
        shapes = RelayShapes,
        content = content,
    )
}
