package app.earix.data

import java.net.URLEncoder

/** The catalogue entities a Search row can point at. */
enum class CatalogueKind(val label: String) {
    ALBUM("album"),
    ARTIST("artist"),
    PLAYLIST("playlist"),
    PODCAST("podcast"),
}

/**
 * A non-playable Search row resolved to its YouTube Music page.
 *
 * This build has no in-app album/artist/playlist/podcast detail screens, so the
 * only safe destination is the catalogue page itself; [url] is the exact page
 * for [browseId], never a search or a guess.
 */
data class CatalogueTarget(
    val kind: CatalogueKind,
    val browseId: String,
    val url: String,
) {
    companion object {
        const val BASE_URL: String = "https://music.youtube.com"
        const val BROWSE_PATH: String = "/browse"
        const val PLAYLIST_PATH: String = "/playlist?list="
        const val CHANNEL_PATH: String = "/channel"

        /**
         * YouTube Music browse/playlist ids are base64-url-ish: letters, digits,
         * `-` and `_`. Anything else is not an id this app will put in a URL, so
         * a malformed provider field can never produce an openable target.
         */
        val SAFE_ID: Regex = Regex("^[A-Za-z0-9_-]{1,128}$")
    }
}

/** Path segment encoding; the safe id charset makes this a no-op today. */
internal fun encodeCataloguePathId(id: String): String =
    URLEncoder.encode(id, "UTF-8").replace("+", "%20")

/** Query value encoding for the playlist id. */
internal fun encodeCatalogueQueryId(id: String): String = URLEncoder.encode(id, "UTF-8")

private fun safeCatalogueId(raw: String): String? =
    raw.trim().takeIf { CatalogueTarget.SAFE_ID.matches(it) }

/**
 * Maps a Search row to the catalogue page that shows it, or null when the row
 * is playable and when the id is missing or malformed. A missing id must never
 * produce an empty `/browse/` page, and an invalid id must never become a URL.
 */
fun catalogueTarget(item: SearchItem): CatalogueTarget? =
    when (item) {
        is AlbumSearchResult ->
            safeCatalogueId(item.browseId)?.let { id ->
                CatalogueTarget(
                    kind = CatalogueKind.ALBUM,
                    browseId = id,
                    url = CatalogueTarget.BASE_URL + CatalogueTarget.BROWSE_PATH + "/" + encodeCataloguePathId(id),
                )
            }

        is ArtistSearchResult ->
            safeCatalogueId(item.browseId)?.let { id ->
                CatalogueTarget(
                    kind = CatalogueKind.ARTIST,
                    browseId = id,
                    url = CatalogueTarget.BASE_URL + CatalogueTarget.CHANNEL_PATH + "/" + encodeCataloguePathId(id),
                )
            }

        is PlaylistSearchResult -> {
            val id = safeCatalogueId(item.browseId)
            when {
                id == null -> null
                item.kind == PlaylistKind.PODCAST ->
                    CatalogueTarget(
                        kind = CatalogueKind.PODCAST,
                        browseId = id,
                        url = CatalogueTarget.BASE_URL + CatalogueTarget.BROWSE_PATH + "/" + encodeCataloguePathId(id),
                    )

                else ->
                    CatalogueTarget(
                        kind = CatalogueKind.PLAYLIST,
                        browseId = id,
                        url = CatalogueTarget.BASE_URL + CatalogueTarget.PLAYLIST_PATH + encodeCatalogueQueryId(id),
                    )
            }
        }

        is SearchResult -> null
    }
