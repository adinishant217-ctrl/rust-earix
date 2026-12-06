package app.earix.playback

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import android.widget.Toast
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
import app.earix.data.radioPlaylistId
import app.earix.data.radioSelection
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.earix_ffi.LyricsTimeline
import uniffi.earix_ffi.PlayerEngine
import uniffi.earix_ffi.QueueSnapshot
import uniffi.earix_ffi.Track
import uniffi.earix_ffi.artworkUrl
import uniffi.earix_ffi.resolveAudio

data class UiState(
    val search: SearchUiState = SearchUiState(),
    val historyRevision: Int = 0,
    val queue: QueueSnapshot? = null,
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val tier: String? = null,
    val lyrics: LyricsTimeline? = null,
    val lyricsState: String = "idle",
    val error: String? = null,
    val status: String? = null,
)

class PlayerViewModel(app: Application) : AndroidViewModel(app) {
    private val earix = app as EarixApp

    /**
     * Every Rust queue operation is serialized here, so a replacement can never
     * interleave with the advance/previous/append it races.
     */
    private val queue = QueueEngine(RustQueueBackend(PlayerEngine()))

    /** The media item and selection a stream error is allowed to refresh. */
    private val activePlayback = ActivePlayback()

    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    private var controller: MediaController? = null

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

    private var restored = false
    private var lastSavedAtMs = 0L

    /**
     * Every playback entry point goes through one serialized coordinator: a
     * newer selection supersedes a pending one, and an older resolution is
     * discarded instead of starting the wrong track.
     */
    private val playback =
        PlaybackCoordinator(
            scope = viewModelScope,
            resolve = { job -> resolvePlayback(job) },
            apply = { job, prepared, isCurrent -> applyPlayback(job, prepared, isCurrent) },
            onFailure = { _, error ->
                _state.update {
                    it.copy(
                        status = null,
                        error = "Playback failed: ${error.message ?: "unknown error"}",
                    )
                }
            },
        )

    private val searchController =
        SearchController(
            scope = viewModelScope,
            repository = earix.music,
            onQueryCommitted = { query ->
                earix.searchHistory.add(query)
                _state.update { it.copy(historyRevision = earix.searchHistory.revision.value) }
            },
        )

