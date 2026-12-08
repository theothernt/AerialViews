package com.neilturner.aerialviews.utils

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlatformCrashGuardTest {
    private val remoteStack =
        "Remote stack trace:\n" +
            "\tat com.android.server.power.PowerManagerService.updateWakeLockWorkSourceInternal(PowerManagerService.java:1799)\n" +
            "\tat com.android.server.wm.ActivityTaskSupervisor.setLaunchSource(ActivityTaskSupervisor.java:1320)"

    private val pauseFrames =
        arrayOf(
            StackTraceElement(
                "android.app.servertransaction",
                "postExecute",
                "PauseActivityItem.java",
                65,
            ),
            StackTraceElement(
                "android.app.ActivityClient",
                "activityPaused",
                "ActivityClient.java",
                85,
            ),
        )

    private fun wakeLockCrash(
        frames: Array<StackTraceElement> = pauseFrames,
        cause: Throwable? = RuntimeException(remoteStack),
    ): IllegalArgumentException {
        val crash = IllegalArgumentException("Wake lock not active: android.os.Binder@c88f5b6 from uid 1000")
        crash.stackTrace = frames
        cause?.let { crash.initCause(it) }
        return crash
    }

    @Test
    fun `matches the crash thrown out of activityPaused`() {
        assertTrue(isLaunchWakeLockBug(wakeLockCrash()))
    }

    @Test
    fun `matches when only the remote stack names setLaunchSource`() {
        val frames =
            arrayOf(
                StackTraceElement(
                    "com.neilturner.aerialviews.ui.screensaver",
                    "onPause",
                    "TestActivity.kt",
                    90,
                ),
            )

        assertTrue(isLaunchWakeLockBug(wakeLockCrash(frames = frames)))
    }

    @Test
    fun `matches when the wake lock exception is wrapped in another exception`() {
        val wrapper = RuntimeException("Failed to execute transaction")
        wrapper.initCause(wakeLockCrash())

        assertTrue(isLaunchWakeLockBug(wrapper))
    }

    @Test
    fun `ignores a wake lock failure from anywhere else`() {
        val frames =
            arrayOf(
                StackTraceElement(
                    "com.neilturner.aerialviews.services",
                    "acquire",
                    "PlaybackService.kt",
                    42,
                ),
            )

        assertFalse(isLaunchWakeLockBug(wakeLockCrash(frames = frames, cause = null)))
    }

    @Test
    fun `ignores other exceptions thrown out of activityPaused`() {
        val crash = NullPointerException("Attempt to invoke a virtual method on a null object reference")
        crash.stackTrace = pauseFrames
        crash.initCause(RuntimeException(remoteStack))

        assertFalse(isLaunchWakeLockBug(crash))
    }

    @Test
    fun `ignores a wake lock message that is not an IllegalArgumentException`() {
        val crash = RuntimeException("Wake lock not active: android.os.Binder@c88f5b6 from uid 1000")
        crash.stackTrace = pauseFrames
        crash.initCause(RuntimeException(remoteStack))

        assertFalse(isLaunchWakeLockBug(crash))
    }

    @Test
    fun `stops walking a cause cycle`() {
        val first = IllegalArgumentException("Unrelated")
        val second = IllegalArgumentException("Also unrelated")
        first.initCause(second)
        second.initCause(first)

        assertFalse(isLaunchWakeLockBug(first))
    }
}
