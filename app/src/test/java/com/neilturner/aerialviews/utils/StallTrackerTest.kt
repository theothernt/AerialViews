package com.neilturner.aerialviews.utils

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StallTrackerTest {
    private val tracker = StallTracker(timeoutMs = 30_000L)

    @Test
    fun `the first sample only records the starting position`() {
        assertFalse(tracker.sample(positionMs = 0L, elapsedMs = 5_000L))
    }

    @Test
    fun `a position that keeps moving is never stalled`() {
        var position = 0L
        repeat(20) {
            position += 5_000L
            assertFalse(
                tracker.sample(positionMs = position, elapsedMs = 5_000L),
                "playback that advances was reported as stalled",
            )
        }
    }

    @Test
    fun `a frozen position is stalled once the timeout has passed`() {
        assertFalse(tracker.sample(positionMs = 0L, elapsedMs = 5_000L))

        // Five more checks of five seconds each take the frozen total to the 30 second timeout.
        repeat(5) {
            assertFalse(
                tracker.sample(positionMs = 0L, elapsedMs = 5_000L),
                "stalled before the timeout",
            )
        }

        assertTrue(
            tracker.sample(positionMs = 0L, elapsedMs = 5_000L),
            "a position frozen for the whole timeout was not reported as stalled",
        )
    }

    @Test
    fun `a position that moves again clears the stalled time`() {
        assertFalse(tracker.sample(positionMs = 0L, elapsedMs = 5_000L))
        repeat(4) {
            tracker.sample(positionMs = 0L, elapsedMs = 5_000L)
        }

        // Playback resumes for one sample, so the next freeze starts counting from zero again.
        assertFalse(tracker.sample(positionMs = 1_000L, elapsedMs = 5_000L))
        repeat(5) {
            assertFalse(
                tracker.sample(positionMs = 1_000L, elapsedMs = 5_000L),
                "the earlier freeze was not cleared by the resumed position",
            )
        }
        assertTrue(tracker.sample(positionMs = 1_000L, elapsedMs = 5_000L))
    }

    @Test
    fun `seeking backwards counts as progress`() {
        assertFalse(tracker.sample(positionMs = 30_000L, elapsedMs = 5_000L))
        repeat(5) {
            tracker.sample(positionMs = 30_000L, elapsedMs = 5_000L)
        }

        assertFalse(tracker.sample(positionMs = 10_000L, elapsedMs = 5_000L))
    }

    @Test
    fun `reset starts the measurement again`() {
        assertFalse(tracker.sample(positionMs = 0L, elapsedMs = 5_000L))
        repeat(5) {
            tracker.sample(positionMs = 0L, elapsedMs = 5_000L)
        }

        tracker.reset()

        assertFalse(tracker.sample(positionMs = 0L, elapsedMs = 5_000L))
    }
}