    init {
        connect()
        observeSettings()
        watchPlayback()
        viewModelScope.launch {
            searchController.state.collect { search ->
                _state.update { it.copy(search = search) }
            }
        }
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

    fun onQueryChange(value: String) = searchController.onQueryChange(value)

    fun search() = searchController.submit()

    fun refreshSearch() = searchController.refresh()

    fun clearSearch() = searchController.clear()

    fun loadSearchRecommendations() {
        searchController.loadRecommendations(earix.searchHistory.entries().firstOrNull())
    }

    /**
     * Starts the tapped Search row the way the original did: as a YouTube Music
     * radio (`RDAMVM<videoId>`) with the tapped track first and the radio's own
     * entries after it. Unrelated search results are never queued.
     *
     * A missing/malformed video id queues nothing. When the radio request fails
     * or returns no entries, only the selected track is queued, and the UI says
     * so; playback never silently substitutes a different track.
     */
    fun playSearchResult(item: SearchItem) {
        val result = item as? SearchResult ?: return
        if (radioPlaylistId(result.videoId) == null) {
            toast("This result has no playable video ID.")
            return
        }

        // The token is taken at tap time, so any newer selection from Search,
        // Library, history or Home invalidates this radio request before it can
        // touch the queue.
        val token = newSelectionToken()
        viewModelScope.launch {
            _state.update { it.copy(status = "Starting radio…", error = null) }
            val related =
                withContext(Dispatchers.IO) {
                    runCatching { earix.music.radio(result.videoId) }.getOrNull()
                }
            if (!isSelectionCurrent(token)) return@launch

            if (related == null) {
                toast("Radio unavailable — playing only \"${result.title}\".")
            } else if (related.isEmpty()) {
                toast("No radio tracks found — playing only \"${result.title}\".")
            }

            val selection = radioSelection(result, related.orEmpty())
            playback.submitIfCurrent(
                token,
                PlaybackJob(
                    track = result.toTrack(),
                    queue = selection.tracks.map { it.toTrack() },
                    index = selection.index,
                ),
            )
        }
    }

    private fun toast(message: String) {
        Toast
            .makeText(getApplication<Application>().applicationContext, message, Toast.LENGTH_LONG)
            .show()
    }

    fun historyEntries(): List<String> = earix.searchHistory.entries()

    fun clearHistory() {
        earix.searchHistory.clear()
        _state.update { it.copy(historyRevision = earix.searchHistory.revision.value) }
    }

    fun clearSearchError() = searchController.clearError()

    /**
     * Queue an existing collection (Library, history, favourites) and play
     * [index]. The coordinator makes this supersede any pending search radio.
     */
    fun playTracks(tracks: List<Track>, index: Int = 0) {
        if (index !in tracks.indices) return
        playback.submit(PlaybackJob(track = tracks[index], queue = tracks, index = index))
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    fun next() = stepQueue(forward = true)

    fun previous() = stepQueue(forward = false)

    private fun newSelectionToken(): Long = playback.newSelectionToken()

    private fun isSelectionCurrent(token: Long): Boolean = playback.isCurrent(token)

    /**
     * Jump to [index] in the current queue (shuffle-aware via Rust play_at).
     * Serialized with other queue mutations; reuses the existing playback
     * coordinator so stream resolution and lyrics loading behave exactly like
     * a normal track selection.
     */
    fun playAt(index: Int, expectedRevision: Long? = null) {
        val wasCurrent = _state.value.currentTrack?.videoId
        val token = newSelectionToken()
        viewModelScope.launch {
            var committed: QueueSnapshot? = null
            val targetHolder = arrayOf<Track?>(null)
            val snapshot =
                queue.playAt(
                    index = index,
                    expectedRevision = expectedRevision,
                    isStillCurrent = { isSelectionCurrent(token) },
                    commit = { snap ->
                        var adopted = false
                        val ran =
                            playback.runIfCurrent(token) {
                                val target =
                                    snap.items.firstOrNull { it.videoId == snap.currentVideoId }
                                        ?: snap.items.getOrNull(index)
                                targetHolder[0] = target
                                _state.update { current ->
                                    if (queue.newer(current.queue, snap) == null) return@update current
                                    adopted = true
                                    current.copy(queue = snap, currentTrack = target ?: current.currentTrack)
                                }
                                if (adopted) committed = snap
                            }
                        ran && adopted
                    },
                    reconcile = { snap ->
                        _state.update { current ->
                            val candidate = queue.newer(current.queue, snap) ?: return@update current
                            current.copy(queue = candidate)
                        }
                    },
                ) ?: return@launch
            if (!isActive) return@launch
            if (!isSelectionCurrent(token)) return@launch
            if (committed == null) return@launch
            val target = targetHolder[0] ?: snapshot.items.getOrNull(index)
            if (target != null && target.videoId != wasCurrent) {
                playCurrentIfCurrent(token)
            } else {
                playback.runIfCurrent(token) { controller?.play() }
            }
        }
    }

    /**
     * Moves the queue by one entry, serialized with every other queue mutation.
     *
     * The press is a new explicit selection (so a delayed restore or a pending
     * search radio is invalidated), and it records the queue epoch: if a queue
     * replacement happens while the press waits for the Rust lock, the press is
     * dropped instead of moving the newer selection's queue.
     */
    private fun stepQueue(forward: Boolean) {
        val epoch = queue.epoch
        val token = newSelectionToken()
        viewModelScope.launch {
            var committed: QueueSnapshot? = null
            val outcome =
                if (forward) {
                    queue.advance(
                        expectedEpoch = epoch,
                        isStillCurrent = { isSelectionCurrent(token) },
                        commit = { snap ->
                            run {
                                var adopted = false
                                val ran =
                                    playback.runIfCurrent(token) {
                                        val target = snap.items.firstOrNull { it.videoId == snap.currentVideoId }
                                        _state.update { current ->
                                            if (queue.newer(current.queue, snap) == null) return@update current
                                            adopted = true
                                            current.copy(queue = snap, currentTrack = target ?: current.currentTrack)
                                        }
                                        if (adopted) committed = snap
                                    }
                                ran && adopted
                            }
                        },
                        reconcile = { snap ->
                            _state.update { current ->
                                val candidate = queue.newer(current.queue, snap) ?: return@update current
                                current.copy(queue = candidate)
                            }
                        },
                    )
                } else {
                    queue.previous(
                        expectedEpoch = epoch,
                        isStillCurrent = { isSelectionCurrent(token) },
                        commit = { snap ->
                            run {
                                var adopted = false
                                val ran =
                                    playback.runIfCurrent(token) {
                                        val target = snap.items.firstOrNull { it.videoId == snap.currentVideoId }
                                        _state.update { current ->
                                            if (queue.newer(current.queue, snap) == null) return@update current
                                            adopted = true
                                            current.copy(queue = snap, currentTrack = target ?: current.currentTrack)
                                        }
                                        if (adopted) committed = snap
                                    }
                                ran && adopted
                            }
                        },
                        reconcile = { snap ->
                            _state.update { current ->
                                val candidate = queue.newer(current.queue, snap) ?: return@update current
                                current.copy(queue = candidate)
                            }
                        },
                    )
                }
            if (outcome == null) return@launch
            if (!isActive) return@launch
            if (committed == null) return@launch
            // A newer selection arrived while the queue was moving: it owns the
            // player now, so this press must not start or pause anything.
            if (!isSelectionCurrent(token)) return@launch
            if (outcome.playing) {
                playCurrentIfCurrent(token)
            } else {
                playback.runIfCurrent(token) { controller?.pause() }
            }
        }
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs)
        savePlaybackState(force = true)
    }

    fun positionMs(): Long = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L

    fun durationMs(): Long = controller?.duration?.takeIf { it > 0L } ?: 0L

    fun setRepeat(mode: String) {
        viewModelScope.launch {
            queue.setRepeat(mode)?.let { adoptQueue(it) }
        }
    }

    fun setShuffle(enabled: Boolean) {
        viewModelScope.launch {
            queue.setShuffle(enabled)?.let { adoptQueue(it) }
        }
    }

    /**
     * Adopts [snapshot] unless the UI already shows a newer one. A snapshot
     * produced before a queue replacement therefore cannot overwrite the
     * replacement's state. Returns whether it was adopted.
     */
    private fun adoptQueue(
        snapshot: QueueSnapshot,
        currentTrack: Track? = null,
    ): Boolean {
        var adopted = false
        _state.update { current ->
            if (queue.newer(current.queue, snapshot) == null) return@update current
            adopted = true
            current.copy(queue = snapshot, currentTrack = currentTrack ?: current.currentTrack)
        }
        return adopted
    }

    /**
     * Starts the currently selected track only while [token] is still the newest
     * selection. Returns whether the playback job was actually submitted.
     */
    private fun playCurrentIfCurrent(token: Long): Boolean {
        val track = _state.value.currentTrack ?: return false
        return playback.submitIfCurrent(token, PlaybackJob(track = track))
    }

    private suspend fun resolvePlayback(job: PlaybackJob): PreparedPlayback {
        _state.update { it.copy(status = "Resolving ${job.track.title}…", error = null) }
        val quality = earix.settings.snapshot().audioQuality
        val resolved =
            withContext(Dispatchers.IO) {
                resolveAudio(
                    earix.extractor,
                    job.track.videoId,
                    quality.id,
                    System.currentTimeMillis() / 1000,
                )
            }
        return PreparedPlayback(url = resolved.url, tier = resolved.tier)
    }

    /**
     * Applies a still-current selection. It runs on the coordinator's confined
     * scope, so a tap can only be observed here before [isCurrent] is consulted;
     * once the queue is replaced and the media item is set, no tap can interleave
     * between them.
     */
    private suspend fun applyPlayback(
        job: PlaybackJob,
        prepared: PreparedPlayback,
        isCurrent: () -> Boolean,
    ): Boolean {
        val tracks = job.queue
        if (tracks != null) {
            val snapshot = queue.replace(tracks, job.index)
            if (snapshot == null) {
                if (isCurrent()) {
                    _state.update {
                        it.copy(status = null, error = "Playback failed: could not update the queue.")
                    }
                }
                return false
            }
            // A newer selection arrived while the Rust queue was being replaced:
            // do not start this track; the pending selection will replace the queue.
            if (!isCurrent()) return false
            _state.update { it.copy(queue = snapshot, currentTrack = job.track) }
        }
        if (!isCurrent()) return false

        val c =
            controller ?: run {
                _state.update {
                    it.copy(status = null, error = "Playback failed: the player is not ready.")
                }
                return false
            }
        val item =
            MediaItem.Builder()
                .setUri(prepared.url)
                .setMediaId(job.track.videoId)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(job.track.title)
                        .setArtist(job.track.artist)
                        .setArtworkUri(Uri.parse(artworkUrl(job.track.videoId)))
                        .build(),
                )
                .build()
        // Recorded before the item is handed over, so an error raised by
        // prepare/prefetch is attributed to this selection.
        activePlayback.applied(job.track, playback.currentToken())
        c.setMediaItem(item)
        c.prepare()
        if (job.positionMs > 0L) c.seekTo(job.positionMs)
        if (job.play) c.play() else c.pause()
        if (!earix.settings.snapshot().crossfadeEnabled) {
            runCatching { c.volume = 1f }
        }
        trackGeneration++
        _state.update {
            it.copy(status = null, tier = prepared.tier, currentTrack = job.track, error = null)
        }
        earix.history.record(job.track.videoId, job.track.title, job.track.artist)
        savePlaybackState(force = true)
        loadLyrics(job.track)
        return true
    }

