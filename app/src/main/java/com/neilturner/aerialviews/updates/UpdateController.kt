package com.neilturner.aerialviews.updates

import android.content.Context
import com.neilturner.aerialviews.BuildConfig
import com.neilturner.aerialviews.data.network.NetworkHelper
import com.neilturner.aerialviews.models.prefs.UpdatePrefs
import com.neilturner.aerialviews.utils.SemanticVersion
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

sealed interface UpdateCheckOutcome {
    data class Available(
        val candidate: UpdateCandidate,
    ) : UpdateCheckOutcome

    data object UpToDate : UpdateCheckOutcome

    data object Snoozed : UpdateCheckOutcome

    data object Skipped : UpdateCheckOutcome

    data object Offline : UpdateCheckOutcome

    data object Unavailable : UpdateCheckOutcome
}

object UpdateController {
    private const val AUTO_CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L
    private const val SNOOZE_INTERVAL_MS = 24 * 60 * 60 * 1000L
    private const val RATE_LIMIT_FALLBACK_MS = 15 * 60 * 1000L
    private const val UPDATES_DIRECTORY = "updates"

    private val checking = AtomicBoolean(false)

    /** An update found by an earlier check, or null when there is nothing worth offering. */
    fun pendingCandidate(): UpdateCandidate? {
        if (!UpdateFeature.ENABLED || !UpdatePrefs.updateAvailable) return null

        val versionName = UpdatePrefs.pendingVersion
        if (versionName.isBlank() || isSnoozed(versionName)) return null
        if (UpdatePrefs.pendingAssetUrl.isBlank()) return null

        val installed = SemanticVersion.parse(BuildConfig.VERSION_NAME) ?: return null
        val pending = SemanticVersion.parse(versionName) ?: return null
        if (pending <= installed) return null

        return UpdateCandidate(
            versionName = versionName,
            assetUrl = UpdatePrefs.pendingAssetUrl,
            assetSha256 = UpdatePrefs.pendingAssetSha256.takeIf { it.isNotBlank() },
            assetSize = UpdatePrefs.pendingAssetSize,
        )
    }

    suspend fun checkIfDue(context: Context): UpdateCheckOutcome {
        if (!UpdateFeature.ENABLED || !UpdatePrefs.autoCheckEnabled) return UpdateCheckOutcome.Skipped

        pendingCandidate()?.let { return UpdateCheckOutcome.Available(it) }
        if (!isDue(AUTO_CHECK_INTERVAL_MS)) return UpdateCheckOutcome.Skipped

        return check(context)
    }

    suspend fun checkNow(context: Context): UpdateCheckOutcome {
        if (!UpdateFeature.ENABLED) return UpdateCheckOutcome.Skipped

        clearSnooze()
        pendingCandidate()?.let { return UpdateCheckOutcome.Available(it) }
        if (System.currentTimeMillis() < UpdatePrefs.rateLimitedUntil) return UpdateCheckOutcome.Skipped

        return check(context)
    }

