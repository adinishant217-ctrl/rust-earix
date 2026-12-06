package app.earix.data

/** The categories the original Kotlin Earix search exposed. */
enum class SearchCategory(
    val label: String,
) {
    ALL("All"),
    SONGS("Songs"),
    VIDEOS("Videos"),
    ALBUMS("Albums"),
    ARTISTS("Artists"),
    PLAYLISTS("Playlists"),
    FEATURED_PLAYLISTS("Featured"),
    PODCASTS("Podcasts"),
}

sealed interface SearchItem {
    val key: String
    val category: SearchCategory
    val title: String
    val subtitle: String
    val thumbnailUrl: String?
    val isPlayable: Boolean get() = this is SearchResult
}

/** A playable song or video. The category decides whether it was a song or video result. */
data class SearchResult(
    val videoId: String,
    override val title: String,
    val artist: String,
    val durationMs: Long?,
    override val thumbnailUrl: String?,
    val isVideo: Boolean = false,
) : SearchItem {
    override val category: SearchCategory =
        if (isVideo) SearchCategory.VIDEOS else SearchCategory.SONGS

    override val key: String = "media:${category.name}:$videoId"

    override val subtitle: String
        get() =
            buildList {
                if (artist.isNotBlank()) add(artist)
                durationMs?.let { add(formatDuration(it)) }
                if (isVideo) add("Video")
            }.joinToString(" \u2022 ")
}

data class ArtistSearchResult(
    val browseId: String,
    val name: String,
    override val thumbnailUrl: String?,
) : SearchItem {
    override val key: String = "artist:$browseId"
    override val category: SearchCategory = SearchCategory.ARTISTS
    override val title: String = name
    override val subtitle: String = "Artist"
}

data class AlbumSearchResult(
    val browseId: String,
    override val title: String,
    val artist: String,
    override val thumbnailUrl: String?,
    val year: String? = null,
) : SearchItem {
    override val key: String = "album:$browseId"
    override val category: SearchCategory = SearchCategory.ALBUMS
    override val subtitle: String
        get() =
            buildList {
                if (artist.isNotBlank()) add(artist)
                if (!year.isNullOrBlank()) add(year)
                add("Album")
            }.joinToString(" \u2022 ")
}

enum class PlaylistKind(val label: String) {
    PLAYLIST("Playlist"),
    FEATURED("Featured playlist"),
    PODCAST("Podcast"),
}

data class PlaylistSearchResult(
    val browseId: String,
    override val title: String,
    val author: String,
    override val thumbnailUrl: String?,
    val kind: PlaylistKind = PlaylistKind.PLAYLIST,
    val itemCount: String? = null,
) : SearchItem {
    override val key: String =
        when (kind) {
            PlaylistKind.PLAYLIST -> "playlist:$browseId"
            PlaylistKind.FEATURED -> "featured:$browseId"
            PlaylistKind.PODCAST -> "podcast:$browseId"
        }

    override val category: SearchCategory =
        when (kind) {
            PlaylistKind.PLAYLIST -> SearchCategory.PLAYLISTS
            PlaylistKind.FEATURED -> SearchCategory.FEATURED_PLAYLISTS
            PlaylistKind.PODCAST -> SearchCategory.PODCASTS
        }

    override val subtitle: String
        get() =
            buildList {
                if (author.isNotBlank()) add(author)
                else add("YouTube Music")
                if (!itemCount.isNullOrBlank()) add(itemCount)
                add(kind.label)
            }.joinToString(" \u2022 ")
}

/** Everything one submitted search returned, kept in the original Kotlin Earix order. */
data class SearchBundle(
    val songs: List<SearchResult> = emptyList(),
    val videos: List<SearchResult> = emptyList(),
    val albums: List<AlbumSearchResult> = emptyList(),
    val artists: List<ArtistSearchResult> = emptyList(),
    val playlists: List<PlaylistSearchResult> = emptyList(),
    val featuredPlaylists: List<PlaylistSearchResult> = emptyList(),
    val podcasts: List<PlaylistSearchResult> = emptyList(),
    val failures: List<SearchCategory> = emptyList(),
) {
    val total: Int
        get() =
            songs.size + videos.size + albums.size + artists.size +
                playlists.size + featuredPlaylists.size + podcasts.size

    /**
     * The original "All" list starts with three artists, then songs, videos,
     * albums, playlists, featured playlists and podcasts.
     */
    fun all(): List<SearchItem> =
        buildList {
            addAll(artists.take(3))
            addAll(songs)
            addAll(videos)
            addAll(albums)
            addAll(playlists)
            addAll(featuredPlaylists)
            addAll(podcasts)
        }

    fun items(category: SearchCategory): List<SearchItem> =
        when (category) {
            SearchCategory.ALL -> all()
            SearchCategory.SONGS -> songs
            SearchCategory.VIDEOS -> videos
            SearchCategory.ALBUMS -> albums
            SearchCategory.ARTISTS -> artists
            SearchCategory.PLAYLISTS -> playlists
            SearchCategory.FEATURED_PLAYLISTS -> featuredPlaylists
            SearchCategory.PODCASTS -> podcasts
        }
}

data class SearchSuggestions(
    val queries: List<String> = emptyList(),
    val items: List<SearchItem> = emptyList(),
)

interface MusicSearchRepository {
    suspend fun search(query: String): SearchBundle

    suspend fun suggest(query: String): SearchSuggestions

    /**
     * The `RDAMVM<videoId>` radio entries for a tapped track. Empty when the
     * provider has no radio; failures throw so the caller can fall back to the
     * selected track alone instead of a different one.
     */
    suspend fun radio(videoId: String): List<SearchResult> = emptyList()
}

/** The queue and starting index for a tapped search row. */
data class PlaybackSelection(
    val tracks: List<SearchResult>,
    val index: Int,
)

/**
 * Builds the playable queue from a mixed result list. Artists, albums and
 * playlists are skipped, while duplicate songs keep their own queue slot.
 */
fun playbackSelection(
    items: List<SearchItem>,
    selectedIndex: Int,
): PlaybackSelection? {
    if (selectedIndex !in items.indices) return null
    if (items[selectedIndex] !is SearchResult) return null
    val tracks = items.filterIsInstance<SearchResult>()
    val index = items.take(selectedIndex + 1).count { it is SearchResult } - 1
    if (index !in tracks.indices) return null
    return PlaybackSelection(tracks = tracks, index = index)
}

fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1_000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}
