package com.neilturner.aerialviews.data.screensaver

import com.neilturner.aerialviews.data.screensaver.adb.AdbAccessResult
import com.neilturner.aerialviews.data.screensaver.adb.AdbShellException
import com.neilturner.aerialviews.data.screensaver.adb.ApprovalReason
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.io.IOException

internal class TransportScreensaverWriterTest {
    private val dream = DreamComponent("com.example", "com.example.Dream")
    private val other = DreamComponent("com.other", "com.other.Dream")

    private fun fixture(
        components: String? = null,
        enabled: String? = null,
        timeout: String? = null,
        installed: Set<DreamComponent> = setOf(dream, other),
    ): Triple<TransportScreensaverWriter, FakeSettingsTransport, FakeScreensaverDevice> {
        val store = FakeSettingsStore()
        store.putSecure(SCREENSAVER_COMPONENTS_SETTING, components)
        store.putSecure(SCREENSAVER_ENABLED_SETTING, enabled)
        store.putSystem(SCREENSAVER_TIMEOUT_SETTING, timeout)

        val device = FakeScreensaverDevice(store, installed)
        val transport = FakeSettingsTransport(store)
        return Triple(TransportScreensaverWriter(transport, device), transport, device)
    }

    @Nested
    @DisplayName("setActive")
    inner class SetActive {
        @Test
        fun `rejects a malformed component without writing`() =
            runTest {
                val (writer, transport, _) = fixture()

                val result = writer.setActive("nonsense")

                assertEquals(
                    ScreensaverUpdateResult.Rejected(RejectionReason.INVALID_COMPONENT),
                    result,
                )
                assertTrue(transport.writes.isEmpty())
            }

        @Test
        fun `rejects a component that is not installed`() =
            runTest {
                val (writer, transport, _) = fixture(installed = setOf(other))

                val result = writer.setActive(dream.flatten())

                assertEquals(
                    ScreensaverUpdateResult.Rejected(RejectionReason.NOT_INSTALLED),
                    result,
                )
                assertTrue(transport.writes.isEmpty())
            }

        @Test
        fun `reports unchanged when the dream is already first and switched on`() =
            runTest {
                val (writer, transport, _) =
                    fixture(components = dream.flatten(), enabled = "1")

                val result = writer.setActive(dream.flatten())

                assertEquals(ScreensaverUpdateResult.Unchanged, result)
                assertTrue(transport.writes.isEmpty())
            }

        @Test
        fun `moves a dream further down the list to the front`() =
            runTest {
                val (writer, _, device) =
                    fixture(components = "${other.flatten()},${dream.flatten()}", enabled = "1")

                val result = writer.setActive(dream.flatten())

                assertEquals(ScreensaverUpdateResult.Applied, result)
                assertEquals(listOf(dream, other), device.activeDreamComponents())
            }

        @Test
        fun `keeps the other dreams the user selected`() =
            runTest {
                val (writer, _, device) =
                    fixture(components = other.flatten(), enabled = "1")

                writer.setActive(dream.flatten())

                assertEquals(listOf(dream, other), device.activeDreamComponents())
            }

        @Test
        fun `switches the screensaver on when it was off`() =
            runTest {
                val (writer, _, device) = fixture(components = dream.flatten(), enabled = "0")

                val result = writer.setActive(dream.flatten())

                assertEquals(ScreensaverUpdateResult.Applied, result)
                assertTrue(device.isScreensaverEnabled())
            }

        @Test
        fun `reports a failure when the write silently does nothing`() =
            runTest {
                val (writer, transport, _) = fixture()
                transport.applyWrites = false

                val result = writer.setActive(dream.flatten())

                assertEquals(
                    ScreensaverUpdateResult.Failed(FailureReason.WRITE_REJECTED),
                    result,
                )
            }

        @Test
        fun `reports ADB as unavailable when there is no connection`() =
            runTest {
                val (writer, transport, _) = fixture()
                val access = AdbAccessResult.NeedsApproval(ApprovalReason.PROMPT_PENDING)
                transport.failure = AdbShellException.NotConnected("settings", access)

                val result = writer.setActive(dream.flatten())

                assertEquals(ScreensaverUpdateResult.AdbUnavailable(access), result)
            }

        @Test
        fun `reports a revoked permission rather than a transport error`() =
            runTest {
                val (writer, transport, _) = fixture()
                transport.failure = SecurityException("not allowed")

                val result = writer.setActive(dream.flatten())

                assertEquals(
                    ScreensaverUpdateResult.Failed(FailureReason.PERMISSION_DENIED, "not allowed"),
                    result,
                )
            }

        @Test
        fun `reports a transport error for any other failure`() =
            runTest {
                val (writer, transport, _) = fixture()
                transport.failure = AdbShellException.Failed("settings", IOException("boom"))

                val result = writer.setActive(dream.flatten())

                assertEquals(
                    ScreensaverUpdateResult.Failed(FailureReason.TRANSPORT_ERROR, "boom"),
                    result,
                )
            }
    }

