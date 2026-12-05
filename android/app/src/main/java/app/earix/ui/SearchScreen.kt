package app.earix.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.earix.data.ArtistSearchResult
import app.earix.data.PlaylistSearchResult
import app.earix.data.SearchItem
import app.earix.data.SearchResult
import app.earix.playback.PlayerViewModel
import app.earix.playback.UiState
import coil.compose.AsyncImage
import uniffi.earix_ffi.artworkUrl

enum class SearchFilter(val label: String) {
    ALL("All"),
    SONGS("Songs"),
    VIDEOS("Videos"),
    ARTISTS("Artists"),
    PLAYLISTS("Playlists"),
}

@Composable
fun SearchScreen(vm: PlayerViewModel, state: UiState, contentPadding: PaddingValues) {
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val focusManager = LocalFocusManager.current
    var selectedFilter by remember { mutableStateOf(SearchFilter.ALL) }
    var showClearHistory by remember { mutableStateOf(false) }
    val history = remember(state.historyRevision) { vm.historyEntries() }

    val hasResults = state.results.isNotEmpty()
    val availableFilters = remember(state.results) {
        val types = mutableSetOf<SearchFilter>()
        types += SearchFilter.ALL
        state.results.forEach { item ->
            when (item) {
                is SearchResult -> if (item.isVideo) types += SearchFilter.VIDEOS else types += SearchFilter.SONGS
                is ArtistSearchResult -> types += SearchFilter.ARTISTS
                is PlaylistSearchResult -> types += SearchFilter.PLAYLISTS
            }
        }
        SearchFilter.values().filter { it in types }
    }
    if (selectedFilter !in availableFilters) selectedFilter = SearchFilter.ALL

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = topInset + 14.dp)
            .padding(horizontal = 16.dp)
            .padding(bottom = contentPadding.calculateBottomPadding()),
    ) {
        Text(
            text = "Search",
            color = EarixText,
            fontSize = 26.sp,
            fontWeight = FontWeight.Light,
            letterSpacing = 0.4.sp,
        )
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = state.query,
            onValueChange = { vm.onQueryChange(it) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(26.dp),
            placeholder = { Text("Songs, albums, artists", color = EarixMuted, fontSize = 14.sp) },
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = EarixAccentBright.copy(alpha = 0.8f), modifier = Modifier.size(20.dp))
            },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.query.isNotBlank()) {
                        IconButton(onClick = { vm.onQueryChange("") }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "Clear", tint = EarixMuted, modifier = Modifier.size(18.dp))
                        }
                    }
                    TextButton(onClick = {
                        vm.search()
                        focusManager.clearFocus()
                    }) { Text("Go", color = EarixAccentBright, fontSize = 14.sp) }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                vm.search()
                focusManager.clearFocus()
            }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = EarixText,
                unfocusedTextColor = EarixText,
                cursorColor = EarixAccent,
                focusedBorderColor = EarixAccent.copy(alpha = 0.65f),
                unfocusedBorderColor = Color(0x33C4B5FD),
                focusedContainerColor = Color(0x1AFFFFFF),
                unfocusedContainerColor = Color(0x12FFFFFF),
            ),
        )

        Spacer(Modifier.height(12.dp))

        if (state.searching || state.suggesting) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(2.dp)),
                color = EarixAccent,
                trackColor = Color(0x1AFFFFFF),
            )
            Spacer(Modifier.height(8.dp))
        }

        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                state.query.isBlank() -> {
                    if (history.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Search for a song, album or artist.", color = EarixMuted, fontSize = 14.sp)
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Recent searches", color = EarixMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                TextButton(onClick = { showClearHistory = true }) {
                                    Text("Clear", color = EarixAccentBright, fontSize = 13.sp)
                                }
                            }
                            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                itemsIndexed(history, key = { i, _ -> "hist-$i" }) { _, q ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                vm.onQueryChange(q)
                                                vm.search()
                                                focusManager.clearFocus()
                                            }
                                            .padding(horizontal = 10.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Rounded.Search, contentDescription = null, tint = EarixMuted, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(10.dp))
                                        Text(q, color = EarixText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }

                !hasResults && state.suggestions.isNotEmpty() -> {
                    Column(Modifier.fillMaxSize()) {
                        Text("Suggestions", color = EarixMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 6.dp))
                        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            itemsIndexed(state.suggestions, key = { i, s -> "sug-$i-$s" }) { _, suggestion ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            vm.onQueryChange(suggestion)
                                            vm.search()
                                            focusManager.clearFocus()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.Search, contentDescription = null, tint = EarixMuted, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Text(suggestion, color = EarixText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }

                else -> {
                    Column(Modifier.fillMaxSize()) {
                        if (hasResults) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(bottom = 8.dp),
                            ) {
                                items(availableFilters, key = { it.name }) { filter ->
                                    FilterChip(
                                        selected = selectedFilter == filter,
                                        onClick = { selectedFilter = filter },
                                        label = { Text(filter.label, fontSize = 13.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            containerColor = Color(0x12FFFFFF),
                                            labelColor = EarixMuted,
                                            selectedContainerColor = EarixAccent.copy(alpha = 0.25f),
                                            selectedLabelColor = EarixText,
                                        ),
                                    )
                                }
                            }
                        }

                        if (state.searching) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("Searching...", color = EarixMuted, fontSize = 14.sp)
                            }
                        } else if (!hasResults) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = state.error ?: "No results.",
                                    color = if (state.error != null) EarixDanger else EarixMuted,
                                    fontSize = 14.sp,
                                )
                            }
                        } else {
                            val visibleResults =
                                state.results.mapIndexedNotNull { index, item ->
                                    val matches =
                                        when (selectedFilter) {
                                            SearchFilter.ALL -> true
                                            SearchFilter.SONGS -> item is SearchResult && !item.isVideo
                                            SearchFilter.VIDEOS -> item is SearchResult && item.isVideo
                                            SearchFilter.ARTISTS -> item is ArtistSearchResult
                                            SearchFilter.PLAYLISTS -> item is PlaylistSearchResult
                                        }
                                    if (matches) index to item else null
                                }
                            LazyColumn(
                                Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                contentPadding = PaddingValues(bottom = 12.dp),
                            ) {
                                items(
                                    visibleResults,
                                    key = { "${it.first}-${it.second.key}" },
                                ) { (originalIndex, item) ->
                                    SearchResultRow(item) {
                                        if (item is SearchResult) vm.playFromResults(originalIndex)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        state.error?.takeIf { state.results.isNotEmpty() }?.let { message ->
            Text(
                text = message,
                color = EarixDanger,
                fontSize = 13.sp,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
    }

    if (showClearHistory) {
        AlertDialog(
            onDismissRequest = { showClearHistory = false },
            title = { Text("Clear search history?", color = EarixText) },
            text = { Text("This removes all recent searches from this device.", color = EarixMuted) },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearHistory()
                    showClearHistory = false
                }) { Text("Clear", color = EarixDanger) }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistory = false }) { Text("Cancel", color = EarixMuted) }
            },
        )
    }
}

@Composable
private fun SearchResultRow(item: SearchItem, onClick: () -> Unit) {
    val clickable = item is SearchResult
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x0DFFFFFF))
            .then(if (clickable) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = when (item) {
                is SearchResult -> item.thumbnailUrl ?: artworkUrl(item.videoId)
                is ArtistSearchResult -> item.thumbnailUrl
                is PlaylistSearchResult -> item.thumbnailUrl
            },
            contentDescription = null,
            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = when (item) {
                    is SearchResult -> item.title
                    is ArtistSearchResult -> item.name
                    is PlaylistSearchResult -> item.title
                },
                color = EarixText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium,
                fontSize = 15.sp,
            )
            Text(
                text = when (item) {
                    is SearchResult -> item.artist + if (item.isVideo) "  •  Video" else ""
                    is ArtistSearchResult -> "Artist"
                    is PlaylistSearchResult -> item.author + "  •  Playlist"
                },
                color = EarixMuted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
