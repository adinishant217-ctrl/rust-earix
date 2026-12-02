package app.earix.data

import app.earix.settings.PreferenceStore

/** A track as stored in the saved playback state. */
data class SavedTrack(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long?,
)

/** The queue, cursor and position to restore after a restart. */
data class SavedPlayback(
    val tracks: List<SavedTrack>,
    val index: Int,
    val positionMs: Long,
    val wasPlaying: Boolean,
    val savedAtMs: Long,
)

/**
 * The "save playback state" storage.
 *
 * It reads and writes one key in the settings preference file and never touches
 * the Rust queue: restoring hands the tracks back to `PlayerEngine.setQueue`, so
 * Rust still owns the queue and the revision counter.
 */
class PlaybackStateStore(private val store: PreferenceStore) {
    fun save(
        tracks: List<SavedTrack>,
        index: Int,
        positionMs: Long,
        wasPlaying: Boolean,
        savedAtMs: Long = System.currentTimeMillis(),
    ) {
        if (tracks.isEmpty()) {
            clear()
            return
        }
        store.putString(KEY, encode(tracks, index, positionMs, wasPlaying, savedAtMs))
    }

    fun load(): SavedPlayback? = decode(store.string(KEY))

    fun clear() {
        store.putString(KEY, "")
    }

    companion object {
        const val KEY: String = "saved_playback"
        private const val VERSION = "v1"

        internal fun encode(
            tracks: List<SavedTrack>,
            index: Int,
            positionMs: Long,
            wasPlaying: Boolean,
            savedAtMs: Long,
        ): String =
            buildString {
                val safeIndex = index.coerceIn(0, (tracks.size - 1).coerceAtLeast(0))
                append(
                    listOf(
                        VERSION,
                        safeIndex.toString(),
                        positionMs.coerceAtLeast(0L).toString(),
                        if (wasPlaying) "1" else "0",
                        savedAtMs.toString(),
                    ).joinToString("|"),
                )
                tracks.forEach { track ->
                    append('\n')
                    append(
                        listOf(
                            PrefsCodec.escape(track.videoId),
                            PrefsCodec.escape(track.title),
                            PrefsCodec.escape(track.artist),
                            track.durationMs?.takeIf { it > 0 }?.toString().orEmpty(),
                        ).joinToString("|"),
                    )
                }
            }

        internal fun decode(raw: String?): SavedPlayback? {
            if (raw.isNullOrBlank()) return null
            val lines = raw.split('\n')
            if (lines.isEmpty()) return null
            val header = PrefsCodec.splitFields(lines[0])
            if (header.size < 5 || header[0] != VERSION) return null
            val index = header[1].toIntOrNull() ?: return null
            val position = header[2].toLongOrNull() ?: 0L
            val wasPlaying = header[3] == "1"
            val savedAt = header[4].toLongOrNull() ?: 0L
            val tracks =
                lines.drop(1).mapNotNull { line ->
                    val fields = PrefsCodec.splitFields(line)
                    if (fields.size < 3) return@mapNotNull null
                    val videoId = fields[0].takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    SavedTrack(
                        videoId = videoId,
                        title = fields[1],
                        artist = fields[2],
                        durationMs = fields.getOrNull(3)?.toLongOrNull()?.takeIf { it > 0 },
                    )
                }
            if (tracks.isEmpty()) return null
            return SavedPlayback(
                tracks = tracks,
                index = index.coerceIn(0, tracks.lastIndex),
                positionMs = position.coerceAtLeast(0L),
                wasPlaying = wasPlaying,
                savedAtMs = savedAt,
            )
        }
    }
}
