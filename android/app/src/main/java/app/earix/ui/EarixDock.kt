package app.earix.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/** Dock icon per destination. Five destinations, no more, no fewer. */
fun EarixDestination.icon(): ImageVector =
    when (this) {
        EarixDestination.HOME -> Icons.Rounded.Home
        EarixDestination.LIBRARY -> Icons.Rounded.LibraryMusic
        EarixDestination.SEARCH -> Icons.Rounded.Search
        EarixDestination.TOGETHER -> Icons.Rounded.Group
        EarixDestination.SETTINGS -> Icons.Rounded.Settings
    }

/**
 * One continuous floating capsule, not five separate buttons. The active item
 * is a sliding lavender-glass pill; the other icons stay soft lavender.
 *
 * The indicator is a single animated offset rather than per-item fades, so
 * changing tabs costs one spring animation and no extra layers.
 */
@Composable
fun EarixDock(
    selected: EarixDestination,
    onSelect: (EarixDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val destinations = EarixDestination.dock
    GlassSurface(
        modifier = modifier.fillMaxWidth().height(66.dp),
        shape = RoundedCornerShape(33.dp),
        glow = 10.dp,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 8.dp)) {
            val itemWidth = maxWidth / destinations.size
            val slideState =
                animateFloatAsState(
                    targetValue = selected.ordinal.toFloat(),
                    animationSpec = EarixMotion.spatialSpring(),
                    label = "dockIndicator",
                )
            Box(
                Modifier
                    .offset { IntOffset((itemWidth * slideState.value).roundToPx(), 0) }
                    .width(itemWidth)
                    .fillMaxHeight()
                    .padding(horizontal = 4.dp)
                    .clip(RoundedCornerShape(25.dp))
                    .background(ActiveGlassFill)
                    .border(0.5.dp, Color(0x30C4B5FD), RoundedCornerShape(25.dp)),
            )
            Row(Modifier.fillMaxSize()) {
                destinations.forEach { destination ->
                    val active = destination == selected
                    val interaction = remember { MutableInteractionSource() }
                    val tint by
                        animateColorAsState(
                            targetValue =
                                if (active) {
                                    EarixText
                                } else {
                                    EarixAccentBright.copy(alpha = 0.65f)
                                },
                            animationSpec = EarixMotion.effectsSpring(),
                            label = "dockTint",
                        )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(25.dp))
                            .then(pressScaleModifier(interaction))
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                            ) { onSelect(destination) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = destination.icon(),
                            contentDescription = destination.title,
                            tint = tint,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                }
            }
        }
    }
}
