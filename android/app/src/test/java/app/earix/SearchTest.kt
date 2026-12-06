package app.earix

import app.earix.data.AlbumSearchResult
import app.earix.data.ArtistSearchResult
import app.earix.data.MusicSearchRepository
import app.earix.data.PlaylistSearchResult
import app.earix.data.SearchBundle
import app.earix.data.SearchCategory
import app.earix.data.SearchHistoryStore
import app.earix.data.SearchItem
import app.earix.data.SearchResult
import app.earix.data.SearchSuggestions
import app.earix.data.playbackSelection
import app.earix.playback.SearchController
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchBundleTest {
    private fun song(
        id: String,
        title: String,
        video: Boolean = false,
    ) = SearchResult(id, title, "Artist", 180_000, null, video)

    @Test
    fun `all keeps the original top-three-artists order`() {
        val bundle =
            SearchBundle(
                songs = listOf(song("song1", "Song")),
                videos = listOf(song("video1", "Video", video = true)),
                albums = listOf(AlbumSearchResult("album1", "Album", "Artist", null)),
                artists =
                    listOf(
                        ArtistSearchResult("a1", "A1", null),
                        ArtistSearchResult("a2", "A2", null),
                        ArtistSearchResult("a3", "A3", null),
                        ArtistSearchResult("a4", "A4", null),
                    ),
                playlists = listOf(PlaylistSearchResult("p1", "Playlist", "Author", null)),
                featuredPlaylists =
                    listOf(
                        PlaylistSearchResult(
                            "f1",
                            "Featured",
                            "Author",
                            null,
                            app.earix.data.PlaylistKind.FEATURED,
                        ),
                    ),
                podcasts =
                    listOf(
                        PlaylistSearchResult(
                            "pod1",
                            "Podcast",
                            "Author",
                            null,
                            app.earix.data.PlaylistKind.PODCAST,
                        ),
                    ),
            )

        assertEquals(
            listOf("A1", "A2", "A3", "Song", "Video", "Album", "Playlist", "Featured", "Podcast"),
            bundle.all().map { it.title },
        )
        assertEquals(4, bundle.items(SearchCategory.ARTISTS).size)
        assertEquals(1, bundle.items(SearchCategory.FEATURED_PLAYLISTS).size)
        assertEquals(1, bundle.items(SearchCategory.PODCASTS).size)
    }

    @Test
    fun `song and video results keep their own category and key`() {
        val song = song("same", "Song")
        val video = song("same", "Video", video = true)
        assertEquals(SearchCategory.SONGS, song.category)
        assertEquals(SearchCategory.VIDEOS, video.category)
        assertTrue(song.key != video.key)
        assertEquals("3:00", app.earix.data.formatDuration(180_000))
        assertEquals("1:01:01", app.earix.data.formatDuration(3_661_000))
    }

    @Test
    fun `empty bundle is a successful empty result, not an error`() {
        val bundle = SearchBundle()
        assertEquals(0, bundle.total)
        assertTrue(bundle.all().isEmpty())
        assertTrue(bundle.failures.isEmpty())
    }
}

class PlaybackSelectionTest {
    private fun song(
        id: String,
        title: String = id,
    ) = SearchResult(id, title, "Artist", 180_000, null)

    @Test
    fun `interleaved artists and albums do not shift the media index`() {
        val items: List<SearchItem> =
            listOf(
                ArtistSearchResult("a1", "Artist", null),
                song("A", "First"),
                AlbumSearchResult("al1", "Album", "Artist", null),
                song("B", "Second"),
                song("A", "Duplicate"),
                PlaylistSearchResult("p1", "Playlist", "Author", null),
            )

        val selection = playbackSelection(items, 4)!!
        assertEquals(listOf("A", "B", "A"), selection.tracks.map { it.videoId })
        assertEquals(2, selection.index)
    }

    @Test
    fun `a non-playable row cannot start playback`() {
        val items: List<SearchItem> =
            listOf(
                ArtistSearchResult("a1", "Artist", null),
                song("A"),
            )
        assertNull(playbackSelection(items, 0))
        assertNull(playbackSelection(items, 9))
    }

    @Test
    fun `recommendation item playback uses the recommendation list`() {
        val recommendations: List<SearchItem> =
            listOf(
                ArtistSearchResult("a1", "Artist", null),
                song("R1", "Recommended"),
            )
        val selection = playbackSelection(recommendations, 1)!!
        assertEquals(listOf("R1"), selection.tracks.map { it.videoId })
        assertEquals(0, selection.index)
    }
}

class SearchControllerTest {
    private class FakeRepository(
        private val onSearch: suspend (String) -> SearchBundle,
        private val onSuggest: suspend (String) -> SearchSuggestions = { SearchSuggestions() },
    ) : MusicSearchRepository {
        val searches = CopyOnWriteArrayList<String>()
        val suggestions = CopyOnWriteArrayList<String>()

        override suspend fun search(query: String): SearchBundle {
            searches += query
            return onSearch(query)
        }

        override suspend fun suggest(query: String): SearchSuggestions {
            suggestions += query
            return onSuggest(query)
        }
    }

