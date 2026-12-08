package com.neilturner.aerialviews.updates

import com.neilturner.aerialviews.utils.SemanticVersion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

internal class UpdateCheckDecisionTest {
    private val installed = SemanticVersion.parse("1.9.1")

    private fun release(
        tag: String = "1.9.2",
        prerelease: Boolean = false,
        draft: Boolean = false,
        assetName: String = "aerial-views-$tag.apk",
        digest: String? = "sha256:" + "a".repeat(64),
        url: String = "https://github.com/theothernt/AerialViews/releases/download/$tag/$assetName",
    ) = GithubRelease(
        tagName = tag,
        draft = draft,
        prerelease = prerelease,
        assets =
            listOf(
                GithubAsset(
                    name = assetName,
                    size = 1024,
                    contentType = "application/vnd.android.package-archive",
                    digest = digest,
                    browserDownloadUrl = url,
                ),
            ),
    )

    @Test
    fun `a newer release is offered`() {
        val decision = decide(listOf(release()))

        val available = assertInstanceOf(UpdateDecision.Available::class.java, decision)
        assertEquals("1.9.2", available.candidate.versionName)
        assertEquals("a".repeat(64), available.candidate.assetSha256)
        assertEquals(1024L, available.candidate.assetSize)
    }

    @Test
    fun `the same or an older release is not offered`() {
        assertEquals(UpdateDecision.UpToDate, decide(listOf(release(tag = "1.9.1"))))
        assertEquals(UpdateDecision.UpToDate, decide(listOf(release(tag = "1.9.0"))))
    }

    @Test
    fun `pre-releases are skipped unless they are allowed`() {
        val releases = listOf(release(tag = "1.9.3", prerelease = true), release(tag = "1.9.2"))

        val stable = assertInstanceOf(UpdateDecision.Available::class.java, decide(releases))
        assertEquals("1.9.2", stable.candidate.versionName)

        val withPreReleases =
            assertInstanceOf(
                UpdateDecision.Available::class.java,
                decide(releases, allowPreReleases = true),
            )
        assertEquals("1.9.3", withPreReleases.candidate.versionName)
    }

    @Test
    fun `drafts are never offered`() {
        assertEquals(UpdateDecision.UpToDate, decide(listOf(release(draft = true)), allowPreReleases = true))
    }

    @Test
    fun `a dismissed version is not offered again`() {
        assertEquals(UpdateDecision.Dismissed, decide(listOf(release()), dismissedVersion = "1.9.2"))
    }

    @Test
    fun `an unparseable tag offers nothing`() {
        assertEquals(UpdateDecision.Unavailable, decide(listOf(release(tag = "nightly"))))
    }

    @Test
    fun `an unparseable installed version offers nothing`() {
        assertEquals(
            UpdateDecision.Unavailable,
            UpdateCheckDecision.decide(null, listOf(release()), false, ""),
        )
    }

    @Test
    fun `a release without a usable asset offers nothing`() {
        val noAssets = GithubRelease(tagName = "1.9.2", assets = emptyList())
        assertEquals(UpdateDecision.Unavailable, decide(listOf(noAssets)))
    }

    @Test
    fun `an asset that disagrees with the tag offers nothing`() {
        val mismatched = release(assetName = "aerial-views-1.8.0.apk")
        assertEquals(UpdateDecision.Unavailable, decide(listOf(mismatched)))
    }

    @Test
    fun `an asset without a download url offers nothing`() {
        assertEquals(UpdateDecision.Unavailable, decide(listOf(release(url = ""))))
    }

    @Test
    fun `a missing digest leaves the checksum unset`() {
        val available = assertInstanceOf(UpdateDecision.Available::class.java, decide(listOf(release(digest = null))))
        assertNull(available.candidate.assetSha256)
    }

    private fun decide(
        releases: List<GithubRelease>,
        allowPreReleases: Boolean = false,
        dismissedVersion: String = "",
    ) = UpdateCheckDecision.decide(
        installedVersion = installed,
        releases = releases,
        allowPreReleases = allowPreReleases,
        dismissedVersion = dismissedVersion,
    )
}
