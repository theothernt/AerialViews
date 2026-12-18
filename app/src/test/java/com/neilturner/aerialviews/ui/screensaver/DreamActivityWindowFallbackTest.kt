package com.neilturner.aerialviews.ui.screensaver

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.chibatching.kotpref.Kotpref
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import com.neilturner.aerialviews.utils.FirebaseHelper
import com.neilturner.aerialviews.utils.PlatformCrashGuard
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A dream whose window cannot be used must not take the process down with it.
 *
 * Some devices (eg. the SWTV-20AE-PRO on Android 10) ship a DreamService without getWindow(),
 * and the first call to it throws a NoSuchMethodError - a LinkageError, so a catch of Exception
 * does not see it. DreamService.setContentView() is built on getWindow(), so that is where the
 * missing method shows up, and the dream cannot show anything without a window at all: it hands
 * the screensaver over to an activity instead.
 *
 * The dream here has no window either, so setContentView() fails and the handover has to happen.
 * The failure must not escape onAttachedToWindow() and kill the process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DreamActivityWindowFallbackTest {
    @Before
    fun setUp() {
        Kotpref.init(ApplicationProvider.getApplicationContext())
        GeneralPrefs.runAsActivity = false
        // The controller saves the playback position when it is stopped, and that would write to
        // the database in a JVM test.
        GeneralPrefs.playlistCache = false
        // The controller tags the engine it built for crash/analytics attribution. Object-mock the
        // helper so building one does not reach for a live FirebaseApp in a JVM test.
        mockkObject(FirebaseHelper)
        every { FirebaseHelper.analyticsUserProperty(any(), any(), any()) } returns Unit
        every { FirebaseHelper.crashlyticsLogKeys(any(), any<Boolean>(), any()) } returns Unit
        // Attaching the dream installs the crash guard, which keeps the handler it sees for the
        // life of the process. That is the right behaviour in the app, but here it would leak into
        // the next test, so the guard starts and ends from a clean state.
        PlatformCrashGuard.resetForTests()
    }

    @After
    fun tearDown() {
        PlatformCrashGuard.resetForTests()
        unmockkObject(FirebaseHelper)
    }

    @Test
    fun `hands over to the activity when the dream window cannot show the content`() {
        val dream = Robolectric.buildService(DreamActivity::class.java).create().get()

        // No window here, so setContentView() fails. That must not escape and take the app down.
        dream.onAttachedToWindow()

        assertTrue(dream.handOverToActivity)
    }
}
