package app.earix.playback

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.earix.EarixApp
import app.earix.data.ImportedTrack
import app.earix.data.SavedTrack
import app.earix.data.SearchItem
import app.earix.data.SearchResult
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.earix_ffi.LyricsTimeline
import uniffi.earix_ffi.PlayerEngine
import uniffi.earix_ffi.QueueSnapshot
import uniffi.earix_ffi.Track
import uniffi.earix_ffi.artworkUrl
import uniffi.earix_ffi.resolveAudio

data class UiState(
    val query: String = "",
    val searching: Boolean = false,
    val results: List<SearchItem> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val suggesting: Boolean = false,
    val historyRevision: Int = 0,
    val queue: QueueSnapshot? = null,
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val tier: String? = null,
    val lyrics: LyricsTimeline? = null,
    val error: String? = null,
    val status: String? = null,
)

class PlayerViewModel(app: Application) : AndroidViewModel(app) {
    private val earix = app as EarixApp
    private val engine = PlayerEngine()
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    private var controller: MediaController? = null
    private val resolving = AtomicBoolean(false)

    /** Guards a single in-flight fade so two tickers cannot both fade the track. */
    private val crossfading = AtomicBoolean(false)

    /**
     * Bumped whenever a resolved track actually reaches the player.
     *
     * A crossfade waits for this instead of comparing video ids: two consecutive
     * queue entries can legitimately be the same song, and a comparison would
     * then wait forever and fade in late.
     */
    private var trackGeneration = 0

    /** Position/auto-play for the next resolved item, used only by a restore. */
    private var startPositionMs = 0L
    private var startPlaying = true

    private var restored = false
    private var lastSavedAtMs = 0L

    init {
        connect()
        observeSettings()
        watchPlayback()
    }

