package app.earix.settings

import java.util.Locale

/**
 * Every persisted setting of Rust Earix, in one immutable value.
 *
 * This is the only settings model: there is no second preference store and no
 * screen-local copy of a value. The defaults below are the approved defaults and
 * are asserted by `SettingsDefaultsTest`, so a stray edit cannot silently flip a
 * default.
 */
data class Settings(
    val appLanguage: AppLanguage = AppLanguage.ENGLISH,
    val audioQuality: AudioQualitySetting = AudioQualitySetting.HIGHEST,
    val autoDownloadLiked: Boolean = false,
    val playExplicitContent: Boolean = true,
    val normalizeVolume: Boolean = false,
    val skipSilence: Boolean = false,
    val equalizerEnabled: Boolean = false,
    val equalizerBands: List<Float> = EqualizerDefaults.FLAT_BANDS,
    val equalizerPreampDb: Float = 0f,
    val savePlaybackState: Boolean = false,
    val killServiceOnExit: Boolean = true,
    val keepServiceAlive: Boolean = false,
    val crossfadeEnabled: Boolean = false,
    val crossfadeSeconds: Int = SettingsKeys.DEFAULT_CROSSFADE_SECONDS,
    val lyricsProvider: LyricsProvider = LyricsProvider.LRCLIB,
    val lyricsOffsetMs: Int = 0,
)

/** App language. The tag is the BCP-47 primary subtag Android's locale APIs take. */
enum class AppLanguage(val tag: String, val autonym: String) {
    ENGLISH("en", "English"),
    HINDI("hi", "हिन्दी"),
    SPANISH("es", "Español"),
    ;

    companion object {
        val DEFAULT: AppLanguage = ENGLISH

        fun fromTag(tag: String?): AppLanguage = entries.firstOrNull { it.tag == tag } ?: DEFAULT
    }
}

/**
 * Audio quality preference. The ids are the strings `earix-ytm`'s
 * `AudioQuality::parse` understands, so the choice reaches the Rust quality
 * ladder unchanged rather than being mapped twice.
 */
enum class AudioQualitySetting(val id: String) {
    LOW("low"),
    NORMAL("normal"),
    HIGH("high"),
    HIGHEST("highest"),
    ;

    companion object {
        val DEFAULT: AudioQualitySetting = HIGHEST

        fun fromId(id: String?): AudioQualitySetting = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/** Lyrics source. `LOCAL` reads sidecar `.lrc` files; `OFF` performs no lookup. */
enum class LyricsProvider(val id: String) {
    LRCLIB("lrclib"),
    LOCAL("local"),
    OFF("off"),
    ;

    companion object {
        val DEFAULT: LyricsProvider = LRCLIB

        fun fromId(id: String?): LyricsProvider = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/** Ten-band equalizer shape shared by the settings model and the DSP. */
object EqualizerDefaults {
    const val BAND_COUNT: Int = 10
    const val MIN_GAIN_DB: Float = -12f
    const val MAX_GAIN_DB: Float = 12f
    const val MIN_PREAMP_DB: Float = -15f
    const val MAX_PREAMP_DB: Float = 0f

    val FLAT_BANDS: List<Float> = List(BAND_COUNT) { 0f }
}

/** Preference file, keys and value bounds. Keys are stable storage contracts. */
object SettingsKeys {
    const val PREFS: String = "earix.settings"

    const val LANGUAGE = "app_language"
    const val AUDIO_QUALITY = "audio_quality"
    const val AUTO_DOWNLOAD_LIKED = "auto_download_liked"
    const val PLAY_EXPLICIT = "play_explicit"
    const val NORMALIZE_VOLUME = "normalize_volume"
    const val SKIP_SILENCE = "skip_silence"
    const val EQUALIZER_ENABLED = "equalizer_enabled"
    const val EQUALIZER_BANDS = "equalizer_bands"
    const val EQUALIZER_PREAMP = "equalizer_preamp_db"
    const val SAVE_PLAYBACK_STATE = "save_playback_state"
    const val KILL_SERVICE_ON_EXIT = "kill_service_on_exit"
    const val KEEP_SERVICE_ALIVE = "keep_service_alive"
    const val CROSSFADE_ENABLED = "crossfade_enabled"
    const val CROSSFADE_SECONDS = "crossfade_seconds"
    const val LYRICS_PROVIDER = "lyrics_provider"
    const val LYRICS_OFFSET_MS = "lyrics_offset_ms"

    const val MIN_CROSSFADE_SECONDS: Int = 2
    const val MAX_CROSSFADE_SECONDS: Int = 12
    const val DEFAULT_CROSSFADE_SECONDS: Int = 6

    /**
     * Every key this build understands. Backup restore only writes keys from
     * this set, so an unknown (newer or hand-edited) key is skipped rather than
     * smuggled into storage.
     */
    val ALL: Set<String> =
        setOf(
            LANGUAGE,
            AUDIO_QUALITY,
            AUTO_DOWNLOAD_LIKED,
            PLAY_EXPLICIT,
            NORMALIZE_VOLUME,
            SKIP_SILENCE,
            EQUALIZER_ENABLED,
            EQUALIZER_BANDS,
            EQUALIZER_PREAMP,
            SAVE_PLAYBACK_STATE,
            KILL_SERVICE_ON_EXIT,
            KEEP_SERVICE_ALIVE,
            CROSSFADE_ENABLED,
            CROSSFADE_SECONDS,
            LYRICS_PROVIDER,
            LYRICS_OFFSET_MS,
        )
}

/**
 * Text form of the equalizer curve and the other non-primitive values.
 *
 * Kept as plain functions (no Android types, no JSON library) so the stored form
 * can be round-tripped by a JVM unit test. Locale is pinned to `Locale.US`
 * because a decimal comma from a device locale would corrupt the stored curve.
 */
object SettingsFormat {
    fun formatDb(value: Float): String = String.format(Locale.US, "%.2f", value)

    fun bandsToString(bands: List<Float>): String =
        List(EqualizerDefaults.BAND_COUNT) { i ->
            formatDb((bands.getOrNull(i) ?: 0f).coerceIn(EqualizerDefaults.MIN_GAIN_DB, EqualizerDefaults.MAX_GAIN_DB))
        }.joinToString(",")

    /**
     * Parses a stored curve, always returning exactly [bandCount] finite gains.
     * Missing, surplus, non-numeric or out-of-range values degrade to a flat band
     * rather than throwing: a corrupt preference must never stop playback.
     */
    fun bandsFromString(raw: String?, bandCount: Int = EqualizerDefaults.BAND_COUNT): List<Float> {
        val parsed =
            raw
                ?.split(',')
                ?.mapNotNull { it.trim().toFloatOrNull() }
                ?.filter { it.isFinite() }
                .orEmpty()
        return List(bandCount) { i ->
            (parsed.getOrNull(i) ?: 0f)
                .coerceIn(EqualizerDefaults.MIN_GAIN_DB, EqualizerDefaults.MAX_GAIN_DB)
        }
    }

    /** Clamps a crossfade duration to the range the UI and the fade engine share. */
    fun clampCrossfadeSeconds(seconds: Int): Int =
        seconds.coerceIn(SettingsKeys.MIN_CROSSFADE_SECONDS, SettingsKeys.MAX_CROSSFADE_SECONDS)
}