    suspend fun download(
        context: Context,
        candidate: UpdateCandidate,
        onProgress: suspend (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<File> {
        val directory = updatesDirectory(context)
        if (!directory.exists() && !directory.mkdirs()) {
            return Result.failure(IOException("Unable to create ${directory.absolutePath}"))
        }

        val target = File(directory, "aerial-views-${candidate.versionName}.apk")
        val downloader = UpdateDownloader()

        if (!downloader.hasEnoughSpace(directory, candidate.assetSize)) {
            return Result.failure(IOException("Not enough free space to download the update"))
        }

        directory.listFiles()?.forEach { if (it != target) it.delete() }

        val apk = downloader.download(candidate.assetUrl, target, onProgress).getOrElse { return Result.failure(it) }

        val verified = ApkVerifier.verify(context, apk, candidate.assetSha256)
        if (verified.isFailure) {
            apk.delete()
            return Result.failure(verified.exceptionOrNull() ?: IOException("Update verification failed"))
        }

        return Result.success(apk)
    }

    fun install(
        context: Context,
        apk: File,
    ): Boolean =
        try {
            context.startActivity(ApkInstaller.installIntent(context, apk))
            true
        } catch (ex: Exception) {
            Timber.e(ex, "Unable to start the package installer")
            false
        }

    /** Asks again after [SNOOZE_INTERVAL_MS]; a newer release is offered straight away. */
    fun snooze(versionName: String) {
        UpdatePrefs.snoozedVersion = versionName
        UpdatePrefs.snoozedUntil = System.currentTimeMillis() + SNOOZE_INTERVAL_MS
    }

    fun clearPending() {
        if (!UpdateFeature.ENABLED) return
        UpdatePrefs.updateAvailable = false
        UpdatePrefs.pendingVersion = ""
        UpdatePrefs.pendingAssetUrl = ""
        UpdatePrefs.pendingAssetSha256 = ""
        UpdatePrefs.pendingAssetSize = 0L
    }

    fun clearDownloadedApks(context: Context) {
        updatesDirectory(context).listFiles()?.forEach { it.delete() }
    }

    private suspend fun check(context: Context): UpdateCheckOutcome {
        if (!NetworkHelper.isInternetAvailable(context)) return UpdateCheckOutcome.Offline
        if (!checking.compareAndSet(false, true)) return UpdateCheckOutcome.Skipped

        try {
            val repository =
                UpdateRepository(
                    etag = UpdatePrefs.lastETag.takeIf { it.isNotBlank() },
                    onEtagChanged = { UpdatePrefs.lastETag = it },
                )
            UpdatePrefs.lastCheckedAt = System.currentTimeMillis()

            return when (val result = repository.fetchReleases()) {
                is ReleasesResult.NotModified -> {
                    outcomeFromPrefs()
                }

                is ReleasesResult.RateLimited -> {
                    val now = System.currentTimeMillis()
                    UpdatePrefs.rateLimitedUntil = maxOf(result.resetAt, now + RATE_LIMIT_FALLBACK_MS)
                    Timber.i("Update check rate limited until ${UpdatePrefs.rateLimitedUntil}")
                    UpdateCheckOutcome.Skipped
                }

                is ReleasesResult.Error -> {
                    Timber.w("Update check failed: ${result.reason}")
                    UpdateCheckOutcome.Unavailable
                }

                is ReleasesResult.Success -> {
                    apply(
                        UpdateCheckDecision.decide(
                            installedVersion = SemanticVersion.parse(BuildConfig.VERSION_NAME),
                            releases = result.releases,
                            allowPreReleases = UpdatePrefs.allowPreReleases,
                            snoozedVersion = activeSnooze(),
                        ),
                    )
                }
            }
        } finally {
            checking.set(false)
        }
    }

    private fun apply(decision: UpdateDecision): UpdateCheckOutcome =
        when (decision) {
            is UpdateDecision.Available -> {
                val candidate = decision.candidate
                UpdatePrefs.updateAvailable = true
                UpdatePrefs.pendingVersion = candidate.versionName
                UpdatePrefs.pendingAssetUrl = candidate.assetUrl
                UpdatePrefs.pendingAssetSha256 = candidate.assetSha256.orEmpty()
                UpdatePrefs.pendingAssetSize = candidate.assetSize
                UpdateCheckOutcome.Available(candidate)
            }

            is UpdateDecision.UpToDate -> {
                clearPending()
                UpdateCheckOutcome.UpToDate
            }

            is UpdateDecision.Snoozed -> {
                // Keep the candidate so it can be offered again once the snooze expires.
                UpdateCheckOutcome.Snoozed
            }

            is UpdateDecision.Unavailable -> {
                clearPending()
                UpdateCheckOutcome.Unavailable
            }
        }

    private fun outcomeFromPrefs(): UpdateCheckOutcome =
        pendingCandidate()?.let { UpdateCheckOutcome.Available(it) } ?: UpdateCheckOutcome.UpToDate

    private fun isDue(intervalMs: Long): Boolean {
        val now = System.currentTimeMillis()
        if (now < UpdatePrefs.rateLimitedUntil) return false
        return now - UpdatePrefs.lastCheckedAt >= intervalMs
    }

    private fun isSnoozed(versionName: String): Boolean =
        versionName == UpdatePrefs.snoozedVersion && System.currentTimeMillis() < UpdatePrefs.snoozedUntil

    private fun activeSnooze(): String = UpdatePrefs.snoozedVersion.takeIf { isSnoozed(it) }.orEmpty()

    private fun clearSnooze() {
        UpdatePrefs.snoozedVersion = ""
        UpdatePrefs.snoozedUntil = 0L
    }

    private fun updatesDirectory(context: Context): File = File(context.cacheDir, UPDATES_DIRECTORY)
}
