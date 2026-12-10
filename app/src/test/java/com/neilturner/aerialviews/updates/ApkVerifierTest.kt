package com.neilturner.aerialviews.updates

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

internal class ApkVerifierTest {
    private val packageName = "com.neilturner.aerialviews"
    private val installedDigests = setOf("aa", "bb")

    private lateinit var directory: File

    @BeforeEach
    fun setUp() {
        directory = Files.createTempDirectory("apk-verifier").toFile()
    }

    @AfterEach
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun `an apk signed by a trusted certificate passes`() {
        val archive = ApkIdentity(packageName, 158, setOf("aa"))

        assertTrue(check(archive).isSuccess)
    }

    @Test
    fun `an apk signed with a rotated certificate passes`() {
        val archive = ApkIdentity(packageName, 158, setOf("bb"))

        assertTrue(check(archive).isSuccess)
    }

    @Test
    fun `an unreadable apk fails`() {
        assertTrue(check(null).isFailure)
    }

    @Test
    fun `an apk for another package fails`() {
        val archive = ApkIdentity("com.example.other", 158, setOf("aa"))

        assertTrue(check(archive).isFailure)
    }

    @Test
    fun `a downgrade fails`() {
        val archive = ApkIdentity(packageName, 156, setOf("aa"))

        assertTrue(check(archive).isFailure)
    }

    @Test
    fun `the same version code is allowed`() {
        val archive = ApkIdentity(packageName, 157, setOf("aa"))

        assertTrue(check(archive).isSuccess)
    }

    @Test
    fun `an unsigned apk fails`() {
        val archive = ApkIdentity(packageName, 158, emptySet())

        assertTrue(check(archive).isFailure)
    }

    @Test
    fun `an apk signed by a different certificate fails`() {
        val archive = ApkIdentity(packageName, 158, setOf("cc"))

        assertTrue(check(archive).isFailure)
    }

    @Test
    fun `a file hashes to its known sha256`() {
        val file = File(directory, "payload.bin")
        file.writeBytes("abc".toByteArray())

        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", ApkVerifier.sha256(file))
    }

    @Test
    fun `an unreadable file has no hash`() {
        assertNull(ApkVerifier.sha256(File(directory, "missing.bin")))
    }

    @Test
    fun `a checksum mismatch is reported`() {
        val file = File(directory, "payload.bin")
        file.writeBytes("abc".toByteArray())
        val expected = "0".repeat(64)

        assertFalse(ApkVerifier.sha256(file).equals(expected, ignoreCase = true))
    }

    private fun check(archive: ApkIdentity?) =
        ApkVerifier.checkIdentity(
            archive = archive,
            expectedPackageName = packageName,
            installedVersionCode = 157,
            installedSignatureDigests = installedDigests,
        )
}
