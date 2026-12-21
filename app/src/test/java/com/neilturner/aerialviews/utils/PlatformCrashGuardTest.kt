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

    private val gmsFrames =
        arrayOf(
            StackTraceElement(
                "com.google.android.gms.common.util.zzc",
                "zza",
                "com.google.android.gms:play-services-basement@@18.10.0",
                -1,
            ),
            StackTraceElement(
                "com.google.android.gms.common.internal.BaseGmsClient",
                "connect",
                "com.google.android.gms:play-services-base@@18.4.0",
                -1,
            ),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 107),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 214),
            StackTraceElement("android.os.HandlerThread", "run", "HandlerThread.java", 67),
        )

    private fun gmsUnsafeIntentCrash(
        message: String =
            "No virtual method permitUnsafeIntentLaunch()Landroid/os/StrictMode\$VmPolicy\$Builder; " +
                "in class Landroid/os/StrictMode\$VmPolicy\$Builder; or its super classes " +
                "(declaration of 'android.os.StrictMode\$VmPolicy\$Builder' appears in " +
                "/system/framework/framework.jar!classes2.dex)",
        frames: Array<StackTraceElement> = gmsFrames,
    ): NoSuchMethodError {
        val crash = NoSuchMethodError(message)
        crash.stackTrace = frames
        return crash
    }

    @Test
    fun `matches the Play Services crash from a framework without permitUnsafeIntentLaunch`() {
        assertTrue(isGmsUnsafeIntentBug(gmsUnsafeIntentCrash()))
    }

    @Test
    fun `ignores a missing method with another name`() {
        val crash =
            gmsUnsafeIntentCrash(
                message =
                    "No virtual method detectUnsafeIntentLaunch()Landroid/os/StrictMode\$VmPolicy\$Builder; " +
                        "in class Landroid/os/StrictMode\$VmPolicy\$Builder;",
            )

        assertFalse(isGmsUnsafeIntentBug(crash))
    }

    @Test
    fun `ignores a missing framework method raised outside Play Services`() {
        val crash =
            gmsUnsafeIntentCrash(
                frames =
                    arrayOf(
                        StackTraceElement(
                            "com.neilturner.aerialviews.ui.screensaver.DreamActivity",
                            "onCreate",
                            "DreamActivity.kt",
                            42,
                        ),
                    ),
            )

        assertFalse(isGmsUnsafeIntentBug(crash))
    }

    @Test
    fun `ignores another kind of error with the same message`() {
        val crash = NoClassDefFoundError(gmsUnsafeIntentCrash().message)
        crash.stackTrace = gmsFrames

        assertFalse(isGmsUnsafeIntentBug(crash))
    }

    @Test
    fun `ignores a Play Services missing method without a message`() {
        val crash = NoSuchMethodError()
        crash.stackTrace = gmsFrames

        assertFalse(isGmsUnsafeIntentBug(crash))
    }

    private val mediaCodecDisplayFrames =
        arrayOf(
            StackTraceElement(
                "android.media.MediaCodec\$1",
                "onDisplayChanged",
                "MediaCodec.java",
                2143,
            ),
            StackTraceElement(
                "android.hardware.display.DisplayManagerGlobal\$DisplayListenerDelegate",
                "handleMessage",
                "DisplayManagerGlobal.java",
                736,
            ),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 106),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 223),
            StackTraceElement("android.os.HandlerThread", "run", "HandlerThread.java", 67),
        )

    private fun mediaCodecDisplayCrash(
        message: String =
            "Attempt to invoke virtual method 'android.view.Display\$Mode android.view.DisplayInfo.getMode()' " +
                "on a null object reference",
        frames: Array<StackTraceElement> = mediaCodecDisplayFrames,
    ): NullPointerException {
        val crash = NullPointerException(message)
        crash.stackTrace = frames
        return crash
    }

    @Test
    fun `matches the MediaCodec display changed crash from a Shield`() {
        assertTrue(isMediaCodecDisplayChangedBug(mediaCodecDisplayCrash()))
    }

    @Test
    fun `ignores a DisplayInfo getMode failure raised outside MediaCodec`() {
        val crash =
            mediaCodecDisplayCrash(
                frames =
                    arrayOf(
                        StackTraceElement(
                            "com.neilturner.aerialviews.ui.helpers.RefreshRateHelper",
                            "setRefreshRate",
                            "RefreshRateHelper.kt",
                            44,
                        ),
                    ),
            )

        assertFalse(isMediaCodecDisplayChangedBug(crash))
    }

    @Test
    fun `ignores a MediaCodec display changed failure with another message`() {
        assertFalse(
            isMediaCodecDisplayChangedBug(mediaCodecDisplayCrash(message = "Attempt to invoke a virtual method")),
        )
    }

    @Test
    fun `ignores another kind of exception from MediaCodec onDisplayChanged`() {
        val crash = IllegalStateException("Attempt to invoke virtual method DisplayInfo.getMode() on a null object")
        crash.stackTrace = mediaCodecDisplayFrames

        assertFalse(isMediaCodecDisplayChangedBug(crash))
    }

    @Test
    fun `ignores a MediaCodec display changed crash without a message`() {
        val crash = NullPointerException()
        crash.stackTrace = mediaCodecDisplayFrames

        assertFalse(isMediaCodecDisplayChangedBug(crash))
    }

    private val gmsCertificateFrames =
        arrayOf(
            StackTraceElement(
                "com.google.android.gms.internal.measurement.zzbl",
                "zzc",
                "com.google.android.gms:play-services-measurement-base@@23.2.0",
                3,
            ),
            StackTraceElement(
                "com.google.android.gms.internal.measurement.zzmv",
                "zzj",
                "com.google.android.gms:play-services-measurement-base@@23.2.0",
                4,
            ),
            StackTraceElement(
                "com.google.android.gms.common.api.internal.zabq",
                "onConnected",
                "com.google.android.gms:play-services-base@@18.4.0",
                2,
            ),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 107),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 214),
            StackTraceElement("android.os.HandlerThread", "run", "HandlerThread.java", 67),
        )

    private fun gmsCertificateCrash(
        message: String =
            "GoogleCertificatesRslt: not allowed: pkg=com.neilturner.aerialviews, " +
                "sha256=[24a21f5ca798baf07cd2150df736017ca68c457936be08bcd755a6853512bd26], " +
                "atk=false, ver=265031112.true (go/gsrlt)",
        frames: Array<StackTraceElement> = gmsCertificateFrames,
    ): SecurityException {
        val crash = SecurityException(message)
        crash.stackTrace = frames
        return crash
    }

    @Test
    fun `matches the Play Services certificate rejection from a MiTV`() {
        assertTrue(isGmsCertificateRejectedBug(gmsCertificateCrash()))
    }

    @Test
    fun `matches the certificate rejection for a debug package name`() {
        val crash =
            gmsCertificateCrash(
                message =
                    "GoogleCertificatesRslt: not allowed: pkg=com.neilturner.aerialviews.debug, " +
                        "sha256=[1accf7428d17eb95f8f4322ba46bc8e29b86ca1468f32500ed00a447f4b87b5], " +
                        "atk=false, ver=265031112.true (go/gsrlt)",
            )

        assertTrue(isGmsCertificateRejectedBug(crash))
    }

    @Test
    fun `ignores a certificate rejection naming another package`() {
        val crash = gmsCertificateCrash(message = "GoogleCertificatesRslt: not allowed: pkg=com.example.other")
        assertFalse(isGmsCertificateRejectedBug(crash))
    }

    @Test
    fun `ignores a certificate rejection with another message`() {
        assertFalse(isGmsCertificateRejectedBug(gmsCertificateCrash(message = "GoogleCertificatesRslt: failed")))
    }

    @Test
    fun `ignores a certificate rejection raised outside Measurement`() {
        val crash =
            gmsCertificateCrash(
                frames =
                    arrayOf(
                        StackTraceElement(
                            "com.neilturner.aerialviews.utils.FirebaseHelper",
                            "init",
                            "FirebaseHelper.kt",
                            42,
                        ),
                    ),
            )

        assertFalse(isGmsCertificateRejectedBug(crash))
    }

    @Test
    fun `ignores another kind of exception with the certificate message`() {
        val crash = IllegalStateException(gmsCertificateCrash().message)
        crash.stackTrace = gmsCertificateFrames

        assertFalse(isGmsCertificateRejectedBug(crash))
    }

    private val inputMethodRemoteStack =
        "Remote stack trace:\n" +
            "\tat com.android.server.inputmethod.InputMethodManagerService." +
            "calledWithValidTokenLocked(InputMethodManagerService.java:1955)\n" +
            "\tat com.android.server.inputmethod.InputMethodManagerService." +
            "setInputMethod(InputMethodManagerService.java:3820)\n" +
            "\tat com.android.server.inputmethod.InputMethodManagerService." +
            "switchToBeyonderIme(InputMethodManagerService.java:3788)\n" +
            "\tat com.android.server.inputmethod.InputMethodManagerService." +
            "handleInputSourceChange(InputMethodManagerService.java:3750)"

    private val inputMethodFrames =
        arrayOf(
            StackTraceElement(
                "com.android.internal.view.IInputMethodManager\$Stub\$Proxy",
                "handleInputSourceChange",
                "IInputMethodManager.java",
                1024,
            ),
            StackTraceElement(
                "android.view.inputmethod.InputMethodManager",
                "handleInputSourceChange",
                "InputMethodManager.java",
                2439,
            ),
            StackTraceElement(
                "android.view.ViewRootImpl",
                "deliverInputEvent",
                "ViewRootImpl.java",
                8347,
            ),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 183),
            StackTraceElement("android.app.ActivityThread", "main", "ActivityThread.java", 7668),
        )

    private fun inputMethodTokenCrash(
        message: String = "token must not be null",
        frames: Array<StackTraceElement> = inputMethodFrames,
        cause: Throwable? = RuntimeException(inputMethodRemoteStack),
    ): IllegalArgumentException {
        val crash = IllegalArgumentException(message)
        crash.stackTrace = frames
        cause?.let { crash.initCause(it) }
        return crash
    }

    @Test
    fun `matches the input method token crash from a Shield`() {
        assertTrue(isInputMethodTokenBug(inputMethodTokenCrash()))
    }

    @Test
    fun `matches when only the remote stack names the token check`() {
        val frames =
            arrayOf(
                StackTraceElement(
                    "android.view.inputmethod.InputMethodManager",
                    "handleInputSourceChange",
                    "InputMethodManager.java",
                    2439,
                ),
            )

        assertTrue(isInputMethodTokenBug(inputMethodTokenCrash(frames = frames)))
    }

    @Test
    fun `ignores a token failure from DreamService wakeUp`() {
        // Same message, different bug: DreamService.wakeUp() outside the IME path.
        val frames =
            arrayOf(
                StackTraceElement(
                    "android.service.dreams.DreamService",
                    "wakeUp",
                    "DreamService.java",
                    100,
                ),
                StackTraceElement(
                    "com.neilturner.aerialviews.ui.screensaver.DreamActivity",
                    "altWakeUp",
                    "DreamActivity.kt",
                    178,
                ),
            )

        assertFalse(isInputMethodTokenBug(inputMethodTokenCrash(frames = frames, cause = null)))
    }

    @Test
    fun `ignores an input method token failure without the server stack`() {
        assertFalse(isInputMethodTokenBug(inputMethodTokenCrash(cause = null)))
    }

    @Test
    fun `ignores another message from handleInputSourceChange`() {
        assertFalse(isInputMethodTokenBug(inputMethodTokenCrash(message = "token mismatch")))
    }

    @Test
    fun `ignores another kind of exception with the token message`() {
        val crash = NullPointerException("token must not be null")
        crash.stackTrace = inputMethodFrames
        crash.initCause(RuntimeException(inputMethodRemoteStack))

        assertFalse(isInputMethodTokenBug(crash))
    }
}
