package app.earix.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.earix.data.ArtistSearchResult
import app.earix.data.SearchCategory
import app.earix.data.SearchItem
import app.earix.data.CatalogueTarget
import app.earix.data.SearchResult
import app.earix.data.catalogueTarget
import app.earix.playback.PlayerViewModel
import app.earix.playback.UiState
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import uniffi.earix_ffi.artworkUrl

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    vm: PlayerViewModel,
    state: UiState,
    contentPadding: PaddingValues,
) {
    val search = state.search
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    var selectedFilter by remember { mutableStateOf(SearchCategory.ALL) }
    var showClearHistory by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var placeholderIndex by remember { mutableStateOf(0) }
    var blockHeightPx by remember { mutableStateOf(0) }
    val blockHeight = with(density) { blockHeightPx.toDp() }
    val history = remember(state.historyRevision) { vm.historyEntries() }
    val bottomDock = contentPadding.calculateBottomPadding()
    val visible =
        remember(search.results, selectedFilter) {
            search.results.items(selectedFilter)
        }

    LaunchedEffect(Unit) { vm.loadSearchRecommendations() }

    val placeholders =
        remember {
            listOf(
                "Search for songs...",
                "Search for artists...",
                "Search for albums...",
                "Search for playlists...",
                "Search for videos...",
                "Search for podcasts...",
            )
        }

    LaunchedEffect(focused) {
        while (!focused) {
            delay(3_000)
            placeholderIndex = (placeholderIndex + 1) % placeholders.size
        }
    }

    fun submit(query: String? = null) {
        if (query != null) vm.onQueryChange(query)
        vm.search()
        focusManager.clearFocus()
    }

    /**
     * A playable row starts its radio; a catalogue row opens its YouTube Music
     * page. This build has no in-app album/artist/playlist/podcast screens, so
     * there is no destination to navigate to inside the app.
     */
    fun activate(item: SearchItem) {
        if (item.isPlayable) {
            vm.playSearchResult(item)
            return
        }
        val target = catalogueTarget(item) ?: return
        // Defence in depth: only the fixed YouTube Music origin is ever opened.
        if (!target.url.startsWith(CatalogueTarget.BASE_URL + "/")) return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target.url)))
        } catch (_: Exception) {
            Toast
                .makeText(
                    context,
                    "No app can open the YouTube Music ${target.kind.label} page.",
                    Toast.LENGTH_LONG,
                ).show()
        }
    }

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = search.searching,
            onRefresh = { vm.refreshSearch() },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                contentPadding =
                    PaddingValues(
                        top = blockHeight + 10.dp,
                        bottom = bottomDock + 20.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
            when {
                search.query.isBlank() -> {
                    if (search.recommendationsLoading) {
                        item { LoadingHeader("Loading recommendations...") }
                        items(5) { ShimmerRow() }
                    }

                    if (search.recommendations.isNotEmpty()) {
                        item { SectionHeader("Recommended for you") }
                        itemsIndexed(
                            search.recommendations,
                            key = { index, item -> "rec-${item.key}-$index" },
                        ) { _, item ->
                            SearchResultRow(item) { activate(item) }
                        }
                    }

                    if (search.recommendationQueries.isNotEmpty()) {
                        item { SectionHeader("Popular searches") }
                        itemsIndexed(
                            search.recommendationQueries,
                            key = { index, query -> "popular-$index-$query" },
                        ) { _, query ->
                            QueryRow(query) { submit(query) }
                        }
                    }

                    if (history.isNotEmpty()) {
                        item {
                            SectionHeader("Recent searches") {
                                TextButton(onClick = { showClearHistory = true }) {
                                    Text("Clear", color = EarixAccentBright, fontSize = 13.sp)
                                }
                            }
                        }
                        itemsIndexed(history, key = { index, query -> "history-$index-$query" }) { _, query ->
                            QueryRow(query) { submit(query) }
                        }
                    }

                    if (!search.recommendationsLoading &&
                        search.recommendations.isEmpty() &&
                        history.isEmpty()
                    ) {
                        item {
                            EmptyMessage(
                                if (search.recommendationsUnavailable) {
                                    "Recommendations are unavailable right now. Type a song, album, artist or playlist."
                                } else {
                                    "Type a song, album, artist, playlist or podcast."
                                },
                            )
                        }
                    }
                }

                search.searching -> {
                    item { LoadingHeader("Searching YouTube Music...") }
                    items(7) { ShimmerRow() }
                }

                search.results.total > 0 -> {
                    search.error?.let { message ->
                        item { InlineError(message) { vm.clearSearchError() } }
                    }
                    if (visible.isEmpty()) {
                        item { EmptyMessage("No ${selectedFilter.label.lowercase()} results for \"${search.query}\".") }
                    } else {
                        itemsIndexed(
                            visible,
                            key = { index, item -> "result-${item.key}-$index" },
                        ) { _, item ->
                            SearchResultRow(item) { activate(item) }
                        }
                    }
                }

                search.submittedQuery != null -> {
                    if (search.error != null) {
                        item { ErrorCard(search.error) { vm.refreshSearch() } }
                    } else {
                        item { EmptyMessage("No results for \"${search.submittedQuery}\".") }
                    }
                }

                else -> {
                    val suggestionItems = search.suggestions.items
                    val suggestionQueries = search.suggestions.queries
                    if (search.suggesting) {
                        item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp), color = EarixAccent) }
                    }
                    if (suggestionQueries.isNotEmpty()) {
                        item { SectionHeader("Suggestions") }
                        itemsIndexed(
                            suggestionQueries,
                            key = { index, query -> "suggestion-$index-$query" },
                        ) { _, query ->
                            QueryRow(query) { submit(query) }
                        }
                    }
                    if (suggestionItems.isNotEmpty()) {
                        item { SectionHeader("Recommended") }
                        itemsIndexed(
                            suggestionItems,
                            key = { index, item -> "suggested-${item.key}-$index" },
                        ) { _, item ->
                            SearchResultRow(item) { activate(item) }
                        }
                    }
                    if (suggestionQueries.isEmpty() && suggestionItems.isEmpty() && !search.suggesting) {
                        item { EmptyMessage("Press Search to look for \"${search.query}\".") }
                    }
                }
            }
            }
        }

        Column(
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .onGloballyPositioned { blockHeightPx = it.size.height }
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 16.dp)
                    .padding(top = 10.dp, bottom = 8.dp),
        ) {
            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                glow = 16.dp,
            ) {
                OutlinedTextField(
                    value = search.query,
                    onValueChange = { vm.onQueryChange(it) },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focused = it.isFocused },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 15.sp),
                    placeholder = {
                        Crossfade(
                            targetState = placeholderIndex,
                            animationSpec = tween(450),
                            label = "searchPlaceholder",
                        ) { index ->
                            Text(
                                text = placeholders[index],
                                color = EarixMuted,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = EarixAccentBright.copy(alpha = 0.85f),
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (search.submittedQuery != null && search.query.isNotBlank()) {
                                IconButton(onClick = { vm.refreshSearch() }) {
                                    Icon(
                                        Icons.Rounded.Refresh,
                                        contentDescription = "Refresh results",
                                        tint = EarixMuted,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            if (search.query.isNotBlank()) {
                                IconButton(onClick = { vm.clearSearch() }) {
                                    Icon(
                                        Icons.Rounded.Clear,
                                        contentDescription = "Clear search",
                                        tint = EarixMuted,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            IconButton(onClick = { submit() }) {
                                Icon(
                                    Icons.Rounded.Search,
                                    contentDescription = "Search",
                                    tint = EarixAccentBright,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    colors =
                        OutlinedTextFieldDefaults.colors(
                            focusedTextColor = EarixText,
                            unfocusedTextColor = EarixText,
                            cursorColor = EarixAccent,
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                        ),
                )
            }

            if (search.results.total > 0 || search.searching) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                ) {
                    items(SearchCategory.entries.toList(), key = { it.name }) { category ->
                        FilterChip(
                            selected = selectedFilter == category,
                            onClick = { selectedFilter = category },
                            label = { Text(category.label, fontSize = 12.sp) },
                            colors =
                                FilterChipDefaults.filterChipColors(
                                    containerColor = Color(0x12FFFFFF),
                                    labelColor = EarixMuted,
                                    selectedContainerColor = EarixAccent.copy(alpha = 0.28f),
                                    selectedLabelColor = EarixText,
                                ),
                        )
                    }
                }
            }
        }
    }

    if (showClearHistory) {
        AlertDialog(
            onDismissRequest = { showClearHistory = false },
            title = { Text("Clear search history?", color = EarixText) },
            text = { Text("This removes all recent searches from this device.", color = EarixMuted) },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.clearHistory()
                        showClearHistory = false
                    },
                ) { Text("Clear", color = EarixDanger) }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistory = false }) {
                    Text("Cancel", color = EarixMuted)
                }
            },
        )
    }
}

