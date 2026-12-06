package app.earix.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The Liquid Glass Home screen.
 *
 * Layout follows the supplied reference: branding and the notification button in
 * the header, one greeting card, then the Your Playlists and Your Favorite
 * Artists sections, all over the supplied cosmic wallpaper. Search deliberately
 * lives on its own screen, not here.
 */
@Composable
fun HomeScreen(
    greeting: String,
    contentPadding: PaddingValues,
    onNotifications: () -> Unit,
    onAddPlaylist: () -> Unit,
    onAddArtist: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenArtists: () -> Unit,
) {
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = topInset + 10.dp)
            .padding(contentPadding)
            .padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
            .padding(horizontal = 22.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
    ) {
        BrandHeader(onNotifications = onNotifications)
        GreetingCard(greeting = greeting)
        SectionHeader(title = "Your Playlists", onOpen = onOpenPlaylists)
        AddTile(label = "Add Playlist", icon = Icons.Rounded.PlaylistPlay, onClick = onAddPlaylist)
        SectionHeader(title = "Your Favorite Artists", onOpen = onOpenArtists)
        AddTile(label = "Add Artist", icon = Icons.Rounded.PersonAdd, onClick = onAddArtist)
        Spacer(Modifier.height(8.dp))
    }
}

// ---------------------------------------------------------------------------
// A. Branding
// ---------------------------------------------------------------------------

@Composable
private fun BrandHeader(onNotifications: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            EarixWordmark()
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Welcome to your frequency.",
                color = EarixMuted,
                fontSize = 12.sp,
                letterSpacing = 0.3.sp,
            )
        }
        GlassCircleButton(
            icon = Icons.Rounded.Notifications,
            contentDescription = "Notifications",
            onClick = onNotifications,
        )
    }
}

/**
 * The wordmark as a reusable treatment: reversed E, lambda, RI, and the small
 * lowercase-style x. Shaped from type rather than redrawn, so the custom
 * lettering stays consistent everywhere it appears.
 */
@Composable
fun EarixWordmark(modifier: Modifier = Modifier, fontSize: Int = 27) {
    Row(modifier = modifier, verticalAlignment = Alignment.Bottom) {
        Text(
            text = "E",
            color = EarixText,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.Light,
            letterSpacing = 1.2.sp,
            modifier = Modifier.alignByBaseline().graphicsLayer(scaleX = -1f),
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
            modifier = Modifier.alignByBaseline().padding(start = 1.dp),
        )
    }
}

// ---------------------------------------------------------------------------
// B. Greeting hero card
// ---------------------------------------------------------------------------

@Composable
private fun GreetingCard(greeting: String) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(30.dp),
        glow = 10.dp,
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 172.dp)) {
            Canvas(
                Modifier
                    .align(Alignment.CenterEnd)
                    .size(150.dp),
            ) {
                drawOrbitDecoration()
            }
            Column(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 22.dp, end = 94.dp, top = 22.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                GlassSurface(Modifier.size(38.dp), shape = CircleShape, glow = 3.dp) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = EarixAccentBright,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
                AnimatedContent(
                    targetState = greeting,
                    transitionSpec = { fadeIn(EarixMotion.tweenSlow()) togetherWith fadeOut(EarixMotion.tweenFast()) },
                    label = "greeting",
                ) { text ->
                    Text(
                        text = text,
                        color = EarixText,
                        fontSize = 23.sp,
                        lineHeight = 29.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.2.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Subtle moon and orbit rings on the right side of the greeting card. */
private fun DrawScope.drawOrbitDecoration() {
    val center = Offset(size.width * 0.60f, size.height * 0.50f)
    val radius = size.minDimension * 0.30f

    drawCircle(
        brush =
            Brush.radialGradient(
                colors = listOf(Color(0x66C4B5FD), Color(0x1FA78BFA), Color(0x00A78BFA)),
                center = center,
                radius = radius * 1.9f,
            ),
        radius = radius,
        center = center,
    )

    rotate(degrees = -18f, pivot = center) {
        drawOval(
            color = Color(0x59C4B5FD),
            topLeft = Offset(center.x - radius * 1.72f, center.y - radius * 0.42f),
            size = Size(radius * 3.44f, radius * 0.84f),
            style = Stroke(width = 1.2.dp.toPx()),
        )
        drawOval(
            color = Color(0x33FFFFFF),
            topLeft = Offset(center.x - radius * 1.30f, center.y - radius * 0.30f),
            size = Size(radius * 2.60f, radius * 0.60f),
            style = Stroke(width = 0.9.dp.toPx()),
        )
    }

    drawCircle(
        color = Color(0xCCE9D5FF),
        radius = 1.8.dp.toPx(),
        center = Offset(center.x + radius * 1.35f, center.y - radius * 1.30f),
    )
    drawCircle(
        color = Color(0x66C4B5FD),
        radius = 2.6.dp.toPx(),
        center = Offset(center.x - radius * 1.95f, center.y + radius * 0.95f),
    )
}

// ---------------------------------------------------------------------------
// C/D. Sections
// ---------------------------------------------------------------------------

@Composable
private fun SectionHeader(title: String, onOpen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(15.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Brush.verticalGradient(listOf(EarixAccentBright, EarixAccentDeep))),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = title,
            color = EarixText,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.2.sp,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = "Open $title",
            tint = EarixAccentBright.copy(alpha = 0.7f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun AddTile(label: String, icon: ImageVector, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    GlassSurface(
        modifier = Modifier.size(104.dp),
        shape = RoundedCornerShape(24.dp),
        glow = 6.dp,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(24.dp))
                .then(pressScaleModifier(interaction))
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = EarixText,
                modifier = Modifier.size(26.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = label,
                color = EarixText.copy(alpha = 0.98f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
}
