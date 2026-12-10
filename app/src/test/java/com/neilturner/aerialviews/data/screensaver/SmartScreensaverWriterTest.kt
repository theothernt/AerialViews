package com.neilturner.aerialviews.data.screensaver

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

internal class SmartScreensaverWriterTest {
    private class Fixture {
        val store = FakeSettingsStore()
        val device = FakeScreensaverDevice(store, setOf(DREAM))
        val direct = FakeSettingsTransport(store)
        val adb = FakeSettingsTransport(store)
        val capability = FakeSettingsWriteCapability(canWrite = false)
        val writer = SmartScreensaverWriter(direct, adb, capability, device)

        private companion object {
            val DREAM = DreamComponent("com.example", "com.example.Dream")
        }
    }

    @Nested
    @DisplayName("choosing a transport")
    inner class Choosing {
        @Test
        fun `writes directly when the permissions are held`() =
            runTest {
                val fixture = Fixture()
                fixture.capability.canWrite = true

                val result = fixture.writer.setTimeoutMillis(600_000)

                assertEquals(ScreensaverUpdateResult.Applied, result)
                assertEquals(1, fixture.direct.writes.size)
                assertTrue(fixture.adb.writes.isEmpty())
            }

        @Test
        fun `falls back to ADB when they are not`() =
            runTest {
                val fixture = Fixture()

                val result = fixture.writer.setTimeoutMillis(600_000)

                assertEquals(ScreensaverUpdateResult.Applied, result)
                assertEquals(1, fixture.adb.writes.size)
                assertTrue(fixture.direct.writes.isEmpty())
            }

        @Test
        fun `re-reads the capability on every write, so a grant takes effect immediately`() =
            runTest {
                val fixture = Fixture()

                fixture.writer.setTimeoutMillis(600_000)
                fixture.capability.canWrite = true
                fixture.writer.setTimeoutMillis(900_000)

                assertEquals(1, fixture.adb.writes.size)
                assertEquals(1, fixture.direct.writes.size)
                assertEquals("900000", fixture.store.system(SCREENSAVER_TIMEOUT_SETTING))
            }
    }
}
