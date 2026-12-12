package com.neilturner.aerialviews.data.screensaver.adb

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Date

/**
 * The RSA key pair and self-signed certificate that `adbd` uses to identify this app.
 *
 * `adbd` shows the system "Allow USB debugging?" prompt the first time it sees an unknown public
 * key, and trusts that key permanently once the user accepts. That makes these files a long-lived
 * shell-equivalent credential, so they are excluded from cloud backup and device transfer by the
 * manifest's backup rules.
 *
 * Kept free of Android types so the key and certificate generation — the only part of the ADB
 * layer that depends on BouncyCastle — can be exercised by a JVM unit test.
 */
internal class AdbCredentials(
    private val directory: File,
    private val deviceName: String,
) {
    /**
     * Loaded or generated on first use rather than in the constructor: generating the pair is an
     * RSA-2048 keygen, which is slow enough on a TV box to be visible if it runs on the main
     * thread. First use is always an ADB connect, which runs on an IO dispatcher.
     */
    private val material: Material by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { loadOrCreate() }

    val privateKey: PrivateKey get() = material.privateKey

    val certificate: Certificate get() = material.certificate

    private fun loadOrCreate(): Material {
        val keyPair = loadOrGenerateKeyPair()
        return Material(
            privateKey = keyPair.private,
            certificate = loadOrGenerateCertificate(keyPair.public, keyPair.private),
        )
    }

    private fun loadOrGenerateKeyPair(): KeyPair {
        val privateKeyFile = File(directory, PRIVATE_KEY_FILE)
        val publicKeyFile = File(directory, PUBLIC_KEY_FILE)

        readPrivateKey(privateKeyFile)?.let { private ->
            readPublicKey(publicKeyFile)?.let { public -> return KeyPair(public, private) }
        }

        // A half-written or corrupted pair is deleted and regenerated rather than repaired; the
        // cost is one extra approval prompt.
        privateKeyFile.delete()
        publicKeyFile.delete()

        val keyPair =
            KeyPairGenerator
                .getInstance("RSA", BouncyCastleProvider())
                .apply {
                    initialize(KEY_SIZE_BITS, SecureRandom())
                }.generateKeyPair()

        writeAtomically(privateKeyFile, keyPair.private.encoded)
        writeAtomically(publicKeyFile, keyPair.public.encoded)

        return keyPair
    }

    private fun loadOrGenerateCertificate(
        publicKey: PublicKey,
        privateKey: PrivateKey,
    ): Certificate {
        val certificateFile = File(directory, CERTIFICATE_FILE)

        readCertificate(certificateFile)?.let { return it }
        certificateFile.delete()

        val certificate = generateCertificate(publicKey, privateKey)
        writeAtomically(certificateFile, certificate.encoded)
        return certificate
    }

    private fun generateCertificate(
        publicKey: PublicKey,
        privateKey: PrivateKey,
    ): Certificate {
        val subject = X500Name("CN=$deviceName")
        val now = Date()
        val notAfter = Date(now.time + CERTIFICATE_VALIDITY_DAYS * MILLIS_PER_DAY)

        // Derived from the public key so regenerating a certificate for the same key does not
        // change the identity adbd remembers. Never zero, which X.509 parsers reject.
        val serialNumber =
            publicKey
                .hashCode()
                .toLong()
                .and(Long.MAX_VALUE)
                .takeIf { it != 0L }
                ?.let(BigInteger::valueOf)
                ?: BigInteger.ONE

        val builder =
            X509v3CertificateBuilder(
                subject,
                serialNumber,
                now,
                notAfter,
                subject,
                SubjectPublicKeyInfo.getInstance(publicKey.encoded),
            )
        val signer =
            JcaContentSignerBuilder("SHA512withRSA")
                .setProvider(BouncyCastleProvider())
                .build(privateKey)

        return JcaX509CertificateConverter()
            .setProvider(BouncyCastleProvider())
            .getCertificate(builder.build(signer))
    }

    private fun readPrivateKey(file: File): PrivateKey? =
        file.readBytesOrNull()?.let { bytes ->
            runCatching {
                KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(bytes))
            }.getOrNull()
        }

    private fun readPublicKey(file: File): PublicKey? =
        file.readBytesOrNull()?.let { bytes ->
            runCatching {
                KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(bytes))
            }.getOrNull()
        }

    private fun readCertificate(file: File): Certificate? =
        file.readBytesOrNull()?.let { bytes ->
            runCatching {
                CertificateFactory.getInstance("X.509").generateCertificate(bytes.inputStream())
            }.getOrNull()
        }

    /** Null rather than an empty read, so a truncated file is not parsed. */
    private fun File.readBytesOrNull(): ByteArray? = if (!exists() || length() == 0L) null else runCatching { readBytes() }.getOrNull()

    /** Writes via a temp file and rename, so a killed process cannot leave half a credential. */
    private fun writeAtomically(
        target: File,
        data: ByteArray,
    ) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        try {
            temp.writeBytes(data)
            if (!temp.renameTo(target)) {
                temp.delete()
                throw IllegalStateException("Could not persist ${target.name}")
            }
        } catch (error: Exception) {
            temp.delete()
            throw error
        }
    }

    private data class Material(
        val privateKey: PrivateKey,
        val certificate: Certificate,
    )

    internal companion object {
        const val PRIVATE_KEY_FILE = "aerialviews-adb.key"
        const val PUBLIC_KEY_FILE = "$PRIVATE_KEY_FILE.pub"
        const val CERTIFICATE_FILE = "aerialviews-adb.der"

        private const val KEY_SIZE_BITS = 2048
        private const val CERTIFICATE_VALIDITY_DAYS = 365L * 20L
        private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
    }
}
