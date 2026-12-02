package app.earix.settings

/**
 * What the playback service should do when the user swipes the app away.
 *
 * Kept as a pure function so the "kill service on exit" / "keep service alive"
 * interaction is covered by a unit test instead of only living in
 * `onTaskRemoved`.
 *
 * The rules, in order:
 *  - Kill on exit wins: the service stops and playback ends.
 *  - Otherwise, keep alive never stops: audio (or a paused queue) survives.
 *  - Otherwise, the historical behaviour applies: keep playing while something
 *    is playing, and stop when the app is dismissed with nothing playing.
 */
object ServiceLifecycle {
    enum class Action {
        /** Stop the service and pause playback. */
        STOP,

        /** Leave the service running exactly as it is. */
        KEEP,
    }

    fun onTaskRemoved(
        killServiceOnExit: Boolean,
        keepServiceAlive: Boolean,
        playing: Boolean,
    ): Action =
        when {
            killServiceOnExit -> Action.STOP
            keepServiceAlive -> Action.KEEP
            playing -> Action.KEEP
            else -> Action.STOP
        }
}
