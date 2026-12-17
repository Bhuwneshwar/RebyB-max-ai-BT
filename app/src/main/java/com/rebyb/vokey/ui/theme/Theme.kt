package com.rebyb.vokey.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val VokeyBackground = Color(0xFF070B12)
val VokeySurface = Color(0xFF101724)
val VokeySurfaceElevated = Color(0xFF172133)
val VokeyBorder = Color(0xFF253249)

val VokeyPrimary = Color(0xFF38BDF8)
val VokeySecondary = Color(0xFFA78BFA)
val VokeySuccess = Color(0xFF34D399)
val VokeyWarning = Color(0xFFFBBF24)
val VokeyDanger = Color(0xFFF87171)

val VokeyTextPrimary = Color(0xFFF1F5F9)
val VokeyTextSecondary = Color(0xFF94A3B8)

private val VokeyDarkColorScheme = darkColorScheme(
    primary = VokeyPrimary,
    onPrimary = Color(0xFF04131D),
    secondary = VokeySecondary,
    onSecondary = Color(0xFF120926),
    background = VokeyBackground,
    onBackground = VokeyTextPrimary,
    surface = VokeySurface,
    onSurface = VokeyTextPrimary,
    surfaceVariant = VokeySurfaceElevated,
    onSurfaceVariant = VokeyTextSecondary,
    outline = VokeyBorder,
    error = VokeyDanger,
    onError = Color(0xFF2A0808)
)

/**
 * Dark Material 3 theme for RebyB Vokey.
 */
@Composable
fun RebyBVokeyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VokeyDarkColorScheme,
        content = content
    )
}
