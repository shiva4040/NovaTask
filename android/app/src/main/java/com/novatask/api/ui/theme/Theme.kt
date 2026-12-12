package com.novatask.api.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val NovaBg = Color(0xFF0B1020)
val NovaSurface = Color(0xFF131A2E)
val NovaSurfaceVariant = Color(0xFF1C2540)
val NovaAccent = Color(0xFF6366F1)
val NovaCyan = Color(0xFF22D3EE)
val NovaGreen = Color(0xFF10B981)
val NovaAmber = Color(0xFFF59E0B)
val NovaRed = Color(0xFFEF4444)

private val NovaDarkScheme = darkColorScheme(
    primary = NovaAccent,
    onPrimary = Color.White,
    secondary = NovaCyan,
    onSecondary = Color(0xFF04222A),
    background = NovaBg,
    onBackground = Color(0xFFE6ECFF),
    surface = NovaSurface,
    onSurface = Color(0xFFE6ECFF),
    surfaceVariant = NovaSurfaceVariant,
    onSurfaceVariant = Color(0xFF9FB0D1),
    error = NovaRed
)

@Composable
fun NovaTaskTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NovaDarkScheme,
        content = content
    )
}
