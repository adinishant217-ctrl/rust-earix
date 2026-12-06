package app.earix.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.earix.EarixApp
import app.earix.data.HistoryEntry
import app.earix.data.LibraryTrack
import app.earix.data.PlayStat
import app.earix.playback.PlayerViewModel
import app.earix.playback.UiState
import coil.compose.AsyncImage
import uniffi.earix_ffi.Track
import uniffi.earix_ffi.artworkUrl

/**
 * The Library.
 *
 * One scrolling surface: a two-column grid of glass shortcuts, then Recently
 * Listened. The shortcuts open small in-place views; back returns to the list.
 *
 * Counts and lists come from stores that already exist. Playback is unchanged:
 * tapping a song hands its collection to the same [PlayerViewModel] queue, and
 * the mini player and dock keep their own clearance via [contentPadding].
 *
 * "Most Played" reads [app.earix.data.PlayCountStore], not the 15-entry history,
 * so its numbers survive eviction, manual removal and a history clear.
 *
 * [nowPlayingVisible] is the shell's Now Playing sheet. While it is open this
 * screen's back handler stays disabled, so back closes the sheet first and only
 * then walks back through the Library.
 */
@Composable
fun LibraryScreen(
    vm: PlayerViewModel,
    state: UiState,
    contentPadding: PaddingValues,
    nowPlayingVisible: Boolean,
) {
    val app = LocalContext.current.applicationContext as EarixApp
    var section by rememberSaveable { mutableStateOf(LibrarySection.HOME) }
    var version by remember { mutableStateOf(0) }
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset = contentPadding.calculateBottomPadding()

    // Back returns to the Library list before the shell leaves the destination.
    // It defers while Now Playing is open so the sheet closes first.
    BackHandler(enabled = !nowPlayingVisible && section != LibrarySection.HOME) {
        section = LibrarySection.HOME
    }

    // The history emits a revision after every completed write, including a replay
    // of the track that is already playing, so this screen never polls and never
    // reads a value older than the write it reacts to.
    val historyRevision by app.history.revision.collectAsStateWithLifecycle()

    // Stores are synchronous, so one counter re-reads them after a local edit.
    val history = remember(version, historyRevision) { app.history.entries() }
    val favorites = remember(version) { app.library.favorites() }
    val followed = remember(version) { app.library.followedArtists() }
    val mostPlayed = remember(version, historyRevision) { app.playCounts.top(MOST_PLAYED_LIMIT) }
    val favoriteIds = remember(favorites) { favorites.mapTo(HashSet()) { it.videoId } }
    val followedKeys = remember(followed) { followed.mapTo(HashSet()) { it.lowercase() } }
    val currentVideoId = state.currentTrack?.videoId

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = topInset + 14.dp)
            .padding(horizontal = 20.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (section != LibrarySection.HOME) {
                IconButton(
                    onClick = { section = LibrarySection.HOME },
                    modifier = Modifier.padding(end = 2.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to Library",
                        tint = EarixText,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Text(
                text = section.title,
                color = EarixText,
                fontSize = 26.sp,
                fontWeight = FontWeight.Light,
                letterSpacing = 0.4.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Crossfade(
            targetState = section,
            animationSpec = EarixMotion.tweenFast(),
            label = "librarySection",
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) { current ->
            when (current) {
                LibrarySection.HOME ->
                    LibraryHome(
                        history = history,
                        favoriteCount = favorites.size,
                        followedCount = followed.size,
                        mostPlayedCount = mostPlayed.size,
                        currentVideoId = currentVideoId,
                        bottomInset = bottomInset,
                        onOpen = { section = it },
                        onPlayHistory = { index -> vm.playTracks(history.map { it.toTrack() }, index) },
                        isFavorite = { favoriteIds.contains(it) },
                        isFollowing = { followedKeys.contains(it.lowercase()) },
                        onToggleFavorite = { entry ->
                            app.library.toggleFavorite(entry.toLibraryTrack())
                            version++
                        },
                        onToggleFollow = { entry ->
                            app.library.toggleFollowArtist(entry.artist)
                            version++
                        },
                        onRemoveHistory = { videoId ->
                            val removed = app.history.remove(videoId)
                            if (removed) version++
                            removed
                        },
                    )

                LibrarySection.FAVORITES ->
                    FavoritesView(
                        tracks = favorites,
                        currentVideoId = currentVideoId,
                        bottomInset = bottomInset,
                        onPlay = { index -> vm.playTracks(favorites.map { it.toTrack() }, index) },
                        onRemove = { track ->
                            app.library.removeFavorite(track.videoId)
                            version++
                        },
                    )

                LibrarySection.FOLLOWED ->
                    FollowedView(
                        artists = followed,
                        bottomInset = bottomInset,
                        onUnfollow = { artist ->
                            app.library.toggleFollowArtist(artist)
                            version++
                        },
                    )

                LibrarySection.MOST_PLAYED ->
                    MostPlayedView(
                        stats = mostPlayed,
                        currentVideoId = currentVideoId,
                        bottomInset = bottomInset,
                        onPlay = { index -> vm.playTracks(mostPlayed.map { it.toTrack() }, index) },
                    )

                LibrarySection.DOWNLOADS -> DownloadsView(bottomInset = bottomInset)
            }
        }
    }
}

private const val MOST_PLAYED_LIMIT = 15

private enum class LibrarySection {
    HOME,
    FAVORITES,
    FOLLOWED,
    MOST_PLAYED,
    DOWNLOADS,
    ;

    val title: String
        get() =
            when (this) {
                HOME -> "Library"
                FAVORITES -> "Your Favorites"
                FOLLOWED -> "Followed"
                MOST_PLAYED -> "Most Played"
                DOWNLOADS -> "Downloads"
            }
}

// ---------------------------------------------------------------------------
// Library list
// ---------------------------------------------------------------------------

@Composable
private fun LibraryHome(
    history: List<HistoryEntry>,
    favoriteCount: Int,
    followedCount: Int,
    mostPlayedCount: Int,
    currentVideoId: String?,
    bottomInset: Dp,
    onOpen: (LibrarySection) -> Unit,
    onPlayHistory: (Int) -> Unit,
    isFavorite: (String) -> Boolean,
    isFollowing: (String) -> Boolean,
    onToggleFavorite: (HistoryEntry) -> Unit,
    onToggleFollow: (HistoryEntry) -> Unit,
    onRemoveHistory: (String) -> Boolean,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 10.dp, bottom = bottomInset + 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "shortcuts") {
            Column(
                Modifier.padding(top = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ShortcutCard(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Favorite,
                        label = "Your Favorites",
                        detail = countLabel(favoriteCount, "song", "songs"),
                        onClick = { onOpen(LibrarySection.FAVORITES) },
                    )
                    ShortcutCard(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.People,
                        label = "Followed",
                        detail = countLabel(followedCount, "artist", "artists"),
                        onClick = { onOpen(LibrarySection.FOLLOWED) },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ShortcutCard(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.TrendingUp,
                        label = "Most Played",
                        detail = countLabel(mostPlayedCount, "track", "tracks"),
                        onClick = { onOpen(LibrarySection.MOST_PLAYED) },
                    )
                    ShortcutCard(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Download,
                        label = "Downloads",
                        detail = "Unavailable",
                        onClick = { onOpen(LibrarySection.DOWNLOADS) },
                    )
                }
            }
        }

        item(key = "recently-listened") {
            SectionLabel(title = "Recently Listened", trailing = "Newest first")
        }

        if (history.isEmpty()) {
            item(key = "recently-listened-empty") {
                EmptyCard(
                    icon = Icons.Rounded.GraphicEq,
                    title = "Nothing played yet",
                    message = "Songs you play appear here, newest first. Swipe a song left to take it out of this list.",
                )
            }
        } else {
            itemsIndexed(history, key = { _, entry -> entry.videoId }) { index, entry ->
                SwipeableHistoryRow(
                    entry = entry,
                    isCurrent = entry.videoId == currentVideoId,
                    favorite = isFavorite(entry.videoId),
                    following = isFollowing(entry.artist),
                    onPlay = { onPlayHistory(index) },
                    onRemove = { onRemoveHistory(entry.videoId) },
                    onToggleFavorite = { onToggleFavorite(entry) },
                    onToggleFollow = { onToggleFollow(entry) },
                )
            }
        }
    }
}

@Composable
private fun ShortcutCard(
    modifier: Modifier,
    icon: ImageVector,
    label: String,
    detail: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val interaction = remember { MutableInteractionSource() }
    GlassSurface(modifier = modifier, shape = shape, glow = 6.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(94.dp)
                .clip(shape)
                .then(pressScaleModifier(interaction))
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = EarixAccentBright,
                modifier = Modifier.size(20.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = label,
                    color = EarixText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = detail,
                    color = EarixMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(title: String, trailing: String? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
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
        if (trailing != null) {
            Text(text = trailing, color = EarixMuted, fontSize = 11.sp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableHistoryRow(
    entry: HistoryEntry,
    isCurrent: Boolean,
    favorite: Boolean,
    following: Boolean,
    onPlay: () -> Unit,
    onRemove: () -> Boolean,
    onToggleFavorite: () -> Unit,
    onToggleFollow: () -> Unit,
) {
    val rowShape = RoundedCornerShape(18.dp)
    // A failed removal returns false, which snaps the row back to rest instead of
    // leaving it swiped away while the entry still exists.
    val dismissState =
        rememberSwipeToDismissBoxState(
            confirmValueChange = { value ->
                if (value == SwipeToDismissBoxValue.EndToStart) {
                    runCatching { onRemove() }.getOrDefault(false)
                } else {
                    true
                }
            },
        )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            Row(
                Modifier
                    .fillMaxSize()
                    .clip(rowShape)
                    .background(EarixDanger.copy(alpha = 0.16f))
                    .padding(end = 18.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    tint = EarixDanger,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Remove",
                    color = EarixDanger,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        },
    ) {
        SongRow(
            videoId = entry.videoId,
            title = entry.title,
            artist = entry.artist,
            playCount = entry.playCount,
            isCurrent = isCurrent,
            onClick = onPlay,
            trailing = {
                HistoryMenu(
                    title = entry.title,
                    artist = entry.artist,
                    favorite = favorite,
                    following = following,
                    onToggleFavorite = onToggleFavorite,
                    onToggleFollow = onToggleFollow,
                    onRemove = { onRemove() },
                )
            },
        )
    }
}

@Composable
private fun SongRow(
    videoId: String,
    title: String,
    artist: String,
    isCurrent: Boolean,
    onClick: () -> Unit,
    trailing: @Composable RowScope.() -> Unit,
    playCount: Int = 1,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0x0DFFFFFF))
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = artworkUrl(videoId),
            contentDescription = null,
            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isCurrent) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = "Now playing",
                        tint = EarixAccent,
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = title,
                    color = if (isCurrent) EarixAccentBright else EarixText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                )
            }
            Text(
                text = if (playCount > 1) "$artist · $playCount plays" else artist,
                color = EarixMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing()
    }
}

@Composable
private fun HistoryMenu(
    title: String,
    artist: String,
    favorite: Boolean,
    following: Boolean,
    onToggleFavorite: () -> Unit,
    onToggleFollow: () -> Unit,
    onRemove: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "More options for $title",
                tint = EarixMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = if (favorite) "Remove from favorites" else "Save to favorites",
                        color = EarixText,
                        fontSize = 14.sp,
                    )
                },
                onClick = {
                    open = false
                    onToggleFavorite()
                },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = if (following) "Unfollow $artist" else "Follow $artist",
                        color = EarixText,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                onClick = {
                    open = false
                    onToggleFollow()
                },
            )
            DropdownMenuItem(
                text = { Text("Remove from history", color = EarixDanger, fontSize = 14.sp) },
                onClick = {
                    open = false
                    onRemove()
                },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Shortcut views
// ---------------------------------------------------------------------------

@Composable
private fun FavoritesView(
    tracks: List<LibraryTrack>,
    currentVideoId: String?,
    bottomInset: Dp,
    onPlay: (Int) -> Unit,
    onRemove: (LibraryTrack) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 14.dp, bottom = bottomInset + 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (tracks.isEmpty()) {
            item(key = "favorites-empty") {
                EmptyCard(
                    icon = Icons.Rounded.Favorite,
                    title = "Nothing saved yet",
                    message = "Use the menu on a Recently Listened song to save it here.",
                )
            }
        } else {
            itemsIndexed(tracks, key = { _, track -> track.videoId }) { index, track ->
                SongRow(
                    videoId = track.videoId,
                    title = track.title,
                    artist = track.artist,
                    isCurrent = track.videoId == currentVideoId,
                    onClick = { onPlay(index) },
                    trailing = {
                        IconButton(onClick = { onRemove(track) }) {
                            Icon(
                                imageVector = Icons.Rounded.Favorite,
                                contentDescription = "Remove ${track.title} from favorites",
                                tint = EarixAccent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun FollowedView(
    artists: List<String>,
    bottomInset: Dp,
    onUnfollow: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 14.dp, bottom = bottomInset + 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (artists.isEmpty()) {
            item(key = "followed-empty") {
                EmptyCard(
                    icon = Icons.Rounded.People,
                    title = "No followed artists yet",
                    message = "Use the menu on a Recently Listened song to follow its artist. They are collected here by name.",
                )
            }
        } else {
            items(artists, key = { it.lowercase() }) { artist ->
                FollowedArtistRow(artist = artist, onUnfollow = { onUnfollow(artist) })
            }
        }
    }
}

/**
 * An artist row, not a song row. It is intentionally not clickable: this build
 * has no artist screen, so a tap would promise navigation that does not exist.
 * Unfollowing is the one action, with its own accessible label.
 */
@Composable
private fun FollowedArtistRow(artist: String, onUnfollow: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0x0DFFFFFF))
            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(EarixAccentDeep, EarixAccent))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = artist.trim().take(1).uppercase(),
                color = EarixText,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = artist,
                color = EarixText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(text = "Artist", color = EarixMuted, fontSize = 12.sp)
        }
        IconButton(onClick = onUnfollow) {
            Icon(
                imageVector = Icons.Rounded.PersonRemove,
                contentDescription = "Unfollow $artist",
                tint = EarixMuted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun MostPlayedView(
    stats: List<PlayStat>,
    currentVideoId: String?,
    bottomInset: Dp,
    onPlay: (Int) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 14.dp, bottom = bottomInset + 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "most-played-note") {
            Text(
                text = "Lifetime plays, most played first. These counts stay when a song leaves Recently Listened.",
                color = EarixMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (stats.isEmpty()) {
            item(key = "most-played-empty") {
                EmptyCard(
                    icon = Icons.Rounded.TrendingUp,
                    title = "No plays counted yet",
                    message = "Play something and your most played tracks will build up here.",
                )
            }
        } else {
            itemsIndexed(stats, key = { _, stat -> stat.videoId }) { index, stat ->
                SongRow(
                    videoId = stat.videoId,
                    title = stat.title,
                    artist = stat.artist,
                    isCurrent = stat.videoId == currentVideoId,
                    onClick = { onPlay(index) },
                    trailing = {
                        Text(
                            text = countLabel(stat.plays, "play", "plays"),
                            color = EarixMuted,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 10.dp),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun DownloadsView(bottomInset: Dp) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 14.dp, bottom = bottomInset + 12.dp),
    ) {
        item(key = "downloads-unavailable") {
            EmptyCard(
                icon = Icons.Rounded.Download,
                title = "Downloads are unavailable",
                message = "This build streams music only. Saved offline copies are not supported yet.",
            )
        }
    }
}

@Composable
private fun EmptyCard(icon: ImageVector, title: String, message: String) {
    GlassSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), glow = 8.dp) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = EarixAccentBright.copy(alpha = 0.85f),
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = title,
                color = EarixText,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message,
                color = EarixMuted,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Small helpers
// ---------------------------------------------------------------------------

private fun countLabel(count: Int, singular: String, plural: String): String =
    if (count == 1) "1 $singular" else "$count $plural"

private fun HistoryEntry.toTrack(): Track =
    Track(videoId = videoId, title = title, artist = artist, durationMs = null)

private fun HistoryEntry.toLibraryTrack(): LibraryTrack =
    LibraryTrack(videoId = videoId, title = title, artist = artist)

private fun LibraryTrack.toTrack(): Track =
    Track(videoId = videoId, title = title, artist = artist, durationMs = null)

private fun PlayStat.toTrack(): Track =
    Track(videoId = videoId, title = title, artist = artist, durationMs = null)
