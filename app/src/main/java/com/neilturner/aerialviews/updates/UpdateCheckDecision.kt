package com.neilturner.aerialviews.updates

import com.neilturner.aerialviews.utils.SemanticVersion

data class UpdateCandidate(
    val versionName: String,
    val assetUrl: String,
    val assetSha256: String?,
    val assetSize: Long,
)

sealed interface UpdateDecision {
    data class Available(
        val candidate: UpdateCandidate,
    ) : UpdateDecision

    data object UpToDate : UpdateDecision

    data object Dismissed : UpdateDecision

    data object Unavailable : UpdateDecision
}

object UpdateCheckDecision {
    fun decide(
        installedVersion: SemanticVersion?,
        releases: List<GithubRelease>,
        allowPreReleases: Boolean,
        dismissedVersion: String,
    ): UpdateDecision {
        if (installedVersion == null) return UpdateDecision.Unavailable

        val release =
            releases.firstOrNull { !it.draft && (allowPreReleases || !it.prerelease) }
                ?: return UpdateDecision.UpToDate

        val releaseVersion = SemanticVersion.parse(release.tagName) ?: return UpdateDecision.Unavailable
        if (releaseVersion <= installedVersion) return UpdateDecision.UpToDate
        if (release.tagName == dismissedVersion) return UpdateDecision.Dismissed

        val asset = UpdateRepository.assetFor(release) ?: return UpdateDecision.Unavailable
        // A mis-uploaded asset must never be offered, so the filename has to agree with the tag
        if (UpdateRepository.assetVersion(asset) != releaseVersion) return UpdateDecision.Unavailable
        if (asset.browserDownloadUrl.isBlank()) return UpdateDecision.Unavailable

        return UpdateDecision.Available(
            UpdateCandidate(
                versionName = release.tagName,
                assetUrl = asset.browserDownloadUrl,
                assetSha256 = UpdateRepository.sha256Of(asset),
                assetSize = asset.size,
            ),
        )
    }
}
