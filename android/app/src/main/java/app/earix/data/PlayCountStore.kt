package app.earix.data

import app.earix.settings.PreferenceStore

/** Lifetime play statistics for one track, keyed by its stable video id. */
data class PlayStat(
    val videoId: String,
    val plays: Int,
    val lastPlayedMs: Long,
    val title: String,
    val artist: String,
)

/**
 * Lifetime play counts, in their own preference file.
 *
 * Deliberately independent of [HistoryStore]: the recent list is capped at 15
 * songs and its entries can be evicted, removed by hand or cleared, while these
 * counts keep growing. "Most Played" reads this store, never the recent list.
 *
 * Bounded by [limit] so storage cannot grow without limit; the least recently
 * played track is dropped first, which only affects tracks that have not been
 * played for a very long time.
 */
class PlayCountStore(
    private val store: PreferenceStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val limit: Int = 500,
) {
    fun all(): List<PlayStat> = decode(store.string(KEY_PLAYS))

    /** Lifetime plays for one video id, or 0 when it has never been counted. */
    fun playsOf(videoId: String): Int = all().firstOrNull { it.videoId == videoId }?.plays ?: 0

    /**
     * Most played first, then most recently played. The id is the final tiebreak
     * so the order is stable between reads instead of depending on map order.
     */
    fun top(count: Int = 20): List<PlayStat> =
        all()
            .sortedWith(
                compareByDescending<PlayStat> { it.plays }
                    .thenByDescending { it.lastPlayedMs }
                    .thenBy { it.videoId },
            )
            .take(count)

    /**
     * Counts one play and returns the new lifetime total.
     *
     * [atLeast] seeds the count when this store has no record yet but another
     * source (a history entry written by an older build) does, so an upgrade
     * continues the existing count instead of restarting at 1. Exactly one play
     * is added per call, so a repeat cannot double count.
     */
    fun increment(
        videoId: String,
        title: String,
        artist: String,
        atLeast: Int = 0,
        atMs: Long = clock(),
    ): Int {
        if (videoId.isBlank()) return 0
        val current = all()
        val previous = current.firstOrNull { it.videoId == videoId }
        val plays = maxOf(previous?.plays ?: 0, atLeast.coerceAtLeast(0)) + 1
        val stat = PlayStat(videoId, plays, atMs, title, artist)
        val next = (listOf(stat) + current.filterNot { it.videoId == videoId }).take(limit)
        store.putString(KEY_PLAYS, encode(next))
        return plays
    }

    /**
     * Merges imported counts without ever lowering a local one: the higher count
     * and the later play time win. Returns how many ids were new to this store.
     */
    fun merge(other: List<PlayStat>): Int {
        if (other.isEmpty()) return 0
        val existing = all()
        val existingIds = existing.mapTo(HashSet()) { it.videoId }
        val byId = LinkedHashMap<String, PlayStat>(existing.size + other.size)
        (existing + other).forEach { stat ->
            if (stat.videoId.isBlank()) return@forEach
            val current = byId[stat.videoId]
            byId[stat.videoId] =
                if (current == null) {
                    stat.copy(plays = stat.plays.coerceAtLeast(1))
                } else {
                    val later = if (stat.lastPlayedMs >= current.lastPlayedMs) stat else current
                    later.copy(plays = maxOf(current.plays, stat.plays))
                }
        }
        val merged = byId.values.sortedByDescending { it.lastPlayedMs }.take(limit)
        if (merged.isNotEmpty()) store.putString(KEY_PLAYS, encode(merged))
        return other
            .map { it.videoId }
            .filter { it.isNotBlank() && it !in existingIds }
            .toSet()
            .size
    }

    companion object {
        const val PREFS: String = "earix.playcounts"
        const val KEY_PLAYS: String = "lifetime_plays"

        internal fun encode(stats: List<PlayStat>): String =
            stats.joinToString("\n") { stat ->
                listOf(
                    PrefsCodec.escape(stat.videoId),
                    stat.plays.toString(),
                    stat.lastPlayedMs.toString(),
                    PrefsCodec.escape(stat.title),
                    PrefsCodec.escape(stat.artist),
                ).joinToString("|")
            }

        internal fun decode(raw: String?): List<PlayStat> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw
                .lineSequence()
                .mapNotNull { line ->
                    val fields = PrefsCodec.splitFields(line)
                    if (fields.size < 3) return@mapNotNull null
                    val videoId = fields[0].takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val plays = fields[1].toIntOrNull()?.coerceAtLeast(1) ?: return@mapNotNull null
                    val lastPlayed = fields[2].toLongOrNull() ?: return@mapNotNull null
                    PlayStat(
                        videoId = videoId,
                        plays = plays,
                        lastPlayedMs = lastPlayed,
                        title = fields.getOrElse(3) { "" },
                        artist = fields.getOrElse(4) { "" },
                    )
                }.toList()
        }
    }
}
