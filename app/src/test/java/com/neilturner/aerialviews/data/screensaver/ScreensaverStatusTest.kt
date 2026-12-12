package com.neilturner.aerialviews.data.screensaver

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

internal class ScreensaverStatusTest {
    private val dream = DreamComponent("com.example", "com.example.Dream")
    private val other = DreamComponent("com.other", "com.other.Dream")

    private fun status(
        components: String? = null,
        enabled: String? = null,
        timeout: String? = null,
        installed: Set<DreamComponent> = setOf(dream, other),
        canWrite: Boolean = false,
        stored: StoredScreensaverSnapshot? = null,
    ): ScreensaverStatus {
        val store = FakeSettingsStore()
        store.putSecure(SCREENSAVER_COMPONENTS_SETTING, components)
        store.putSecure(SCREENSAVER_ENABLED_SETTING, enabled)
        store.putSystem(SCREENSAVER_TIMEOUT_SETTING, timeout)

        return deriveStatus(
            ownComponent = dream,
            device = FakeScreensaverDevice(store, installed),
            capability = FakeSettingsWriteCapability(canWrite),
            stored = stored,
        )
    }

    @Nested
    @DisplayName("default screensaver")
    inner class Default {
        @Test
        fun `is the default only when it is the first entry`() {
            assertTrue(status(components = "${dream.flatten()},${other.flatten()}").isDefault)
            assertFalse(status(components = "${other.flatten()},${dream.flatten()}").isDefault)
        }

        @Test
        fun `is not the default when nothing is selected`() {
            assertFalse(status().isDefault)
        }

        @Test
        fun `reports the service as unavailable when it is not installed`() {
            assertFalse(status(installed = setOf(other)).isServiceAvailable)
        }

        @Test
        fun `offers to set itself as default until it is default and switched on`() {
            assertTrue(status().showSetAsDefault)
            assertTrue(status(components = dream.flatten(), enabled = "0").showSetAsDefault)
            assertFalse(status(components = dream.flatten(), enabled = "1").showSetAsDefault)
        }
    }

    @Nested
    @DisplayName("authorise")
    inner class Authorise {
        @Test
        fun `is offered only while the app cannot write directly`() {
            assertTrue(status(canWrite = false).showAuthorise)
            assertFalse(status(canWrite = true).showAuthorise)
        }
    }

    @Nested
    @DisplayName("timeout")
    inner class Timeout {
        @Test
        fun `reads a positive delay`() {
            assertEquals(600_000, status(timeout = "600000").timeoutMillis)
        }

        @Test
        fun `treats an unset delay as no value`() {
            assertEquals(null, status().timeoutMillis)
        }

        @Test
        fun `treats a zero delay as no value, since it is not a usable idle time`() {
            assertEquals(null, status(timeout = "0").timeoutMillis)
        }

        @Test
        fun `treats an unreadable delay as no value`() {
            assertEquals(null, status(timeout = "not a number").timeoutMillis)
        }

        @Test
        fun `can only be changed while the app can write directly`() {
            assertFalse(status(canWrite = false).canChangeTimeout)
            assertTrue(status(canWrite = true).canChangeTimeout)
        }
    }

    @Nested
    @DisplayName("restore")
    inner class Restore {
        private val previous = ScreensaverSnapshot(other.flatten(), "1", "900000")

        @Test
        fun `is hidden when there is no snapshot`() {
            assertEquals(RestoreAvailability.NO_SNAPSHOT, status().restore)
            assertFalse(status().showRestore)
        }

        @Test
        fun `is offered when the device no longer matches the snapshot`() {
            val result =
                status(
                    components = dream.flatten(),
                    enabled = "1",
                    stored = StoredScreensaverSnapshot(previous, previous),
                )

            assertEquals(RestoreAvailability.AVAILABLE, result.restore)
            assertTrue(result.showRestore)
        }

        @Test
        fun `is hidden when the device already matches the snapshot`() {
            val result =
                status(
                    components = other.flatten(),
                    enabled = "1",
                    timeout = "600000",
                    stored = StoredScreensaverSnapshot(previous, previous),
                )

            assertEquals(RestoreAvailability.ALREADY_RESTORED, result.restore)
            assertFalse(result.showRestore)
        }

        @Test
        fun `is hidden when a component in the snapshot is no longer installed`() {
            val result =
                status(
                    components = dream.flatten(),
                    enabled = "1",
                    installed = setOf(dream),
                    stored = StoredScreensaverSnapshot(previous, previous),
                )

            assertEquals(RestoreAvailability.SNAPSHOT_UNINSTALLED, result.restore)
            assertFalse(result.showRestore)
        }

        @Test
        fun `accepts a snapshot that selects nothing`() {
            val empty = ScreensaverSnapshot(null, "1", "900000")
            val result =
                status(
                    components = dream.flatten(),
                    enabled = "1",
                    stored = StoredScreensaverSnapshot(empty, empty),
                )

            assertEquals(RestoreAvailability.AVAILABLE, result.restore)
        }
    }

    @Nested
    @DisplayName("staleness")
    inner class Staleness {
        private val previous = ScreensaverSnapshot(other.flatten(), "1", "900000")

        @Test
        fun `is not stale when the device still holds what was last written`() {
            val lastWritten = ScreensaverSnapshot(dream.flatten(), "1", "600000")
            val result =
                status(
                    components = dream.flatten(),
                    enabled = "1",
                    timeout = "600000",
                    stored = StoredScreensaverSnapshot(previous, lastWritten),
                )

            assertFalse(result.isSnapshotStale)
        }

        @Test
        fun `is stale when the screensaver has been changed by something else`() {
            val lastWritten = ScreensaverSnapshot(dream.flatten(), "1", "600000")
            val result =
                status(
                    components = other.flatten(),
                    enabled = "1",
                    timeout = "600000",
                    stored = StoredScreensaverSnapshot(previous, lastWritten),
                )

            assertTrue(result.isSnapshotStale)
        }

        @Test
        fun `is not stale when only the idle timeout has drifted`() {
            val lastWritten = ScreensaverSnapshot(dream.flatten(), "1", "600000")
            val result =
                status(
                    components = dream.flatten(),
                    enabled = "1",
                    timeout = "1200000",
                    stored = StoredScreensaverSnapshot(previous, lastWritten),
                )

            assertFalse(result.isSnapshotStale)
        }

        @Test
        fun `is not stale when there is no snapshot`() {
            assertFalse(status().isSnapshotStale)
        }
    }
}
