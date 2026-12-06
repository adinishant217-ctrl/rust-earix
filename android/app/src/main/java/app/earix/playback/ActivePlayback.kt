package app.earix.playback

import uniffi.earix_ffi.Track

/**
 * The media item and coordinator selection token of the last applied playback.
 *
 * Media3 reports that "the current item failed", but it does not say which item
 * the error belongs to. Comparing the player's current media id with the item
 * this app last applied recognises a late error from an outgoing track, and the
 * stored selection token recognises an error that arrives while a newer
 * selection is already pending. Both cases must be dropped: refreshing an old
 * track would submit it as the newest selection and restart the wrong song.
 */
class ActivePlayback {
    @Volatile private var mediaId: String? = null
    @Volatile private var selectionToken: Long = -1L
    @Volatile private var track: Track? = null

    /** Records the item and selection that were just handed to the player. */
    fun applied(
        track: Track,
        token: Long,
    ) {
        this.track = track
        this.selectionToken = token
        this.mediaId = track.videoId
    }

    /** Whether [currentMediaId] is the item this class last applied. */
    fun isActive(currentMediaId: String?): Boolean =
        currentMediaId != null && currentMediaId == mediaId

    /** The selection token of the last applied playback. */
    fun token(): Long = selectionToken

    /**
     * The job that should refresh the active track, or null when the error is
     * not about it: the player has moved to another media item, a newer
     * selection has been submitted, or nothing has been applied yet.
     */
    fun refreshJob(
        currentMediaId: String?,
        isCurrent: (Long) -> Boolean,
    ): PlaybackJob? {
        if (!isActive(currentMediaId)) return null
        val track = track ?: return null
        if (!isCurrent(selectionToken)) return null
        return PlaybackJob(track = track)
    }
}
