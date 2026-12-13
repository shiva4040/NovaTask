package com.novatask.api.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val NovaBg = Color(0xFF0A0A0E)
val NovaSurface = Color(0xFF121218)
val NovaSurfaceVariant = Color(0xFF1A1A23)
val NovaBorder = Color(0xFF262633)
val NovaAccent = Color(0xFF3B82F6)
val NovaCyan = Color(0xFF38BDF8)
val NovaGreen = Color(0xFF22C55E)
val NovaAmber = Color(0xFFF59E0B)
val NovaRed = Color(0xFFEF4444)

private val NovaDarkScheme = darkColorScheme(
    primary = NovaAccent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1D2842),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = NovaCyan,
    onSecondary = Color(0xFF061621),
    secondaryContainer = Color(0xFF172436),
    onSecondaryContainer = Color(0xFFE0F2FE),
    background = NovaBg,
    onBackground = Color(0xFFF4F4F5),
    surface = NovaSurface,
    onSurface = Color(0xFFF4F4F5),
    surfaceVariant = NovaSurfaceVariant,
    onSurfaceVariant = Color(0xFFA1A1AA),
    outline = NovaBorder,
    error = NovaRed
)

@Composable
fun NovaTaskTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NovaDarkScheme,
        content = content
    )
}
