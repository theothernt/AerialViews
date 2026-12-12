package com.neilturner.aerialviews.models

import com.neilturner.aerialviews.models.music.MusicPlaylist

data class MediaFetchResult(
    val mediaPlaylist: MediaPlaylist,
    val musicPlaylist: MusicPlaylist?,
    val musicResumeIndex: Int = 0,
    val isFromCache: Boolean = false,
)

sealed class LoadingStatus {
    data object LOADING : LoadingStatus()

    data object BUILDING : LoadingStatus()

    /**
     * Playback is resuming from the playlist cache. [position] is the 1-based index of the item
     * playback will resume at, out of [total] items in the filtered playlist.
     */
    data class RESUMING(
        val position: Int,
        val total: Int,
    ) : LoadingStatus()
}

/**
 * The 1-based position playback will resume at, given a restored playlist's current position
 * (its start position, before anything has played) and size. Playback pre-increments from the
 * current position, wrapping at the end, so this is the next item's index.
 */
internal fun resumeDisplayPosition(
    currentPosition: Int,
    total: Int,
): Int = if (total <= 0) 0 else ((currentPosition + 1).mod(total)) + 1
