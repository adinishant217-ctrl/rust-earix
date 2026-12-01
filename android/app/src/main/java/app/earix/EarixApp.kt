package app.earix

import android.app.Application
import app.earix.data.LyricsRepository
import app.earix.data.YtMusicRepository
import app.earix.extract.AndroidExtractor
import app.earix.extract.EarixDownloader
import app.earix.extract.PipePipeDownloader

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

    /**
     * Process-scoped intro flag: the brand clip plays on a cold start only, so
     * activity recreation and ordinary navigation can never replay it.
     */
    var introPlayed: Boolean = false

    override fun onCreate() {
        super.onCreate()
        extractor = AndroidExtractor(PipePipeDownloader(), EarixDownloader())
        extractor.init()
        music = YtMusicRepository()
        lyrics = LyricsRepository()
    }

    companion object {
        fun from(app: Application): EarixApp = app as EarixApp
    }
}