@Composable
private fun SectionHeader(
    title: String,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = EarixMuted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        action?.invoke()
    }
}

@Composable
private fun LoadingHeader(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = EarixMuted, fontSize = 13.sp)
    }
}

@Composable
private fun QueryRow(
    query: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = EarixMuted,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = query,
            color = EarixText,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SearchResultRow(
    item: SearchItem,
    onClick: () -> Unit,
) {
    val target = catalogueTarget(item)
    val actionable = item.isPlayable || target != null
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x0DFFFFFF))
                .then(
                    if (actionable) {
                        Modifier.clickable(
                            onClickLabel = if (item.isPlayable) "Play" else "Open ${target?.kind?.label.orEmpty()}",
                            role = Role.Button,
                            onClick = onClick,
                        )
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model =
                item.thumbnailUrl
                    ?: (item as? SearchResult)?.let { artworkUrl(it.videoId) },
            contentDescription = null,
            modifier =
                Modifier
                    .size(54.dp)
                    .clip(if (item is ArtistSearchResult) CircleShape else RoundedCornerShape(12.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.title,
                color = EarixText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium,
                fontSize = 15.sp,
            )
            if (item.subtitle.isNotBlank()) {
                Text(
                    text = item.subtitle,
                    color = EarixMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (item.isPlayable) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Play",
                tint = EarixAccentBright,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun EmptyMessage(text: String) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 42.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = EarixMuted,
            fontSize = 14.sp,
        )
    }
}

@Composable
private fun InlineError(
    message: String,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message,
            color = EarixDanger,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onDismiss) {
            Text("Dismiss", color = EarixAccentBright, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ErrorCard(
    message: String,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            color = EarixDanger,
            fontSize = 14.sp,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onRetry) {
            Text("Retry", color = EarixAccentBright)
        }
    }
}

@Composable
private fun ShimmerRow() {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x08FFFFFF))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(54.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x14FFFFFF)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth(0.65f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(Color(0x14FFFFFF)))
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(0.4f).height(11.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x0DFFFFFF)))
        }
    }
}
