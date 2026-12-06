package app.earix.data

/**
 * The original Kotlin Earix started a tapped Search result as a YouTube Music
 * radio: the automatix playlist id `RDAMVM<videoId>`. This build keeps that
 * exact id so the same request is sent, and the selected track stays the first
 * queue entry whether or not the radio response already contains it.
 */
const val RADIO_PLAYLIST_PREFIX: String = "RDAMVM"

/** Upper bound on radio entries kept, so one tap cannot build an endless queue. */
const val RADIO_QUEUE_LIMIT: Int = 50

private val RADIO_VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

/**
 * The automatix playlist id for [videoId], or null when the id is missing or
 * malformed. A null id must never be turned into `RDAMVM` and sent.
 */
fun radioPlaylistId(videoId: String): String? {
    val id = videoId.trim()
    if (!RADIO_VIDEO_ID.matches(id)) return null
    return RADIO_PLAYLIST_PREFIX + id
}

/**
 * Builds the radio queue with the tapped track first.
 *
 * [related] is the radio response for the tapped track's `RDAMVM` playlist; it
 * may be empty when radio resolution failed, in which case only the selected
 * track is queued. Unrelated search results are never added here.
 */
fun radioSelection(
    selected: SearchResult,
    related: List<SearchResult>,
): PlaybackSelection {
    if (selected.videoId.isBlank()) return PlaybackSelection(emptyList(), 0)

    val seen = HashSet<String>()
    val tracks = ArrayList<SearchResult>(minOf(related.size + 1, RADIO_QUEUE_LIMIT))
    if (seen.add(selected.videoId)) tracks += selected

    for (track in related) {
        if (tracks.size >= RADIO_QUEUE_LIMIT) break
        if (track.videoId.isBlank() || !seen.add(track.videoId)) continue
        tracks += track
    }

    val index = tracks.indexOfFirst { it.videoId == selected.videoId }.coerceAtLeast(0)
    return PlaybackSelection(tracks = tracks, index = index)
}
