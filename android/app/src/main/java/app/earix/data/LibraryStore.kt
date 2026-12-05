package app.earix.data

import app.earix.settings.PreferenceStore

/** A song saved to the local Library, independent of listening history. */
data class LibraryTrack(
    val videoId: String,
    val title: String,
    val artist: String,
)

/**
 * Device-local favourites and followed artists for the Library.
 *
 * This is deliberately separate from [HistoryStore]: deleting a listening-history
 * entry can never remove a favourite or a follow, and clearing history leaves both
 * collections untouched. No catalogue or playback data lives here.
 */
class LibraryStore(private val store: PreferenceStore) {
    fun favorites(): List<LibraryTrack> = decodeTracks(store.string(KEY_FAVORITES))

    fun isFavorite(videoId: String): Boolean = favorites().any { it.videoId == videoId }

    /** Adds or removes a favourite. Returns the new state: true means saved. */
    fun toggleFavorite(track: LibraryTrack): Boolean {
        if (track.videoId.isBlank()) return false
        val current = favorites()
        val existing = current.firstOrNull { it.videoId == track.videoId }
        if (existing != null) {
            store.putString(KEY_FAVORITES, encodeTracks(current.filterNot { it.videoId == track.videoId }))
            return false
        }
        store.putString(KEY_FAVORITES, encodeTracks((listOf(track) + current).take(MAX_FAVORITES)))
        return true
    }

    fun removeFavorite(videoId: String): Boolean {
        val current = favorites()
        val next = current.filterNot { it.videoId == videoId }
        if (next.size == current.size) return false
        store.putString(KEY_FAVORITES, encodeTracks(next))
        return true
    }

    fun followedArtists(): List<String> = decodeArtists(store.string(KEY_FOLLOWED))

    fun isFollowing(artist: String): Boolean = followedArtists().any { it.equals(artist, ignoreCase = true) }

    /** Adds or removes a followed artist. Returns the new state: true means following. */
    fun toggleFollowArtist(artist: String): Boolean {
        val name = artist.trim()
        if (name.isBlank()) return false
        val current = followedArtists()
        if (current.any { it.equals(name, ignoreCase = true) }) {
            store.putString(
                KEY_FOLLOWED,
                encodeArtists(current.filterNot { it.equals(name, ignoreCase = true) }),
            )
            return false
        }
        store.putString(KEY_FOLLOWED, encodeArtists((listOf(name) + current).take(MAX_ARTISTS)))
        return true
    }

    companion object {
        const val PREFS: String = "earix.library"
        const val KEY_FAVORITES: String = "favorite_songs"
        const val KEY_FOLLOWED: String = "followed_artists"

        private const val MAX_FAVORITES = 200
        private const val MAX_ARTISTS = 100

        internal fun encodeTracks(tracks: List<LibraryTrack>): String =
            tracks.joinToString("\n") { track ->
                listOf(
                    PrefsCodec.escape(track.videoId),
                    PrefsCodec.escape(track.title),
                    PrefsCodec.escape(track.artist),
                ).joinToString("|")
            }

        internal fun decodeTracks(raw: String?): List<LibraryTrack> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw
                .lineSequence()
                .mapNotNull { line ->
                    val fields = PrefsCodec.splitFields(line)
                    val videoId = fields.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    LibraryTrack(
                        videoId = videoId,
                        title = fields.getOrElse(1) { "" },
                        artist = fields.getOrElse(2) { "" },
                    )
                }
                .distinctBy { it.videoId }
                .toList()
        }

        internal fun encodeArtists(artists: List<String>): String =
            artists.joinToString("\n") { PrefsCodec.escape(it) }

        internal fun decodeArtists(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw
                .lineSequence()
                .map { PrefsCodec.unescape(it).trim() }
                .filter { it.isNotBlank() }
                .distinctBy { it.lowercase() }
                .toList()
        }
    }
}
