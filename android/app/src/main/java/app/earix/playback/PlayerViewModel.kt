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
import app.earix.data.SearchResult
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
    val results: List<SearchResult> = emptyList(),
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

    init {
        connect()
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
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            handlePlaybackError(error)
                        }
                    },
                )
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    fun onQueryChange(value: String) {
        _state.update { it.copy(query = value) }
    }

    fun search() {
        val query = _state.value.query
        if (query.isBlank()) return
        _state.update { it.copy(searching = true, error = null, results = emptyList()) }
        viewModelScope.launch {
            runCatching { earix.music.search(query) }
                .onSuccess { found ->
                    _state.update {
                        it.copy(
                            searching = false,
                            results = found,
                            error = if (found.isEmpty()) "No results for \"$query\"" else null,
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(searching = false, error = "Search failed: ${err.message}")
                    }
                }
        }
    }

    /** Queue the search results in Rust, then play [index]. */
    fun playFromResults(index: Int) {
        val results = _state.value.results
        if (index !in results.indices) return
        val tracks =
            results.map {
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
                _state.update { it.copy(status = "Resolving ${track.title}…", error = null) }
                val resolved =
                    withContext(Dispatchers.IO) {
                        resolveAudio(
                            earix.extractor,
                            track.videoId,
                            "highest",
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
                c.play()
                _state.update {
                    it.copy(status = null, tier = resolved.tier, currentTrack = track, error = null)
                }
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
            val timeline =
                runCatching { earix.lyrics.load(track.title, track.artist, track.durationMs) }
                    .getOrNull()
            _state.update { it.copy(lyrics = timeline) }
        }
    }

    override fun onCleared() {
        controller?.release()
        controller = null
        super.onCleared()
    }
}
