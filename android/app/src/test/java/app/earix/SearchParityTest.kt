package app.earix

import app.earix.data.AlbumSearchResult
import app.earix.data.ArtistSearchResult
import app.earix.data.CatalogueKind
import app.earix.data.PlaylistKind
import app.earix.data.PlaylistSearchResult
import app.earix.data.RADIO_QUEUE_LIMIT
import app.earix.data.SearchResult
import app.earix.data.catalogueTarget
import app.earix.data.encodeCataloguePathId
import app.earix.data.encodeCatalogueQueryId
import app.earix.data.radioPlaylistId
import app.earix.data.radioSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogueTargetTest {
    @Test
    fun `album maps to its browse page with the exact browse id`() {
        val target = catalogueTarget(AlbumSearchResult("MPREb_x", "Album", "Artist", null))!!

        assertEquals(CatalogueKind.ALBUM, target.kind)
        assertEquals("MPREb_x", target.browseId)
        assertEquals("https://music.youtube.com/browse/MPREb_x", target.url)
    }

    @Test
    fun `artist maps to its channel page with the exact browse id`() {
        val target = catalogueTarget(ArtistSearchResult("UClYV6hHlupm", "Artist", null))!!

        assertEquals(CatalogueKind.ARTIST, target.kind)
        assertEquals("UClYV6hHlupm", target.browseId)
        assertEquals("https://music.youtube.com/channel/UClYV6hHlupm", target.url)
    }

    @Test
    fun `playlist maps to its playlist page with the exact id`() {
        val target = catalogueTarget(PlaylistSearchResult("PLabc", "Playlist", "Author", null))!!

        assertEquals(CatalogueKind.PLAYLIST, target.kind)
        assertEquals("PLabc", target.browseId)
        assertEquals("https://music.youtube.com/playlist?list=PLabc", target.url)
    }

    @Test
    fun `featured playlist maps to its playlist page with the exact id`() {
        val target =
            catalogueTarget(
                PlaylistSearchResult(
                    "RDCLAK5uy_x",
                    "Featured",
                    "YouTube Music",
                    null,
                    PlaylistKind.FEATURED,
                ),
            )!!

        assertEquals(CatalogueKind.PLAYLIST, target.kind)
        assertEquals("RDCLAK5uy_x", target.browseId)
        assertEquals("https://music.youtube.com/playlist?list=RDCLAK5uy_x", target.url)
    }

    @Test
    fun `podcast maps to its browse page with the exact browse id`() {
        val target =
            catalogueTarget(
                PlaylistSearchResult(
                    "MPSPPLabc",
                    "Podcast",
                    "Author",
                    null,
                    PlaylistKind.PODCAST,
                ),
            )!!

        assertEquals(CatalogueKind.PODCAST, target.kind)
        assertEquals("MPSPPLabc", target.browseId)
        assertEquals("https://music.youtube.com/browse/MPSPPLabc", target.url)
    }

    @Test
    fun `playable results have no catalogue destination`() {
        assertNull(catalogueTarget(SearchResult("video1", "Song", "Artist", 1_000, null)))
    }

    @Test
    fun `missing ids never produce an empty catalogue page`() {
        assertNull(catalogueTarget(AlbumSearchResult("", "Album", "Artist", null)))
        assertNull(catalogueTarget(ArtistSearchResult(" ", "Artist", null)))
        assertNull(catalogueTarget(PlaylistSearchResult("", "Playlist", "Author", null)))
        assertNull(
            catalogueTarget(
                PlaylistSearchResult("", "Podcast", "Author", null, PlaylistKind.PODCAST),
            ),
        )
    }
}

class SearchRadioTest {
    private fun track(id: String) = SearchResult(id, "Title $id", "Artist", 180_000, null)

    @Test
    fun `radio playlist id uses the original RDAMVM prefix`() {
        assertEquals("RDAMVMcSnywL5WEcc", radioPlaylistId(" cSnywL5WEcc "))
    }

    @Test
    fun `missing or malformed video ids do not build a radio id`() {
        assertNull(radioPlaylistId(""))
        assertNull(radioPlaylistId("   "))
        assertNull(radioPlaylistId("short"))
        assertNull(radioPlaylistId("cSnywL5WE!"))
    }

