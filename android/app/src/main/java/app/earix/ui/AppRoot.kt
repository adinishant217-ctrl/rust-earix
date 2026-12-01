package app.earix.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.earix.data.SearchResult
import app.earix.playback.PlayerViewModel
import app.earix.playback.UiState
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import uniffi.earix_ffi.LyricLineDto
import uniffi.earix_ffi.artworkUrl

@Composable
fun EarixAppRoot(vm: PlayerViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var showNowPlaying by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    Box(Modifier.fillMaxSize().background(EarixBackground)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Earix", color = EarixAccent, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Spacer(Modifier.width(12.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        vm.onQueryChange(it)
                    },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("Search YouTube Music") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    shape = RoundedCornerShape(24.dp),
                )
                TextButton(onClick = { vm.search() }) { Text("Go") }
            }

            if (state.searching) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            Box(Modifier.weight(1f)) {
                if (state.results.isEmpty() && !state.searching) {
                    Text(
                        state.error ?: "Search for a song, album or artist.",
                        color = EarixMuted,
                        modifier = Modifier.padding(24.dp),
                    )
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        itemsIndexed(state.results) { index, item ->
                            ResultRow(item) { vm.playFromResults(index) }
                        }
                    }
                }
            }

            state.error?.let { message ->
                Text(message, color = Color(0xFFFF6E6E), modifier = Modifier.padding(16.dp))
            }

            state.currentTrack?.let {
                MiniPlayer(
                    state = state,
                    onOpen = { showNowPlaying = true },
                    onToggle = { vm.togglePlayPause() },
                )
            }
        }

        if (showNowPlaying) {
            NowPlaying(
                vm = vm,
                state = state,
                onClose = { showNowPlaying = false },
            )
        }
    }
}

@Composable
private fun ResultRow(item: SearchResult, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = item.thumbnailUrl ?: artworkUrl(item.videoId),
            contentDescription = null,
            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                color = EarixText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium,
            )
            Text(
                item.artist,
                color = EarixMuted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MiniPlayer(state: UiState, onOpen: () -> Unit, onToggle: () -> Unit) {
    val track = state.currentTrack ?: return
    Surface(color = EarixSurface, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = artworkUrl(track.videoId),
                contentDescription = null,
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(track.title, color = EarixText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    state.tier?.let { "via $it" } ?: track.artist,
                    color = EarixMuted,
                    fontSize = 12.sp,
                )
            }
            IconButton(onClick = onToggle) {
                Icon(
                    if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    tint = EarixAccent,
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
            delay(250)
        }
    }

    Surface(color = EarixBackground, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = EarixMuted)
                }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                AsyncImage(
                    model = artworkUrl(track.videoId),
                    contentDescription = null,
                    modifier =
                        Modifier
                            .fillMaxWidth(0.7f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(20.dp)),
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                track.title,
                color = EarixText,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
            )
            Text(track.artist, color = EarixMuted, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            Slider(
                value = position.toFloat().coerceIn(0f, duration.toFloat()),
                onValueChange = {
                    dragging = true
                    position = it.toLong()
                },
                onValueChangeFinished = {
                    dragging = false
                    vm.seekTo(position)
                },
                valueRange = 0f..duration.toFloat(),
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { vm.previous() }) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", tint = EarixText)
                }
                IconButton(onClick = { vm.togglePlayPause() }) {
                    Icon(
                        if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play or pause",
                        tint = EarixAccent,
                        modifier = Modifier.size(48.dp),
                    )
                }
                IconButton(onClick = { vm.next() }) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Next", tint = EarixText)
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
            LyricsPane(state, position, Modifier.fillMaxWidth().weight(1f))
        }
    }
}

@Composable
private fun LyricsPane(state: UiState, position: Long, modifier: Modifier = Modifier) {
    val timeline = state.lyrics
    if (timeline == null) {
        Text("No synced lyrics found for this track.", color = EarixMuted, fontSize = 13.sp)
        return
    }
    val lines: List<LyricLineDto> = remember(timeline) { timeline.lines() }
    val active = timeline.activeIndex(position)
    val listState = rememberLazyListState()

    LaunchedEffect(active) {
        if (active != null && active >= 0) {
            listState.animateScrollToItem(active)
        }
    }

    LazyColumn(state = listState, modifier = modifier) {
        itemsIndexed(lines) { index, line ->
            val isActive = active == index
            Text(
                line.text,
                color = if (isActive) EarixAccent else EarixMuted,
                fontSize = if (isActive) 18.sp else 15.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            )
        }
    }
}
