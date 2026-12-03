package app.earix.data

import app.earix.settings.SettingsRepository

/** What a restore actually changed, so the UI can report it instead of guessing. */
data class RestoreOutcome(
    val settingsApplied: Int,
    val historyAdded: Int,
    val queueTracksRestored: Int,
)

/**
 * Backup and restore over the data this build really has.
 *
 * Rust Earix stores exactly three things: settings, listening history and
 * (optionally) the saved queue. There is no library database, no likes and no
 * playlists, so a backup of those would be fiction. What is here is the real
 * set, and restore is non-destructive by design:
 *
 *  - settings in the file are applied for the keys this build knows;
 *  - history is **merged**, so restoring an older file can never delete tracks
 *    you have listened to since;
 *  - the saved queue is replaced only when the file carries one, and it is
 *    restored paused so a restore cannot start audio on its own.
 *
 * The file is read and validated before this class is called, and the current
 * data is left untouched if validation failed.
 */
class BackupRepository(
    private val settings: SettingsRepository,
    private val history: HistoryStore,
    private val playbackState: PlaybackStateStore,
    private val appVersion: String,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    fun export(): String =
        BackupFormat.encode(
            createdAtMs = clock(),
            appVersion = appVersion,
            settings = settings.exportValues(),
            history = history.entries(),
            playback = playbackState.load(),
        )

    fun inspect(text: String): BackupResult = BackupFormat.decode(text)

    fun restore(payload: BackupPayload): RestoreOutcome {
        val applied = settings.applyValues(payload.settings)
        val added = history.merge(payload.history)
        val restored =
            payload.playback?.let { saved ->
                if (saved.tracks.isEmpty()) return@let 0
                // Honour the (possibly just restored) setting before writing:
                // a user who has save-playback-state off must not be given a
                // stored queue by a backup.
                if (!settings.snapshot().savePlaybackState) return@let 0
                playbackState.save(
                    tracks = saved.tracks,
                    index = saved.index,
                    positionMs = saved.positionMs,
                    // Never resume audio from a restore: the user asked to load
                    // data, not to start playback.
                    wasPlaying = false,
                )
                saved.tracks.size
            } ?: 0
        return RestoreOutcome(
            settingsApplied = applied,
            historyAdded = added,
            queueTracksRestored = restored,
        )
    }
}