    @Test
    fun `selected track stays first even when the radio lists it later`() {
        val selected = track("AAAAAAAAAAA")
        val selection =
            radioSelection(
                selected,
                listOf(track("BBBBBBBBBBB"), selected, track("CCCCCCCCCCC")),
            )

        assertEquals(
            listOf("AAAAAAAAAAA", "BBBBBBBBBBB", "CCCCCCCCCCC"),
            selection.tracks.map { it.videoId },
        )
        assertEquals(0, selection.index)
        assertEquals(selected, selection.tracks[selection.index])
    }

    @Test
    fun `radio failure fallback queues only the selected track`() {
        val selected = track("AAAAAAAAAAA")
        val selection = radioSelection(selected, emptyList())

        assertEquals(1, selection.tracks.size)
        assertEquals("AAAAAAAAAAA", selection.tracks.single().videoId)
        assertEquals(0, selection.index)
    }

    @Test
    fun `duplicate radio entries are collapsed and never displace the selected track`() {
        val selected = track("AAAAAAAAAAA")
        val selection =
            radioSelection(
                selected,
                listOf(track("BBBBBBBBBBB"), track("BBBBBBBBBBB"), selected, track(" ")),
            )

        assertEquals(listOf("AAAAAAAAAAA", "BBBBBBBBBBB"), selection.tracks.map { it.videoId })
        assertEquals(0, selection.index)
    }

    @Test
    fun `radio queue is capped and stays unique`() {
        val selected = track("AAAAAAAAAAA")
        val related = (0 until RADIO_QUEUE_LIMIT + 20).map { index -> track("B%010d".format(index)) }

        val selection = radioSelection(selected, related)

        assertEquals(RADIO_QUEUE_LIMIT, selection.tracks.size)
        assertEquals(RADIO_QUEUE_LIMIT, selection.tracks.map { it.videoId }.distinct().size)
        assertEquals("AAAAAAAAAAA", selection.tracks.first().videoId)
        assertEquals(0, selection.index)
    }

    @Test
    fun `a blank selected video id queues nothing`() {
        val selection = radioSelection(track(" "), listOf(track("BBBBBBBBBBB")))

        assertTrue(selection.tracks.isEmpty())
        assertEquals(0, selection.index)
    }
}

class CatalogueUrlTest {
    private val malformed =
        listOf(
            "a b",
            "a/b",
            "a?b",
            "a#b",
            "a&b",
            "a%2Fb",
            "ümlaut",
            "a\nb",
            "x".repeat(129),
        )

    @Test
    fun `malformed ids never produce a target`() {
        for (id in malformed) {
            assertNull(id, catalogueTarget(AlbumSearchResult(id, "Album", "Artist", null)))
            assertNull(id, catalogueTarget(ArtistSearchResult(id, "Artist", null)))
            assertNull(id, catalogueTarget(PlaylistSearchResult(id, "Playlist", "Author", null)))
            assertNull(
                id,
                catalogueTarget(PlaylistSearchResult(id, "Podcast", "Author", null, PlaylistKind.PODCAST)),
            )
        }
    }

    @Test
    fun `safe ids keep the verified url shapes`() {
        val id = "MPREb_-a_1"
        assertEquals(
            "https://music.youtube.com/browse/MPREb_-a_1",
            catalogueTarget(AlbumSearchResult(id, "Album", "Artist", null))!!.url,
        )
        assertEquals(
            "https://music.youtube.com/channel/UC_a-1",
            catalogueTarget(ArtistSearchResult("UC_a-1", "Artist", null))!!.url,
        )
        assertEquals(
            "https://music.youtube.com/playlist?list=PL_a-1",
            catalogueTarget(PlaylistSearchResult("PL_a-1", "Playlist", "Author", null))!!.url,
        )
    }

    @Test
    fun `path and query ids are percent encoded`() {
        assertEquals("a%20b", encodeCataloguePathId("a b"))
        assertEquals("a%2Fb", encodeCataloguePathId("a/b"))
        assertEquals("a%26b", encodeCatalogueQueryId("a&b"))
        assertEquals("a_b-c", encodeCataloguePathId("a_b-c"))
    }
}