    private fun connect() {
        val context = getApplication<Application>()
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener(
            {
                val c = runCatching { future.get() }.getOrNull() ?: return@addListener
                controller = c
                c.addListener(
                    object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            _state.update { it.copy(isPlaying = isPlaying) }
                            savePlaybackState(force = true)
                            if (!isPlaying && !crossfading.get()) {
                                runCatching { c.volume = 1f }
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            handlePlaybackError(error)
                        }
                    },
                )
                restorePlayback()
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    /**
     * One collector keeps everything that depends on a setting honest: turning
     * playback-state saving off discards the saved snapshot, and switching
     * crossfade off restores full volume immediately instead of leaving the
     * player mid-fade.
     */
    private fun observeSettings() {
        viewModelScope.launch {
            earix.settings.state.collect { settings ->
                if (!settings.savePlaybackState) earix.playbackState.clear()
                if (!settings.crossfadeEnabled && !crossfading.get()) {
                    controller?.let { if (it.volume != 1f) runCatching { it.volume = 1f } }
                }
            }
        }
    }

    /** Position ticker: drives crossfade and the throttled playback-state save. */
    private fun watchPlayback() {
        viewModelScope.launch {
            while (isActive) {
                delay(100)
                // Nothing to fade or save while paused: a pause is already saved
                // by the isPlaying listener, so idling here costs no wakeups.
                if (!_state.value.isPlaying) continue
                tickCrossfade()
                savePlaybackState(force = false)
            }
        }
    }

    private var suggestJob: Job? = null
    private var searchJob: Job? = null
    private var suggestGeneration: Long = 0
    private var searchGeneration: Long = 0

    fun onQueryChange(value: String) {
        suggestJob?.cancel()
        searchJob?.cancel()
        searchGeneration++
        _state.update {
            it.copy(
                query = value,
                searching = false,
                results = emptyList(),
                suggestions = emptyList(),
                suggesting = false,
                error = null,
            )
        }
        if (value.isBlank()) {
            return
        }
        val generation = ++suggestGeneration
        suggestJob = viewModelScope.launch {
            delay(250)
            _state.update { st ->
                if (st.query != value || suggestGeneration != generation) st
                else st.copy(suggesting = true)
            }
            val found = try {
                earix.music.suggest(value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            _state.update { st ->
                if (st.query != value || suggestGeneration != generation) st
                else st.copy(suggestions = found, suggesting = false)
            }
        }
    }

    fun search() {
        val query = _state.value.query
        if (query.isBlank()) return
        suggestJob?.cancel()
        searchJob?.cancel()
        val generation = ++searchGeneration
        searchJob = viewModelScope.launch {
            _state.update { it.copy(searching = true, error = null, results = emptyList(), suggestions = emptyList(), suggesting = false) }
            val found = try {
                earix.music.search(query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (searchGeneration != generation) return@launch
            if (found == null) {
                _state.update { st ->
                    if (searchGeneration != generation) st
                    else st.copy(searching = false, error = "Search failed")
                }
                return@launch
            }
            earix.searchHistory.add(query)
            _state.update { st ->
                if (searchGeneration != generation) st
                else st.copy(
                    searching = false,
                    results = found,
                    historyRevision = earix.searchHistory.revision.value,
                    error = if (found.isEmpty()) "No results for \"$query\"" else null,
                )
            }
        }
    }

    /** Queue the search results in Rust, then play [index]. */
    fun playFromResults(index: Int) {
        val results = _state.value.results
        if (index !in results.indices) return
        if (results[index] !is SearchResult) return
        val mediaIndex = results.take(index + 1).count { it is SearchResult } - 1
        val media = results.filterIsInstance<SearchResult>()
        if (mediaIndex !in media.indices) return
        playTracks(
            media.map {
                Track(
                    videoId = it.videoId,
                    title = it.title,
                    artist = it.artist,
                    durationMs = it.durationMs,
                )
            },
            mediaIndex,
        )
    }

    fun playSearchResult(item: SearchResult, resultIndex: Int = -1) {
        val results = _state.value.results
        val index = if (resultIndex in results.indices) resultIndex else results.indexOfFirst { it === item }
        if (index !in results.indices || results[index] !is SearchResult) return
        val mediaIndex = results.take(index + 1).count { it is SearchResult } - 1
        val media = results.filterIsInstance<SearchResult>()
        if (mediaIndex !in media.indices) return
        playTracks(media.map { Track(videoId = it.videoId, title = it.title, artist = it.artist, durationMs = it.durationMs) }, mediaIndex)
    }

    fun historyEntries(): List<String> = earix.searchHistory.entries()

    fun clearHistory() {
        earix.searchHistory.clear()
        _state.update { it.copy(historyRevision = earix.searchHistory.revision.value) }
    }

    /** Queue an existing collection (Library, history, favourites), then play [index]. */
    fun playTracks(tracks: List<Track>, index: Int = 0) {
        if (index !in tracks.indices) return
        viewModelScope.launch {
            val snapshot =
                withContext(Dispatchers.IO) {
                    runCatching { engine.setQueue(tracks, index) }.getOrNull()
                } ?: return@launch
            _state.update { it.copy(queue = snapshot, currentTrack = snapshot.items.getOrNull(index)) }
            playCurrent()
        }
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    fun next() {
        val outcome = engine.advance()
        _state.update { it.copy(queue = outcome.snapshot) }
        val nextTrack = outcome.snapshot.items.firstOrNull { it.videoId == outcome.snapshot.currentVideoId }
        val prevTrack = outcome.snapshot.items.firstOrNull { it.videoId == outcome.snapshot.currentVideoId }
        _state.update { it.copy(currentTrack = nextTrack) }
        if (outcome.playing) playCurrent() else controller?.pause()
    }

    fun previous() {
        val outcome = engine.previous()
        _state.update { it.copy(queue = outcome.snapshot) }
        val prevTrack = outcome.snapshot.items.firstOrNull { it.videoId == outcome.snapshot.currentVideoId }
        _state.update { it.copy(currentTrack = prevTrack) }
        if (outcome.playing) playCurrent() else controller?.pause()
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs)
        savePlaybackState(force = true)
    }

    fun positionMs(): Long = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L

    fun durationMs(): Long = controller?.duration?.takeIf { it > 0L } ?: 0L

    fun setRepeat(mode: String) {
        val snapshot = runCatching { engine.setRepeat(mode) }.getOrNull() ?: return
        _state.update { it.copy(queue = snapshot) }
    }

    fun setShuffle(enabled: Boolean) {
        val snapshot = runCatching { engine.setShuffle(enabled) }.getOrNull() ?: return
        _state.update { it.copy(queue = snapshot) }
    }

    private fun playCurrent() {
        val track = _state.value.currentTrack ?: return
        viewModelScope.launch {
            if (!resolving.compareAndSet(false, true)) return@launch
            try {
                val quality = earix.settings.snapshot().audioQuality
                _state.update { it.copy(status = "Resolving ${track.title}…", error = null) }
                val resolved =
                    withContext(Dispatchers.IO) {
                        resolveAudio(
                            earix.extractor,
                            track.videoId,
                            quality.id,
                            System.currentTimeMillis() / 1000,
                        )
                    }
                val c = controller ?: return@launch
                val item =
                    MediaItem.Builder()
                        .setUri(resolved.url)
                        .setMediaId(track.videoId)
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(track.title)
                                .setArtist(track.artist)
                                .setArtworkUri(Uri.parse(artworkUrl(track.videoId)))
                                .build(),
                        )
                        .build()
                c.setMediaItem(item)
                c.prepare()
                if (startPositionMs > 0L) c.seekTo(startPositionMs)
                startPositionMs = 0L
                if (startPlaying) c.play() else c.pause()
                startPlaying = true
                if (!earix.settings.snapshot().crossfadeEnabled) {
                    runCatching { c.volume = 1f }
                }
                trackGeneration++
                _state.update {
                    it.copy(status = null, tier = resolved.tier, currentTrack = track, error = null)
                }
                earix.history.record(track.videoId, track.title, track.artist)
                savePlaybackState(force = true)
                loadLyrics(track)
            } catch (err: Exception) {
                _state.update { it.copy(status = null, error = "Playback failed: ${err.message}") }
            } finally {
                resolving.set(false)
            }
        }
    }

    private fun handlePlaybackError(error: PlaybackException) {
        val refresh = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        if (refresh) {
            _state.update { it.copy(status = "Refreshing stream URL…") }
            playCurrent()
        } else {
            _state.update { it.copy(error = "Playback error: ${error.errorCodeName}") }
        }
    }

    private fun loadLyrics(track: Track) {
        viewModelScope.launch {
            val provider = earix.settings.snapshot().lyricsProvider
            val timeline =
                runCatching {
                    earix.lyrics.load(
                        title = track.title,
                        artist = track.artist,
                        durationMs = track.durationMs,
                        provider = provider,
                        videoId = track.videoId,
                    )
                }.getOrNull()
            _state.update { it.copy(lyrics = timeline) }
        }
    }

    // -----------------------------------------------------------------------
    // Crossfade
    // -----------------------------------------------------------------------

    private fun tickCrossfade() {
        val settings = earix.settings.snapshot()
        val c = controller ?: return
        if (!settings.crossfadeEnabled) return
        if (crossfading.get() || !c.isPlaying) return
        val duration = c.duration.takeIf { it > 0L } ?: return
        val queue = _state.value.queue
        if (queue != null &&
            !CrossfadePolicy.hasFollowingTrack(queue.repeat, queue.currentIndex, queue.items.size)
        ) {
            // Last track of a non-repeating queue: play it to the end instead of
            // fading the listener into silence before playback stops.
            return
        }
        val fadeMs = CrossfadePolicy.effectiveFadeMs(duration, settings.crossfadeSeconds * 1_000L)
        if (fadeMs <= 0L) return
        if (!CrossfadePolicy.shouldStart(c.currentPosition, duration, fadeMs)) return
        crossfading.set(true)
        viewModelScope.launch { runCrossfade(fadeMs, duration) }
    }

    /**
     * Fades the outgoing track down over the configured window, advances the
     * queue through the existing [next] path and fades the incoming track up.
     *
     * This is a sequential fade on the single session player, not an overlap of
     * two simultaneous tracks: overlapping needs a second player and a forwarding
     * MediaSession, which would replace the playback architecture this build
     * deliberately keeps. The fade timing, not the mixing, is what the audited
     * policy defines.
     *
     * Four ways out are handled explicitly: the user pauses (abort, restore
     * volume), the user turns crossfade off (abort, restore volume), the queue has
     * nothing left (advance stops, restore volume), and the next track fails to
     * resolve (restore volume instead of waiting out the timeout). The `finally`
     * is the single guarantee that the player is never left silent.
     */
    private suspend fun runCrossfade(
        fadeMs: Long,
        duration: Long,
    ) {
        val generation = trackGeneration
        val errorBefore = _state.value.error
        try {
            while (true) {
                val player = controller ?: return
                if (!player.isPlaying) return
                if (!earix.settings.snapshot().crossfadeEnabled) return
                val position = player.currentPosition
                val gain = CrossfadePolicy.outgoingGain(position, duration, fadeMs)
                runCatching { player.volume = gain.coerceIn(0f, 1f) }
                if (gain <= 0f || duration - position <= 80L) break
                delay(60)
            }
            runCatching { controller?.volume = 0f }
            next()

            // Wait until the replacement has actually reached the player; resolving
            // a stream takes a moment, and fading in early would ramp silence.
            var waited = 0L
            while (waited < 8_000L && trackGeneration == generation) {
                if (_state.value.error != null && _state.value.error != errorBefore) return
                delay(50)
                waited += 50
            }
            if (trackGeneration == generation) return

            val fadeInMs = fadeMs.coerceAtMost(1_500L)
            val steps = (fadeInMs / 40L).toInt().coerceAtLeast(1)
            for (step in 1..steps) {
                val player = controller ?: break
                if (!player.isPlaying) break
                runCatching { player.volume = step.toFloat() / steps.toFloat() }
                delay(40)
            }
        } finally {
            // Pause, end of queue, a failed resolve or a turned-off switch: in
            // every case the player must not be left at the faded-out volume.
            runCatching { controller?.volume = 1f }
            crossfading.set(false)
        }
    }

    /**
     * Imports playlist entries into the queue.
     *
     * Tracks already in the queue are skipped, so importing the same playlist
     * twice cannot duplicate a queue, and nothing that is already queued is
     * removed or reordered. Returns how many tracks were actually added.
     */
    suspend fun importPlaylist(tracks: List<ImportedTrack>): Int {
        if (tracks.isEmpty()) return 0
        val queued = _state.value.queue?.items?.mapTo(HashSet()) { it.videoId }.orEmpty()
        val fresh = tracks.filterNot { it.videoId in queued }
        if (fresh.isEmpty()) return 0
        return appendToQueue(
            fresh.map {
                Track(
                    videoId = it.videoId,
                    title = it.title,
                    artist = it.artist,
                    durationMs = it.durationMs,
                )
            },
        )
    }

    /**
     * Appends validated playlist tracks to the Rust queue without touching what
     * is playing or what is already queued. Returns how many were added.
     */
    suspend fun appendToQueue(tracks: List<Track>): Int {
        if (tracks.isEmpty()) return 0
        val before = _state.value.queue?.items?.size ?: 0
        val snapshot =
            withContext(Dispatchers.IO) {
                runCatching { engine.append(tracks) }.getOrNull()
            } ?: return 0
        _state.update { it.copy(queue = snapshot) }
        return (snapshot.items.size - before).coerceAtLeast(0)
    }

    // -----------------------------------------------------------------------
    // Saved playback state
    // -----------------------------------------------------------------------

    private fun savePlaybackState(force: Boolean) {
        if (!earix.settings.snapshot().savePlaybackState) return
        val snapshot = _state.value.queue ?: return
        if (snapshot.items.isEmpty()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastSavedAtMs < 5_000L) return
        lastSavedAtMs = now
        val c = controller
        earix.playbackState.save(
            tracks =
                snapshot.items.map {
                    SavedTrack(
                        videoId = it.videoId,
                        title = it.title,
                        artist = it.artist,
                        durationMs = it.durationMs,
                    )
                },
            index = snapshot.currentIndex ?: 0,
            positionMs = c?.currentPosition ?: 0L,
            wasPlaying = c?.isPlaying == true,
        )
    }

    /** Cold-start restore, once per process and only when the setting is on. */
    private fun restorePlayback() {
        if (restored) return
        restored = true
        if (!earix.settings.snapshot().savePlaybackState) return
        val saved = earix.playbackState.load() ?: return
        val tracks =
            saved.tracks.map {
                Track(
                    videoId = it.videoId,
                    title = it.title,
                    artist = it.artist,
                    durationMs = it.durationMs,
                )
            }
        viewModelScope.launch {
            val snapshot =
                withContext(Dispatchers.IO) {
                    runCatching { engine.setQueue(tracks, saved.index) }.getOrNull()
                } ?: return@launch
            val track = snapshot.items.getOrNull(saved.index) ?: return@launch
            _state.update {
                it.copy(queue = snapshot, currentTrack = track, status = "Restoring playback…")
            }
            startPositionMs = saved.positionMs
            startPlaying = saved.wasPlaying
            playCurrent()
        }
    }

    override fun onCleared() {
        savePlaybackState(force = true)
        controller?.release()
        controller?.release()
        controller = null
        super.onCleared()
    }
}
