package com.neilturner.aerialviews.utils

/**
 * Detects playback that has stopped making progress.
 *
 * Media with no end position gets no finish timer, so a source that stalls - one that never becomes
 * ready, or freezes mid-play - would otherwise stay on screen forever. This looks at the player
 * position instead of the duration, so it applies to live streams and to media whose length was
 * never reported.
 */
class StallTracker(
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    private var lastPositionMs = NO_POSITION
    private var stalledForMs = 0L

    fun reset() {
        lastPositionMs = NO_POSITION
        stalledForMs = 0L
    }

    /**
     * Feeds one position sample, taken [elapsedMs] after the previous one, and returns true once the
     * position has not changed for [timeoutMs].
     */
    fun sample(
        positionMs: Long,
        elapsedMs: Long,
    ): Boolean {
        if (positionMs != lastPositionMs) {
            lastPositionMs = positionMs
            stalledForMs = 0L
            return false
        }

        stalledForMs += elapsedMs.coerceAtLeast(0L)
        return stalledForMs >= timeoutMs
    }

    companion object {
        /** Long enough for a slow start or a load retry, short enough not to strand the screen. */
        const val DEFAULT_TIMEOUT_MS: Long = 30_000L
        const val SAMPLE_INTERVAL_MS: Long = 5_000L
        private const val NO_POSITION = -1L
    }
}
