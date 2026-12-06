package app.earix.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.earix.EarixApp
import app.earix.R
import app.earix.data.LibraryTrack
import app.earix.playback.PlayerViewModel
import app.earix.playback.UiState
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import uniffi.earix_ffi.LyricLineDto
import uniffi.earix_ffi.Track
import uniffi.earix_ffi.artworkUrl

/**
 * App entry point.
 *
 * The intro plays once per cold start, then Home becomes the first interactive
 * screen. Everything below the intro is unchanged playback architecture: the
 * same [PlayerViewModel], the same Media3 session and the same Rust queue.
 */
@Composable
fun EarixAppRoot(vm: PlayerViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val app = LocalContext.current.applicationContext as EarixApp
    var introFinished by remember { mutableStateOf(app.introPlayed) }

    Crossfade(
        targetState = introFinished,
        animationSpec = EarixMotion.tweenIntro(),
        label = "introGate",
    ) { finished ->
        if (finished) {
            MainShell(vm = vm, state = state)
        } else {
            IntroScreen(
                onFinished = {
                    app.introPlayed = true
                    introFinished = true
                },
            )
        }
    }
}

/**
 * Screen shell: wallpaper, the active destination, the mini player and the
 * floating dock. Navigation is a single saved destination, so Search cannot
 * appear on launch and back always returns to Home.
 */
@Composable
private fun MainShell(vm: PlayerViewModel, state: UiState) {
    val context = LocalContext.current
    val store = remember { GreetingStore(context.applicationContext) }
    var destination by rememberSaveable { mutableStateOf(EarixDestination.start) }
    var greeting by rememberSaveable { mutableStateOf(store.next()) }
    var showNowPlaying by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = showNowPlaying) { showNowPlaying = false }
    BackHandler(enabled = !showNowPlaying && destination != EarixDestination.start) {
        destination = EarixDestination.start
    }

    // Shared clearance for every dock destination. Kept conservative (172 dp) so
    // scrollable screens such as Home are not at risk of being obscured by the
    // floating dock/mini-player. Settings computes its own precise clearance.
    val screenPadding = PaddingValues(bottom = 172.dp)

    Box(Modifier.fillMaxSize()) {
        AppBackground()

        AnimatedContent(
            targetState = destination,
            transitionSpec = {
                (EarixMotion.fadeInFast() + EarixMotion.slideInFromStart()) togetherWith
                    (EarixMotion.fadeOutFast() + EarixMotion.slideOutToEnd())
            },
            label = "destination",
        ) { dest ->
            when (dest) {
                EarixDestination.HOME ->
                HomeScreen(
                    greeting = greeting,
                    contentPadding = screenPadding,
                    onNotifications = { /* notification centre is not built yet */ },
                    onAddPlaylist = { destination = EarixDestination.LIBRARY },
                    onAddArtist = { destination = EarixDestination.LIBRARY },
                    onOpenPlaylists = { destination = EarixDestination.LIBRARY },
                    onOpenArtists = { destination = EarixDestination.LIBRARY },
                )

            EarixDestination.LIBRARY ->
                LibraryScreen(
                    vm = vm,
                    state = state,
                    contentPadding = screenPadding,
                    // The sheet owns back while it is open; this keeps the Library's
                    // back handler from stepping the section underneath it.
                    nowPlayingVisible = showNowPlaying,
                )

            EarixDestination.SEARCH -> SearchScreen(vm = vm, state = state, contentPadding = screenPadding)

            EarixDestination.TOGETHER -> ListenTogetherScreen(screenPadding)

            EarixDestination.SETTINGS ->
                SettingsScreen(
                    contentPadding = screenPadding,
                    onImportPlaylist = { tracks -> vm.importPlaylist(tracks) },
                )
        }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp)
                .padding(bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(
                visible = state.currentTrack != null,
                enter = EarixMotion.slideInFromBottom() + EarixMotion.fadeInDefault(),
                exit = EarixMotion.slideOutToBottom() + EarixMotion.fadeOutFast(),
                label = "miniPlayer",
            ) {
                state.currentTrack?.let { track ->
                    MiniPlayer(
                        state = state,
                        track = track,
                        onOpen = { showNowPlaying = true },
                        onToggle = { vm.togglePlayPause() },
                    )
                }
            }
            EarixDock(
                selected = destination,
                onSelect = { target ->
                    if (target == EarixDestination.HOME && destination != EarixDestination.HOME) {
                        greeting = store.next()
                    }
                    destination = target
                },
            )
        }

        AnimatedVisibility(
            visible = showNowPlaying,
            enter = EarixMotion.fadeInSlow() + EarixMotion.slideInFromBottom(),
            exit = EarixMotion.fadeOutFast() + EarixMotion.slideOutToBottom(),
            label = "nowPlaying",
        ) {
            NowPlaying(vm = vm, state = state, onClose = { showNowPlaying = false })
        }
    }
}

