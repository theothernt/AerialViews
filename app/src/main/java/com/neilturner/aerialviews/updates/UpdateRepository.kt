package com.neilturner.aerialviews.updates

import com.neilturner.aerialviews.BuildConfig
import com.neilturner.aerialviews.data.network.HttpLogging
import com.neilturner.aerialviews.data.network.JsonHelper
import com.neilturner.aerialviews.utils.SemanticVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import timber.log.Timber
import java.util.concurrent.TimeUnit

sealed interface ReleasesResult {
    data class Success(
        val releases: List<GithubRelease>,
    ) : ReleasesResult

    data object NotModified : ReleasesResult

    data class RateLimited(
        val resetAt: Long,
    ) : ReleasesResult

    data class Error(
        val reason: String,
    ) : ReleasesResult
}

class UpdateRepository(
    apiOverride: GithubReleasesApi? = null,
    private val url: String = RELEASES_URL,
    private val etag: String? = null,
    private val onEtagChanged: (String) -> Unit = {},
) {
    private val api: GithubReleasesApi by lazy { apiOverride ?: buildApi() }

    suspend fun fetchReleases(): ReleasesResult =
        withContext(Dispatchers.IO) {
            try {
                val response = api.getReleases(url, etag?.takeIf { it.isNotBlank() })
                when {
                    response.code() == HTTP_NOT_MODIFIED -> {
                        ReleasesResult.NotModified
                    }

                    response.code() == HTTP_FORBIDDEN || response.code() == HTTP_TOO_MANY_REQUESTS -> {
                        ReleasesResult.RateLimited(rateLimitReset(response))
                    }

                    response.isSuccessful -> {
                        val releases = response.body()
                        if (releases == null) {
                            ReleasesResult.Error("Empty response body")
                        } else {
                            response.headers()["ETag"]?.takeIf { it.isNotBlank() }?.let(onEtagChanged)
                            ReleasesResult.Success(releases)
                        }
                    }

                    else -> {
                        ReleasesResult.Error("HTTP ${response.code()}")
                    }
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                Timber.w(ex, "Unable to fetch GitHub releases")
                ReleasesResult.Error(ex.message ?: ex.javaClass.simpleName)
            }
        }

    companion object {
        const val RELEASES_URL = "https://api.github.com/repos/theothernt/AerialViews/releases?per_page=10"

        private const val HTTP_NOT_MODIFIED = 304
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val SHA256_HEX_LENGTH = 64
        private val ASSET_NAME_PATTERN = Regex("""^aerial-views-(.+)\.apk$""", RegexOption.IGNORE_CASE)

        fun assetFor(release: GithubRelease): GithubAsset? =
            release.assets.firstOrNull { it.contentType == APK_MIME_TYPE }
                ?: release.assets.firstOrNull { ASSET_NAME_PATTERN.matches(it.name) }

        fun assetVersion(asset: GithubAsset): SemanticVersion? =
            ASSET_NAME_PATTERN
                .matchEntire(asset.name)
                ?.groupValues
                ?.get(1)
                ?.let { SemanticVersion.parse(it) }

        fun sha256Of(asset: GithubAsset): String? =
            asset.digest
                ?.removePrefix("sha256:")
                ?.lowercase()
                ?.takeIf { digest -> digest.length == SHA256_HEX_LENGTH && digest.all { it in '0'..'9' || it in 'a'..'f' } }

        private fun rateLimitReset(response: Response<List<GithubRelease>>): Long =
            response.headers()["X-RateLimit-Reset"]?.toLongOrNull()?.times(1000) ?: 0L

        private fun buildApi(): GithubReleasesApi {
            val client =
                OkHttpClient
                    .Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .addInterceptor { chain ->
                        val request =
                            chain
                                .request()
                                .newBuilder()
                                .header("Accept", "application/vnd.github+json")
                                .header("X-GitHub-Api-Version", "2022-11-28")
                                .header("User-Agent", "AerialViews/${BuildConfig.VERSION_NAME}")
                                .build()
                        chain.proceed(request)
                    }.apply { HttpLogging.interceptor()?.let { addInterceptor(it) } }
                    .build()

            return Retrofit
                .Builder()
                .baseUrl("https://api.github.com/")
                .client(client)
                .addConverterFactory(JsonHelper.buildSerializer())
                .build()
                .create(GithubReleasesApi::class.java)
        }
    }
}
