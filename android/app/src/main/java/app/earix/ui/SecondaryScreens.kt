package app.earix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The three remaining dock destinations. They exist so the dock never invents or
 * breaks a destination; Library, Listen Together and Settings are honest empty
 * states until their features are designed.
 */

@Composable
fun LibraryScreen(contentPadding: PaddingValues, onSearch: () -> Unit) {
    ScreenScaffold(
        title = "Library",
        contentPadding = contentPadding,
        icon = Icons.Rounded.LibraryMusic,
        message = "Your playlists, liked songs and downloads will live here.",
        actionLabel = "Find music",
        onAction = onSearch,
    )
}

@Composable
fun ListenTogetherScreen(contentPadding: PaddingValues) {
    ScreenScaffold(
        title = "Listen Together",
        contentPadding = contentPadding,
        icon = Icons.Rounded.Group,
        message = "Shared listening sessions are not available on this build yet.",
    )
}

@Composable
fun SettingsScreen(contentPadding: PaddingValues) {
    ScreenScaffold(
        title = "Settings",
        contentPadding = contentPadding,
        icon = Icons.Rounded.Settings,
        message = "Playback, audio and appearance settings will be added here.",
    )
}

@Composable
private fun ScreenScaffold(
    title: String,
    contentPadding: PaddingValues,
    icon: ImageVector,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = topInset + 14.dp)
            .padding(horizontal = 22.dp)
            .padding(bottom = contentPadding.calculateBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Text(
            text = title,
            color = EarixText,
            fontSize = 26.sp,
            fontWeight = FontWeight.Light,
            letterSpacing = 0.4.sp,
        )
        GlassSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), glow = 18.dp) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = EarixAccentBright.copy(alpha = 0.85f),
                    modifier = Modifier.size(34.dp),
                )
                Text(
                    text = message,
                    color = EarixMuted,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center,
                )
                if (actionLabel != null && onAction != null) {
                    TextButton(onClick = onAction) {
                        Text(actionLabel, color = EarixAccentBright, fontSize = 14.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (title == "Library") {
            Text(
                text = "Search is one tap away in the dock.",
                color = EarixMuted.copy(alpha = 0.8f),
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
