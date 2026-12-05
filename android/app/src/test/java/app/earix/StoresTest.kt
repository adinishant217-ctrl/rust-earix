package app.earix

import app.earix.data.HistoryStore
import app.earix.data.LibraryStore
import app.earix.data.LibraryTrack
import app.earix.data.PlayCountStore
import app.earix.data.PlayStat
import app.earix.data.PlaybackStateStore
import app.earix.data.PrefsCodec
import app.earix.data.SavedTrack
import app.earix.settings.SettingsKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `lifetime counts survive eviction, removal and clearing`() {
        val counts = PlayCountStore(InMemoryPreferenceStore(), clock = { now })
        val history = HistoryStore(InMemoryPreferenceStore(), clock = { now }, limit = 2, playCounts = counts)

        now = 1_000
        history.record("aaaaaaaaaaa", "One", "Artist")
        now = 2_000
        history.record("bbbbbbbbbbb", "Two", "Artist")
        now = 3_000
        history.record("ccccccccccc", "Three", "Artist")

        // "One" fell out of the two-row history, but not out of the counts.
        assertEquals(listOf("ccccccccccc", "bbbbbbbbbbb"), history.entries().map { it.videoId })
        assertEquals(1, counts.playsOf("aaaaaaaaaaa"))

        assertTrue(history.remove("bbbbbbbbbbb"))
        assertEquals(1, counts.playsOf("bbbbbbbbbbb"))

        now = 4_000
        history.record("aaaaaaaaaaa", "One", "Artist")
        assertEquals(2, counts.playsOf("aaaaaaaaaaa"))
        assertEquals(2, history.entries().first().playCount)

        history.clear()
        assertEquals(0, history.size())
        assertEquals(2, counts.playsOf("aaaaaaaaaaa"))
        assertEquals(2, counts.top().first().plays)
    }

    @Test
    fun `a legacy history play count seeds the lifetime store exactly once`() {
        val prefs = InMemoryPreferenceStore()
        // An older build wrote only the history row; it already has three plays.
        val legacy = HistoryStore(prefs, clock = { now })
        repeat(3) { legacy.record("aaaaaaaaaaa", "One", "Artist") }
        assertEquals(3, legacy.entries().single().playCount)

        val counts = PlayCountStore(InMemoryPreferenceStore(), clock = { now })
        val upgraded = HistoryStore(prefs, clock = { now }, playCounts = counts)
        now = 9_000
        upgraded.record("aaaaaaaaaaa", "One", "Artist")

        // Continues from three: exactly one play is added, never five or seven.
        assertEquals(4, counts.playsOf("aaaaaaaaaaa"))
        assertEquals(4, upgraded.entries().single().playCount)
    }

    @Test
    fun `each history record increments the lifetime count exactly once`() {
        val counts = PlayCountStore(InMemoryPreferenceStore(), clock = { now })
        val history = HistoryStore(InMemoryPreferenceStore(), clock = { now }, playCounts = counts)

        history.record("aaaaaaaaaaa", "One", "Artist")
        assertEquals(1, counts.playsOf("aaaaaaaaaaa"))
        now = 2_000
        history.record("aaaaaaaaaaa", "One", "Artist")
        assertEquals(2, counts.playsOf("aaaaaaaaaaa"))
        assertEquals(1, history.size())
        assertEquals(2, history.entries().single().playCount)
    }

    @Test
    fun `history revision advances after every write, including a replay`() {
        val history = HistoryStore(InMemoryPreferenceStore())
        assertEquals(0, history.revision.value)

        history.record("aaaaaaaaaaa", "One", "Artist")
        assertEquals(1, history.revision.value)

        // The same track again: keying the UI on the current video id would miss this.
        history.record("aaaaaaaaaaa", "One", "Artist")
        assertEquals(2, history.revision.value)
        assertEquals(1, history.size())

        history.record("bbbbbbbbbbb", "Two", "Artist")
        assertEquals(3, history.revision.value)

        assertTrue(history.remove("bbbbbbbbbbb"))
        assertEquals(4, history.revision.value)

        // A removal that finds nothing writes nothing, so it must not signal.
        assertFalse(history.remove("bbbbbbbbbbb"))
        assertEquals(4, history.revision.value)

        history.clear()
        assertEquals(5, history.revision.value)

        // Blank ids return before the write.
        history.record("", "Nothing", "Nobody")
        assertEquals(5, history.revision.value)
    }
}

class PlayCountStoreTest {
    private var now = 1_000L

    private fun store(limit: Int = 500) =
        PlayCountStore(InMemoryPreferenceStore(), clock = { now }, limit = limit)

    @Test
    fun `a play is counted once`() {
        val counts = store()
        assertEquals(1, counts.increment("aaaaaaaaaaa", "One", "Artist"))
        assertEquals(1, counts.playsOf("aaaaaaaaaaa"))
        assertEquals(1_000L, counts.all().single().lastPlayedMs)
    }

    @Test
    fun `a repeat adds exactly one and refreshes the play time`() {
        val counts = store()
        counts.increment("aaaaaaaaaaa", "One", "Artist")
        now = 2_000
        assertEquals(2, counts.increment("aaaaaaaaaaa", "One", "Artist"))
        now = 3_000
        assertEquals(3, counts.increment("aaaaaaaaaaa", "One", "Artist"))
        assertEquals(3_000L, counts.all().single().lastPlayedMs)
    }

