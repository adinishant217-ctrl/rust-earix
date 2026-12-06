package app.earix.playback

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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

    fun playAt(index: Int): QueueSnapshot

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

    override fun playAt(index: Int): QueueSnapshot = engine.playAt(index)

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

    /** Append without touching the current track. */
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
     *
     * [isStillCurrent] is consulted while holding this engine's mutex, before
     * and after the Rust mutation. [commit] is invoked inside the same mutex
     * when the mutation succeeds and the selection is still current; it must
     * return whether the UI state accepted the snapshot. [reconcile] is invoked
     * with a rollback or actual snapshot when a mutation must be undone or
     * synchronized, and must never overwrite a newer queue mutation.
     */
    suspend fun advance(
        expectedEpoch: Long?,
        isStillCurrent: (() -> Boolean)? = null,
        commit: ((QueueSnapshot) -> Boolean)? = null,
        reconcile: ((QueueSnapshot) -> Unit)? = null,
    ): AdvanceOutcome? =
        step(
            expectedEpoch = expectedEpoch,
            isStillCurrent = isStillCurrent,
            mutate = { backend.advance() },
            commit = commit,
            reconcile = reconcile,
        )

    /** Previous, with the same guards as [advance]. */
    suspend fun previous(
        expectedEpoch: Long?,
        isStillCurrent: (() -> Boolean)? = null,
        commit: ((QueueSnapshot) -> Boolean)? = null,
        reconcile: ((QueueSnapshot) -> Unit)? = null,
    ): AdvanceOutcome? =
        step(
            expectedEpoch = expectedEpoch,
            isStillCurrent = isStillCurrent,
            mutate = { backend.previous() },
            commit = commit,
            reconcile = reconcile,
        )

    /**
     * Jump to [index] in item order (shuffle-aware). Serialized with other
     * mutations.
     *
     * [expectedRevision] is the Rust queue revision the caller observed when the
     * row was shown. It is validated while holding this engine's mutex,
     * immediately before calling Rust; if the queue has changed in the
     * meantime the selection is rejected without mutating Rust.
     *
     * [isStillCurrent], [commit] and [reconcile] behave as in [advance].
     */
    suspend fun playAt(
        index: Int,
        expectedRevision: Long? = null,
        isStillCurrent: (() -> Boolean)? = null,
        commit: ((QueueSnapshot) -> Boolean)? = null,
        reconcile: ((QueueSnapshot) -> Unit)? = null,
    ): QueueSnapshot? =
        mutex.withLock {
            withContext(NonCancellable + io) {
                if (expectedRevision != null) {
                    val current = runCatching { backend.snapshot() }.getOrNull() ?: return@withContext null
                    if (current.revision != expectedRevision) return@withContext null
                }
                if (isStillCurrent != null && !isStillCurrent()) return@withContext null
                val pre = backend.snapshot()
                val result = runCatching { backend.playAt(index) }.getOrNull() ?: return@withContext null
                if (commit != null) {
                    val accepted = commit(result)
                    if (!accepted) {
                        rollback(pre, reconcile)
                        return@withContext null
                    }
                } else if (isStillCurrent != null && !isStillCurrent()) {
                    rollback(pre, reconcile)
                    return@withContext null
                }
                result
            }
        }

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
        isStillCurrent: (() -> Boolean)?,
        mutate: () -> AdvanceOutcome,
        commit: ((QueueSnapshot) -> Boolean)?,
        reconcile: ((QueueSnapshot) -> Unit)?,
    ): AdvanceOutcome? =
        mutex.withLock {
            withContext(NonCancellable + io) {
                if (expectedEpoch != null && expectedEpoch != epoch) return@withContext null
                if (isStillCurrent != null && !isStillCurrent()) return@withContext null
                val pre = backend.snapshot()
                val outcome = runCatching(mutate).getOrNull() ?: return@withContext null
                if (commit != null) {
                    val accepted = commit(outcome.snapshot)
                    if (!accepted) {
                        if (outcome.snapshot.revision != pre.revision) rollback(pre, reconcile)
                        return@withContext null
                    }
                } else if (isStillCurrent != null && !isStillCurrent() && outcome.snapshot.revision != pre.revision) {
                    rollback(pre, reconcile)
                    return@withContext null
                }
                outcome
            }
        }

    /**
     * Undo a Rust mutation that belonged to a superseded selection. The rollback
     * result is reconciled with UI state so revisions cannot desynchronize; if
     * rollback fails, the actual Rust snapshot is reconciled instead. [reconcile]
     * must preserve a newer queue mutation and the currently playing track.
     */
    private suspend fun rollback(
        pre: QueueSnapshot,
        reconcile: ((QueueSnapshot) -> Unit)?,
    ) {
        val currentIndex = pre.currentIndex ?: return
        val rollbackSnapshot = runCatching { backend.playAt(currentIndex) }.getOrNull()
        if (rollbackSnapshot != null) {
            reconcile?.invoke(rollbackSnapshot)
            return
        }
        val actual = runCatching { backend.snapshot() }.getOrNull()
        if (actual != null) reconcile?.invoke(actual)
    }
}
