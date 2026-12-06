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
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
    var position by remember { mutableStateOf(vm.positionMs()) }
    var dragging by remember { mutableStateOf(false) }
    val duration = vm.durationMs().coerceAtLeast(1L)

    LaunchedEffect(state.isPlaying) {
        while (true) {
            if (!dragging) position = vm.positionMs()
            delay(if (state.isPlaying) 250 else 500)
        }
    }

    val rotation = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(state.isPlaying) {
        if (state.isPlaying) {
            while (true) {
                rotation.animateTo(
                    rotation.value + 360f,
                    animationSpec = tween(12000, easing = LinearEasing),
                )
                rotation.snapTo(0f)
            }
        }
    }

    val pulse by animateFloatAsState(
        targetValue = if (state.isPlaying) 1f else 0f,
        animationSpec = tween(600),
        label = "pulse",
    )

    val swipeState = remember { mutableStateOf(0f) }
    Box(
        modifier = Modifier.fillMaxSize(),
    ) {
        // Background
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
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                if (swipeState.value > 120) vm.next()
                                else if (swipeState.value < -120) vm.previous()
                                swipeState.value = 0f
                            },
                            onDragCancel = {
                                swipeState.value = 0f
                            },
                            onHorizontalDrag = { _, dragAmount ->
                                swipeState.value += dragAmount
                            },
                        )
                    },
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = EarixMuted)
                        }
                    }

                    Spacer(Modifier.height(8.dp))

            // Rotating disc
            Box(
                modifier = Modifier
                    .size(260.dp)
                    .rotate(rotation.value),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val r = size.minDimension / 2
                    drawCircle(color = Color(0xFF1A1A22), radius = r)
                    drawCircle(color = Color(0xFF2A2A35), radius = r * 0.92f, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
                    drawCircle(color = Color(0xFF0F0F14), radius = r * 0.35f)
                }
                AsyncImage(
                    model = artworkUrl(track.videoId),
                    contentDescription = null,
                    modifier = Modifier
                        .size(110.dp)
                        .clip(RoundedCornerShape(55.dp)),
                )
            }

            Spacer(Modifier.height(16.dp))

            Text(
                text = track.title,
                color = EarixText,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
            )
            Text(track.artist, color = EarixMuted, fontSize = 14.sp)

            Spacer(Modifier.height(8.dp))

            // Subtle reactive element
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .offset(y = (pulse * 4).dp)
                    .background(EarixAccent, shape = RoundedCornerShape(3.dp)),
            )

            Spacer(Modifier.height(12.dp))
                }
            }

            // Waveform seek bar
            WaveformSeekBar(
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
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(formatTime(position), color = EarixMuted, fontSize = 11.sp)
                Text(formatTime(duration), color = EarixMuted, fontSize = 11.sp)
            }

            Spacer(Modifier.height(8.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { vm.previous() }) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = EarixText)
                }
                IconButton(onClick = { vm.togglePlayPause() }) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "Play or pause",
                        tint = EarixAccent,
                        modifier = Modifier.size(48.dp),
                    )
                }
                IconButton(onClick = { vm.next() }) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = EarixText)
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

            LyricsPane(vm, state, position, Modifier.fillMaxWidth().weight(1f))
        }
    }
}

@Composable
private fun WaveformSeekBar(
    position: Long,
    duration: Long,
    onSeek: (Long) -> Unit,
    onDragStart: () -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bars = remember { List(48) { (kotlin.math.sin(it * 0.7) * 0.5 + 0.5).toFloat().coerceIn(0.15f, 1f) } }
    val progress = (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    Canvas(
        modifier = modifier
            .height(40.dp)
            .pointerInput(duration) {
                detectTapGestures { offset ->
                    onDragStart()
                    val frac = (offset.x / size.width).coerceIn(0f, 1f)
                    onSeek((frac * duration).toLong())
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
        val barWidth = size.width / bars.size
        bars.forEachIndexed { i, amp ->
            val x = i * barWidth + barWidth * 0.15f
            val h = amp * size.height * 0.9f
            val y = (size.height - h) / 2
            val color = if (i.toFloat() / bars.size <= progress) Color(0xFFA78BFA) else Color(0xFF3A3A4A)
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidth * 0.7f, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f, 2f),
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
                color = if (isActive && line.words.isEmpty()) EarixAccent else EarixMuted,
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
