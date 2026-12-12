package com.neilturner.aerialviews.data.screensaver.adb

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.cert.X509Certificate

/**
 * The only part of the ADB layer that depends on BouncyCastle, which is pinned to the version smbj
 * already resolves. A provider that cannot generate an RSA key or sign a certificate would fail
 * only on a device, so it is proven here instead.
 */
internal class AdbCredentialsTest {
    @Nested
    @DisplayName("first use")
    inner class FirstUse {
        @Test
        fun `generates an RSA key pair and a self-signed certificate`(
            @TempDir directory: File,
        ) {
            val credentials = AdbCredentials(directory, "Aerial Views")

            assertEquals("RSA", credentials.privateKey.algorithm)
            assertNotNull(credentials.certificate)

            val certificate = credentials.certificate as X509Certificate
            assertEquals("CN=Aerial Views", certificate.subjectX500Principal.name)
            assertTrue(certificate.serialNumber.signum() > 0)
        }

        @Test
        fun `writes the key pair and certificate to disk`(
            @TempDir directory: File,
        ) {
            AdbCredentials(directory, "Aerial Views").privateKey

            assertTrue(File(directory, AdbCredentials.PRIVATE_KEY_FILE).exists())
            assertTrue(File(directory, AdbCredentials.PUBLIC_KEY_FILE).exists())
            assertTrue(File(directory, AdbCredentials.CERTIFICATE_FILE).exists())
        }

        @Test
        fun `leaves no temp file behind`(
            @TempDir directory: File,
        ) {
            AdbCredentials(directory, "Aerial Views").certificate

            val leftovers = directory.listFiles()?.filter { it.name.endsWith(".tmp") }
            assertEquals(emptyList<File>(), leftovers)
        }
    }

    @Nested
    @DisplayName("later use")
    inner class LaterUse {
        @Test
        fun `reuses the key pair it already wrote, so adbd keeps trusting it`(
            @TempDir directory: File,
        ) {
            val first = AdbCredentials(directory, "Aerial Views")
            val encoded = first.privateKey.encoded

            val second = AdbCredentials(directory, "Aerial Views")

            assertEquals(encoded.toList(), second.privateKey.encoded.toList())
        }

        @Test
        fun `regenerates a corrupted key pair rather than failing`(
            @TempDir directory: File,
        ) {
            File(directory, AdbCredentials.PRIVATE_KEY_FILE).writeText("not a key")
            File(directory, AdbCredentials.PUBLIC_KEY_FILE).writeText("not a key")

            val credentials = AdbCredentials(directory, "Aerial Views")

            assertEquals("RSA", credentials.privateKey.algorithm)
        }

        @Test
        fun `regenerates a corrupted certificate rather than failing`(
            @TempDir directory: File,
        ) {
            File(directory, AdbCredentials.CERTIFICATE_FILE).writeText("not a certificate")

            val credentials = AdbCredentials(directory, "Aerial Views")

            assertNotNull(credentials.certificate)
        }

        @Test
        fun `treats a truncated file as missing`(
            @TempDir directory: File,
        ) {
            File(directory, AdbCredentials.PRIVATE_KEY_FILE).writeBytes(ByteArray(0))

            val credentials = AdbCredentials(directory, "Aerial Views")

            assertEquals("RSA", credentials.privateKey.algorithm)
        }
    }
}
