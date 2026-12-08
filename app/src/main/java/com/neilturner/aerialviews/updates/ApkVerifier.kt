package com.neilturner.aerialviews.updates

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal data class ApkIdentity(
    val packageName: String,
    val versionCode: Long,
    val signatureDigests: Set<String>,
)

object ApkVerifier {
    fun verify(
        context: Context,
        apk: File,
        expectedSha256: String?,
    ): Result<Unit> {
        if (expectedSha256 != null) {
            val actual =
                sha256(apk)
                    ?: return Result.failure(IOException("Unable to read ${apk.name}"))
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                return Result.failure(IOException("Downloaded file does not match the published checksum"))
            }
        }

        val packageManager = context.packageManager
        val installed =
            readInstalledIdentity(packageManager, context.packageName)
                ?: return Result.failure(IOException("Installed package could not be read"))
        val archive = readArchiveIdentity(packageManager, apk)

        return checkIdentity(
            archive = archive,
            expectedPackageName = installed.packageName,
            installedVersionCode = installed.versionCode,
            installedSignatureDigests = installed.signatureDigests,
        )
    }

    internal fun checkIdentity(
        archive: ApkIdentity?,
        expectedPackageName: String,
        installedVersionCode: Long,
        installedSignatureDigests: Set<String>,
    ): Result<Unit> {
        if (archive == null) {
            return Result.failure(IOException("Downloaded APK could not be read"))
        }
        if (archive.packageName != expectedPackageName) {
            return Result.failure(IOException("Downloaded APK is for ${archive.packageName}"))
        }
        if (archive.versionCode < installedVersionCode) {
            return Result.failure(IOException("Downloaded APK is older than the installed version"))
        }
        if (archive.signatureDigests.isEmpty()) {
            return Result.failure(IOException("Downloaded APK is not signed"))
        }
        // The certificate already trusted on the device is what the download is bound to
        if (!installedSignatureDigests.containsAll(archive.signatureDigests)) {
            return Result.failure(IOException("Downloaded APK is signed by a different certificate"))
        }
        return Result.success(Unit)
    }

    internal fun sha256(file: File): String? =
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    digest.update(buffer, 0, count)
                }
            }
            digest.digest().toHex()
        } catch (ex: Exception) {
            Timber.w(ex, "Unable to hash ${file.name}")
            null
        }

    private fun readInstalledIdentity(
        packageManager: PackageManager,
        packageName: String,
    ): ApkIdentity? =
        try {
            packageManager.getPackageInfo(packageName, signingFlags())?.let { toIdentity(it) }
        } catch (ex: Exception) {
            Timber.w(ex, "Unable to read the installed package")
            null
        }

    private fun readArchiveIdentity(
        packageManager: PackageManager,
        apk: File,
    ): ApkIdentity? =
        try {
            packageManager.getPackageArchiveInfo(apk.absolutePath, signingFlags())?.let { toIdentity(it) }
        } catch (ex: Exception) {
            Timber.w(ex, "Unable to read ${apk.name}")
            null
        }

    private fun toIdentity(info: PackageInfo): ApkIdentity =
        ApkIdentity(
            packageName = info.packageName,
            versionCode = versionCodeOf(info),
            signatureDigests = signatureDigests(info),
        )

    @Suppress("DEPRECATION")
    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signingFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

    private fun signatureDigests(info: PackageInfo): Set<String> {
        val signatures = mutableListOf<Signature>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let { signingInfo ->
                signatures += signingInfo.apkContentsSigners.orEmpty()
                if (!signingInfo.hasMultipleSigners()) {
                    signatures += signingInfo.signingCertificateHistory.orEmpty()
                }
            }
        } else {
            @Suppress("DEPRECATION")
            signatures += info.signatures.orEmpty()
        }

        return signatures
            .map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHex() }
            .toSet()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