    private suspend fun waitUntil(
        timeoutMs: Long = 4_000,
        condition: () -> Boolean,
    ) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(10)
        }
    }

    @Test
    fun `empty provider response is not an error`() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                val controller =
                    SearchController(
                        scope = scope,
                        repository = FakeRepository(onSearch = { SearchBundle() }),
                        debounceMs = 0,
                    )
                controller.onQueryChange("nothing")
                controller.submit()
                val state = withTimeout(4_000) { controller.state.first { !it.searching && it.submittedQuery != null } }
                assertEquals(0, state.results.total)
                assertNull(state.error)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `provider failure is reported instead of becoming an empty success`() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                val controller =
                    SearchController(
                        scope = scope,
                        repository = FakeRepository(onSearch = { error("network down") }),
                        debounceMs = 0,
                    )
                controller.onQueryChange("failure")
                controller.submit()
                val state =
                    withTimeout(4_000) {
                        controller.state.first { !it.searching && it.error != null }
                    }
                assertEquals("network down", state.error)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `rapid query changes ignore the cancelled response`() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val first = CompletableDeferred<SearchBundle>()
            val second = CompletableDeferred<SearchBundle>()
            try {
                val repository =
                    FakeRepository(
                        onSearch = { query -> if (query == "first") first.await() else second.await() },
                    )
                val controller = SearchController(scope, repository, debounceMs = 0)

                controller.onQueryChange("first")
                controller.submit()
                waitUntil { repository.searches.contains("first") }

                controller.onQueryChange("second")
                controller.submit()
                waitUntil { repository.searches.contains("second") }

                first.complete(SearchBundle(songs = listOf(SearchResult("old", "Old", "Artist", 1_000, null))))
                second.complete(SearchBundle(songs = listOf(SearchResult("new", "New", "Artist", 1_000, null))))

                val state =
                    withTimeout(4_000) {
                        controller.state.first { !it.searching && it.results.total > 0 }
                    }
                assertEquals("new", state.results.songs.single().videoId)
                assertEquals("second", state.submittedQuery)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `rapid typing ignores the stale suggestion request`() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                val repository =
                    FakeRepository(
                        onSearch = { SearchBundle() },
                        onSuggest = { query ->
                            if (query == "a") {
                                delay(150)
                                SearchSuggestions(queries = listOf("stale"))
                            } else {
                                SearchSuggestions(queries = listOf("fresh"))
                            }
                        },
                    )
                val controller = SearchController(scope, repository, debounceMs = 10)
                controller.onQueryChange("a")
                delay(20)
                controller.onQueryChange("ab")

                val state =
                    withTimeout(4_000) {
                        controller.state.first { it.suggestions.queries.isNotEmpty() }
                    }
                assertEquals(listOf("fresh"), state.suggestions.queries)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `submitting records the query in history`() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                val recorded = CopyOnWriteArrayList<String>()
                val controller =
                    SearchController(
                        scope = scope,
                        repository = FakeRepository(onSearch = { SearchBundle() }),
                        onQueryCommitted = { recorded += it },
                        debounceMs = 0,
                    )
                controller.onQueryChange("  weeknd  ")
                controller.submit()
                waitUntil { recorded.isNotEmpty() }
                assertEquals(listOf("weeknd"), recorded)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `recommendations are loaded and can be played`() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                val repo =
                    FakeRepository(
                        onSearch = { SearchBundle() },
                        onSuggest = { seed ->
                            SearchSuggestions(
                                queries = listOf("top songs 2026"),
                                items =
                                    listOf(
                                        ArtistSearchResult("a1", "Artist", null),
                                        SearchResult("rec1", "Recommended", "Artist", 200_000, null),
                                    ),
                            )
                        },
                    )
                val controller = SearchController(scope, repo, debounceMs = 0)
                controller.loadRecommendations("seed")
                val state =
                    withTimeout(4_000) {
                        controller.state.first { it.recommendations.isNotEmpty() }
                    }
                assertEquals(2, state.recommendations.size)
                assertEquals(listOf("top songs 2026"), state.recommendationQueries)

                val selection = playbackSelection(state.recommendations, 1)!!
                assertEquals("rec1", selection.tracks.single().videoId)
            } finally {
                scope.cancel()
            }
        }
}

class SearchHistoryStoreTest {
    @Test
    fun `history is newest first, deduplicated and capped`() {
        val store = SearchHistoryStore(InMemoryPreferenceStore(), limit = 3)
        store.add("one")
        store.add("two")
        store.add("three")
        store.add("two")
        store.add("four")

        assertEquals(listOf("four", "two", "three"), store.entries())
        assertEquals(5, store.revision.value)
    }

    @Test
    fun `clearing history leaves the store empty`() {
        val store = SearchHistoryStore(InMemoryPreferenceStore())
        store.add("one")
        store.clear()
        assertTrue(store.entries().isEmpty())
        assertFalse(store.entries().contains("one"))
    }
}
