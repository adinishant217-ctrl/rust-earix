package app.earix

import app.earix.playback.ActivePlayback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.earix_ffi.Track

class ActivePlaybackTest {
    private fun track(id: String) = Track(videoId = id, title = "Title $id", artist = "Artist", durationMs = null)

    @Test
    fun `an error from an outgoing item is not refreshable`() {
        val active = ActivePlayback()
        active.applied(track("A"), token = 7L)

        // The player has already moved on to B: this error belongs to A.
        assertNull(active.refreshJob("B") { true })
        assertFalse(active.isActive("B"))
    }

    @Test
    fun `an error arriving while a newer selection is pending is not refreshable`() {
        val active = ActivePlayback()
        active.applied(track("A"), token = 7L)

        assertNull(
            "a newer selection owns the player",
            active.refreshJob("A") { token -> token == 8L },
        )
    }

    @Test
    fun `the active item still refreshes normally`() {
        val active = ActivePlayback()
        active.applied(track("A"), token = 7L)

        val refresh = active.refreshJob("A") { token -> token == 7L }

        assertEquals("A", refresh?.track?.videoId)
        assertEquals(7L, active.token())
        assertTrue(active.isActive("A"))
    }

    @Test
    fun `nothing is refreshable before the first applied track`() {
        val active = ActivePlayback()

        assertNull(active.refreshJob("A") { true })
        assertFalse(active.isActive("A"))
        assertFalse(active.isActive(null))
    }

    @Test
    fun `applying a later track replaces the refresh target`() {
        val active = ActivePlayback()
        active.applied(track("A"), token = 7L)
        active.applied(track("B"), token = 8L)

        assertNull(active.refreshJob("A") { true })
        assertEquals("B", active.refreshJob("B") { token -> token == 8L }?.track?.videoId)
    }
}