@Composable
private fun MiniPlayer(
    state: UiState,
    track: Track,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        glow = 16.dp,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .clickable(onClick = onOpen)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = artworkUrl(track.videoId),
                contentDescription = null,
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = EarixText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = state.tier?.let { "via $it" } ?: track.artist,
                    color = EarixMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onToggle) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    tint = EarixText,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
    }
}

@Composable
private fun NowPlaying(vm: PlayerViewModel, state: UiState, onClose: () -> Unit) {
    val track = state.currentTrack ?: return
    val context = LocalContext.current
    val app = context.applicationContext as EarixApp

    var position by remember { mutableStateOf(vm.positionMs()) }
    var dragging by remember { mutableStateOf(false) }
    val duration = vm.durationMs().coerceAtLeast(1L)

    LaunchedEffect(state.isPlaying) {
        while (true) {
            if (!dragging) position = vm.positionMs()
            delay(if (state.isPlaying) 250 else 500)
        }
    }

    // Vinyl rotation: driven by real playback state, resumes from current angle.
    val rotation = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(state.isPlaying) {
        if (state.isPlaying) {
            while (true) {
                rotation.animateTo(
                    targetValue = rotation.value + 360f,
                    animationSpec = tween(8000, easing = LinearEasing),
                )
                rotation.snapTo(0f)
            }
        }
    }

    // Favourite state backed by the existing LibraryStore.
    var isFavourite by remember(track.videoId) { mutableStateOf(app.library.isFavorite(track.videoId)) }

    var showQueue by remember { mutableStateOf(false) }

    val shuffleOn = state.queue?.shuffle ?: false
    val repeatMode = state.queue?.repeat ?: "off"

    val swipeState = remember { mutableStateOf(0f) }

    Box(Modifier.fillMaxSize()) {
        // Background (unchanged asset)
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(id = R.drawable.earix_player_background),
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f)),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // ---- Header ----
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassCircleButton(
                    icon = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Collapse player",
                    onClick = onClose,
                    diameter = 42.dp,
                )
                // Three-dot options menu omitted: no existing player options menu
                // exists in this codebase. Adding a non-functional button would
                // violate the no-fake-controls rule. (See final report.)
                Spacer(Modifier.size(42.dp))
            }

            Spacer(Modifier.height(8.dp))

            // ---- Album artwork + vinyl (swipe scoped to this top section) ----
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1.15f)
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                if (swipeState.value > 120) vm.next()
                                else if (swipeState.value < -120) vm.previous()
                                swipeState.value = 0f
                            },
                            onDragCancel = { swipeState.value = 0f },
                            onHorizontalDrag = { _, dragAmount -> swipeState.value += dragAmount },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                // Vinyl disc (rotates) behind the right edge of the artwork.
                Box(
                    modifier = Modifier
                        .size(290.dp)
                        .offset(x = 78.dp)
                        .rotate(rotation.value),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val r = size.minDimension / 2f
                        // Outer rim
                        drawCircle(color = Color(0xFF0A0A12), radius = r)
                        drawCircle(
                            color = Color(0xFF1E1E2A),
                            radius = r,
                            style = Stroke(width = 2f),
                        )
                        // Grooves
                        for (i in 1..11) {
                            val gr = r * (0.32f + i * 0.055f)
                            if (gr < r * 0.98f) {
                                drawCircle(
                                    color = Color(0xFF16161F),
                                    radius = gr,
                                    style = Stroke(width = 1f),
                                )
                            }
                        }
                        // Center label
                        drawCircle(color = Color(0xFF2A2438), radius = r * 0.24f)
                        drawCircle(color = Color(0xFF7C5CE0), radius = r * 0.10f)
                        // Asymmetric radial tick so rotation is visible
                        drawLine(
                            color = Color(0xFFC4B5FD),
                            start = Offset(size.width / 2f, size.height / 2f - r * 0.18f),
                            end = Offset(size.width / 2f, size.height / 2f - r * 0.86f),
                            strokeWidth = 2.5f,
                        )
                    }
                }

                // Static square artwork on top.
                Box(
                    modifier = Modifier
                        .size(230.dp)
                        .shadow(elevation = 18.dp, shape = RoundedCornerShape(22.dp), ambientColor = EarixAccent.copy(alpha = 0.35f), spotColor = EarixAccent.copy(alpha = 0.25f))
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF1A1A22))
                        .border(1.5.dp, EarixAccent.copy(alpha = 0.7f), RoundedCornerShape(22.dp)),
                ) {
                    AsyncImage(
                        model = artworkUrl(track.videoId),
                        contentDescription = "Album artwork",
                        placeholder = androidx.compose.ui.graphics.painter.ColorPainter(Color(0xFF1A1A22)),
                        error = androidx.compose.ui.graphics.painter.ColorPainter(Color(0xFF1A1A22)),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- Song info + actions ----
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = EarixText,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track.artist,
                        color = EarixMuted,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Favourite (functional, via LibraryStore)
                    GlassCircleButton(
                        icon = if (isFavourite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (isFavourite) "Remove from favourites" else "Add to favourites",
                        onClick = {
                            val newState = app.library.toggleFavorite(
                                LibraryTrack(videoId = track.videoId, title = track.title, artist = track.artist),
                            )
                            isFavourite = newState
                        },
                        diameter = 42.dp,
                    )
                    // Queue (opens the lightweight queue sheet)
                    GlassCircleButton(
                        icon = Icons.Rounded.QueueMusic,
                        contentDescription = "Show queue",
                        onClick = { showQueue = true },
                        diameter = 42.dp,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // ---- Progress bar + timestamps ----
            GlassProgressBar(
                position = position,
                duration = duration,
                onSeek = { newPosition ->
                    vm.seekTo(newPosition)
                    position = newPosition
                },
                onDragStart = { dragging = true },
                onDragEnd = { dragging = false },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(formatTime(position), color = EarixMuted, fontSize = 11.sp)
                Text(formatTime(duration), color = EarixMuted, fontSize = 11.sp)
            }

            Spacer(Modifier.height(10.dp))

            // ---- Playback controls ----
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Shuffle
                IconButton(onClick = { vm.setShuffle(!shuffleOn) }) {
                    Icon(
                        imageVector = Icons.Rounded.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (shuffleOn) EarixAccentBright else EarixMuted,
                        modifier = Modifier.size(24.dp),
                    )
                }
                // Previous
                IconButton(onClick = { vm.previous() }) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = EarixText, modifier = Modifier.size(30.dp))
                }
                // Play/Pause (dominant)
                GlassSurface(
                    modifier = Modifier.size(72.dp),
                    shape = RoundedCornerShape(36.dp),
                    glow = 22.dp,
                ) {
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(36.dp))
                            .clickable { vm.togglePlayPause() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            tint = EarixAccentBright,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }
                // Next
                IconButton(onClick = { vm.next() }) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = EarixText, modifier = Modifier.size(30.dp))
                }
                // Repeat
                Box {
                    IconButton(onClick = {
                        val next = when (repeatMode) {
                            "off" -> "all"
                            "all" -> "one"
                            else -> "off"
                        }
                        vm.setRepeat(next)
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Repeat,
                            contentDescription = "Repeat",
                            tint = if (repeatMode == "off") EarixMuted else EarixAccentBright,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    if (repeatMode == "one") {
                        Text(
                            text = "1",
                            color = EarixAccentBright,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.BottomEnd).offset(x = (-6).dp, y = (-4).dp),
                        )
                    }
                }
            }

            state.status?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        Modifier.size(16.dp),
                        color = EarixAccent,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(it, color = EarixMuted, fontSize = 12.sp)
                }
            }

            Spacer(Modifier.height(8.dp))

            // ---- Lyrics panel (glass) ----
            GlassSurface(
                modifier = Modifier.fillMaxWidth().weight(1f),
                shape = RoundedCornerShape(24.dp),
                glow = 14.dp,
            ) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(24.dp))
                        .padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    VisualizerBars(isPlaying = state.isPlaying)
                    Spacer(Modifier.height(6.dp))
                    LyricsPane(vm, state, position, Modifier.fillMaxWidth().weight(1f))
                }
            }
        }

        // ---- Queue bottom sheet (overlay) ----
        if (showQueue) {
            QueueSheet(
                state = state,
                onDismiss = { showQueue = false },
                onPlayAt = { index, revision ->
                    vm.playAt(index, revision)
                    showQueue = false
                },
            )
        }
    }
}

