package app.earix.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The single glass material used by every surface on the Home screen: a
 * translucent fill over the wallpaper, a hairline lavender border, a soft outer
 * glow and a specular sheen across the top half.
 *
 * Deliberately cheap: one gradient fill, one gradient border and one sheen
 * rect. No backdrop blur and no animated shader, so it stays smooth on
 * lower-end devices.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    glow: Dp = 18.dp,
    sheen: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier =
            modifier
                .shadow(
                    elevation = glow,
                    shape = shape,
                    clip = false,
                    ambientColor = EarixAccent.copy(alpha = 0.12f),
                    spotColor = EarixAccent.copy(alpha = 0.08f),
                )
                .clip(shape)
                .background(GlassFill)
                .border(0.5.dp, GlassBorder, shape)
                .then(if (sheen) Modifier.sheen() else Modifier),
        content = content,
    )
}

/** Specular highlight: a bright-to-transparent wash on the upper surface. */
private fun Modifier.sheen(): Modifier =
    drawWithContent {
        drawContent()
        drawRect(
            brush =
                Brush.verticalGradient(
                    colors = listOf(Color(0x0CFFFFFF), Color(0x00FFFFFF)),
                    endY = size.height * 0.55f,
                ),
        )
    }

/** Small circular glass button, used for the header notification action. */
@Composable
fun GlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    diameter: Dp = 42.dp,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    GlassSurface(modifier = modifier.size(diameter), shape = CircleShape, glow = 10.dp) {
        Box(
            Modifier
                .size(diameter)
                .clip(CircleShape)
                .then(pressScaleModifier(interaction))
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = EarixAccentBright,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
