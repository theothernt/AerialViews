package com.neilturner.aerialviews.utils

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Checks the handler chain around [PlatformCrashGuard] with a stand-in for Crashlytics: it records
 * the crash and then hands it to the handler it replaced, which is what the real one does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlatformCrashGuardChainTest {
    private companion object {
        // Shared, because the guard keeps the platform handler it saw on its first install for the
        // life of the process, and that outlives a test method.
        private val seen = mutableListOf<String>()
        private val platformHandler = Thread.UncaughtExceptionHandler { _, _ -> seen += "platform" }
    }

    private var savedHandler: Thread.UncaughtExceptionHandler? = null

    private fun audioPortCrash(): NullPointerException =
        NullPointerException(
            "Attempt to invoke interface method 'void android.media.AudioManager\$OnAudioPortUpdateListener" +
                ".onAudioPatchListUpdate(android.media.AudioPatch[])' on a null object reference",
        ).apply {
            stackTrace =
                arrayOf(
                    StackTraceElement(
                        "android.media.AudioPortEventHandler\$1",
                        "handleMessage",
                        "AudioPortEventHandler.java",
                        122,
                    ),
                )
        }

    private fun gmsUnsafeIntentCrash(): NoSuchMethodError =
        NoSuchMethodError(
            "No virtual method permitUnsafeIntentLaunch()Landroid/os/StrictMode\$VmPolicy\$Builder; " +
                "in class Landroid/os/StrictMode\$VmPolicy\$Builder; or its super classes " +
                "(declaration of 'android.os.StrictMode\$VmPolicy\$Builder' appears in " +
                "/system/framework/framework.jar!classes2.dex)",
        ).apply {
            stackTrace =
                arrayOf(
                    StackTraceElement(
                        "com.google.android.gms.common.util.zzc",
                        "zza",
                        "com.google.android.gms:play-services-basement@@18.10.0",
                        -1,
                    ),
                )
        }

    private fun mediaCodecDisplayCrash(): NullPointerException =
        NullPointerException(
            "Attempt to invoke virtual method 'android.view.Display\$Mode android.view.DisplayInfo.getMode()' " +
                "on a null object reference",
        ).apply {
            stackTrace =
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
                )
        }

    private fun gmsCertificateCrash(): SecurityException =
        SecurityException(
            "GoogleCertificatesRslt: not allowed: pkg=com.neilturner.aerialviews, " +
                "sha256=[24a21f5ca798baf07cd2150df736017ca68c457936be08bcd755a6853512bd26], " +
                "atk=false, ver=265031112.true (go/gsrlt)",
        ).apply {
            stackTrace =
                arrayOf(
                    StackTraceElement(
                        "com.google.android.gms.internal.measurement.zzbl",
                        "zzc",
                        "com.google.android.gms:play-services-measurement-base@@23.2.0",
                        3,
                    ),
                )
        }

    @Before
    fun setUp() {
        seen.clear()
        savedHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(platformHandler)
        PlatformCrashGuard.install()
    }

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(savedHandler)
    }

    /** Puts the Crashlytics stand-in on top of the guard, as its background init does. */
    private fun crashlyticsOverGuard(): Thread.UncaughtExceptionHandler {
        val guard = Thread.getDefaultUncaughtExceptionHandler()
        val crashlytics =
            Thread.UncaughtExceptionHandler { thread, throwable ->
                seen += "crashlytics"
                guard.uncaughtException(thread, throwable)
            }
        Thread.setDefaultUncaughtExceptionHandler(crashlytics)
        PlatformCrashGuard.install()

        val outermost = Thread.getDefaultUncaughtExceptionHandler()
        assertSame(guard, outermost)
        return outermost
    }

    /**
     * Delivers the crash from a worker thread. The audio port crash comes from a framework thread,
     * and Robolectric runs the test itself on the main looper, where a swallow takes the looper
     * over and never returns.
     */
    private fun dispatch(
        outermost: Thread.UncaughtExceptionHandler,
        crash: Throwable,
    ) {
        var failure: Throwable? = null
        val worker =
            Thread {
                try {
                    outermost.uncaughtException(Thread.currentThread(), crash)
                } catch (t: Throwable) {
                    failure = t
                }
            }
        worker.start()
        worker.join(10_000)

        assertFalse("the uncaught handler did not return", worker.isAlive)
        failure?.let { throw AssertionError("the uncaught handler threw", it) }
    }

    @Test
    fun `a swallowed audio port crash never reaches crashlytics`() {
        val outermost = crashlyticsOverGuard()

        dispatch(outermost, audioPortCrash())

        assertEquals(emptyList<String>(), seen)
    }

    @Test
    fun `audio port crashes that arrive back to back are all swallowed`() {
        val outermost = crashlyticsOverGuard()

        // One teardown releases the video player and then the music player, so two of these really
        // can land milliseconds apart.
        dispatch(outermost, audioPortCrash())
        dispatch(outermost, audioPortCrash())
        dispatch(outermost, audioPortCrash())

        assertEquals(emptyList<String>(), seen)
    }

    @Test
    fun `a swallowed MediaCodec display crash never reaches crashlytics`() {
        val outermost = crashlyticsOverGuard()

        dispatch(outermost, mediaCodecDisplayCrash())

        assertEquals(emptyList<String>(), seen)
    }

    @Test
    fun `MediaCodec display crashes that arrive back to back are all swallowed`() {
        val outermost = crashlyticsOverGuard()

        // Deliberately uncapped, unlike the Play Services crash below: each swallow ends the
        // handler thread dispatching to that codec's listener, so repeats can only come from a
        // later codec registering a fresh listener - one non-fatal per codec, never a tight loop.
        repeat(3) { dispatch(outermost, mediaCodecDisplayCrash()) }
        assertEquals(emptyList<String>(), seen)
    }

    @Test
    fun `a crash that crashlytics hands back is not handled a second time`() {
        val outermost = crashlyticsOverGuard()

        dispatch(outermost, IllegalStateException("real app fault"))

        assertEquals(listOf("crashlytics", "platform"), seen)
    }

    @Test
    fun `Play Services certificate rejections are swallowed until the budget runs out`() {
        val outermost = crashlyticsOverGuard()

        repeat(5) { dispatch(outermost, gmsCertificateCrash()) }
        assertEquals(emptyList<String>(), seen)

        // The sixth is beyond the cap, so it is reported and ends the process as usual.
        dispatch(outermost, gmsCertificateCrash())
        assertEquals(listOf("crashlytics", "platform"), seen)
    }

    @Test
    fun `Play Services crashes are swallowed until the budget runs out`() {
        val outermost = crashlyticsOverGuard()

        repeat(5) { dispatch(outermost, gmsUnsafeIntentCrash()) }
        assertEquals(emptyList<String>(), seen)

        // The sixth is beyond the cap, so it is reported and ends the process as usual.
        dispatch(outermost, gmsUnsafeIntentCrash())
        assertEquals(listOf("crashlytics", "platform"), seen)
    }
}
