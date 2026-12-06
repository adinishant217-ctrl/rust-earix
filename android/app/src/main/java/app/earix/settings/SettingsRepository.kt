package app.earix.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The one reader and writer of [Settings].
 *
 * Every mutation is persisted before the new value is published, so the UI, the
 * playback service and a fresh process all see the same thing. Reads are a
 * `StateFlow`, which is how the service applies audio changes live and how the
 * Settings screen keeps its switches in step with storage.
 */
class SettingsRepository(private val store: PreferenceStore) {
    private val lock = Any()
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Settings> = _state.asStateFlow()

    /** Current value without collecting; safe from any thread. */
    fun snapshot(): Settings = _state.value

    /** Re-reads storage, used when another process may have written. */
    fun reload() {
        synchronized(lock) { _state.value = load() }
    }

    fun setLanguage(value: AppLanguage) = update { it.copy(appLanguage = value) }

    fun setAudioQuality(value: AudioQualitySetting) = update { it.copy(audioQuality = value) }

    fun setAutoDownloadLiked(enabled: Boolean) = update { it.copy(autoDownloadLiked = enabled) }

    fun setPlayExplicitContent(enabled: Boolean) = update { it.copy(playExplicitContent = enabled) }

    fun setNormalizeVolume(enabled: Boolean) = update { it.copy(normalizeVolume = enabled) }

    fun setSkipSilence(enabled: Boolean) = update { it.copy(skipSilence = enabled) }

    fun setEqualizerEnabled(enabled: Boolean) = update { it.copy(equalizerEnabled = enabled) }

    fun setEqualizerBands(bands: List<Float>) =
        update {
            it.copy(
                equalizerBands =
                    SettingsFormat.bandsFromString(SettingsFormat.bandsToString(bands)),
            )
        }

    fun setEqualizerPreampDb(db: Float) =
        update { it.copy(equalizerPreampDb = db.coerceIn(EqualizerDefaults.MIN_PREAMP_DB, 0f)) }

    /** Resets the curve and the preamp; the enable switch is left as the user set it. */
    fun resetEqualizer() =
        update {
            it.copy(
                equalizerBands = EqualizerDefaults.FLAT_BANDS,
                equalizerPreampDb = 0f,
            )
        }

    fun setSavePlaybackState(enabled: Boolean) = update { it.copy(savePlaybackState = enabled) }

    /**
     * Kill on exit and keep alive are opposites, so enabling one clears the other.
     * That is enforced here rather than in the UI, where two switches could drift.
     */
    fun setKillServiceOnExit(enabled: Boolean) =
        update {
            if (enabled) {
                it.copy(killServiceOnExit = true, keepServiceAlive = false)
            } else {
                it.copy(killServiceOnExit = false)
            }
        }

    fun setKeepServiceAlive(enabled: Boolean) =
        update {
            if (enabled) {
                it.copy(keepServiceAlive = true, killServiceOnExit = false)
            } else {
                it.copy(keepServiceAlive = false)
            }
        }

    fun setCrossfadeEnabled(enabled: Boolean) = update { it.copy(crossfadeEnabled = enabled) }

    fun setCrossfadeSeconds(seconds: Int) =
        update { it.copy(crossfadeSeconds = SettingsFormat.clampCrossfadeSeconds(seconds)) }

    fun setLyricsProvider(value: LyricsProvider) = update { it.copy(lyricsProvider = value) }

    fun setLyricsOffsetMs(ms: Int) = update { it.copy(lyricsOffsetMs = ms) }

    private fun update(transform: (Settings) -> Settings) {
        synchronized(lock) {
            val next = transform(_state.value)
            if (next == _state.value) return
            persist(next)
            _state.value = next
        }
    }

