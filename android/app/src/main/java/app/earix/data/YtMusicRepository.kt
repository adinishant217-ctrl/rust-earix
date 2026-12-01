package app.earix.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem

data class SearchResult(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long?,
    val thumbnailUrl: String?,
)

/**
 * Catalogue access. Search goes through the extractor's own service definition,
 * so results are the same catalogue the reference app shows, with no separate
 * "music API" invented on top.
 */
class YtMusicRepository {

    suspend fun search(query: String): List<SearchResult> =
        withContext(Dispatchers.IO) {
            if (query.isBlank()) return@withContext emptyList()
            val extractor = ServiceList.YouTube.getSearchExtractor(query.trim())
            extractor.fetchPage()
            extractor.initialPage.items
                .filterIsInstance<StreamInfoItem>()
                .mapNotNull { item ->
                    val id = videoIdOf(item.url) ?: return@mapNotNull null
                    SearchResult(
                        videoId = id,
                        title = item.name ?: return@mapNotNull null,
                        artist = item.uploaderName.orEmpty(),
                        durationMs = item.duration.takeIf { it > 0 }?.times(1000),
                        thumbnailUrl = item.thumbnails.lastOrNull()?.url,
                    )
                }
        }

    private fun videoIdOf(url: String): String? {
        val fromQuery =
            url.substringAfter("v=", "").substringBefore('&').takeIf { it.length == 11 }
        if (fromQuery != null) return fromQuery
        val last = url.trimEnd('/').substringAfterLast('/')
        return last.takeIf { it.length == 11 && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }
    }
}