    @Test
    fun `top sorts by plays then by most recent play`() {
        val counts = store()
        now = 1_000
        counts.increment("aaaaaaaaaaa", "A", "Artist")
        now = 2_000
        counts.increment("bbbbbbbbbbb", "B", "Artist")
        now = 3_000
        counts.increment("ccccccccccc", "C", "Artist")
        now = 4_000
        counts.increment("aaaaaaaaaaa", "A", "Artist")
        now = 5_000
        counts.increment("bbbbbbbbbbb", "B", "Artist")
        now = 6_000
        counts.increment("aaaaaaaaaaa", "A", "Artist")

        // a: 3 plays (latest), b: 2, c: 1
        assertEquals(
            listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc"),
            counts.top().map { it.videoId },
        )
        assertEquals(1, counts.top(1).size)
    }

    @Test
    fun `equal plays break on the most recent play`() {
        val counts = store()
        now = 1_000
        counts.increment("aaaaaaaaaaa", "A", "Artist")
        now = 2_000
        counts.increment("bbbbbbbbbbb", "B", "Artist")
        assertEquals(listOf("bbbbbbbbbbb", "aaaaaaaaaaa"), counts.top().map { it.videoId })
    }

    @Test
    fun `atLeast seeds a count and still adds only one play`() {
        val counts = store()
        assertEquals(5, counts.increment("aaaaaaaaaaa", "A", "Artist", atLeast = 4))
        assertEquals(5, counts.playsOf("aaaaaaaaaaa"))
        assertEquals(6, counts.increment("aaaaaaaaaaa", "A", "Artist", atLeast = 4))
    }

    @Test
    fun `blank ids are not stored`() {
        val counts = store()
        assertEquals(0, counts.increment("", "Nothing", "Nobody"))
        assertTrue(counts.all().isEmpty())
    }

    @Test
    fun `the store is capped`() {
        val counts = store(limit = 2)
        now = 1_000
        counts.increment("aaaaaaaaaaa", "A", "Artist")
        now = 2_000
        counts.increment("bbbbbbbbbbb", "B", "Artist")
        now = 3_000
        counts.increment("ccccccccccc", "C", "Artist")
        assertEquals(listOf("ccccccccccc", "bbbbbbbbbbb"), counts.all().map { it.videoId })
    }

    @Test
    fun `merge keeps the higher count and the later play time`() {
        val counts = store()
        now = 1_000
        counts.increment("aaaaaaaaaaa", "A", "Artist")
        now = 2_000
        counts.increment("bbbbbbbbbbb", "B", "Artist")
        now = 3_000
        counts.increment("aaaaaaaaaaa", "A", "Artist")

        now = 9_000
        val imported =
            listOf(
                PlayStat("aaaaaaaaaaa", 1, 5_000, "A", "Artist"),
                PlayStat("ccccccccccc", 4, 6_000, "C", "Artist"),
            )
        assertEquals(1, counts.merge(imported))
        assertEquals(2, counts.playsOf("aaaaaaaaaaa"))
        assertEquals(4, counts.playsOf("ccccccccccc"))
    }

    @Test
    fun `corrupt lines are skipped, not fatal`() {
        val store = InMemoryPreferenceStore()
        store.putString(PlayCountStore.KEY_PLAYS, "garbage\naaaaaaa|3|1000|One|Artist")
        assertEquals(3, PlayCountStore(store).playsOf("aaaaaaa"))
    }
}

class LibraryStoreTest {
    @Test
    fun `favorites toggle and never touch history`() {
        val prefs = InMemoryPreferenceStore()
        val library = LibraryStore(prefs)
        val track = LibraryTrack("aaaaaaaaaaa", "One", "Artist")

        assertTrue(library.toggleFavorite(track))
        assertTrue(library.isFavorite("aaaaaaaaaaa"))
        assertEquals(listOf(track), library.favorites())

        assertFalse(library.toggleFavorite(track))
        assertFalse(library.isFavorite("aaaaaaaaaaa"))
        assertFalse(prefs.raw.containsKey(HistoryStore.KEY_HISTORY))
    }

    @Test
    fun `followed artists are names, deduped case-insensitively`() {
        val library = LibraryStore(InMemoryPreferenceStore())

        assertTrue(library.toggleFollowArtist("  Aria  "))
        assertEquals(listOf("Aria"), library.followedArtists())
        assertTrue(library.isFollowing("aria"))

        // Following the same artist again unfollows instead of adding a duplicate.
        assertFalse(library.toggleFollowArtist("ARIA"))
        assertFalse(library.isFollowing("Aria"))
        assertTrue(library.followedArtists().isEmpty())
    }

    @Test
    fun `blank values are not stored`() {
        val library = LibraryStore(InMemoryPreferenceStore())
        assertFalse(library.toggleFollowArtist("   "))
        assertTrue(library.followedArtists().isEmpty())
        assertFalse(library.toggleFavorite(LibraryTrack("", "One", "Artist")))
        assertTrue(library.favorites().isEmpty())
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
