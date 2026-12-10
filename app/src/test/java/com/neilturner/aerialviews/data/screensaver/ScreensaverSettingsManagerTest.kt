package com.neilturner.aerialviews.data.screensaver

import com.neilturner.aerialviews.data.screensaver.adb.AdbAccessResult
import com.neilturner.aerialviews.data.screensaver.adb.ApprovalReason
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

internal class ScreensaverSettingsManagerTest {
    private val dream = DreamComponent("com.example", "com.example.Dream")
    private val other = DreamComponent("com.other", "com.other.Dream")

    private class Fixture(
        components: String? = "com.other/com.other.Dream",
        enabled: String? = "1",
        timeout: String? = "900000",
        installed: Set<DreamComponent> =
            setOf(
                DreamComponent("com.example", "com.example.Dream"),
                DreamComponent("com.other", "com.other.Dream"),
            ),
    ) {
        val store = FakeSettingsStore()
        val device: FakeScreensaverDevice
        val transport: FakeSettingsTransport
        val capability = FakeSettingsWriteCapability(canWrite = true)
        val snapshotStore = FakeScreensaverSnapshotStore()
        val accessManager = FakeAdbAccessManager()
        val manager: ScreensaverSettingsManager

        init {
            store.putSecure(SCREENSAVER_COMPONENTS_SETTING, components)
            store.putSecure(SCREENSAVER_ENABLED_SETTING, enabled)
            store.putSystem(SCREENSAVER_TIMEOUT_SETTING, timeout)

            device = FakeScreensaverDevice(store, installed)
            transport = FakeSettingsTransport(store)
            manager =
                ScreensaverSettingsManager(
                    ownComponent = DreamComponent("com.example", "com.example.Dream"),
                    device = device,
                    writer = TransportScreensaverWriter(transport, device),
                    capability = capability,
                    snapshotStore = snapshotStore,
                    accessManager = accessManager,
                )
        }
    }

    @Nested
    @DisplayName("capturing the snapshot")
    inner class Capturing {
        @Test
        fun `captures the device state from before the first change`() =
            runTest {
                val fixture = Fixture()

                val result = fixture.manager.setAsDefault()

                assertEquals(ScreensaverUpdateResult.Applied, result)
                assertEquals(
                    ScreensaverSnapshot(other.flatten(), "1", "900000"),
                    fixture.snapshotStore.stored?.previous,
                )
            }

        @Test
        fun `records what it left the device holding`() =
            runTest {
                val fixture = Fixture()

                fixture.manager.setAsDefault()

                assertEquals(
                    ScreensaverSnapshot("${dream.flatten()},${other.flatten()}", "1", "900000"),
                    fixture.snapshotStore.stored?.lastWritten,
                )
            }

        @Test
        fun `captures nothing when the device was already in the requested state`() =
            runTest {
                val fixture = Fixture(components = dream.flatten())

                val result = fixture.manager.setAsDefault()

                assertEquals(ScreensaverUpdateResult.Unchanged, result)
                assertNull(fixture.snapshotStore.stored)
            }

        @Test
        fun `captures nothing when the write failed`() =
            runTest {
                val fixture = Fixture()
                fixture.transport.applyWrites = false

                fixture.manager.setAsDefault()

                assertNull(fixture.snapshotStore.stored)
            }

        @Test
        fun `keeps the original snapshot across later changes`() =
            runTest {
                val fixture = Fixture()

                fixture.manager.setAsDefault()
                fixture.manager.setTimeout(600_000)

                assertEquals(
                    ScreensaverSnapshot(other.flatten(), "1", "900000"),
                    fixture.snapshotStore.stored?.previous,
                )
                assertEquals(
                    ScreensaverSnapshot("${dream.flatten()},${other.flatten()}", "1", "600000"),
                    fixture.snapshotStore.stored?.lastWritten,
                )
            }

        @Test
        fun `captures a timeout-only change too`() =
            runTest {
                val fixture = Fixture()

                fixture.manager.setTimeout(600_000)

                assertEquals(
                    ScreensaverSnapshot(other.flatten(), "1", "900000"),
                    fixture.snapshotStore.stored?.previous,
                )
            }
    }

    @Nested
    @DisplayName("restoring")
    inner class Restoring {
        @Test
        fun `is refused when nothing has been captured`() =
            runTest {
                val fixture = Fixture()

                val result = fixture.manager.restore()

                assertEquals(
                    ScreensaverUpdateResult.Rejected(RejectionReason.NO_SNAPSHOT),
                    result,
                )
            }

        @Test
        fun `puts the screensaver back, leaves the idle timeout and forgets the snapshot`() =
            runTest {
                val fixture = Fixture()
                fixture.manager.setAsDefault()
                fixture.manager.setTimeout(600_000)

                val result = fixture.manager.restore()

                assertEquals(ScreensaverUpdateResult.Applied, result)
                assertEquals(other.flatten(), fixture.device.rawSettings().components)
                assertEquals("1", fixture.device.rawSettings().enabled)
                assertEquals("600000", fixture.device.rawSettings().timeout)
                assertNull(fixture.snapshotStore.stored)
                assertEquals(1, fixture.snapshotStore.clearCount)
            }

        @Test
        fun `keeps the snapshot when the restore did not take effect`() =
            runTest {
                val fixture = Fixture()
                fixture.manager.setAsDefault()
                fixture.transport.applyWrites = false

                val result = fixture.manager.restore()

                assertEquals(
                    ScreensaverUpdateResult.Failed(FailureReason.WRITE_REJECTED),
                    result,
                )
                assertEquals(0, fixture.snapshotStore.clearCount)
            }

        @Test
        fun `is refused when a component in the snapshot is no longer installed`() =
            runTest {
                val fixture = Fixture()
                fixture.manager.setAsDefault()
                fixture.device.installed = setOf(dream)

                val result = fixture.manager.restore()

                assertEquals(
                    ScreensaverUpdateResult.Rejected(RejectionReason.SNAPSHOT_UNINSTALLED),
                    result,
                )
                assertEquals(0, fixture.snapshotStore.clearCount)
            }
    }

    @Nested
    @DisplayName("authorising")
    inner class Authorising {
        @Test
        fun `grants the permissions once access is granted`() =
            runTest {
                val fixture = Fixture()

                val result = fixture.manager.authorise()

                assertEquals(AdbAccessResult.Granted, result)
                assertEquals(1, fixture.accessManager.requestCount)
                assertEquals(1, fixture.accessManager.grantCount)
            }

        @Test
        fun `does not try to grant anything when access was refused`() =
            runTest {
                val fixture = Fixture()
                val access = AdbAccessResult.NeedsApproval(ApprovalReason.PROMPT_PENDING)
                fixture.accessManager.result = access

                val result = fixture.manager.authorise()

                assertEquals(access, result)
                assertEquals(0, fixture.accessManager.grantCount)
            }

        @Test
        fun `stays usable when the device refuses the grant, by writing over ADB instead`() =
            runTest {
                val fixture = Fixture()
                fixture.capability.canWrite = false
                fixture.accessManager.grantResult = false

                fixture.manager.authorise()
                val result = fixture.manager.setAsDefault()

                assertEquals(ScreensaverUpdateResult.Applied, result)
                assertTrue(fixture.manager.status().showAuthorise)
            }
    }

    @Nested
    @DisplayName("status")
    inner class Status {
        @Test
        fun `reports the app as the default once it has been set`() =
            runTest {
                val fixture = Fixture()
                assertFalse(fixture.manager.status().isDefault)

                fixture.manager.setAsDefault()

                assertTrue(fixture.manager.status().isDefault)
            }
    }
}
