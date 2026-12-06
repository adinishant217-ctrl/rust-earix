package app.earix.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper

/**
 * YouTube Music catalogue search.
 *
 * The original Kotlin Earix used YouTube Music's WEB_REMIX InnerTube endpoint and
 * a separate search per category. This class does the same: the same endpoint,
 * the same category params, the same response fields. That is why the old
 * simplified implementation failed: it handed a YouTube Music extractor no
 * category filter, and that extractor requires one before it can even choose a
 * `params` value.
 */
class YtMusicRepository : MusicSearchRepository {

    override suspend fun search(query: String): SearchBundle =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext SearchBundle()

            coroutineScope {
                val songs = async { attempt { searchCategory(q, SearchCategory.SONGS).filterIsInstance<SearchResult>() } }
                val videos = async { attempt { searchCategory(q, SearchCategory.VIDEOS).filterIsInstance<SearchResult>() } }
                val albums = async { attempt { searchCategory(q, SearchCategory.ALBUMS).filterIsInstance<AlbumSearchResult>() } }
                val artists = async { attempt { searchCategory(q, SearchCategory.ARTISTS).filterIsInstance<ArtistSearchResult>() } }
                val playlists = async { attempt { searchCategory(q, SearchCategory.PLAYLISTS).filterIsInstance<PlaylistSearchResult>() } }
                val featured = async { attempt { searchCategory(q, SearchCategory.FEATURED_PLAYLISTS).filterIsInstance<PlaylistSearchResult>() } }
                val podcasts = async { attempt { searchCategory(q, SearchCategory.PODCASTS).filterIsInstance<PlaylistSearchResult>() } }

                val songOutcome = songs.await()
                val videoOutcome = videos.await()
                val albumOutcome = albums.await()
                val artistOutcome = artists.await()
                val playlistOutcome = playlists.await()
                val featuredOutcome = featured.await()
                val podcastOutcome = podcasts.await()

                val outcomes =
                    listOf(
                        SearchCategory.SONGS to songOutcome.error,
                        SearchCategory.VIDEOS to videoOutcome.error,
                        SearchCategory.ALBUMS to albumOutcome.error,
                        SearchCategory.ARTISTS to artistOutcome.error,
                        SearchCategory.PLAYLISTS to playlistOutcome.error,
                        SearchCategory.FEATURED_PLAYLISTS to featuredOutcome.error,
                        SearchCategory.PODCASTS to podcastOutcome.error,
                    )

                // Every category failing is a search failure, never an empty success.
                if (outcomes.all { it.second != null }) {
                    throw outcomes.firstNotNullOf { it.second }
                }

                SearchBundle(
                    songs = songOutcome.items,
                    videos = videoOutcome.items,
                    albums = albumOutcome.items,
                    artists = artistOutcome.items,
                    playlists = playlistOutcome.items,
                    featuredPlaylists = featuredOutcome.items,
                    podcasts = podcastOutcome.items,
                    failures = outcomes.filter { it.second != null }.map { it.first },
                )
            }
        }

    override suspend fun suggest(query: String): SearchSuggestions =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext SearchSuggestions()

            val root = post("music/get_search_suggestions", baseBody().put("input", q))
            val sections = root.optJSONArray("contents") ?: return@withContext SearchSuggestions()
            val queries = mutableListOf<String>()
            val items = mutableListOf<SearchItem>()

            for (i in 0 until sections.length()) {
                val contents =
                    sections
                        .optJSONObject(i)
                        ?.optJSONObject("searchSuggestionsSectionRenderer")
                        ?.optJSONArray("contents")
                        ?: continue
                for (j in 0 until contents.length()) {
                    val content = contents.optJSONObject(j) ?: continue
                    content.optJSONObject("searchSuggestionRenderer")?.let { renderer ->
                        val text =
                            renderer
                                .optJSONObject("suggestion")
                                ?.optJSONArray("runs")
                                ?.texts()
                                ?.joinToString("")
                                ?.trim()
                                .orEmpty()
                        if (text.isNotBlank()) queries += text
                    }
                    content.optJSONObject("musicResponsiveListItemRenderer")?.let { renderer ->
                        parseSuggestionItem(renderer)?.let(items::add)
                    }
                }
            }

            SearchSuggestions(
                queries = queries.distinct(),
                items = items.distinctBy { it.key },
            )
        }

    override suspend fun radio(videoId: String): List<SearchResult> =
        withContext(Dispatchers.IO) {
            val id = videoId.trim()
            val playlistId = radioPlaylistId(id) ?: return@withContext emptyList()
            val body =
                baseBody()
                    .put("videoId", id)
                    .put("playlistId", playlistId)
                    .put("isAudioOnly", true)
                    .put("enablePersistentPlaylistPanel", true)
                    .put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
            val root = post("next", body)
            radioPanelItems(root)
                .mapNotNull(::parseRadioItem)
                .distinctBy { it.videoId }
                .take(RADIO_QUEUE_LIMIT)
        }

    // ---------------------------------------------------------------------
    // Search
    // ---------------------------------------------------------------------

    private fun searchCategory(
        query: String,
        category: SearchCategory,
    ): List<SearchItem> {
        val params = SEARCH_PARAMS[category] ?: return emptyList()
        val root = post("search", baseBody().put("query", query).put("params", params))
        return responsiveItems(root).mapNotNull { renderer -> parseSearchItem(renderer, category) }
    }

    private fun parseSearchItem(
        renderer: JSONObject,
        category: SearchCategory,
    ): SearchItem? {
        val flex = renderer.optJSONArray("flexColumns") ?: JSONArray()
        val title = runs(flex, 0).joinToString("").trim()
        if (title.isBlank()) return null
        val segments = segments(runs(flex, 1))
        val artwork = thumbnail(renderer)

        return when (category) {
            SearchCategory.SONGS,
            SearchCategory.VIDEOS,
            -> {
                val videoId = videoId(renderer) ?: return null
                val (artist, duration) = mediaDetail(segments)
                SearchResult(
                    videoId = videoId,
                    title = title,
                    artist = artist,
                    durationMs = duration,
                    thumbnailUrl = artwork,
                    isVideo = category == SearchCategory.VIDEOS,
                )
            }

            SearchCategory.ALBUMS -> {
                val browseId = browseId(renderer) ?: return null
                AlbumSearchResult(
                    browseId = browseId,
                    title = title,
                    artist = firstMeaningfulSegment(segments),
                    thumbnailUrl = artwork,
                    year = year(segments),
                )
            }

            SearchCategory.ARTISTS -> {
                val browseId = browseId(renderer) ?: return null
                ArtistSearchResult(
                    browseId = browseId,
                    name = title,
                    thumbnailUrl = artwork,
                )
            }

            SearchCategory.PLAYLISTS -> {
                val browseId = browseId(renderer)?.removePrefix("VL") ?: return null
                PlaylistSearchResult(
                    browseId = browseId,
                    title = title,
                    author = firstMeaningfulSegment(segments),
                    thumbnailUrl = artwork,
                    kind = PlaylistKind.PLAYLIST,
                    itemCount = itemCount(segments),
                )
            }

            SearchCategory.FEATURED_PLAYLISTS -> {
                val browseId = browseId(renderer)?.removePrefix("VL") ?: return null
                PlaylistSearchResult(
                    browseId = browseId,
                    title = title,
                    author = firstMeaningfulSegment(segments),
                    thumbnailUrl = artwork,
                    kind = PlaylistKind.FEATURED,
                    itemCount = itemCount(segments),
                )
            }

            SearchCategory.PODCASTS -> {
                val browseId = browseId(renderer) ?: return null
                PlaylistSearchResult(
                    browseId = browseId,
                    title = title,
                    author = firstMeaningfulSegment(segments),
                    thumbnailUrl = artwork,
                    kind = PlaylistKind.PODCAST,
                    itemCount = itemCount(segments),
                )
            }

            SearchCategory.ALL -> null
        }
    }

    // ---------------------------------------------------------------------
    // Suggestions
    // ---------------------------------------------------------------------

    private fun parseSuggestionItem(renderer: JSONObject): SearchItem? {
        val flex = renderer.optJSONArray("flexColumns") ?: JSONArray()
        val title = runs(flex, 0).joinToString("").trim()
        if (title.isBlank()) return null
        val segments = segments(runs(flex, 1))
        val artwork = thumbnail(renderer)

        val id = videoId(renderer)
        if (id != null) {
            val type = musicVideoType(renderer)
            val (artist, duration) = mediaDetail(segments)
            return SearchResult(
                videoId = id,
                title = title,
                artist = artist,
                durationMs = duration,
                thumbnailUrl = artwork,
                isVideo = type != null && type != "MUSIC_VIDEO_TYPE_ATV",
            )
        }

        val browse = browseId(renderer) ?: return null
        val pageType = pageType(renderer)
        return when {
            pageType == "MUSIC_PAGE_TYPE_ARTIST" || browse.startsWith("UC") ->
                ArtistSearchResult(browseId = browse, name = title, thumbnailUrl = artwork)

            pageType == "MUSIC_PAGE_TYPE_ALBUM" || browse.startsWith("MPRE") ->
                AlbumSearchResult(
                    browseId = browse,
                    title = title,
                    artist = firstMeaningfulSegment(segments),
                    thumbnailUrl = artwork,
                    year = year(segments),
                )

            pageType == "MUSIC_PAGE_TYPE_PODCAST" || browse.startsWith("MPSPPL") ->
                PlaylistSearchResult(
                    browseId = browse,
                    title = title,
                    author = firstMeaningfulSegment(segments),
                    thumbnailUrl = artwork,
                    kind = PlaylistKind.PODCAST,
                    itemCount = itemCount(segments),
                )

            pageType == "MUSIC_PAGE_TYPE_PLAYLIST" ||
                browse.startsWith("VL") ||
                browse.startsWith("PL") ->
                PlaylistSearchResult(
                    browseId = browse.removePrefix("VL"),
                    title = title,
                    author = firstMeaningfulSegment(segments),
                    thumbnailUrl = artwork,
                    kind = PlaylistKind.PLAYLIST,
                    itemCount = itemCount(segments),
                )

            else -> null
        }
    }

    // ---------------------------------------------------------------------
    // Radio
    // ---------------------------------------------------------------------

    /** The playlist panel of the `next` response, wherever YouTube places it. */
    private fun radioPanelItems(root: JSONObject): List<JSONObject> {
        val tabs =
            root
                .optJSONObject("contents")
                ?.optJSONObject("singleColumnMusicWatchNextResultsRenderer")
                ?.optJSONObject("tabbedRenderer")
                ?.optJSONObject("watchNextTabbedResultsRenderer")
                ?.optJSONArray("tabs")
                ?: return emptyList()

        for (i in 0 until tabs.length()) {
            val contents =
                tabs
                    .optJSONObject(i)
                    ?.optJSONObject("tabRenderer")
                    ?.optJSONObject("content")
                    ?.optJSONObject("musicQueueRenderer")
                    ?.optJSONObject("content")
                    ?.optJSONObject("playlistPanelRenderer")
                    ?.optJSONArray("contents")
                    ?: continue
            return (0 until contents.length()).mapNotNull { index ->
                contents.optJSONObject(index)?.optJSONObject("playlistPanelVideoRenderer")
            }
        }
        return emptyList()
    }

    private fun parseRadioItem(renderer: JSONObject): SearchResult? {
        val id = renderer.optString("videoId").takeIf { it.isNotBlank() } ?: return null
        val title =
            renderer
                .optJSONObject("title")
                ?.optJSONArray("runs")
                ?.texts()
                ?.joinToString("")
                ?.trim()
                .orEmpty()
        if (title.isBlank()) return null

        val byline =
            renderer.optJSONObject("longBylineText")?.optJSONArray("runs")?.texts().orEmpty() +
                renderer.optJSONObject("shortBylineText")?.optJSONArray("runs")?.texts().orEmpty()
        val artist =
            byline
                .joinToString("")
                .split("\u2022")
                .firstOrNull()
                ?.trim()
                .orEmpty()
        val length =
            renderer
                .optJSONObject("lengthText")
                ?.optJSONArray("runs")
                ?.texts()
                ?.joinToString("")
                .orEmpty()
        val videoType =
            renderer
                .optJSONObject("navigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optJSONObject("watchEndpointMusicSupportedConfigs")
                ?.optJSONObject("watchEndpointMusicConfig")
                ?.optString("musicVideoType")
                ?.takeIf { it.isNotBlank() }
        val artwork =
            renderer
                .optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
                ?.let { thumbnails ->
                    thumbnails
                        .optJSONObject(thumbnails.length() - 1)
                        ?.optString("url")
                        ?.takeIf { it.isNotBlank() }
                }

        return SearchResult(
            videoId = id,
            title = title,
            artist = artist,
            durationMs = parseDurationMs(length),
            thumbnailUrl = artwork,
            isVideo = videoType != null && videoType != "MUSIC_VIDEO_TYPE_ATV",
        )
    }

    // ---------------------------------------------------------------------
    // InnerTube request
    // ---------------------------------------------------------------------

    private fun post(
        endpoint: String,
        body: JSONObject,
    ): JSONObject {
        val request =
            Request
                .Builder()
                .url("$BASE_URL/youtubei/v1/$endpoint?prettyPrint=false")
                .post(body.toString().toRequestBody(JSON))
                .header("Content-Type", "application/json")
                .header("Origin", BASE_URL)
                .header("Referer", BASE_URL)
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", clientVersion)
                .header("User-Agent", USER_AGENT)
                .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("YouTube Music request failed (HTTP ${response.code})")
            }
            val text = response.body?.string().orEmpty()
            if (text.isBlank()) throw IOException("YouTube Music returned an empty response")
            return JSONObject(text)
        }
    }

    private fun baseBody(): JSONObject =
        JSONObject().apply {
            put(
                "context",
                JSONObject().apply {
                    put(
                        "client",
                        JSONObject().apply {
                            put("clientName", "WEB_REMIX")
                            put("clientVersion", clientVersion)
                            put("hl", "en-GB")
                            put("gl", "US")
                            put("platform", "DESKTOP")
                            put("utcOffsetMinutes", 0)
                        },
                    )
                    put(
                        "request",
                        JSONObject().apply {
                            put("internalExperimentFlags", JSONArray())
                            put("useSsl", true)
                        },
                    )
                    put("user", JSONObject().put("lockedSafetyMode", false))
                },
            )
        }

    private val client: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private val clientVersion: String by lazy {
        runCatching { YoutubeParsingHelper.getYoutubeMusicClientVersion() }
            .getOrDefault(FALLBACK_CLIENT_VERSION)
    }

    // ---------------------------------------------------------------------
    // JSON helpers
    // ---------------------------------------------------------------------

    private fun responsiveItems(root: JSONObject): List<JSONObject> {
        val tabs =
            root
                .optJSONObject("contents")
                ?.optJSONObject("tabbedSearchResultsRenderer")
                ?.optJSONArray("tabs")
                ?: return emptyList()
        val sections =
            tabs
                .optJSONObject(0)
                ?.optJSONObject("tabRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents")
                ?: return emptyList()

        val items = mutableListOf<JSONObject>()
        for (i in 0 until sections.length()) {
            val shelf = sections.optJSONObject(i)?.optJSONObject("musicShelfRenderer") ?: continue
            val contents = shelf.optJSONArray("contents") ?: continue
            for (j in 0 until contents.length()) {
                contents
                    .optJSONObject(j)
                    ?.optJSONObject("musicResponsiveListItemRenderer")
                    ?.let(items::add)
            }
        }
        return items
    }

    private fun runs(
        flex: JSONArray,
        index: Int,
    ): List<String> {
        val array =
            flex
                .optJSONObject(index)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
                ?.optJSONArray("runs")
                ?: return emptyList()
        return array.texts()
    }

    private fun JSONArray.texts(): List<String> =
        (0 until length()).mapNotNull { index ->
            optJSONObject(index)?.optString("text")?.takeIf { it.isNotEmpty() }
        }

    private fun segments(runs: List<String>): List<List<String>> {
        if (runs.isEmpty()) return emptyList()
        val result = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        for (text in runs) {
            if (text.trim() == "\u2022") {
                if (current.isNotEmpty()) result += current
                current = mutableListOf()
            } else {
                current += text
            }
        }
        if (current.isNotEmpty()) result += current
        return result
    }

    private fun firstMeaningfulSegment(segments: List<List<String>>): String =
        segments
            .map { it.joinToString("").trim() }
            .firstOrNull { text ->
                text.isNotBlank() &&
                    text.lowercase() !in MEDIA_LABELS &&
                    !text.lowercase().endsWith("plays") &&
                    !text.lowercase().endsWith("views") &&
                    !text.lowercase().contains("audience") &&
                    !text.matches(DURATION_REGEX)
            }.orEmpty()

    private fun mediaDetail(segments: List<List<String>>): Pair<String, Long?> {
        var artist = ""
        var duration: Long? = null
        for (segment in segments) {
            val text = segment.joinToString("").trim()
            if (text.isBlank()) continue
            val lower = text.lowercase()
            when {
                lower in MEDIA_LABELS -> Unit
                text.matches(DURATION_REGEX) -> duration = parseDurationMs(text)
                lower.endsWith("plays") ||
                    lower.endsWith("views") ||
                    lower.contains("audience") -> Unit
                artist.isBlank() -> artist = text
            }
        }
        return artist to duration
    }

    private fun year(segments: List<List<String>>): String? =
        segments
            .map { it.joinToString("").trim() }
            .firstOrNull { it.matches(Regex("(19|20)\\d{2}")) }

    private fun itemCount(segments: List<List<String>>): String? =
        segments
            .map { it.joinToString("").trim() }
            .firstOrNull { it.contains("song", ignoreCase = true) || it.contains("episode", ignoreCase = true) }

    private fun thumbnail(renderer: JSONObject): String? {
        val thumbnails =
            renderer
                .optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
                ?: return null
        return thumbnails.optJSONObject(thumbnails.length() - 1)?.optString("url")?.takeIf { it.isNotBlank() }
    }

    private fun browseId(renderer: JSONObject): String? {
        val direct =
            renderer
                .optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
                ?.takeIf { it.isNotBlank() }
        if (direct != null) return direct
        return firstRun(renderer)
            ?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")
            ?.optString("browseId")
            ?.takeIf { it.isNotBlank() }
    }

    private fun pageType(renderer: JSONObject): String? =
        renderer
            .optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")
            ?.optJSONObject("browseEndpointContextSupportedConfigs")
            ?.optJSONObject("browseEndpointContextMusicConfig")
            ?.optString("pageType")
            ?.takeIf { it.isNotBlank() }
            ?: firstRun(renderer)
                ?.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optJSONObject("browseEndpointContextSupportedConfigs")
                ?.optJSONObject("browseEndpointContextMusicConfig")
                ?.optString("pageType")
                ?.takeIf { it.isNotBlank() }

    private fun videoId(renderer: JSONObject): String? {
        renderer.optString("videoId").takeIf { it.isNotBlank() }?.let { return it }
        val watch =
            renderer
                .optJSONObject("overlay")
                ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")
                ?.optJSONObject("watchEndpoint")
        watch?.optString("videoId")?.takeIf { it.isNotBlank() }?.let { return it }
        return firstRun(renderer)
            ?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?.optString("videoId")
            ?.takeIf { it.isNotBlank() }
    }

    private fun musicVideoType(renderer: JSONObject): String? =
        renderer
            .optJSONObject("overlay")
            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("musicPlayButtonRenderer")
            ?.optJSONObject("playNavigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?.optJSONObject("watchEndpointMusicSupportedConfigs")
            ?.optJSONObject("watchEndpointMusicConfig")
            ?.optString("musicVideoType")
            ?.takeIf { it.isNotBlank() }
            ?: firstRun(renderer)
                ?.optJSONObject("navigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optJSONObject("watchEndpointMusicSupportedConfigs")
                ?.optJSONObject("watchEndpointMusicConfig")
                ?.optString("musicVideoType")
                ?.takeIf { it.isNotBlank() }

    private fun firstRun(renderer: JSONObject): JSONObject? =
        renderer
            .optJSONArray("flexColumns")
            ?.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.optJSONArray("runs")
            ?.optJSONObject(0)

    private fun parseDurationMs(text: String): Long? {
        val parts = text.split(":").mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]) * 1_000L
            3 -> (parts[0] * 3_600L + parts[1] * 60L + parts[2]) * 1_000L
            else -> null
        }
    }

    private suspend fun <T> attempt(block: suspend () -> List<T>): Outcome<T> =
        try {
            Outcome(items = block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Outcome(error = e)
        }

    private data class Outcome<T>(
        val items: List<T> = emptyList(),
        val error: Throwable? = null,
    )

    private companion object {
        const val BASE_URL = "https://music.youtube.com"
        const val FALLBACK_CLIENT_VERSION = "1.20260804.16.00"
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/124.0.0.0 Mobile Safari/537.36"

        val JSON = "application/json; charset=utf-8".toMediaType()
        val DURATION_REGEX = Regex("\\d+:\\d{2}(:\\d{2})?")
        val MEDIA_LABELS =
            setOf(
                "song",
                "video",
                "album",
                "single",
                "ep",
                "playlist",
                "podcast",
                "artist",
            )

        // The same WEB_REMIX params the original Kotlin Earix sent.
        val SEARCH_PARAMS =
            mapOf(
                SearchCategory.SONGS to "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D",
                SearchCategory.VIDEOS to "EgWKAQIQAWoKEAkQChAFEAMQBA%3D%3D",
                SearchCategory.ALBUMS to "EgWKAQIYAWoKEAkQChAFEAMQBA%3D%3D",
                SearchCategory.ARTISTS to "EgWKAQIgAWoKEAkQChAFEAMQBA%3D%3D",
                SearchCategory.PLAYLISTS to "EgeKAQQoAEABagoQAxAEEAoQCRAF",
                SearchCategory.FEATURED_PLAYLISTS to "EgeKAQQoADgBagwQDhAKEAMQBRAJEAQ%3D",
                SearchCategory.PODCASTS to "EgWKAQJQAWoIEBAQERADEBU%3D",
            )
    }
}
