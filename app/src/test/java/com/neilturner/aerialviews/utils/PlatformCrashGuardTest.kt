package com.neilturner.aerialviews.utils

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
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

    private val audioPortFrames =
        arrayOf(
            StackTraceElement(
                "android.media.AudioPortEventHandler\$1",
                "handleMessage",
                "AudioPortEventHandler.java",
                122,
            ),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 107),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 214),
            StackTraceElement("android.os.HandlerThread", "run", "HandlerThread.java", 67),
        )

    private fun audioPortCrash(
        message: String =
            "Attempt to invoke interface method 'void android.media.AudioManager\$OnAudioPortUpdateListener" +
                ".onAudioPatchListUpdate(android.media.AudioPatch[])' on a null object reference",
    ): NullPointerException {
        val crash = NullPointerException(message)
        crash.stackTrace = audioPortFrames
        return crash
    }

    @Test
    fun `matches every audio port listener callback`() {
        val callbacks =
            listOf(
                "onAudioPatchListUpdate(android.media.AudioPatch[])",
                "onAudioPortListUpdate(android.media.AudioPort[])",
                "onAudioPortUpdate(android.media.AudioPortConfig[])",
            )

        for (callback in callbacks) {
            val crash =
                audioPortCrash(
                    message =
                        "Attempt to invoke interface method 'void android.media.AudioManager\$OnAudioPortUpdateListener" +
                            ".$callback' on a null object reference",
                )

            assertTrue(isAudioPortHandlerBug(crash), callback)
        }
    }

    @Test
    fun `matches a named audio port handler class`() {
        val crash = audioPortCrash()
        crash.stackTrace =
            arrayOf(
                StackTraceElement(
                    "android.media.AudioPortEventHandler\$EventHandler",
                    "handleMessage",
                    "AudioPortEventHandler.java",
                    130,
                ),
            )

        assertTrue(isAudioPortHandlerBug(crash))
    }

    @Test
    fun `ignores a null pointer exception from the audio port handler with another message`() {
        assertFalse(isAudioPortHandlerBug(audioPortCrash(message = "Attempt to invoke a virtual method")))
    }

    @Test
    fun `ignores a null pointer exception raised in app code`() {
        val crash = audioPortCrash()
        crash.stackTrace =
            arrayOf(
                StackTraceElement(
                    "com.neilturner.aerialviews.services.MusicPlayer",
                    "release",
                    "MusicPlayer.kt",
                    190,
                ),
            )

        assertFalse(isAudioPortHandlerBug(crash))
    }

    @Test
    fun `ignores a non null pointer exception raised by the audio port handler`() {
        val crash = IllegalStateException("Audio port handler failed")
        crash.stackTrace = audioPortFrames

        assertFalse(isAudioPortHandlerBug(crash))
    }

    private val dreamWindowMessage =
        "No virtual method getWindow()Landroid/view/Window; in class Landroid/service/dreams/DreamService; " +
            "or its super classes (declaration of 'android.service.dreams.DreamService' appears in " +
            "/system/framework/framework.jar!classes2.dex)"

    @Test
    fun `matches the crash thrown by a dream without a window`() {
        assertTrue(isDreamServiceWindowBug(NoSuchMethodError(dreamWindowMessage)))
    }

    @Test
    fun `ignores a missing method that is not the dream window`() {
        val crash = NoSuchMethodError("No virtual method getWindow()Landroid/view/Window; in class Landroid/app/Activity;")

        assertFalse(isDreamServiceWindowBug(crash))
    }

    @Test
    fun `ignores the dream window message when it is not a missing method`() {
        assertFalse(isDreamServiceWindowBug(IllegalStateException(dreamWindowMessage)))
    }

    private val guardHandler = Thread.UncaughtExceptionHandler { _, _ -> }
    private val platformHandler = Thread.UncaughtExceptionHandler { _, _ -> }
    private val crashlyticsHandler = Thread.UncaughtExceptionHandler { _, _ -> }

    @Test
    fun `the first install hands crashes to the platform handler`() {
        assertSame(platformHandler, nextHandlerFor(platformHandler, guardHandler, null, platformHandler))
    }

    @Test
    fun `installing again after crashlytics hands crashes to crashlytics`() {
        val next = nextHandlerFor(crashlyticsHandler, guardHandler, platformHandler, platformHandler)

        assertSame(crashlyticsHandler, next)
    }

    @Test
    fun `installing again while already outermost keeps crashlytics below the guard`() {
        val next = nextHandlerFor(guardHandler, guardHandler, crashlyticsHandler, platformHandler)

        assertSame(crashlyticsHandler, next)
    }

    @Test
    fun `falls back to the platform handler when nothing was installed before the guard`() {
        assertSame(platformHandler, nextHandlerFor(null, guardHandler, null, platformHandler))
    }

    @Test
    fun `install puts the guard back on top when another handler has taken over`() {
        val saved = Thread.getDefaultUncaughtExceptionHandler()
        try {
            Thread.setDefaultUncaughtExceptionHandler(crashlyticsHandler)

            PlatformCrashGuard.install()
            val afterFirstInstall = Thread.getDefaultUncaughtExceptionHandler()
            assertNotSame(crashlyticsHandler, afterFirstInstall)

            // Crashlytics installs itself after the guard, as it does from its background thread
            Thread.setDefaultUncaughtExceptionHandler(crashlyticsHandler)

            PlatformCrashGuard.install()
            val afterSecondInstall = Thread.getDefaultUncaughtExceptionHandler()
            assertNotSame(crashlyticsHandler, afterSecondInstall)
            assertSame(afterFirstInstall, afterSecondInstall)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(saved)
        }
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
