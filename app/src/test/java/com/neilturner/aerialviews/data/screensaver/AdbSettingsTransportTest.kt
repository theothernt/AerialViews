package com.neilturner.aerialviews.data.screensaver

import com.neilturner.aerialviews.data.screensaver.adb.RecordingShellClient
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

internal class AdbSettingsTransportTest {
    private fun transport(client: RecordingShellClient) = AdbSettingsTransport(client)

    @Nested
    @DisplayName("secure")
    inner class Secure {
        @Test
        fun `puts a value with every argument quoted`() =
            runTest {
                val client = RecordingShellClient()

                transport(client).writeSecure("screensaver_components", "com.example/.Dream")

                assertEquals(
                    listOf("settings put secure 'screensaver_components' 'com.example/.Dream'"),
                    client.commands,
                )
            }

        @Test
        fun `deletes the key when the value is null`() =
            runTest {
                val client = RecordingShellClient()

                transport(client).writeSecure("screensaver_components", null)

                assertEquals(
                    listOf("settings delete secure 'screensaver_components'"),
                    client.commands,
                )
            }
    }

    @Nested
    @DisplayName("system")
    inner class System {
        @Test
        fun `puts a value in the system namespace`() =
            runTest {
                val client = RecordingShellClient()

                transport(client).writeSystem("screen_off_timeout", "600000")

                assertEquals(
                    listOf("settings put system 'screen_off_timeout' '600000'"),
                    client.commands,
                )
            }

        @Test
        fun `deletes the key when the value is null`() =
            runTest {
                val client = RecordingShellClient()

                transport(client).writeSystem("screen_off_timeout", null)

                assertEquals(
                    listOf("settings delete system 'screen_off_timeout'"),
                    client.commands,
                )
            }
    }
}
