package app.earix

import android.app.Application
import app.earix.data.HistoryStore
import app.earix.data.LibraryStore
import app.earix.data.SearchHistoryStore
import app.earix.data.LyricsRepository
import app.earix.data.PlayCountStore
import app.earix.data.PlaybackStateStore
import app.earix.data.YtMusicRepository
import app.earix.extract.AndroidExtractor
import app.earix.extract.EarixDownloader
import app.earix.extract.PipePipeDownloader
import app.earix.playback.AudioRuntime
import app.earix.settings.SettingsKeys
import app.earix.settings.SettingsRepository
import app.earix.settings.SharedPreferenceStore

/**
 * Process-wide singletons. Deliberately small: the queue lives in Rust, so there
 * is no second source of truth to keep in sync here.
 */
class EarixApp : Application() {
    lateinit var extractor: AndroidExtractor
        private set
    lateinit var music: YtMusicRepository
        private set
    lateinit var lyrics: LyricsRepository
        private set

    /** The one settings model, read by the UI and applied live by the service. */
    lateinit var settings: SettingsRepository
        private set

    /** Listening history, in its own preference file so it can be cleared alone. */
    lateinit var history: HistoryStore
        private set

    /** Lifetime play counts, in their own file so history edits can never reset them. */
    lateinit var playCounts: PlayCountStore
        private set

    /** Local favourites and followed artists, separate from listening history. */
    lateinit var library: LibraryStore
        private set

    /** Recent search queries, persisted separately. */
    lateinit var searchHistory: SearchHistoryStore
        private set

    /** Saved queue and position for the optional playback-state restore. */
    lateinit var playbackState: PlaybackStateStore
        private set

    /** Live DSP state read by the audio processors on the audio thread. */
    val audioRuntime: AudioRuntime = AudioRuntime()

    /**
     * Process-scoped intro flag: the brand clip plays on a cold start only, so
     * activity recreation and ordinary navigation can never replay it.
     */
    var introPlayed: Boolean = false

    override fun onCreate() {
        super.onCreate()
        val settingsStore = SharedPreferenceStore(this, SettingsKeys.PREFS)
        settings = SettingsRepository(settingsStore)
        playbackState = PlaybackStateStore(settingsStore)
        playCounts = PlayCountStore(SharedPreferenceStore(this, PlayCountStore.PREFS))
        history =
            HistoryStore(
                SharedPreferenceStore(this, HistoryStore.PREFS),
                playCounts = playCounts,
            )
        library = LibraryStore(SharedPreferenceStore(this, LibraryStore.PREFS))
        searchHistory = SearchHistoryStore(SharedPreferenceStore(this, SearchHistoryStore.PREFS))
        extractor = AndroidExtractor(PipePipeDownloader(), EarixDownloader())
        extractor.init()
        music = YtMusicRepository()
        lyrics = LyricsRepository(this)
    }

    companion object {
        fun from(app: Application): EarixApp = app as EarixApp
    }
}