    /**
     * The persisted form of the current settings, for a backup file.
     *
     * Values are written exactly as [persist] writes them, so a restore goes
     * through the same parsing and clamping as a normal read.
     */
    fun exportValues(): Map<String, String> {
        val settings = snapshot()
        return linkedMapOf(
            SettingsKeys.LANGUAGE to settings.appLanguage.tag,
            SettingsKeys.AUDIO_QUALITY to settings.audioQuality.id,
            SettingsKeys.AUTO_DOWNLOAD_LIKED to settings.autoDownloadLiked.toString(),
            SettingsKeys.PLAY_EXPLICIT to settings.playExplicitContent.toString(),
            SettingsKeys.NORMALIZE_VOLUME to settings.normalizeVolume.toString(),
            SettingsKeys.SKIP_SILENCE to settings.skipSilence.toString(),
            SettingsKeys.EQUALIZER_ENABLED to settings.equalizerEnabled.toString(),
            SettingsKeys.EQUALIZER_BANDS to SettingsFormat.bandsToString(settings.equalizerBands),
            SettingsKeys.EQUALIZER_PREAMP to SettingsFormat.formatDb(settings.equalizerPreampDb),
            SettingsKeys.SAVE_PLAYBACK_STATE to settings.savePlaybackState.toString(),
            SettingsKeys.KILL_SERVICE_ON_EXIT to settings.killServiceOnExit.toString(),
            SettingsKeys.KEEP_SERVICE_ALIVE to settings.keepServiceAlive.toString(),
            SettingsKeys.CROSSFADE_ENABLED to settings.crossfadeEnabled.toString(),
            SettingsKeys.CROSSFADE_SECONDS to settings.crossfadeSeconds.toString(),
            SettingsKeys.LYRICS_PROVIDER to settings.lyricsProvider.id,
            SettingsKeys.LYRICS_OFFSET_MS to settings.lyricsOffsetMs.toString(),
        )
    }

    /**
     * Writes the known keys from a backup and re-reads the model.
     *
     * Unknown keys are ignored, unparseable values fall back to the default in
     * [load], and the mutual exclusion of the two service switches is re-applied
     * by [load] as well, so a restored file can never create a contradiction.
     * Returns how many keys were recognised.
     */
    fun applyValues(values: Map<String, String>): Int {
        synchronized(lock) {
            var applied = 0
            values.forEach { (key, value) ->
                when (key) {
                    SettingsKeys.LANGUAGE -> {
                        store.putString(key, AppLanguage.fromTag(value).tag)
                        applied++
                    }
                    SettingsKeys.AUDIO_QUALITY -> {
                        store.putString(key, AudioQualitySetting.fromId(value).id)
                        applied++
                    }
                    SettingsKeys.AUTO_DOWNLOAD_LIKED,
                    SettingsKeys.PLAY_EXPLICIT,
                    SettingsKeys.NORMALIZE_VOLUME,
                    SettingsKeys.SKIP_SILENCE,
                    SettingsKeys.EQUALIZER_ENABLED,
                    SettingsKeys.SAVE_PLAYBACK_STATE,
                    SettingsKeys.KILL_SERVICE_ON_EXIT,
                    SettingsKeys.KEEP_SERVICE_ALIVE,
                    SettingsKeys.CROSSFADE_ENABLED
                    -> {
                        value.toBooleanStrictOrNull()?.let {
                            store.putBoolean(key, it)
                            applied++
                        }
                    }
                    SettingsKeys.EQUALIZER_BANDS -> {
                        store.putString(key, SettingsFormat.bandsToString(SettingsFormat.bandsFromString(value)))
                        applied++
                    }
                    SettingsKeys.EQUALIZER_PREAMP -> {
                        val db = value.toFloatOrNull()?.takeIf { it.isFinite() }
                        if (db != null) {
                            store.putString(
                                key,
                                SettingsFormat.formatDb(
                                    db.coerceIn(EqualizerDefaults.MIN_PREAMP_DB, EqualizerDefaults.MAX_PREAMP_DB),
                                ),
                            )
                            applied++
                        }
                    }
                    SettingsKeys.CROSSFADE_SECONDS -> {
                        value.toIntOrNull()?.let {
                            store.putInt(key, SettingsFormat.clampCrossfadeSeconds(it))
                            applied++
                        }
                    }
                    SettingsKeys.LYRICS_PROVIDER -> {
                        store.putString(key, LyricsProvider.fromId(value).id)
                        applied++
                    }
                    SettingsKeys.LYRICS_OFFSET_MS -> {
                        value.toIntOrNull()?.let {
                            store.putInt(key, it)
                            applied++
                        }
                    }
                }
            }
            _state.value = load()
            return applied
        }
    }

