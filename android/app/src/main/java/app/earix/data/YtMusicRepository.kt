package app.earix.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeMusicSearchExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

sealed interface SearchItem {
    val key: String
}

data class SearchResult(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long?,
    val thumbnailUrl: String?,
    val isVideo: Boolean = false,
) : SearchItem {
    override val key: String = "media:$videoId"
}

data class ArtistSearchResult(
    val browseId: String,
    val name: String,
    val thumbnailUrl: String?,
) : SearchItem {
    override val key: String = "artist:$browseId"
}

data class PlaylistSearchResult(
    val browseId: String,
    val title: String,
    val author: String,
    val thumbnailUrl: String?,
) : SearchItem {
    override val key: String = "playlist:$browseId"
}

class YtMusicRepository {

    suspend fun search(query: String): List<SearchItem> =
        withContext(Dispatchers.IO) {
            if (query.isBlank()) return@withContext emptyList()
            val service = ServiceList.YouTube
            val handler = service.searchQHFactory.fromQuery(query.trim(), emptyList(), emptyList())
            val extractor = YoutubeMusicSearchExtractor(service, handler)
            extractor.fetchPage()
            val page = extractor.initialPage
            page.items.mapNotNull { item ->
                when (item) {
                    is StreamInfoItem -> {
                        val id = videoIdOf(item.url) ?: return@mapNotNull null
                        SearchResult(
                            videoId = id,
                            title = item.name ?: return@mapNotNull null,
                            artist = item.uploaderName.orEmpty(),
                            durationMs = item.duration.takeIf { it > 0 }?.times(1000),
                            thumbnailUrl = item.thumbnails.lastOrNull()?.url,
                            isVideo = item.streamType != StreamType.AUDIO_STREAM,
                        )
                    }
                    is ChannelInfoItem -> {
                        val id = item.url.substringAfterLast('/').takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        ArtistSearchResult(
                            browseId = id,
                            name = item.name ?: return@mapNotNull null,
                            thumbnailUrl = item.thumbnails.lastOrNull()?.url,
                        )
                    }
                    is PlaylistInfoItem -> {
                        val id = playlistIdOf(item.url) ?: return@mapNotNull null
                        PlaylistSearchResult(
                            browseId = id,
                            title = item.name ?: return@mapNotNull null,
                            author = item.uploaderName.orEmpty(),
                            thumbnailUrl = item.thumbnails.lastOrNull()?.url,
                        )
                    }
                    else -> null
                }
            }
        }

    suspend fun suggest(query: String): List<String> =
        withContext(Dispatchers.IO) {
            if (query.isBlank()) return@withContext emptyList()
            runCatching {
                val extractor = ServiceList.YouTube.suggestionExtractor
                extractor.suggestionList(query.trim())
            }.getOrDefault(emptyList())
        }

    private fun playlistIdOf(url: String): String? {
        val uri = runCatching { java.net.URI(url) }.getOrNull()
        val query = uri?.query
        val fromQuery = query
            ?.split('&')
            ?.firstOrNull { it.startsWith("list=") }
            ?.substringAfter('=')
            ?.trim()
        val fromPath = uri?.path?.trimEnd('/')?.substringAfterLast('/')
        val candidate = (fromQuery ?: fromPath).orEmpty()
        return candidate.takeIf { it.isNotBlank() && it.matches(Regex("[A-Za-z0-9_-]{4,}")) }
    }

    private fun videoIdOf(url: String): String? {
        val fromQuery =
            url.substringAfter("v=", "").substringBefore('&').takeIf { it.length == 11 }
        if (fromQuery != null) return fromQuery
        val last = url.trimEnd('/').substringAfterLast('/')
        return last.takeIf { it.length == 11 && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }
    }
}
