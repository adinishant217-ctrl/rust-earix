package app.earix.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// ---------------------------------------------------------------------------
// Home design tokens.
//
// The base is a deep near-black canvas, the accent is a soft lavender, and the
// glass surfaces are built from translucent white gradients over whatever sits
// behind them. Purple is a light source here, never a full-screen tint.
// ---------------------------------------------------------------------------

/** Base background: deep cosmic black. */
val EarixBase = Color(0xFF090A0F)

/** Kept as the window/backdrop colour behind the artwork. */
val EarixBackground = EarixBase

/** Opaque surface for sheets such as Now Playing. */
val EarixSurface = Color(0xFF14121F)

/** Primary accent: soft lavender. */
val EarixAccent = Color(0xFFA78BFA)

/** Lighter accent for highlights and active icons. */
val EarixAccentBright = Color(0xFFC4B5FD)

/** Deeper accent used at the bottom of glass gradients. */
val EarixAccentDeep = Color(0xFF7C5CE0)

/** Soft white for primary text. */
val EarixText = Color(0xFFF5F2FB)

/** Muted cool grey for secondary text: readable but clearly secondary. */
val EarixMuted = Color(0xFFB6B0C9)

val EarixDanger = Color(0xFFFF8A8A)

/** Vertical translucent fill shared by every glass surface: dark tinted glass. */
val GlassFill =
    Brush.verticalGradient(
        listOf(
            Color(0x2A1B1630),
            Color(0x1E120F1E),
            Color(0x160A090F),
            Color(0x24000000),
        ),
    )

/** Hairline border: soft lavender tint, low contrast, thin. */
val GlassBorder =
    Brush.verticalGradient(
        listOf(
            Color(0x33C4B5FD),
            Color(0x0EFFFFFF),
            Color(0x1EC4B5FD),
            Color(0x08FFFFFF),
        ),
    )

/** The brighter lavender glass used by the active dock item. */
val ActiveGlassFill =
    Brush.verticalGradient(
        listOf(
            Color(0x3AA78BFA),
            Color(0x1C7C5CE0),
        ),
    )

private val scheme =
    darkColorScheme(
        primary = EarixAccent,
        onPrimary = EarixBase,
        secondary = EarixAccentBright,
        background = EarixBase,
        onBackground = EarixText,
        surface = EarixSurface,
        onSurface = EarixText,
        surfaceVariant = EarixSurface,
        onSurfaceVariant = EarixMuted,
        error = EarixDanger,
    )

@Composable
fun EarixTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
