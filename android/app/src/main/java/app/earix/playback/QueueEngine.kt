package app.earix.playback

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.earix_ffi.AdvanceOutcome
import uniffi.earix_ffi.PlayerEngine
import uniffi.earix_ffi.QueueSnapshot
import uniffi.earix_ffi.Track

/**
 * The Rust queue operations the player drives. The Rust engine has its own
 * mutex, but a mutex only makes one call atomic; it says nothing about the
 * order of a "replace the queue and start this track" sequence relative to an
 * advance or an append issued from another thread.
 */
interface QueueBackend {
    fun snapshot(): QueueSnapshot

    fun setQueue(
        tracks: List<Track>,
        index: Int,
    ): QueueSnapshot

    fun append(tracks: List<Track>): QueueSnapshot

    fun removeAt(index: Int): QueueSnapshot

    fun advance(): AdvanceOutcome

    fun previous(): AdvanceOutcome

    fun setRepeat(mode: String): QueueSnapshot

    fun setShuffle(enabled: Boolean): QueueSnapshot
}

/** [QueueBackend] backed by the real Rust engine. */
class RustQueueBackend(
    private val engine: PlayerEngine,
) : QueueBackend {
    override fun snapshot(): QueueSnapshot = engine.snapshot()

    override fun setQueue(
        tracks: List<Track>,
        index: Int,
    ): QueueSnapshot = engine.setQueue(tracks, index)

    override fun append(tracks: List<Track>): QueueSnapshot = engine.append(tracks)

    override fun removeAt(index: Int): QueueSnapshot = engine.removeAt(index)

    override fun advance(): AdvanceOutcome = engine.advance()

    override fun previous(): AdvanceOutcome = engine.previous()

    override fun setRepeat(mode: String): QueueSnapshot = engine.setRepeat(mode)

    override fun setShuffle(enabled: Boolean): QueueSnapshot = engine.setShuffle(enabled)
}

/**
 * One total order for every queue mutation.
 *
 * All calls take [mutex] and run the (blocking) Rust call on [io], so:
 *
 * - a queue replacement and the advance/previous/append/remove that follow it
 *   cannot interleave, and neither ordering can silently lose the other's work;
 * - a next/previous tap records [epoch] and is refused when the queue was
 *   replaced after the tap, so it can never move a newer selection's queue;
 * - no mutation runs on the main thread, and the lock is never held across a
 *   suspension that could wait on the player, so there is no deadlock path.
 *
 * The Rust `Queue` already preserves repeat/shuffle across a replacement; this
 * layer does not touch those flags.
 */
class QueueEngine(
    private val backend: QueueBackend,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()

    /**
     * Bumped by every successful [replace]. A next/previous press captures this
     * value: if it changed while waiting for the lock, the press belongs to a
     * queue that no longer exists and must not move the new one.
     */
    @Volatile
    var epoch: Long = 0L
        private set

    /** Replace the queue and start at [index]. Null when Rust rejected it. */
    suspend fun replace(
        tracks: List<Track>,
        index: Int,
    ): QueueSnapshot? =
        mutex.withLock {
            withContext(io) {
                runCatching { backend.setQueue(tracks, index) }.getOrNull()?.also { epoch++ }
            }
        }

    /**
     * Append without touching the current track. An append that was queued
     * behind a replacement runs against the replacement's queue instead of
     * being silently applied to the queue that was replaced.
     */
    suspend fun append(tracks: List<Track>): QueueSnapshot? =
        mutex.withLock {
            withContext(io) { runCatching { backend.append(tracks) }.getOrNull() }
        }

    /** Remove by item index; serialized with every other mutation. */
    suspend fun removeAt(index: Int): QueueSnapshot? =
        mutex.withLock {
            withContext(io) { runCatching { backend.removeAt(index) }.getOrNull() }
        }

    /**
     * Advance the queue. [expectedEpoch] is the [epoch] captured when the user
     * pressed next; when the queue has been replaced since, nothing happens and
     * null is returned.
     */
    suspend fun advance(expectedEpoch: Long?): AdvanceOutcome? = step(expectedEpoch) { backend.advance() }

    /** Previous, with the same stale-queue guard as [advance]. */
    suspend fun previous(expectedEpoch: Long?): AdvanceOutcome? =
        step(expectedEpoch) { backend.previous() }

    suspend fun setRepeat(mode: String): QueueSnapshot? =
        mutex.withLock {
            withContext(io) { runCatching { backend.setRepeat(mode) }.getOrNull() }
        }

    suspend fun setShuffle(enabled: Boolean): QueueSnapshot? =
        mutex.withLock {
            withContext(io) { runCatching { backend.setShuffle(enabled) }.getOrNull() }
        }

    suspend fun snapshot(): QueueSnapshot? =
        mutex.withLock {
            withContext(io) { runCatching { backend.snapshot() }.getOrNull() }
        }

    /**
     * The snapshot the UI should display: [candidate] unless [shown] is already
     * newer. Rust revisions are monotonic, so an older snapshot is always
     * distinguishable and can never overwrite a newer selection's state.
     */
    fun newer(
        shown: QueueSnapshot?,
        candidate: QueueSnapshot,
    ): QueueSnapshot? = if (shown != null && candidate.revision < shown.revision) null else candidate

    private suspend fun step(
        expectedEpoch: Long?,
        block: () -> AdvanceOutcome,
    ): AdvanceOutcome? =
        mutex.withLock {
            if (expectedEpoch != null && expectedEpoch != epoch) return@withLock null
            withContext(io) { runCatching(block).getOrNull() }
        }
}
