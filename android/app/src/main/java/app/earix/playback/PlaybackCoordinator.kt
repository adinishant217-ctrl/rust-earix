package app.earix.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import uniffi.earix_ffi.Track

/**
 * One explicit playback selection.
 *
 * [queue] is non-null only when the selection also replaces the Rust queue
 * (a new search radio, a Library list, a restored queue). A start/refresh of
 * the already-current item leaves the queue alone.
 */
data class PlaybackJob(
    val track: Track,
    val queue: List<Track>? = null,
    val index: Int = 0,
    val positionMs: Long = 0L,
    val play: Boolean = true,
)

/** A resolved stream, reduced to what the player needs. */
data class PreparedPlayback(
    val url: String,
    val tier: String,
)

/**
 * Serializes playback selections so the newest explicit selection always wins.
 *
 * Only one [resolve] runs at a time: the next selection waits in a single
 * "pending" slot, replacing any older pending one. A selection that has been
 * superseded while resolving is never applied; its stale result is discarded
 * and the newest pending selection is processed. [apply] receives an
 * `isCurrent` check so it can abandon a queue/media update if a newer selection
 * arrived while it was suspending (for example inside the Rust `setQueue`
 * call).
 *
 * [scope] must be confined to one thread, as `viewModelScope` is: the final
 * `isCurrent()` check and the Media3 calls in [apply] then cannot be interleaved
 * with a tap, so an applied selection was the newest one at that moment.
 */
class PlaybackCoordinator(
    private val scope: CoroutineScope,
    private val resolve: suspend (PlaybackJob) -> PreparedPlayback,
    private val apply: suspend (PlaybackJob, PreparedPlayback, isCurrent: () -> Boolean) -> Boolean,
    private val onFailure: (PlaybackJob, Throwable) -> Unit = { _, _ -> },
) {
    private val lock = Any()
    private var latest = 0L
    private var pending: Selection? = null
    private var running = false

    private data class Selection(
        val id: Long,
        val job: PlaybackJob,
    )

    /**
     * Invalidates every in-flight request without queueing anything, so a slow
     * radio fetch can tell that a newer selection has happened elsewhere.
     */
    fun newSelectionToken(): Long = synchronized(lock) { ++latest }

    /** Bumps the selection id and queues [job], replacing any pending job. */
    fun submit(job: PlaybackJob): Long = submitInternal(null, job)!!

    /**
     * Queues [job] only if [token] is still the newest selection. Returns false
     * when a newer selection has already happened, so the caller must not apply
     * its result.
     */
    fun submitIfCurrent(
        token: Long,
        job: PlaybackJob,
    ): Boolean = submitInternal(token, job) != null

    /** Whether [token] is still the newest selection. */
    fun isCurrent(token: Long): Boolean = synchronized(lock) { token == latest }

    /**
     * Runs [block] only while [token] is still the newest selection.
     *
     * The coordinator lock is held for the whole call, so a newer selection
     * cannot be recorded between the check and the callback. Stale tokens are
     * rejected without executing [block]. The callback must be non-suspending
     * and must not submit to this coordinator, create tokens, or acquire the
     * QueueEngine mutex.
     */
    fun runIfCurrent(token: Long, block: () -> Unit): Boolean =
        synchronized(lock) {
            if (token != latest) return@synchronized false
            block()
            true
        }

    /**
     * The newest selection id, or 0 while nothing has been selected.
     *
     * It is also the record of "has a user selected anything yet": every search
     * tap, Library selection, next/previous press and restore submission goes
     * through this coordinator, so a non-zero value means a selection exists.
     */
    fun currentToken(): Long = synchronized(lock) { latest }

    /**
     * Queues the cold-start restore only while no other selection exists.
     *
     * The check and the enqueue happen under one lock, so a user selection can
     * only be ordered entirely before the restore (restore rejected) or entirely
     * after it (restore superseded by the newer id). A delayed MediaController
     * connection therefore cannot override a song the user picked first.
     */
    fun submitRestore(job: PlaybackJob): Boolean = submitInternal(null, job, onlyIfIdle = true) != null

    private fun submitInternal(
        requiredToken: Long?,
        job: PlaybackJob,
        onlyIfIdle: Boolean = false,
    ): Long? {
        var launch = false
        val id =
            synchronized(lock) {
                if (requiredToken != null && requiredToken != latest) return null
                if (onlyIfIdle && latest != 0L) return null
                val next = ++latest
                pending = Selection(next, job)
                if (!running) {
                    running = true
                    launch = true
                }
                next
            }
        if (launch) scope.launch { drain() }
        return id
    }

    private suspend fun drain() {
        while (true) {
            val selection =
                synchronized(lock) {
                    val current = pending
                    pending = null
                    if (current == null) {
                        running = false
                        return
                    }
                    current
                }

            // A newer selection was queued before this one started: drop it
            // without resolving or touching the player.
            if (!isCurrent(selection.id)) continue

            val prepared =
                try {
                    resolve(selection.job)
                } catch (e: CancellationException) {
                    throw e
                } catch (error: Throwable) {
                    if (isCurrent(selection.id)) onFailure(selection.job, error)
                    continue
                }

            // The user picked something else while this was resolving: never
            // let the older result start or overwrite the newer selection.
            if (!isCurrent(selection.id)) continue

            try {
                apply(selection.job, prepared) { isCurrent(selection.id) }
            } catch (e: CancellationException) {
                throw e
            } catch (error: Throwable) {
                if (isCurrent(selection.id)) onFailure(selection.job, error)
            }
        }
    }
}
