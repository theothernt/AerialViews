package com.neilturner.aerialviews.ui.helpers

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A reset has to put every preference back to its default, but it must not replay the historical
 * migrations or lose the device screensaver settings the app needs to restore itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PreferenceHelperResetTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `reset clears the settings and keeps the migration marker`() {
        mainPrefs()
            .edit()
            .putString("slideshow_speed", "5")
            .putBoolean("playlist_cache", false)
            .putInt("last_known_version", 152)
            .commit()

        assertTrue(PreferenceHelper.resetPreferences(context))

        assertEquals(mapOf("last_known_version" to 152), mainPrefs().all)
    }

    @Test
    fun `reset leaves the device screensaver snapshot alone`() {
        screensaverRestorePrefs()
            .edit()
            .putBoolean("has_snapshot", true)
            .putString("previous_components", "com.other/com.other.Dream")
            .commit()

        assertTrue(PreferenceHelper.resetPreferences(context))

        assertEquals(
            mapOf(
                "has_snapshot" to true,
                "previous_components" to "com.other/com.other.Dream",
            ),
            screensaverRestorePrefs().all,
        )
    }

    private fun mainPrefs() = context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)

    private fun screensaverRestorePrefs() = context.getSharedPreferences("${context.packageName}_screensaver_restore", Context.MODE_PRIVATE)
}