@Composable
private fun QueueSheet(
    state: UiState,
    onDismiss: () -> Unit,
    onPlayAt: (Int, Long) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) },
        contentAlignment = Alignment.BottomCenter,
    ) {
        GlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.62f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 0.dp, bottomEnd = 0.dp),
            glow = 20.dp,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(16.dp),
            ) {
                // Handle
                Box(
                    Modifier
                        .width(40.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(EarixMuted.copy(alpha = 0.5f))
                        .align(Alignment.CenterHorizontally),
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Queue", color = EarixText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (state.queue?.shuffle == true) {
                            Text("Shuffle", color = EarixAccentBright, fontSize = 11.sp)
                        }
                        Text(
                            text = (state.queue?.repeat ?: "off").replaceFirstChar { it.uppercase() },
                            color = if ((state.queue?.repeat ?: "off") == "off") EarixMuted else EarixAccentBright,
                            fontSize = 11.sp,
                        )
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close queue", tint = EarixMuted)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                val items = state.queue?.items ?: emptyList()
                val currentIndex = state.queue?.currentIndex
                val currentVideoId = state.queue?.currentVideoId
                val listState = rememberLazyListState()
                if (items.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Queue is empty.", color = EarixMuted, fontSize = 13.sp)
                    }
                } else {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(items) { index, track ->
                            val isCurrent =
                                (currentIndex != null && currentIndex == index) ||
                                    (currentVideoId != null && currentVideoId == track.videoId)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val revision = state.queue?.revision ?: 0L
                                        onPlayAt(index, revision)
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = track.title,
                                        color = if (isCurrent) EarixAccentBright else EarixText,
                                        fontSize = 14.sp,
                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = track.artist,
                                        color = EarixMuted,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = formatTime(track.durationMs ?: 0L),
                                    color = EarixMuted,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassProgressBar(
    position: Long,
    duration: Long,
    onSeek: (Long) -> Unit,
    onDragStart: () -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    Canvas(
        modifier = modifier
            .height(28.dp)
            .pointerInput(duration) {
                detectTapGestures { offset ->
                    onDragStart()
                    val frac = (offset.x / size.width).coerceIn(0f, 1f)
                    onSeek((frac * duration).toLong())
                    onDragEnd()
                }
            }
            .pointerInput(duration) {
                detectHorizontalDragGestures(
                    onDragStart = { onDragStart() },
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val frac = (change.position.x / size.width).coerceIn(0f, 1f)
                        onSeek((frac * duration).toLong())
                    },
                )
            },
    ) {
        val trackH = 6.dp.toPx()
        val y = (size.height - trackH) / 2f
        val r = trackH / 2f
        // remaining track
        drawRoundRect(
            color = Color(0x33A78BFA),
            topLeft = Offset(0f, y),
            size = Size(size.width, trackH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
        )
        // completed track
        val completedW = size.width * progress
        drawRoundRect(
            color = Color(0xFFA78BFA),
            topLeft = Offset(0f, y),
            size = Size(completedW, trackH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
        )
        // glowing thumb
        val thumbX = completedW.coerceIn(r, size.width - r)
        val thumbY = size.height / 2f
        drawCircle(color = Color(0x55C4B5FD), radius = r * 3.2f, center = Offset(thumbX, thumbY))
        drawCircle(color = Color(0xFFC4B5FD), radius = r * 1.9f, center = Offset(thumbX, thumbY))
        drawCircle(color = Color(0xFFFFFFFF), radius = r * 0.9f, center = Offset(thumbX, thumbY))
    }
}

@Composable
private fun VisualizerBars(isPlaying: Boolean) {
    val transition = rememberInfiniteTransition(label = "viz")
    val a by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse),
        label = "a",
    )
    val b by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(680, easing = LinearEasing), RepeatMode.Reverse),
        label = "b",
    )
    val c by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(460, easing = LinearEasing), RepeatMode.Reverse),
        label = "c",
    )
    val h1 = if (isPlaying) a else 0.35f
    val h2 = if (isPlaying) b else 0.55f
    val h3 = if (isPlaying) c else 0.25f
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.height(22.dp),
    ) {
        Canvas(Modifier.width(4.dp).fillMaxHeight()) {
            val hh = size.height * h1
            drawRoundRect(
                color = Color(0xFFC4B5FD),
                topLeft = Offset(0f, size.height - hh),
                size = Size(size.width, hh),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f, 2f),
            )
        }
        Canvas(Modifier.width(4.dp).fillMaxHeight()) {
            val hh = size.height * h2
            drawRoundRect(
                color = Color(0xFFA78BFA),
                topLeft = Offset(0f, size.height - hh),
                size = Size(size.width, hh),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f, 2f),
            )
        }
        Canvas(Modifier.width(4.dp).fillMaxHeight()) {
            val hh = size.height * h3
            drawRoundRect(
                color = Color(0xFFC4B5FD),
                topLeft = Offset(0f, size.height - hh),
                size = Size(size.width, hh),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f, 2f),
            )
        }
    }
}

