
package app.earix.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * ƎΛRIx premium cosmic Liquid Glass Home screen.
 */
@Composable
fun HomeScreen(
    greeting: String,
    contentPadding: PaddingValues,
    onSearch: () -> Unit,
    onNotifications: () -> Unit,
    onAddPlaylist: () -> Unit,
    onAddArtist: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenArtists: () -> Unit,
) {
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = topInset + 10.dp)
            .padding(contentPadding)
            .padding(
                bottom = WindowInsets.navigationBars
                    .asPaddingValues()
                    .calculateBottomPadding()
            )
            .padding(horizontal = 22.dp),
        verticalArrangement = Arrangement.spacedBy(25.dp),
    ) {
        BrandHeader(
            onSearch = onSearch,
            onNotifications = onNotifications,
        )

        GreetingCard(greeting = greeting)

        SectionHeader(
            title = "Your Playlists",
            subtitle = "Your personal soundtrack",
            onOpen = onOpenPlaylists,
        )

        AddTile(
            label = "Add Playlist",
            description = "Create your own collection",
            icon = Icons.Rounded.PlaylistPlay,
            onClick = onAddPlaylist,
        )

        SectionHeader(
            title = "Your Favorite Artists",
            subtitle = "Artists you love listening to",
            onOpen = onOpenArtists,
        )

        AddTile(
            label = "Add Artist",
            description = "Discover your favourites",
            icon = Icons.Rounded.PersonAdd,
            onClick = onAddArtist,
        )

        Spacer(Modifier.height(8.dp))
    }
}

// -----------------------------------------------------------------------------
// HOME-ONLY LIQUID GLASS MATERIAL
// -----------------------------------------------------------------------------

@Composable
private fun HomeGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    glow: Dp = 12.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .shadow(
                elevation = glow,
                shape = shape,
                clip = false,
                ambientColor = Color(0x557C5CE0),
                spotColor = Color(0x447C5CE0),
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0x40FFFFFF),
                        Color(0x20C4B5FD),
                        Color(0x180D0618),
                        Color(0x30FFFFFF),
                    ),
                ),
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xBFFFFFFF),
                        Color(0x55C4B5FD),
                        Color(0x22FFFFFF),
                        Color(0x77A78BFA),
                    ),
                ),
                shape = shape,
            )
            .drawWithContent {
                drawContent()

                // Upper glass reflection.
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color(0x28FFFFFF),
                            Color(0x0AFFFFFF),
                            Color.Transparent,
                        ),
                        endY = size.height * 0.65f,
                    ),
                )

                // Soft inner light reflection.
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0x20FFFFFF),
                            Color.Transparent,
                        ),
                        center = Offset(
                            size.width * 0.18f,
                            size.height * 0.08f,
                        ),
                        radius = size.maxDimension * 0.9f,
                    ),
                )
            },
        content = content,
    )
}

// -----------------------------------------------------------------------------
// LIQUID GLASS CIRCULAR BUTTON
// -----------------------------------------------------------------------------

@Composable
private fun HomeGlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    diameter: Dp = 42.dp,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }

    HomeGlassSurface(
        modifier = modifier.size(diameter),
        shape = CircleShape,
        glow = 9.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .then(pressScaleModifier(interaction))
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick,
                ),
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

// -----------------------------------------------------------------------------
// BRAND HEADER
// -----------------------------------------------------------------------------

@Composable
private fun BrandHeader(
    onSearch: () -> Unit,
    onNotifications: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
        ) {
            EarixWordmark()

            Spacer(Modifier.height(4.dp))

            Text(
                text = "Welcome to your frequency.",
                color = EarixMuted,
                fontSize = 12.sp,
                letterSpacing = 0.3.sp,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HomeGlassCircleButton(
                icon = Icons.Rounded.Search,
                contentDescription = "Search music",
                onClick = onSearch,
            )

            HomeGlassCircleButton(
                icon = Icons.Rounded.Notifications,
                contentDescription = "Notifications",
                onClick = onNotifications,
            )
        }
    }
}

@Composable
fun EarixWordmark(
    modifier: Modifier = Modifier,
    fontSize: Int = 27,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            text = "E",
            color = EarixText,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.Light,
            letterSpacing = 1.2.sp,
            modifier = Modifier
                .alignByBaseline()
                .graphicsLayer(scaleX = -1f),
        )

        Text(
            text = "ΛRI",
            color = EarixText,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.Light,
            letterSpacing = 1.2.sp,
            modifier = Modifier.alignByBaseline(),
        )

        Text(
            text = "x",
            color = EarixText,
            fontSize = (fontSize * 0.72f).sp,
            fontWeight = FontWeight.Light,
            modifier = Modifier
                .alignByBaseline()
                .padding(start = 1.dp),
        )
    }
}

