package app.earix.playback

import app.earix.data.MusicSearchRepository
import app.earix.data.SearchBundle
import app.earix.data.SearchCategory
import app.earix.data.SearchItem
import app.earix.data.SearchSuggestions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val submittedQuery: String? = null,
    val searching: Boolean = false,
    val results: SearchBundle = SearchBundle(),
    val suggestions: SearchSuggestions = SearchSuggestions(),
    val suggesting: Boolean = false,
    val recommendations: List<SearchItem> = emptyList(),
    val recommendationQueries: List<String> = emptyList(),
    val recommendationsLoading: Boolean = false,
    val recommendationsUnavailable: Boolean = false,
    val error: String? = null,
)

/**
 * Owns search requests independently of Compose and Android so cancellation,
 * stale-response protection and the search-history hand-off can be unit tested.
 * Every request is guarded by a generation, and a new query cancels both the
 * previous search and the previous suggestion request.
 */
class SearchController(
    private val scope: CoroutineScope,
    private val repository: MusicSearchRepository,
    private val onQueryCommitted: (String) -> Unit = {},
    private val debounceMs: Long = 250L,
) {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private var suggestJob: Job? = null
    private var searchJob: Job? = null
    private var recommendationJob: Job? = null
    private var suggestGeneration = 0L
    private var searchGeneration = 0L
    private var recommendationGeneration = 0L
    private var recommendationSeed: String? = null

    fun onQueryChange(value: String) {
        suggestJob?.cancel()
        searchJob?.cancel()
        suggestGeneration++
        searchGeneration++
        _state.update {
            it.copy(
                query = value,
                submittedQuery = null,
                searching = false,
                results = SearchBundle(),
                suggestions = SearchSuggestions(),
                suggesting = false,
                error = null,
            )
        }
        if (value.isBlank()) return

        val generation = ++suggestGeneration
        suggestJob =
            scope.launch {
                delay(debounceMs)
                if (!isCurrentSuggestion(value, generation)) return@launch
                _state.update { current ->
                    if (isCurrentSuggestion(value, generation)) {
                        current.copy(suggesting = true)
                    } else {
                        current
                    }
                }
                val found =
                    try {
                        repository.suggest(value.trim())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        SearchSuggestions()
                    }
                _state.update { current ->
                    if (isCurrentSuggestion(value, generation)) {
                        current.copy(suggestions = found, suggesting = false)
                    } else {
                        current
                    }
                }
            }
    }

    fun submit() {
        val query = _state.value.query.trim()
        if (query.isBlank()) return
        suggestJob?.cancel()
        searchJob?.cancel()
        val generation = ++searchGeneration
        onQueryCommitted(query)
        _state.update {
            it.copy(
                query = query,
                submittedQuery = query,
                searching = true,
                results = SearchBundle(),
                suggestions = SearchSuggestions(),
                suggesting = false,
                error = null,
            )
        }

        searchJob =
            scope.launch {
                val found =
                    try {
                        repository.search(query)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _state.update { current ->
                            if (searchGeneration != generation) {
                                current
                            } else {
                                current.copy(
                                    searching = false,
                                    error = e.message ?: "Search failed. Check your connection and try again.",
                                )
                            }
                        }
                        return@launch
                    }

                if (searchGeneration != generation) return@launch
                val partial = found.failures
                val error =
                    when {
                        found.total == 0 && partial.isNotEmpty() ->
                            "Search failed: " + partial.joinToString { it.label.lowercase() }
                        partial.isNotEmpty() ->
                            "Some categories could not be loaded: " +
                                partial.joinToString { it.label.lowercase() }
                        else -> null
                    }
                _state.update {
                    it.copy(
                        searching = false,
                        results = found,
                        error = error,
                    )
                }
            }
    }

    fun refresh() = submit()

    fun retry() = submit()

    fun clear() {
        suggestJob?.cancel()
        searchJob?.cancel()
        suggestGeneration++
        searchGeneration++
        _state.update {
            it.copy(
                query = "",
                submittedQuery = null,
                searching = false,
                results = SearchBundle(),
                suggestions = SearchSuggestions(),
                suggesting = false,
                error = null,
            )
        }
    }

    /**
     * Fetches the empty-search recommendations and popular queries from the
     * same YouTube Music suggestion endpoint the original app used. [seed]
     * personalises the request from the latest search history entry.
     */
    fun loadRecommendations(seed: String? = null) {
        val chosenSeed = seed?.trim().takeUnless { it.isNullOrBlank() } ?: DEFAULT_SEED
        if (chosenSeed == recommendationSeed && _state.value.recommendations.isNotEmpty()) return
        recommendationSeed = chosenSeed
        recommendationJob?.cancel()
        val generation = ++recommendationGeneration
        _state.update {
            it.copy(
                recommendationsLoading = true,
                recommendationsUnavailable = false,
            )
        }
        recommendationJob =
            scope.launch {
                val found =
                    try {
                        repository.suggest(chosenSeed)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                if (generation != recommendationGeneration) return@launch
                _state.update {
                    it.copy(
                        recommendations = found?.items.orEmpty(),
                        recommendationQueries = found?.queries.orEmpty(),
                        recommendationsLoading = false,
                        recommendationsUnavailable = found == null,
                    )
                }
            }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    private fun isCurrentSuggestion(
        value: String,
        generation: Long,
    ): Boolean {
        val current = _state.value
        return current.query == value && suggestGeneration == generation
    }

    companion object {
        const val DEFAULT_SEED: String = "top songs"
    }
}
