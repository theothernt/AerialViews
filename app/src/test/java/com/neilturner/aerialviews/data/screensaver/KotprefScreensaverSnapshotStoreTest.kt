package com.neilturner.aerialviews.data.screensaver

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chibatching.kotpref.Kotpref
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The snapshot has to survive a round trip through string preferences, where null cannot be stored.
 * An empty value is a real setting state for `screensaver_components`, so it must not collapse into
 * "unset" and make a restore fail its own read-back check.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KotprefScreensaverSnapshotStoreTest {
    private lateinit var store: KotprefScreensaverSnapshotStore

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        Kotpref.init(context)
        store = KotprefScreensaverSnapshotStore()
        store.clear()
    }

    @Test
    fun `reads nothing before anything has been written`() {
        assertNull(store.read())
    }

    @Test
    fun `round trips a snapshot`() {
        val entry =
            StoredScreensaverSnapshot(
                previous = ScreensaverSnapshot("com.other/com.other.Dream", "1", "900000"),
                lastWritten = ScreensaverSnapshot("com.example/com.example.Dream", "1", "600000"),
            )

        store.write(entry)

        assertEquals(entry, store.read())
    }

    @Test
    fun `keeps an unset setting distinct from an empty one`() {
        val entry =
            StoredScreensaverSnapshot(
                previous = ScreensaverSnapshot(null, "", null),
                lastWritten = ScreensaverSnapshot("", null, "600000"),
            )

        store.write(entry)

        assertEquals(entry, store.read())
    }

    @Test
    fun `clearing removes the snapshot`() {
        store.write(
            StoredScreensaverSnapshot(
                previous = ScreensaverSnapshot("com.other/com.other.Dream", "1", "900000"),
                lastWritten = ScreensaverSnapshot("com.example/com.example.Dream", "1", "600000"),
            ),
        )

        store.clear()

        assertNull(store.read())
    }
}
