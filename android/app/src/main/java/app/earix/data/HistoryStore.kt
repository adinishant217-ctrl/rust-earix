package app.earix.data

import app.earix.settings.PreferenceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** One played track. History is device-local listening state, nothing else. */
data class HistoryEntry(
    val videoId: String,
    val title: String,
    val artist: String,
    val playedAtMs: Long,
    val playCount: Int = 1,
)

/**
 * Listening history, in its own preference file.
 *
 * "Clear listening history" therefore cannot touch settings, playlists or likes:
 * it removes one key in one file, and nothing else reads that file.
 */
class HistoryStore(
    private val store: PreferenceStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val limit: Int = 15,
    /**
     * Lifetime counts, written before the capped list so evicting a row, removing
     * it by hand or clearing history can never reset a play count.
     */
    private val playCounts: PlayCountStore? = null,
) {
    private val _revision = MutableStateFlow(0)

    /**
     * Advances once after each completed history write.
     *
     * The UI re-reads [entries] when this changes instead of polling or keying
     * off the current track: a replay of the same song advances it too, and the
     * emission happens after the write, so a reader never sees an older value.
     */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun entries(): List<HistoryEntry> = decode(store.string(KEY_HISTORY))

    fun size(): Int = entries().size

    /**
     * Records a play. A repeat of the same video moves it to the top instead of
     * adding a duplicate row; the list is capped so storage stays bounded.
     *
     * The lifetime count in [playCounts] is incremented exactly once per play.
     * When this store has no count yet (the first play after an upgrade), the
     * existing history row seeds it, so a song played four times before the
     * upgrade continues at five rather than restarting at one.
     */
    fun record(
        videoId: String,
        title: String,
        artist: String,
    ) {
        if (videoId.isBlank()) return
        val now = clock()
        val current = entries()
        val previous = current.firstOrNull { it.videoId == videoId }
        val historyPlays = previous?.playCount ?: 0
        val lifetime = playCounts
        val count =
            if (lifetime == null) {
                historyPlays + 1
            } else {
                lifetime.increment(
                    videoId = videoId,
                    title = title,
                    artist = artist,
                    atLeast = maxOf(lifetime.playsOf(videoId), historyPlays),
                    atMs = now,
                )
            }
        val entry =
            HistoryEntry(
                videoId = videoId,
                title = title,
                artist = artist,
                playedAtMs = now,
                playCount = count,
            )
        val next = (listOf(entry) + current.filterNot { it.videoId == videoId }).take(limit)
        store.putString(KEY_HISTORY, encode(next))
        _revision.update { it + 1 }
    }

    /**
     * Removes one listening-history entry and nothing else. The audio file,
     * favourites, follows, downloads and the catalogue are separate stores.
     */
    fun remove(videoId: String): Boolean {
        val current = entries()
        val next = current.filterNot { it.videoId == videoId }
        if (next.size == current.size) return false
        store.putString(KEY_HISTORY, encode(next))
        _revision.update { it + 1 }
        return true
    }

    /**
     * Adds entries from a backup without ever removing a local one.
     *
     * The union is by video id keeping the most recent play, then ordered newest
     * first and capped like a normal [record]. Returns how many ids were new, so
     * a restore can report a real number instead of a guess.
     */
    fun merge(other: List<HistoryEntry>): Int {
        if (other.isEmpty()) return 0
        val existing = entries()
        val existingIds = existing.mapTo(HashSet()) { it.videoId }
        val byId = LinkedHashMap<String, HistoryEntry>(existing.size + other.size)
        (existing + other).forEach { entry ->
            if (entry.videoId.isBlank()) return@forEach
            val current = byId[entry.videoId]
            if (current == null) {
                byId[entry.videoId] = entry
            } else if (entry.playedAtMs > current.playedAtMs) {
                byId[entry.videoId] = entry.copy(playCount = maxOf(entry.playCount, current.playCount))
            } else {
                byId[entry.videoId] = current.copy(playCount = maxOf(entry.playCount, current.playCount))
            }
        }
        val merged = byId.values.sortedByDescending { it.playedAtMs }.take(limit)
        if (merged.isNotEmpty()) {
            store.putString(KEY_HISTORY, encode(merged))
            _revision.update { it + 1 }
        }
        return other
            .map { it.videoId }
            .filter { it.isNotBlank() && it !in existingIds }
            .toSet()
            .size
    }

    /** Deletes the listening history only. */
    fun clear() {
        store.putString(KEY_HISTORY, "")
        _revision.update { it + 1 }
    }

    companion object {
        const val PREFS: String = "earix.history"
        const val KEY_HISTORY: String = "listening_history"

        internal fun encode(entries: List<HistoryEntry>): String =
            entries.joinToString("\n") { entry ->
                listOf(
                    entry.playedAtMs.toString(),
                    PrefsCodec.escape(entry.videoId),
                    PrefsCodec.escape(entry.title),
                    PrefsCodec.escape(entry.artist),
                    entry.playCount.toString(),
                ).joinToString("|")
            }

        internal fun decode(raw: String?): List<HistoryEntry> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw
                .lineSequence()
                .mapNotNull { line ->
                    val fields = PrefsCodec.splitFields(line)
                    if (fields.size < 4) return@mapNotNull null
                    val playedAt = fields[0].toLongOrNull() ?: return@mapNotNull null
                    val videoId = fields[1].takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val playCount =
                        fields.getOrNull(4)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    HistoryEntry(videoId, fields[2], fields[3], playedAt, playCount)
                }.toList()
        }
    }
}
