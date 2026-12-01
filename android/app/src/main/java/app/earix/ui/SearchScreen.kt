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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import app.earix.data.SearchResult
import app.earix.playback.PlayerViewModel
import app.earix.playback.UiState
import coil.compose.AsyncImage
import uniffi.earix_ffi.artworkUrl

/**
 * Search lives on its own destination and keeps the existing YouTube Music
 * search path: the query and results still come from [PlayerViewModel] and the
 * extractor behind it, and tapping a row still hands off to the Rust queue.
 *
 * This screen is only reachable from the dock's Search item. It is never the
 * start destination.
 */
@Composable
fun SearchScreen(vm: PlayerViewModel, state: UiState, contentPadding: PaddingValues) {
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val focusManager = LocalFocusManager.current

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = topInset + 14.dp)
            .padding(horizontal = 20.dp)
            .padding(bottom = contentPadding.calculateBottomPadding()),
    ) {
        Text(
            text = "Search",
            color = EarixText,
            fontSize = 26.sp,
            fontWeight = FontWeight.Light,
            letterSpacing = 0.4.sp,
        )
        Spacer(Modifier.height(14.dp))

        OutlinedTextField(
            value = state.query,
            onValueChange = { vm.onQueryChange(it) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(26.dp),
            placeholder = { Text("Songs, albums, artists", color = EarixMuted, fontSize = 14.sp) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = EarixAccentBright.copy(alpha = 0.8f),
                    modifier = Modifier.size(20.dp),
                )
            },
            trailingIcon = {
                TextButton(onClick = {
                    vm.search()
                    focusManager.clearFocus()
                }) {
                    Text("Go", color = EarixAccentBright, fontSize = 14.sp)
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                vm.search()
                focusManager.clearFocus()
            }),
            colors =
                OutlinedTextFieldDefaults.colors(
                    focusedTextColor = EarixText,
                    unfocusedTextColor = EarixText,
                    cursorColor = EarixAccent,
                    focusedBorderColor = EarixAccent.copy(alpha = 0.65f),
                    unfocusedBorderColor = Color(0x33C4B5FD),
                    focusedContainerColor = Color(0x1AFFFFFF),
                    unfocusedContainerColor = Color(0x12FFFFFF),
                ),
        )

        Spacer(Modifier.height(14.dp))

        if (state.searching) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(2.dp)),
                color = EarixAccent,
                trackColor = Color(0x1AFFFFFF),
            )
            Spacer(Modifier.height(14.dp))
        }

        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                state.results.isEmpty() && !state.searching ->
                    Text(
                        text = state.error ?: "Search for a song, album or artist.",
                        color = if (state.error != null) EarixDanger else EarixMuted,
                        fontSize = 14.sp,
                    )

                else ->
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        contentPadding = PaddingValues(bottom = 12.dp),
                    ) {
                        itemsIndexed(state.results) { index, item ->
                            ResultRow(item) { vm.playFromResults(index) }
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
}

@Composable
private fun ResultRow(item: SearchResult, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x0DFFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = item.thumbnailUrl ?: artworkUrl(item.videoId),
            contentDescription = null,
            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)),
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
            Text(
                text = item.artist,
                color = EarixMuted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
