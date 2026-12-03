package app.earix.playback

/**
 * When a fade starts and how far it has progressed.
 *
 * This mirrors `earix-core`'s audited `timing.rs` policy (C9): the fade is
 * anchored to the outgoing track's remaining time, an unknown duration never
 * starts a fade, and a track shorter than the minimum never fades. The Rust
 * policy cannot be called from the player because the fade is driven by the
 * MediaController's reported position, and the same numbers here keep one
 * definition of the behaviour with tests on both sides of the boundary.
 */
object CrossfadePolicy {
    /** Minimum track length before a fade is allowed, in milliseconds. */
    const val MIN_DURATION_MS: Long = 2_000

    /**
     * The fade actually used for a track.
     *
     * A requested fade longer than half the track would otherwise be "already
     * due" the instant the track starts and cut it off at zero gain. Capping at
     * half the duration keeps short tracks playable while still fading them.
     * Returns 0 when no fade should happen at all.
     */
    fun effectiveFadeMs(
        durationMs: Long?,
        requestedMs: Long,
    ): Long {
        if (durationMs == null || requestedMs <= 0L || durationMs < MIN_DURATION_MS) return 0L
        return minOf(requestedMs, durationMs / 2)
    }

    /**
     * Whether advancing from here reaches another track.
     *
     * Repeat one and repeat all always continue; repeat off continues until the
     * last index. The last track of a non-repeating queue must play to its end
     * rather than fade out into silence before the queue stops.
     */
    fun hasFollowingTrack(
        repeat: String,
        currentIndex: Int?,
        size: Int,
    ): Boolean {
        if (size <= 0) return false
        return when (repeat.lowercase()) {
            "one", "all" -> true
            else -> (currentIndex ?: 0) < size - 1
        }
    }

    /** Should the fade start now? */
    fun shouldStart(
        positionMs: Long,
        durationMs: Long?,
        crossfadeMs: Long,
    ): Boolean {
        if (durationMs == null) return false
        if (crossfadeMs <= 0L || durationMs < MIN_DURATION_MS) return false
        val cue = durationMs - crossfadeMs
        return positionMs >= cue
    }

    /** Progress 0..1 of a fade that started at `duration - crossfadeMs`. */
    fun progress(
        positionMs: Long,
        durationMs: Long,
        crossfadeMs: Long,
    ): Float {
        if (crossfadeMs <= 0L || durationMs <= crossfadeMs) return 1f
        val cue = durationMs - crossfadeMs
        if (positionMs <= cue) return 0f
        val fraction = (positionMs - cue).toDouble() / crossfadeMs.toDouble()
        return fraction.coerceIn(0.0, 1.0).toFloat()
    }

    /** Gain for the outgoing track, so the curve has one definition. */
    fun outgoingGain(
        positionMs: Long,
        durationMs: Long,
        crossfadeMs: Long,
    ): Float = 1f - progress(positionMs, durationMs, crossfadeMs)
}
