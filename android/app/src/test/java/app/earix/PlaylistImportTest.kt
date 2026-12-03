package app.earix

import app.earix.data.PlaylistImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistImportTest {
    private val sample =
        """
        #EXTM3U
        #EXTINF:213,Rick Astley - Never Gonna Give You Up
        https://www.youtube.com/watch?v=dQw4w9WgXcQ
        #EXTINF:-1,Second song
        https://youtu.be/abcdefghijk?t=10
        # a comment
        https://music.youtube.com/watch?v=zzzzzzzzzzz&list=RD
        #EXTINF:180,Shorts entry
        https://www.youtube.com/shorts/qqqqqqqqqqq
        not a track at all
        """.trimIndent()

    @Test
    fun `m3u entries become validated tracks`() {
        val result = PlaylistImport.parse(sample)

        assertEquals(4, result.tracks.size)
        assertEquals(1, result.rejected)
        assertEquals(0, result.duplicates)

        val first = result.tracks[0]
        assertEquals("dQw4w9WgXcQ", first.videoId)
        assertEquals("Never Gonna Give You Up", first.title)
        assertEquals(213_000L, first.durationMs)

        assertEquals("abcdefghijk", result.tracks[1].videoId)
        assertNull(result.tracks[1].durationMs)
        assertEquals("zzzzzzzzzzz", result.tracks[2].videoId)
        assertEquals("qqqqqqqqqqq", result.tracks[3].videoId)
    }

    @Test
    fun `a bare id line is accepted`() {
        val result = PlaylistImport.parse("dQw4w9WgXcQ\n")
        assertEquals(1, result.tracks.size)
        assertEquals("dQw4w9WgXcQ", result.tracks.single().videoId)
        // No EXTINF means no title: the id stands in, never an invented name.
        assertEquals("dQw4w9WgXcQ", result.tracks.single().title)
    }

    @Test
    fun `repeated ids collapse and ids already queued are skipped`() {
        val text = "dQw4w9WgXcQ\ndQw4w9WgXcQ\nabcdefghijk\n"
        val result = PlaylistImport.parse(text, knownIds = setOf("abcdefghijk"))

        assertEquals(1, result.tracks.size)
        assertEquals("dQw4w9WgXcQ", result.tracks.single().videoId)
        assertEquals(2, result.duplicates)
    }

    @Test
    fun `invalid urls and ids are rejected, not guessed`() {
        val text =
            """
            https://example.com/watch?v=dQw4w9WgXcQ
            https://www.youtube.com/watch?v=short
            dQw4w9WgXc
            https://www.youtube.com/playlist?list=PL123
            """.trimIndent()
        val result = PlaylistImport.parse(text)
        assertEquals(0, result.tracks.size)
        assertEquals(4, result.rejected)
    }

    @Test
    fun `blank input is not an error`() {
        val result = PlaylistImport.parse("   \n\n")
        assertTrue(result.tracks.isEmpty())
        assertEquals(0, result.rejected)
    }

    @Test
    fun `the list is capped`() {
        val text = (0 until PlaylistImport.MAX_TRACKS + 5).joinToString("\n") { "id%09d".format(it) }
        val result = PlaylistImport.parse(text)
        assertEquals(PlaylistImport.MAX_TRACKS, result.tracks.size)
        assertTrue(result.truncated)
    }

    @Test
    fun `url forms are recognised`() {
        assertEquals("dQw4w9WgXcQ", PlaylistImport.videoIdOf("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", PlaylistImport.videoIdOf("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", PlaylistImport.videoIdOf("https://music.youtube.com/watch?v=dQw4w9WgXcQ&feature=share"))
        assertNull(PlaylistImport.videoIdOf("https://www.youtube.com/watch?v=dQw4w9WgXcQextra"))
        assertNull(PlaylistImport.videoIdOf(""))
    }
}