    @Nested
    @DisplayName("setTimeoutMillis")
    inner class SetTimeout {
        @Test
        fun `rejects a zero delay, which would mean the screen turns off immediately`() =
            runTest {
                val (writer, transport, _) = fixture()

                val result = writer.setTimeoutMillis(0)

                assertEquals(
                    ScreensaverUpdateResult.Rejected(RejectionReason.INVALID_TIMEOUT),
                    result,
                )
                assertTrue(transport.writes.isEmpty())
            }

        @Test
        fun `reports unchanged when the device already has that delay`() =
            runTest {
                val (writer, transport, _) = fixture(timeout = "600000")

                val result = writer.setTimeoutMillis(600_000)

                assertEquals(ScreensaverUpdateResult.Unchanged, result)
                assertTrue(transport.writes.isEmpty())
            }

        @Test
        fun `writes the delay and verifies it`() =
            runTest {
                val (writer, _, device) = fixture(timeout = "300000")

                val result = writer.setTimeoutMillis(600_000)

                assertEquals(ScreensaverUpdateResult.Applied, result)
                assertEquals(600_000, device.screensaverTimeoutMillis())
            }

        @Test
        fun `reports a failure when the write silently does nothing`() =
            runTest {
                val (writer, transport, _) = fixture()
                transport.applyWrites = false

                val result = writer.setTimeoutMillis(600_000)

                assertEquals(
                    ScreensaverUpdateResult.Failed(FailureReason.WRITE_REJECTED),
                    result,
                )
            }
    }

    @Nested
    @DisplayName("restore")
    inner class Restore {
        @Test
        fun `refuses a snapshot whose component is no longer installed`() =
            runTest {
                val (writer, transport, _) = fixture(installed = setOf(dream))
                val snapshot = ScreensaverSnapshot(other.flatten(), "1", "600000")

                val result = writer.restore(snapshot)

                assertEquals(
                    ScreensaverUpdateResult.Rejected(RejectionReason.SNAPSHOT_UNINSTALLED),
                    result,
                )
                assertTrue(transport.writes.isEmpty())
            }

        @Test
        fun `puts the screensaver back and leaves the idle timeout alone`() =
            runTest {
                val (writer, transport, device) =
                    fixture(components = dream.flatten(), enabled = "1", timeout = "600000")
                val snapshot = ScreensaverSnapshot(other.flatten(), "0", "900000")

                val result = writer.restore(snapshot)

                assertEquals(ScreensaverUpdateResult.Applied, result)
                assertEquals(other.flatten(), device.rawSettings().components)
                assertEquals("0", device.rawSettings().enabled)
                assertEquals("600000", device.rawSettings().timeout)
                assertTrue(transport.writes.none { it.second == SCREENSAVER_TIMEOUT_SETTING })
            }

        @Test
        fun `deletes a setting that was unset rather than writing an empty value`() =
            runTest {
                val (writer, _, device) =
                    fixture(components = dream.flatten(), enabled = "1", timeout = "600000")
                val snapshot = ScreensaverSnapshot(null, null, null)

                val result = writer.restore(snapshot)

                assertEquals(ScreensaverUpdateResult.Applied, result)
                assertNull(device.rawSettings().components)
                assertNull(device.rawSettings().enabled)
                assertEquals("600000", device.rawSettings().timeout)
            }

        @Test
        fun `accepts a snapshot that selects nothing`() =
            runTest {
                val (writer, _, _) = fixture(components = dream.flatten(), enabled = "1")
                val snapshot = ScreensaverSnapshot("", "1", "600000")

                val result = writer.restore(snapshot)

                assertEquals(ScreensaverUpdateResult.Applied, result)
            }

        @Test
        fun `reports a failure when the write silently does nothing`() =
            runTest {
                val (writer, transport, _) = fixture(components = dream.flatten(), enabled = "1")
                transport.applyWrites = false
                val snapshot = ScreensaverSnapshot(other.flatten(), "1", "600000")

                val result = writer.restore(snapshot)

                assertEquals(
                    ScreensaverUpdateResult.Failed(FailureReason.WRITE_REJECTED),
                    result,
                )
            }
    }
}
