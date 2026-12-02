package app.earix

import app.earix.data.HistoryStore
import app.earix.data.PlaybackStateStore
import app.earix.data.PrefsCodec
import app.earix.data.SavedTrack
import app.earix.settings.SettingsKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsCodecTest {
    @Test
    fun `separators and newlines survive a round trip`() {
        val nasty = "A|B\nC\tD\\E\\p"
        val line = PrefsCodec.escape(nasty)
        assertEquals(nasty, PrefsCodec.unescape(line))
        assertEquals(listOf("one", nasty, "three"), PrefsCodec.splitFields("one|$line|three"))
    }

    @Test
    fun `a trailing backslash is not lost`() {
        assertEquals("tail\\", PrefsCodec.unescape(PrefsCodec.escape("tail\\")))
    }
}

class HistoryStoreTest {
    private var now = 1_000L

    private fun store(limit: Int = 200) =
        HistoryStore(InMemoryPreferenceStore(), clock = { now }, limit = limit)

    @Test
    fun `plays are recorded newest first`() {
        val history = store()
        now = 1_000
        history.record("aaaaaaaaaaa", "One", "Artist")
        now = 2_000
        history.record("bbbbbbbbbbb", "Two", "Artist")
        val entries = history.entries()
        assertEquals(2, entries.size)
        assertEquals("bbbbbbbbbbb", entries[0].videoId)
        assertEquals("One", entries[1].title)
        assertEquals(2_000L, entries[0].playedAtMs)
    }

    @Test
    fun `replaying a track moves it up instead of duplicating it`() {
        val history = store()
        history.record("aaaaaaaaaaa", "One", "Artist")
        history.record("bbbbbbbbbbb", "Two", "Artist")
        history.record("aaaaaaaaaaa", "One", "Artist")
        val entries = history.entries()
        assertEquals(2, entries.size)
        assertEquals("aaaaaaaaaaa", entries[0].videoId)
    }

    @Test
    fun `history is capped`() {
        val history = store(limit = 3)
        repeat(6) { index ->
            now = 1_000L + index
            history.record("id0000000$index".take(11), "Track $index", "Artist")
        }
        assertEquals(3, history.size())
    }

    @Test
    fun `clearing removes only the history key`() {
        val store = InMemoryPreferenceStore()
        val history = HistoryStore(store)
        history.record("aaaaaaaaaaa", "One", "Artist")
        store.putString(SettingsKeys.LANGUAGE, "hi")
        assertEquals(1, history.size())

        history.clear()
        assertEquals(0, history.size())
        assertEquals("hi", store.string(SettingsKeys.LANGUAGE))
        assertEquals(setOf(SettingsKeys.LANGUAGE, HistoryStore.KEY_HISTORY), store.raw.keys)
    }

    @Test
    fun `corrupt history lines are skipped, not fatal`() {
        val store = InMemoryPreferenceStore()
        store.putString(HistoryStore.KEY_HISTORY, "not-a-timestamp|id|t|a\n123|aaaaaaaaaaa|Title|Artist")
        val entries = HistoryStore(store).entries()
        assertEquals(1, entries.size)
        assertEquals("Title", entries[0].title)
    }

    @Test
    fun `blank entries are ignored`() {
        val store = InMemoryPreferenceStore()
        val history = HistoryStore(store)
        history.record("", "Nothing", "Nobody")
        assertEquals(0, history.size())
    }
}

class PlaybackStateStoreTest {
    @Test
    fun `a queue round trips with awkward titles`() {
        val store = InMemoryPreferenceStore()
        val stateStore = PlaybackStateStore(store)
        val tracks =
            listOf(
                SavedTrack("aaaaaaaaaaa", "Pipe | inside", "Artist\twith tab", 210_000),
                SavedTrack("bbbbbbbbbbb", "Newline\ninside", "Back\\slash", null),
            )
        stateStore.save(tracks, index = 1, positionMs = 42_500, wasPlaying = true, savedAtMs = 7_000)

        val restored = PlaybackStateStore(store).load()
        assertNotNull(restored)
        assertEquals(tracks, restored!!.tracks)
        assertEquals(1, restored.index)
        assertEquals(42_500L, restored.positionMs)
        assertTrue(restored.wasPlaying)
    }

    @Test
    fun `an out-of-range index is clamped to the queue`() {
        val store = InMemoryPreferenceStore()
        PlaybackStateStore(store).save(
            listOf(SavedTrack("aaaaaaaaaaa", "One", "Artist", 1_000)),
            index = 9,
            positionMs = -5,
            wasPlaying = false,
        )
        val restored = PlaybackStateStore(store).load()!!
        assertEquals(0, restored.index)
        assertEquals(0L, restored.positionMs)
    }

    @Test
    fun `empty and blank states restore nothing`() {
        val store = InMemoryPreferenceStore()
        assertNull(PlaybackStateStore(store).load())
        store.putString(PlaybackStateStore.KEY, "")
        assertNull(PlaybackStateStore(store).load())
        store.putString(PlaybackStateStore.KEY, "garbage")
        assertNull(PlaybackStateStore(store).load())
    }

    @Test
    fun `clearing an empty queue removes the stored state`() {
        val store = InMemoryPreferenceStore()
        val stateStore = PlaybackStateStore(store)
        stateStore.save(listOf(SavedTrack("aaaaaaaaaaa", "One", "Artist", 1_000)), 0, 10_000, true)
        stateStore.save(emptyList(), 0, 0, false)
        assertNull(PlaybackStateStore(store).load())
    }

    @Test
    fun `the saved state is a separate key from the settings`() {
        val store = InMemoryPreferenceStore()
        PlaybackStateStore(store).save(
            listOf(SavedTrack("aaaaaaaaaaa", "One", "Artist", 1_000)),
            0,
            0,
            true,
        )
        assertEquals(setOf(PlaybackStateStore.KEY), store.raw.keys)
    }
}
