package com.neilturner.aerialviews.updates

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Url

interface GithubReleasesApi {
    @GET
    suspend fun getReleases(
        @Url url: String,
        @Header("If-None-Match") etag: String?,
    ): Response<List<GithubRelease>>
}

@Serializable
data class GithubRelease(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GithubAsset> = emptyList(),
)

@Serializable
data class GithubAsset(
    val name: String = "",
    val size: Long = 0L,
    @SerialName("content_type") val contentType: String = "",
    val digest: String? = null,
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
)