// -----------------------------------------------------------------------------
// GREETING HERO
// -----------------------------------------------------------------------------

@Composable
private fun GreetingCard(greeting: String) {
    HomeGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(30.dp),
        glow = 12.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 180.dp),
        ) {
            Canvas(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(155.dp),
            ) {
                drawOrbitDecoration()
            }

            Column(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(
                        start = 22.dp,
                        end = 94.dp,
                        top = 24.dp,
                        bottom = 24.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(15.dp),
            ) {
                HomeGlassSurface(
                    modifier = Modifier.size(40.dp),
                    shape = CircleShape,
                    glow = 5.dp,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = EarixAccentBright,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }

                AnimatedContent(
                    targetState = greeting,
                    transitionSpec = {
                        fadeIn(EarixMotion.tweenSlow()) togetherWith
                            fadeOut(EarixMotion.tweenFast())
                    },
                    label = "earix_greeting",
                ) { text ->
                    Text(
                        text = text,
                        color = EarixText,
                        fontSize = 23.sp,
                        lineHeight = 30.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.2.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Text(
                    text = "LET THE MUSIC FIND YOU",
                    color = EarixAccentBright.copy(alpha = 0.78f),
                    fontSize = 9.sp,
                    letterSpacing = 1.8.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

private fun DrawScope.drawOrbitDecoration() {
    val center = Offset(
        size.width * 0.60f,
        size.height * 0.50f,
    )

    val radius = size.minDimension * 0.30f

    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(0x66C4B5FD),
                Color(0x1FA78BFA),
                Color(0x00A78BFA),
            ),
            center = center,
            radius = radius * 1.9f,
        ),
        radius = radius,
        center = center,
    )

    rotate(
        degrees = -18f,
        pivot = center,
    ) {
        drawOval(
            color = Color(0x59C4B5FD),
            topLeft = Offset(
                center.x - radius * 1.72f,
                center.y - radius * 0.42f,
            ),
            size = Size(
                radius * 3.44f,
                radius * 0.84f,
            ),
            style = Stroke(width = 1.2.dp.toPx()),
        )

        drawOval(
            color = Color(0x33FFFFFF),
            topLeft = Offset(
                center.x - radius * 1.30f,
                center.y - radius * 0.30f,
            ),
            size = Size(
                radius * 2.60f,
                radius * 0.60f,
            ),
            style = Stroke(width = 0.9.dp.toPx()),
        )
    }

    drawCircle(
        color = Color(0xCCE9D5FF),
        radius = 1.8.dp.toPx(),
        center = Offset(
            center.x + radius * 1.35f,
            center.y - radius * 1.30f,
        ),
    )

    drawCircle(
        color = Color(0x66C4B5FD),
        radius = 2.6.dp.toPx(),
        center = Offset(
            center.x - radius * 1.95f,
            center.y + radius * 0.95f,
        ),
    )
}

// -----------------------------------------------------------------------------
// SECTION HEADERS
// -----------------------------------------------------------------------------

@Composable
private fun SectionHeader(
    title: String,
    subtitle: String,
    onOpen: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(34.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            EarixAccentBright,
                            EarixAccentDeep,
                        ),
                    ),
                ),
        )

        Spacer(Modifier.width(11.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = title,
                color = EarixText,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.2.sp,
            )

            Text(
                text = subtitle,
                color = EarixMuted.copy(alpha = 0.82f),
                fontSize = 11.sp,
            )
        }

        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = "Open $title",
            tint = EarixAccentBright.copy(alpha = 0.8f),
            modifier = Modifier.size(21.dp),
        )
    }
}

// -----------------------------------------------------------------------------
// LIQUID GLASS ADD TILES
// -----------------------------------------------------------------------------

@Composable
private fun AddTile(
    label: String,
    description: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    val interaction = remember {
        MutableInteractionSource()
    }

    HomeGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .height(88.dp),
        shape = RoundedCornerShape(23.dp),
        glow = 8.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(23.dp))
                .then(pressScaleModifier(interaction))
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick,
                )
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HomeGlassSurface(
                modifier = Modifier.size(49.dp),
                shape = RoundedCornerShape(16.dp),
                glow = 5.dp,
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = EarixAccentBright,
                        modifier = Modifier.size(25.dp),
                    )
                }
            }

            Spacer(Modifier.width(15.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = label,
                    color = EarixText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )

                Text(
                    text = description,
                    color = EarixMuted,
                    fontSize = 11.sp,
                )
            }

            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = EarixAccentBright.copy(alpha = 0.75f),
                modifier = Modifier.size(21.dp),
            )
        }
    }
}
