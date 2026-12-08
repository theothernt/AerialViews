package com.neilturner.aerialviews.updates

import com.neilturner.aerialviews.data.network.JsonHelper
import com.neilturner.aerialviews.utils.SemanticVersion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

internal class GithubReleaseParsingTest {
    // Trimmed from a real /releases response, including fields the models do not read
    private val payload =
        """
        [
          {
            "id": 1,
            "tag_name": "1.9.0",
            "name": "v1.9.0",
            "draft": false,
            "prerelease": false,
            "published_at": "2026-01-01T12:00:00Z",
            "assets": [
              {
                "id": 11,
                "name": "aerial-views-1.9.0.apk",
                "size": 9929429,
                "content_type": "application/vnd.android.package-archive",
                "state": "uploaded",
                "digest": "sha256:c512ccef9d8ea32c7b03286e6b6d3bed393a0b02dadb3b5db23d79e4beee3d0d",
                "browser_download_url": "https://github.com/theothernt/AerialViews/releases/download/1.9.0/aerial-views-1.9.0.apk"
              }
            ]
          },
          {
            "id": 2,
            "tag_name": "1.8.6",
            "name": "v1.8.6",
            "draft": false,
            "prerelease": false,
            "assets": [
              {
                "name": "aerial-views-1.8.6.apk",
                "size": 9283524,
                "content_type": "application/vnd.android.package-archive",
                "digest": null,
                "browser_download_url": "https://github.com/theothernt/AerialViews/releases/download/1.8.6/aerial-views-1.8.6.apk"
              }
            ]
          }
        ]
        """.trimIndent()

    private val releases = JsonHelper.json.decodeFromString<List<GithubRelease>>(payload)

    @Test
    fun `unknown fields are ignored`() {
        assertEquals(2, releases.size)
        assertEquals("1.9.0", releases.first().tagName)
        assertEquals("v1.9.0", releases.first().name)
        assertEquals(false, releases.first().prerelease)
    }

    @Test
    fun `the apk asset is selected by content type`() {
        val asset = UpdateRepository.assetFor(releases.first())

        assertEquals("aerial-views-1.9.0.apk", asset?.name)
        assertEquals(9929429L, asset?.size)
    }

    @Test
    fun `the published digest is read`() {
        val asset = UpdateRepository.assetFor(releases.first())!!

        assertEquals(
            "c512ccef9d8ea32c7b03286e6b6d3bed393a0b02dadb3b5db23d79e4beee3d0d",
            UpdateRepository.sha256Of(asset),
        )
    }

    @Test
    fun `an absent digest is null`() {
        val asset = UpdateRepository.assetFor(releases.last())!!

        assertNull(UpdateRepository.sha256Of(asset))
    }

    @Test
    fun `a malformed digest is rejected`() {
        val asset = GithubAsset(name = "aerial-views-1.9.0.apk", digest = "sha256:not-a-digest")

        assertNull(UpdateRepository.sha256Of(asset))
    }

    @Test
    fun `the version is read from the asset name`() {
        val asset = UpdateRepository.assetFor(releases.first())!!

        assertEquals(SemanticVersion.parse("1.9.0"), UpdateRepository.assetVersion(asset))
    }

    @Test
    fun `a release without an apk asset has nothing to offer`() {
        val release = GithubRelease(tagName = "1.9.0", assets = listOf(GithubAsset(name = "notes.txt")))

        assertNull(UpdateRepository.assetFor(release))
    }
}