    private fun SearchResult.toTrack(): Track =
        Track(videoId = videoId, title = title, artist = artist, durationMs = durationMs)

    private fun handlePlaybackError(error: PlaybackException) {
        val mediaId = controller?.currentMediaItem?.mediaId
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) {
            // Refresh only the item this app actually applied. An error from an
            // outgoing track, or one that arrives while a newer selection is
            // pending, is dropped instead of being submitted as a new selection.
            val refresh =
                activePlayback.refreshJob(mediaId) { token -> isSelectionCurrent(token) }
                    ?: return
            if (!playback.submitIfCurrent(activePlayback.token(), refresh)) return
            _state.update { it.copy(status = "Refreshing stream URL…") }
        } else {
            if (!activePlayback.isActive(mediaId)) return
            _state.update { it.copy(error = "Playback error: ${error.errorCodeName}") }
        }
    }

    private var lyricsJob: Job? = null
    private fun loadLyrics(track: Track) {
        lyricsJob?.cancel()
        val myTrackId = track.videoId
        lyricsJob = viewModelScope.launch {
            _state.update { it.copy(lyrics = null, lyricsState = "loading") }
            val provider = earix.settings.snapshot().lyricsProvider
            val result =
                runCatching {
                    earix.lyrics.load(
                        title = track.title,
                        artist = track.artist,
                        durationMs = track.durationMs,
                        provider = provider,
                        videoId = track.videoId,
                    )
                }.getOrNull()
            if (_state.value.currentTrack?.videoId != myTrackId) return@launch
            val (timeline, state) =
                when (result) {
                    is app.earix.data.LyricsLoadResult.Loaded -> result.timeline to "loaded"
                    app.earix.data.LyricsLoadResult.Empty -> null to "empty"
                    app.earix.data.LyricsLoadResult.Offline -> null to "offline"
                    null -> null to "offline"
                }
            _state.update { it.copy(lyrics = timeline, lyricsState = state) }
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
        val snapshot = queue.append(tracks) ?: return 0
        adoptQueue(snapshot)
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
        if (saved.index !in tracks.indices) return
        // The saved position and auto-play flag travel with the selection, so a
        // later tap can never inherit them through shared mutable state. The
        // coordinator refuses the restore when the user already picked a song
        // while the MediaController was still connecting.
        playback.submitRestore(
            PlaybackJob(
                track = tracks[saved.index],
                queue = tracks,
                index = saved.index,
                positionMs = saved.positionMs,
                play = saved.wasPlaying,
            ),
        )
    }

    override fun onCleared() {
        savePlaybackState(force = true)
        controller?.release()
        controller = null
        super.onCleared()
    }
}