@Composable
private fun LyricsPane(
    vm: PlayerViewModel,
    state: UiState,
    position: Long,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.applicationContext as EarixApp
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val offsetMs = settings.lyricsOffsetMs

    when (state.lyricsState) {
        "loading" -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), color = EarixAccent, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Loading lyrics…", color = EarixMuted, fontSize = 13.sp)
            }
            return
        }
        "empty" -> {
            Text("No lyrics found for this track.", color = EarixMuted, fontSize = 13.sp)
            return
        }
        "offline" -> {
            Text("Lyrics unavailable offline.", color = EarixMuted, fontSize = 13.sp)
            return
        }
    }

    val timeline = state.lyrics
    if (timeline == null) {
        Text("No synced lyrics found for this track.", color = EarixMuted, fontSize = 13.sp)
        return
    }
    val lines: List<LyricLineDto> = remember(timeline) { timeline.lines() }
    val isSynced = timeline.isSynced()

    var lyricPosition by remember { mutableStateOf(vm.positionMs()) }
    // Keep the active lyric in sync with a paused seek (slider / external seek).
    LaunchedEffect(position, state.isPlaying) {
        if (!state.isPlaying) lyricPosition = position
    }
    // Poll Media3 position only while playback is active.
    LaunchedEffect(state.isPlaying, timeline) {
        if (!state.isPlaying) return@LaunchedEffect
        while (state.isPlaying) {
            lyricPosition = vm.positionMs()
            delay(50)
        }
    }
    val adjusted = lyricPosition - offsetMs
    val active = if (isSynced) timeline.activeIndex(adjusted) else null
    val listState = rememberLazyListState()
    val isScrolling = listState.isScrollInProgress

    LaunchedEffect(active) {
        if (active != null && active >= 0 && !isScrolling) {
            listState.animateScrollToItem(active)
        }
    }

    LazyColumn(state = listState, modifier = modifier) {
        itemsIndexed(lines) { index, line ->
            val isActive = active == index
            val wordActive = if (isActive && line.words.isNotEmpty()) {
                timeline.activeWordIndex(adjusted)
            } else null
            val displayText =
                if (line.words.isNotEmpty()) {
                    buildAnnotatedString {
                        line.words.forEach { word ->
                            val isActiveWord = wordActive != null && word == line.words[wordActive!!]
                            pushStyle(
                                SpanStyle(
                                    color = if (isActiveWord) EarixAccent else EarixMuted,
                                    fontWeight = if (isActiveWord) FontWeight.Bold else FontWeight.Normal,
                                ),
                            )
                            append(word.text)
                            pop()
                            append(" ")
                        }
                    }
                } else {
                    AnnotatedString(line.text)
                }
            Text(
                text = displayText,
                color = if (isActive && line.words.isEmpty()) EarixAccent else if (isActive) EarixAccentBright else EarixMuted,
                fontSize = if (isActive) 18.sp else 15.sp,
                fontWeight = if (isActive && line.words.isEmpty()) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clickable(enabled = isSynced && line.startMs >= 0) {
                        // lyric timestamp -> playback position:
                        // playback = lyricStart + userOffset - fileOffset
                        val seekTarget = line.startMs + offsetMs - timeline.offsetMs()
                        vm.seekTo(seekTarget.coerceAtLeast(0L))
                    },
            )
        }
    }
}

private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
