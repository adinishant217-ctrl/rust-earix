package app.earix

import app.earix.playback.QueueBackend
import app.earix.playback.QueueEngine
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.earix_ffi.AdvanceOutcome
import uniffi.earix_ffi.QueueSnapshot
import uniffi.earix_ffi.Track

/**
 * Exercises the production serialization layer with a backend that can be held
 * inside a queue call, so the replacement/advance/append/remove interleavings
 * that used to be nondeterministic are forced.
 */
class QueueEngineTest {
    private fun track(id: String) = Track(videoId = id, title = "Title $id", artist = "Artist", durationMs = null)

    private class FakeBackend : QueueBackend {
        private val state = ArrayList<String>()
        private var cursor = 0
        private var revision = 0L
        val calls = CopyOnWriteArrayList<String>()

        @Volatile var entered: CountDownLatch? = null

        @Volatile var gate: CountDownLatch? = null

        fun items(): List<String> = synchronized(this) { state.toList() }

        private fun snap(): QueueSnapshot =
            synchronized(this) {
                QueueSnapshot(
                    revision = revision,
                    items = state.map { Track(it, "Title $it", "Artist", null) },
                    currentIndex = if (state.isEmpty()) null else cursor,
                    currentVideoId = state.getOrNull(cursor),
                    repeat = "off",
                    shuffle = false,
                )
            }

        private fun mutate(block: () -> Unit): QueueSnapshot {
            synchronized(this) {
                block()
                revision++
            }
            return snap()
        }

        override fun snapshot(): QueueSnapshot = snap()

        override fun setQueue(
            tracks: List<Track>,
            index: Int,
        ): QueueSnapshot {
            calls += "setQueue"
            entered?.countDown()
            gate?.await()
            return mutate {
                state.clear()
                state += tracks.map { it.videoId }
                cursor = index.coerceIn(0, (state.size - 1).coerceAtLeast(0))
            }
        }

        override fun append(tracks: List<Track>): QueueSnapshot {
            calls += "append"
            return mutate { state += tracks.map { it.videoId } }
        }

        override fun removeAt(index: Int): QueueSnapshot {
            calls += "removeAt"
            return mutate {
                state.removeAt(index)
                cursor = cursor.coerceAtMost((state.size - 1).coerceAtLeast(0))
            }
        }

        override fun advance(): AdvanceOutcome {
            calls += "advance"
            val snapshot = mutate { if (cursor + 1 < state.size) cursor++ }
            return AdvanceOutcome(snapshot = snapshot, playing = true)
        }

        override fun previous(): AdvanceOutcome {
            calls += "previous"
            val snapshot = mutate { if (cursor > 0) cursor-- }
            return AdvanceOutcome(snapshot = snapshot, playing = true)
        }

        override fun setRepeat(mode: String): QueueSnapshot {
            calls += "setRepeat"
            return mutate {}
        }

        override fun setShuffle(enabled: Boolean): QueueSnapshot {
            calls += "setShuffle"
            return mutate {}
        }
    }

    @Test
    fun `a next pressed before a queue replacement is refused instead of moving the new queue`() =
        runBlocking {
            val backend = FakeBackend()
            val engine = QueueEngine(backend, Dispatchers.IO)
            backend.entered = CountDownLatch(1)
            backend.gate = CountDownLatch(1)

            val replacement = async(Dispatchers.Default) {
                engine.replace(listOf(track("B"), track("C")), 0)
            }
            backend.entered!!.await()

            // The user pressed next while the replacement was inside Rust.
            val pressedEpoch = engine.epoch
            val step = async(Dispatchers.Default) { engine.advance(pressedEpoch) }

            backend.gate!!.countDown()
            assertNotNull(replacement.await())

            assertNull("the stale press must not move the replacement's queue", step.await())
            assertEquals(listOf("setQueue"), backend.calls.toList())
            assertEquals(listOf("B", "C"), backend.items())
            assertEquals(1L, engine.epoch)
        }

    @Test
    fun `a next after the replacement operates on the replacement's queue`() =
        runBlocking {
            val backend = FakeBackend()
            val engine = QueueEngine(backend, Dispatchers.IO)
            engine.replace(listOf(track("A"), track("B")), 0)

            val outcome = engine.advance(engine.epoch)

            assertNotNull(outcome)
            assertEquals("B", outcome!!.snapshot.currentVideoId)
            assertEquals(listOf("setQueue", "advance"), backend.calls.toList())
        }

    @Test
    fun `an append queued behind a replacement lands on the replacement not the old queue`() =
        runBlocking {
            val backend = FakeBackend()
            val engine = QueueEngine(backend, Dispatchers.IO)
            backend.entered = CountDownLatch(1)
            backend.gate = CountDownLatch(1)

            val replacement = async(Dispatchers.Default) {
                engine.replace(listOf(track("A"), track("B")), 0)
            }
            backend.entered!!.await()
            val appending = async(Dispatchers.Default) { engine.append(listOf(track("C"))) }

            backend.gate!!.countDown()
            val replaced = replacement.await()
            val appended = appending.await()

            assertEquals(listOf("A", "B", "C"), backend.items())
            assertNotNull(replaced)
            assertNotNull(appended)
            assertTrue(
                "the append snapshot must be the newer one",
                appended!!.revision > replaced!!.revision,
            )
        }

    @Test
    fun `a remove queued behind a replacement removes from the replacement`() =
        runBlocking {
            val backend = FakeBackend()
            val engine = QueueEngine(backend, Dispatchers.IO)
            backend.entered = CountDownLatch(1)
            backend.gate = CountDownLatch(1)

            val replacement = async(Dispatchers.Default) {
                engine.replace(listOf(track("A"), track("B")), 0)
            }
            backend.entered!!.await()
            val removing = async(Dispatchers.Default) { engine.removeAt(0) }

            backend.gate!!.countDown()
            replacement.await()
            val removed = removing.await()

            assertNotNull(removed)
            assertEquals(listOf("B"), backend.items())
            assertEquals(listOf("B"), removed!!.items.map { it.videoId })
        }

    @Test
    fun `an older queue snapshot cannot overwrite a newer one`() {
        val backend = FakeBackend()
        val engine = QueueEngine(backend, Dispatchers.IO)
        val shown =
            QueueSnapshot(
                revision = 9,
                items = listOf(track("A")),
                currentIndex = 0,
                currentVideoId = "A",
                repeat = "off",
                shuffle = false,
            )
        val stale =
            QueueSnapshot(
                revision = 8,
                items = listOf(track("Old")),
                currentIndex = 0,
                currentVideoId = "Old",
                repeat = "off",
                shuffle = false,
            )
        val fresh = stale.copy(revision = 10)

        assertNull(engine.newer(shown, stale))
        assertNull(engine.newer(fresh, fresh.copy(revision = 9)))
        assertEquals(fresh, engine.newer(shown, fresh))
        assertEquals(fresh, engine.newer(null, fresh))
    }
}