    private fun load(): Settings {
        val defaults = Settings()
        val loaded = Settings(
            appLanguage = AppLanguage.fromTag(store.string(SettingsKeys.LANGUAGE)),
            audioQuality = AudioQualitySetting.fromId(store.string(SettingsKeys.AUDIO_QUALITY)),
            autoDownloadLiked = store.boolean(SettingsKeys.AUTO_DOWNLOAD_LIKED, defaults.autoDownloadLiked),
            playExplicitContent = store.boolean(SettingsKeys.PLAY_EXPLICIT, defaults.playExplicitContent),
            normalizeVolume = store.boolean(SettingsKeys.NORMALIZE_VOLUME, defaults.normalizeVolume),
            skipSilence = store.boolean(SettingsKeys.SKIP_SILENCE, defaults.skipSilence),
            equalizerEnabled = store.boolean(SettingsKeys.EQUALIZER_ENABLED, defaults.equalizerEnabled),
            equalizerBands =
                SettingsFormat.bandsFromString(store.string(SettingsKeys.EQUALIZER_BANDS)),
            equalizerPreampDb =
                store
                    .string(SettingsKeys.EQUALIZER_PREAMP)
                    ?.toFloatOrNull()
                    ?.takeIf { it.isFinite() }
                    ?.coerceIn(EqualizerDefaults.MIN_PREAMP_DB, 0f)
                    ?: defaults.equalizerPreampDb,
            savePlaybackState = store.boolean(SettingsKeys.SAVE_PLAYBACK_STATE, defaults.savePlaybackState),
            killServiceOnExit = store.boolean(SettingsKeys.KILL_SERVICE_ON_EXIT, defaults.killServiceOnExit),
            keepServiceAlive = store.boolean(SettingsKeys.KEEP_SERVICE_ALIVE, defaults.keepServiceAlive),
            crossfadeEnabled = store.boolean(SettingsKeys.CROSSFADE_ENABLED, defaults.crossfadeEnabled),
            crossfadeSeconds =
                SettingsFormat.clampCrossfadeSeconds(
                    store.int(SettingsKeys.CROSSFADE_SECONDS, defaults.crossfadeSeconds),
                ),
            lyricsProvider = LyricsProvider.fromId(store.string(SettingsKeys.LYRICS_PROVIDER)),
            lyricsOffsetMs = store.int(SettingsKeys.LYRICS_OFFSET_MS, defaults.lyricsOffsetMs),
        )
        // Storage can be written by an older build (or a restored backup). Kill
        // on exit and keep alive are opposites, so a contradictory pair is
        // resolved here, in the one place that reads storage, not in the UI.
        return if (loaded.killServiceOnExit && loaded.keepServiceAlive) {
            loaded.copy(keepServiceAlive = false)
        } else {
            loaded
        }
    }

    private fun persist(settings: Settings) {
        store.putString(SettingsKeys.LANGUAGE, settings.appLanguage.tag)
        store.putString(SettingsKeys.AUDIO_QUALITY, settings.audioQuality.id)
        store.putBoolean(SettingsKeys.AUTO_DOWNLOAD_LIKED, settings.autoDownloadLiked)
        store.putBoolean(SettingsKeys.PLAY_EXPLICIT, settings.playExplicitContent)
        store.putBoolean(SettingsKeys.NORMALIZE_VOLUME, settings.normalizeVolume)
        store.putBoolean(SettingsKeys.SKIP_SILENCE, settings.skipSilence)
        store.putBoolean(SettingsKeys.EQUALIZER_ENABLED, settings.equalizerEnabled)
        store.putString(SettingsKeys.EQUALIZER_BANDS, SettingsFormat.bandsToString(settings.equalizerBands))
        store.putString(SettingsKeys.EQUALIZER_PREAMP, SettingsFormat.formatDb(settings.equalizerPreampDb))
        store.putBoolean(SettingsKeys.SAVE_PLAYBACK_STATE, settings.savePlaybackState)
        store.putBoolean(SettingsKeys.KILL_SERVICE_ON_EXIT, settings.killServiceOnExit)
        store.putBoolean(SettingsKeys.KEEP_SERVICE_ALIVE, settings.keepServiceAlive)
        store.putBoolean(SettingsKeys.CROSSFADE_ENABLED, settings.crossfadeEnabled)
        store.putInt(SettingsKeys.CROSSFADE_SECONDS, settings.crossfadeSeconds)
        store.putString(SettingsKeys.LYRICS_PROVIDER, settings.lyricsProvider.id)
        store.putInt(SettingsKeys.LYRICS_OFFSET_MS, settings.lyricsOffsetMs)
    }
}
