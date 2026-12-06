package app.earix

import app.earix.playback.PlaybackCoordinator
import app.earix.playback.PlaybackJob
import app.earix.playback.PreparedPlayback
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.earix_ffi.Track

class PlaybackCoordinatorTest {
    private fun track(id: String) = Track(videoId = id, title = "Title $id", artist = "Artist", durationMs = 180_000)

    private fun job(id: String) = PlaybackJob(track = track(id))

    private suspend fun waitUntil(
        timeoutMs: Long = 4_000,
        condition: () -> Boolean,
    ) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(10)
        }
    }

    @Test
    fun `quick A then B while A resolves applies only B and resolves one at a time`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val aStarted = CompletableDeferred<Unit>()
                val releaseA = CompletableDeferred<Unit>()
                val applied = CopyOnWriteArrayList<String>()
                val active = AtomicInteger()
                val maxActive = AtomicInteger()

                val coordinator =
                    PlaybackCoordinator(
                        scope = scope,
                        resolve = { selection ->
                            val now = active.incrementAndGet()
                            maxActive.updateAndGet { max -> maxOf(max, now) }
                            try {
                                if (selection.track.videoId == "A") {
                                    aStarted.complete(Unit)
                                    releaseA.await()
                                }
                                PreparedPlayback(url = selection.track.videoId, tier = "tier")
                            } finally {
                                active.decrementAndGet()
                            }
                        },
                        apply = { _, prepared, _ ->
                            applied += prepared.url
                            true
                        },
                    )

                val first = coordinator.submit(job("A"))
                withTimeout(4_000) { aStarted.await() }
                val second = coordinator.submit(job("B"))

                assertFalse("A must be superseded by B", coordinator.isCurrent(first))
                assertTrue("B must be the newest selection", coordinator.isCurrent(second))

                releaseA.complete(Unit)
                waitUntil { applied.contains("B") }

                assertEquals(listOf("B"), applied.toList())
                assertEquals("no simultaneous resolutions", 1, maxActive.get())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `selection superseded while applying is abandoned and the newer one applies`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val applyStarted = CompletableDeferred<Unit>()
                val releaseApply = CompletableDeferred<Unit>()
                val started = CopyOnWriteArrayList<String>()

                val coordinator =
                    PlaybackCoordinator(
                        scope = scope,
                        resolve = { selection -> PreparedPlayback(selection.track.videoId, "tier") },
                        apply = { selection, _, isCurrent ->
                            if (selection.track.videoId == "A") {
                                applyStarted.complete(Unit)
                                releaseApply.await()
                                // Mirrors the production check after the queue write.
                                if (isCurrent()) started += selection.track.videoId
                            } else {
                                started += selection.track.videoId
                            }
                            true
                        },
                    )

                coordinator.submit(job("A"))
                withTimeout(4_000) { applyStarted.await() }
                coordinator.submit(job("B"))
                releaseApply.complete(Unit)

                waitUntil { started.contains("B") }
                assertEquals(listOf("B"), started.toList())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `library selection invalidates a pending search radio token`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val applied = CopyOnWriteArrayList<String>()
                val coordinator =
                    PlaybackCoordinator(
                        scope = scope,
                        resolve = { selection -> PreparedPlayback(selection.track.videoId, "tier") },
                        apply = { selection, prepared, _ ->
                            applied += prepared.url
                            true
                        },
                    )

                val radioToken = coordinator.newSelectionToken()
                coordinator.submit(job("Library"))

                assertFalse(coordinator.submitIfCurrent(radioToken, job("Radio")))
                waitUntil { applied.isNotEmpty() }
                delay(100)
                assertEquals(listOf("Library"), applied.toList())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `radio result is accepted when no newer selection happened`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val applied = CopyOnWriteArrayList<String>()
                val coordinator =
                    PlaybackCoordinator(
                        scope = scope,
                        resolve = { selection -> PreparedPlayback(selection.track.videoId, "tier") },
                        apply = { selection, prepared, _ ->
                            applied += prepared.url
                            true
                        },
                    )

                val token = coordinator.newSelectionToken()
                assertTrue(coordinator.submitIfCurrent(token, job("Radio")))
                waitUntil { applied.isNotEmpty() }
                assertEquals(listOf("Radio"), applied.toList())
                assertFalse(coordinator.submitIfCurrent(token, job("Late")))
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `startup restore applies when nothing has been selected yet`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val applied = CopyOnWriteArrayList<String>()
                val coordinator =
                    PlaybackCoordinator(
                        scope = scope,
                        resolve = { selection -> PreparedPlayback(selection.track.videoId, "tier") },
                        apply = { selection, prepared, _ ->
                            applied += prepared.url
                            true
                        },
                    )

                assertTrue(coordinator.submitRestore(job("Restored")))
                waitUntil { applied.isNotEmpty() }
                assertEquals(listOf("Restored"), applied.toList())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `a restore arriving after a user selection is rejected`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val applied = CopyOnWriteArrayList<String>()
                val coordinator =
                    PlaybackCoordinator(
                        scope = scope,
                        resolve = { selection -> PreparedPlayback(selection.track.videoId, "tier") },
                        apply = { selection, prepared, _ ->
                            applied += prepared.url
                            true
                        },
                    )

                coordinator.submit(job("User"))
                waitUntil { applied.contains("User") }

                assertFalse(
                    "a delayed restore must not override the explicit selection",
                    coordinator.submitRestore(job("Restored")),
                )
                delay(100)
                assertEquals(listOf("User"), applied.toList())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `a pending restore cannot override a selection made while it resolves`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val restoreStarted = CompletableDeferred<Unit>()
                val releaseRestore = CompletableDeferred<Unit>()
                val applied = CopyOnWriteArrayList<String>()
                val coordinator =
                    PlaybackCoordinator(
                        scope = scope,
                        resolve = { selection ->
                            if (selection.track.videoId == "Restored") {
                                restoreStarted.complete(Unit)
                                releaseRestore.await()
                            }
                            PreparedPlayback(selection.track.videoId, "tier")
                        },
                        apply = { _, prepared, _ ->
                            applied += prepared.url
                            true
                        },
                    )

                assertTrue(coordinator.submitRestore(job("Restored")))
                withTimeout(4_000) { restoreStarted.await() }

                coordinator.submit(job("User"))
                releaseRestore.complete(Unit)

                waitUntil { applied.contains("User") }
                delay(100)
                assertEquals(listOf("User"), applied.toList())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `runIfCurrent executes the block when the token is current`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val coordinator =
                    PlaybackCoordinator(
                        scope = scope,
                        resolve = { selection -> PreparedPlayback(selection.track.videoId, "tier") },
                        apply = { _, prepared, _ -> true },
                    )
                val token = coordinator.newSelectionToken()
                var ran = false
                assertTrue(coordinator.runIfCurrent(token) { ran = true })
                assertTrue(ran)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `runIfCurrent rejects a stale token without running the block`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val coordinator =
                    PlaybackCoordinator(
                        scope = scope,
                        resolve = { selection -> PreparedPlayback(selection.track.videoId, "tier") },
                        apply = { _, prepared, _ -> true },
                    )
                val stale = coordinator.newSelectionToken()
                coordinator.newSelectionToken()
                var ran = false
                assertFalse(coordinator.runIfCurrent(stale) { ran = true })
                assertFalse(ran)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `runIfCurrent lets a current callback finish before recording a newer token`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val coordinator =
                    PlaybackCoordinator(
                        scope = scope,
                        resolve = { selection -> PreparedPlayback(selection.track.videoId, "tier") },
                        apply = { _, prepared, _ -> true },
                    )
                val token = coordinator.newSelectionToken()

                val entered = java.util.concurrent.CountDownLatch(1)
                val release = java.util.concurrent.CountDownLatch(1)
                val workerADone = java.util.concurrent.CountDownLatch(1)
                var callbackCompleted = false
                val workerA = Thread {
                    coordinator.runIfCurrent(token) {
                        entered.countDown()
                        release.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        callbackCompleted = true
                    }
                    workerADone.countDown()
                }
                workerA.start()
                assertTrue("worker A must enter runIfCurrent", entered.await(5, java.util.concurrent.TimeUnit.SECONDS))

                val workerBCompleted = java.util.concurrent.CountDownLatch(1)
                val newTokenHolder = java.util.concurrent.atomic.AtomicLong(0L)
                val workerB = Thread {
                    newTokenHolder.set(coordinator.newSelectionToken())
                    workerBCompleted.countDown()
                }
                workerB.start()

                // Worker B cannot complete while worker A holds the coordinator lock.
                assertFalse(
                    "worker B must wait for worker A to release the lock",
                    workerBCompleted.await(200, java.util.concurrent.TimeUnit.MILLISECONDS),
                )

                release.countDown()
                assertTrue("worker A callback must complete", workerADone.await(5, java.util.concurrent.TimeUnit.SECONDS))
                assertTrue("worker A callback must have run to completion", callbackCompleted)

                assertTrue("worker B must complete after release", workerBCompleted.await(5, java.util.concurrent.TimeUnit.SECONDS))
                val newToken = newTokenHolder.get()
                assertTrue("newer token must be greater than the original", newToken > token)
                assertFalse("original token must no longer be current", coordinator.isCurrent(token))
                assertTrue("newer token must be current", coordinator.isCurrent(newToken))

                workerA.join(5_000)
                workerB.join(5_000)
                assertFalse("worker A must have terminated", workerA.isAlive)
                assertFalse("worker B must have terminated", workerB.isAlive)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `a failed resolution reports once and does not wedge the next selection`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val failures = CopyOnWriteArrayList<String>()
                val applied = CopyOnWriteArrayList<String>()
                val coordinator =
                    PlaybackCoordinator(
                        scope = scope,
                        resolve = { selection ->
                            if (selection.track.videoId == "Broken") error("radio resolution failed")
                            PreparedPlayback(selection.track.videoId, "tier")
                        },
                        apply = { selection, prepared, _ ->
                            applied += prepared.url
                            true
                        },
                        onFailure = { selection, _ -> failures += selection.track.videoId },
                    )

                coordinator.submit(job("Broken"))
                waitUntil { failures.isNotEmpty() }

                coordinator.submit(job("Selected"))
                waitUntil { applied.contains("Selected") }

                assertEquals(listOf("Broken"), failures.toList())
                assertEquals(listOf("Selected"), applied.toList())
            } finally {
                scope.cancel()
            }
        }
}
