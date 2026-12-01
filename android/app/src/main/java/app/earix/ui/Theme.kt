package app.earix.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val EarixBackground = Color(0xFF0D0618)
val EarixSurface = Color(0xFF1A0B2E)
val EarixAccent = Color(0xFFA855F7)
val EarixText = Color(0xFFF3ECFF)
val EarixMuted = Color(0xFFB4A6CC)

private val scheme =
    darkColorScheme(
        primary = EarixAccent,
        onPrimary = Color(0xFF1A0B2E),
        secondary = EarixAccent,
        background = EarixBackground,
        onBackground = EarixText,
        surface = EarixSurface,
        onSurface = EarixText,
        surfaceVariant = EarixSurface,
        onSurfaceVariant = EarixMuted,
        error = Color(0xFFFF6E6E),
    )

@Composable
fun EarixTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
