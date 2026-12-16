package com.neilturner.aerialviews.providers.custom

import android.content.Context
import androidx.core.net.toUri
import com.neilturner.aerialviews.data.network.JsonHelper
import com.neilturner.aerialviews.data.network.UrlValidator
import com.neilturner.aerialviews.models.enums.AerialMediaSource
import com.neilturner.aerialviews.models.enums.AerialMediaType
import com.neilturner.aerialviews.models.enums.ProviderSourceType
import com.neilturner.aerialviews.models.enums.SceneType
import com.neilturner.aerialviews.models.enums.TimeOfDay
import com.neilturner.aerialviews.models.enums.VideoQuality
import com.neilturner.aerialviews.models.prefs.CustomFeedPrefs
import com.neilturner.aerialviews.models.videos.AerialExifMetadata
import com.neilturner.aerialviews.models.videos.AerialMedia
import com.neilturner.aerialviews.models.videos.AerialMediaMetadata
import com.neilturner.aerialviews.providers.MediaProvider
import com.neilturner.aerialviews.providers.ProviderFetchResult
import com.neilturner.aerialviews.utils.filenameWithoutExtension
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import retrofit2.Retrofit
import timber.log.Timber
import java.util.concurrent.TimeUnit

class CustomFeedProvider(
    context: Context,
    private val prefs: CustomFeedPrefs,
) : MediaProvider(context) {
    override val type = ProviderSourceType.REMOTE
    val metadata = mutableMapOf<String, Pair<String, Map<Int, String>>>()
    val videos = mutableListOf<AerialMedia>()

    override val enabled: Boolean
        get() = prefs.enabled

    override fun settingsHash(): String = prefs.settingsHash()

    override suspend fun fetch(): ProviderFetchResult {
        videos.clear()
        metadata.clear()

        if (prefs.urlsCache.isBlank()) {
            Timber.w("No valid URLs configured")
            return ProviderFetchResult.Success(media = emptyList(), summary = "")
        }

        val quality = prefs.quality
        val validUrls =
            prefs.urlsCache
                .split(",")
                .map { it.trim() }
                .filter { it.isNotBlank() }

        val okHttpClient =
            OkHttpClient
                .Builder()
                // .addInterceptor(logging)
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()

        val retrofit =
            Retrofit
                .Builder()
                .baseUrl("http://example.com") // Base URL required but not used for @Url
                .client(okHttpClient)
                .addConverterFactory(JsonHelper.buildSerializer())
                .build()

        val customFeedApi = retrofit.create(CustomFeedApi::class.java)

        for (url in validUrls) {
            try {
                Timber.d("Processing URL: $url")

                // Check if this is an RTSP stream
                if (url.startsWith("rtsp://", ignoreCase = true)) {
                    processRtspStream(url)
                    continue
                }

                // Check if this is an HLS stream
                if (url.endsWith(".m3u8", ignoreCase = true) || url.contains(".m3u8?", ignoreCase = true)) {
                    processHlsStream(url)
                    continue
                }

                // Check if this is a CSV media list
                if (isCsvUrl(url)) {
                    processCsvUrl(okHttpClient, url)
                    continue
                }

                // Process as entries.json URL
                processEntriesUrl(customFeedApi, url, quality)
            } catch (e: Exception) {
                Timber.w(e, "Failed to process URL: $url")
            }
        }

        Timber.i("${metadata.count()} metadata items found")
        Timber.i("${videos.count()} $quality videos found")

        return ProviderFetchResult.Success(media = videos, summary = "")
    }

    suspend fun fetchTest(): String {
        Timber.i("Custom feed validation started. Raw URLs: ${prefs.urls}")

        // Step 1: Simple validation of URLs
        val simpleValidation = performSimpleValidation()
        if (simpleValidation.hasErrors) {
            prefs.urlsCache = ""
            prefs.urlsSummary = simpleValidation.summary
            Timber.w("Custom feed simple validation failed. Summary: ${simpleValidation.summary}")
            return simpleValidation.message
        }

        // Step 2: Advanced validation - fetch and parse each URL
        val advancedValidation = performAdvancedValidation()
        prefs.urlsSummary = advancedValidation.summary
        Timber.i(
            "Custom feed validation finished. Has errors: ${advancedValidation.hasErrors}. " +
                "Summary: ${advancedValidation.summary}. Cached URLs: ${prefs.urlsCache}",
        )
        return advancedValidation.message
    }

    private fun performSimpleValidation(): ValidationResult {
        if (prefs.urls.isBlank()) {
            return ValidationResult(
                hasErrors = true,
                message = "❌ No URLs configured",
                summary = "No URLs",
            )
        }

        val validationResults = UrlValidator.validateUrls(prefs.urls)
        val validUrls = validationResults.filter { it.first }
        val invalidUrls = validationResults.filter { !it.first }
        Timber.d(
            "Custom feed format validation complete. Valid: ${validUrls.size}, " +
                "invalid: ${invalidUrls.size}, results: $validationResults",
        )

        if (invalidUrls.isEmpty()) {
            // All URLs are valid format
            return ValidationResult(
                hasErrors = false,
                message =
                    buildString {
                        append("✅ All URLs have valid format (${validUrls.size})\n\n")
                        validUrls.forEach { (_, url) ->
                            append("✅ $url\n")
                        }
                    },
                summary = "${validUrls.size} valid URLs",
            )
        }

        // Some URLs are invalid
        val message =
            buildString {
                append("Invalid URL format detected:\n\n")
                if (validUrls.isNotEmpty()) {
                    append("Valid URLs (${validUrls.size}):\n")
                    validUrls.forEach { (_, url) ->
                        append("✅ $url\n")
                    }
                    append("\n")
                }
                append("Invalid URLs (${invalidUrls.size}):\n")
                invalidUrls.forEach { (_, url) ->
                    append("❌ $url\n")
                }
            }

        return ValidationResult(
            hasErrors = true,
            message = message,
            summary = "${invalidUrls.size} invalid, ${validUrls.size} valid",
        )
    }

    private suspend fun performAdvancedValidation(): ValidationResult {
        val urls = UrlValidator.parseUrls(prefs.urls)
        Timber.i("Custom feed advanced validation parsed ${urls.size} URL(s): $urls")
        val validEntriesUrls = mutableListOf<String>()
        val validRtspUrls = mutableListOf<String>()
        val validHlsUrls = mutableListOf<String>()
        val validCsvUrls = mutableListOf<String>()
        val errorMessages = mutableMapOf<String, String>()

        val okHttpClient =
            OkHttpClient
                .Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()

        val retrofit =
            Retrofit
                .Builder()
                .baseUrl("http://example.com")
                .client(okHttpClient)
                .addConverterFactory(JsonHelper.buildSerializer())
                .build()

        val customFeedApi = retrofit.create(CustomFeedApi::class.java)

        for (url in urls) {
            try {
                Timber.d("Testing URL: $url")

                // Check if this is an RTSP stream
                if (url.startsWith("rtsp://", ignoreCase = true)) {
                    validRtspUrls.add(url)
                    Timber.i("Valid RTSP stream: $url")
                    continue
                }

                // Check if this is an HLS stream
                if (url.endsWith(".m3u8", ignoreCase = true) || url.contains(".m3u8?", ignoreCase = true)) {
                    validHlsUrls.add(url)
                    Timber.i("Valid HLS stream: $url")
                    continue
                }

                // Check if this is a CSV media list
                if (isCsvUrl(url)) {
                    Timber.i("Custom feed URL detected as CSV: $url")
                    try {
                        val csvItems = fetchCsvMediaItems(okHttpClient, url)
                        if (csvItems.isNotEmpty()) {
                            validCsvUrls.add(url)
                            Timber.i(
                                "Found ${csvItems.size} media items in CSV: $url. " +
                                    "Videos: ${csvItems.count { it.type == AerialMediaType.VIDEO }}, ",
                            )
                        } else {
                            errorMessages[url] = "CSV contains no supported media items"
                            Timber.w("CSV parsed successfully but contained no supported media items: $url")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        errorMessages[url] = "Failed to parse CSV: ${e.message}"
                        Timber.w(e, "CSV validation failed for URL: $url")
                    }
                    continue
                }

                // Check if URL ends with entries.json - parse it directly for media
                if (url.endsWith("entries.json", ignoreCase = true)) {
                    try {
                        val customVideos = customFeedApi.getVideos(url)
                        val videoCount = customVideos.assets?.size ?: 0
                        val photoCount = customVideos.photos?.size ?: 0
                        if (videoCount + photoCount > 0) {
                            validEntriesUrls.add(url)
                            Timber.i("Found $videoCount videos and $photoCount photos in entries.json: $url")
                        } else {
                            errorMessages[url] = "entries.json contains no media"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        errorMessages[url] = "Failed to parse entries.json: ${e.message}"
                    }
                    continue
                }

                // For HTTP/HTTPS URLs without entries.json, append /manifest.json if needed
                val uri = url.toUri()
                val testUrl =
                    if (!uri.toString().endsWith("manifest.json", false)) {
                        "${url.trimEnd('/')}/manifest.json"
                    } else {
                        url
                    }

                // Try to parse as manifest to get entries.json URLs
                val entriesUrls = tryParseAsManifest(customFeedApi, testUrl)
                if (entriesUrls.isNotEmpty()) {
                    validEntriesUrls.addAll(entriesUrls)
                    Timber.i("Found ${entriesUrls.size} entries URLs from manifest: $testUrl")
                } else {
                    errorMessages[url] = "URL does not contain a valid manifest.json"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Failed to test URL: $url")
                errorMessages[url] = e.message ?: "Unknown error"
            }
        }

        // Count total videos and photos from valid entries.json URLs
        var totalVideos = 0
        var totalPhotos = 0
        for (entriesUrl in validEntriesUrls) {
            try {
                val customVideos = customFeedApi.getVideos(entriesUrl)
                val videoCount = customVideos.assets?.size ?: 0
                val photoCount = customVideos.photos?.size ?: 0
                totalVideos += videoCount
                totalPhotos += photoCount
                Timber.d("Found $videoCount videos and $photoCount photos in $entriesUrl")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Failed to count media from: $entriesUrl")
            }
        }
        var totalCsvVideos = 0
        var totalCsvPhotos = 0
        for (csvUrl in validCsvUrls) {
            try {
                val csvItems = fetchCsvMediaItems(okHttpClient, csvUrl)
                totalCsvVideos += csvItems.count { it.type == AerialMediaType.VIDEO }
                totalCsvPhotos += csvItems.count { it.type == AerialMediaType.IMAGE }
                Timber.d("Found ${csvItems.size} media items in $csvUrl")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Failed to count media items from: $csvUrl")
            }
        }
        totalVideos += totalCsvVideos
        totalPhotos += totalCsvPhotos

        // Save valid URLs to cache
        val allValidUrls =
            (validEntriesUrls + validRtspUrls + validHlsUrls + validCsvUrls)
                .joinToString(",")
        prefs.urlsCache = allValidUrls
        Timber.i(
            "Custom feed valid URL cache updated. Entries: ${validEntriesUrls.size}, " +
                "RTSP: ${validRtspUrls.size}, HLS: ${validHlsUrls.size}, CSV: ${validCsvUrls.size}, ",
        )

        // Build result message
        if (validEntriesUrls.isNotEmpty() ||
            validRtspUrls.isNotEmpty() ||
            validHlsUrls.isNotEmpty() ||
            validCsvUrls.isNotEmpty()
        ) {
            val message =
                buildString {
                    append("✅ Validation successful!\n\n")
                    append("Summary:\n")
                    if (totalVideos > 0) {
                        append("• $totalVideos videos found\n")
                    }
                    if (validEntriesUrls.isNotEmpty()) {
                        append("• ${validEntriesUrls.size} feeds\n")
                    }
                    if (validRtspUrls.isNotEmpty()) {
                        append("• ${validRtspUrls.size} RTSP streams\n")
                    }
                    if (validHlsUrls.isNotEmpty()) {
                        append("• ${validHlsUrls.size} HLS streams\n")
                    }
                    if (validCsvUrls.isNotEmpty()) {
                        append("• ${validCsvUrls.size} CSV media lists\n")
                    }
                    if (totalPhotos > 0) {
                        append("• $totalPhotos photos found\n")
                    }

                    if (errorMessages.isNotEmpty()) {
                        append("\n⚠️ Some URLs had issues (${errorMessages.size}):\n")
                        errorMessages.forEach { (url, error) ->
                            append("❌ $error\n   $url\n")
                        }
                    }
                }

            val totalUrls = validEntriesUrls.size + validRtspUrls.size + validHlsUrls.size + validCsvUrls.size
            val summary =
                buildString {
                    append("$totalUrls URL${if (totalUrls != 1) "s" else ""}: ")
                    val parts = mutableListOf<String>()
                    if (totalVideos > 0) parts.add("$totalVideos video${if (totalVideos != 1) "s" else ""}")
                    if (validRtspUrls.isNotEmpty()) {
                        parts.add(
                            "${validRtspUrls.size} RTSP stream${if (validRtspUrls.size != 1) "s" else ""}",
                        )
                    }
                    if (validHlsUrls.isNotEmpty()) {
                        parts.add("${validHlsUrls.size} HLS stream${if (validHlsUrls.size != 1) "s" else ""}")
                    }
                    if (totalPhotos > 0) {
                        parts.add("$totalPhotos photo${if (totalPhotos != 1) "s" else ""}")
                    }
                    append(parts.joinToString(", "))
                }

            return ValidationResult(
                hasErrors = false,
                message = message,
                summary = summary,
            )
        } else {
            val message =
                buildString {
                    append("❌ No valid URLs found\n\n")
                    if (errorMessages.isNotEmpty()) {
                        append("Errors:\n")
                        errorMessages.forEach { (url, error) ->
                            append("❌ $error\n   $url\n\n")
                        }
                    }
                }

            return ValidationResult(
                hasErrors = true,
                message = message,
                summary = "No valid URLs",
            )
        }
    }

    private data class ValidationResult(
        val hasErrors: Boolean,
        val message: String,
        val summary: String,
    )

    override suspend fun fetchMetadata(media: List<AerialMedia>): List<AerialMedia> {
        val metadataMap = metadata
        return media.map { item ->
            val data = metadataMap[item.uri.filenameWithoutExtension.lowercase()]
            if (data != null) {
                item.metadata.shortDescription = data.first
                item.metadata.pointsOfInterest = data.second
            }
            item
        }
    }

    private suspend fun tryParseAsManifest(
        apiService: CustomFeedApi,
        url: String,
    ): List<String> =
        withContext(Dispatchers.IO) {
            val manifestUrls = mutableListOf<String>()
            try {
                val manifest = apiService.getManifest(url)
                Timber.i("Manifest name: ${manifest.name}")
                manifestUrls.add(manifest.manifestUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.d("URL is not a manifest format: $url - ${e.message}")
            }

            try {
                val manifests = apiService.getManifests(url)
                val entriesUrls = mutableListOf<String>()
                manifests.sources.forEach { source ->
                    if (source.manifestUrl.isNotBlank()) {
                        entriesUrls.add(source.manifestUrl)
                        Timber.d("Found manifest entry: ${source.name} -> ${source.manifestUrl}")
                    }
                }

                manifestUrls.addAll(entriesUrls)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.d("URL is not a manifest list format: $url - ${e.message}")
            }

            return@withContext manifestUrls
        }

    private fun isCsvUrl(url: String): Boolean = url.endsWith(".csv", ignoreCase = true) || url.contains(".csv?", ignoreCase = true)

    private suspend fun processEntriesUrl(
        apiService: CustomFeedApi,
        url: String,
        quality: VideoQuality?,
    ) {
        withContext(Dispatchers.IO) {
            try {
                val customVideos = apiService.getVideos(url)

                customVideos.assets?.forEach { asset ->
                    if (prefs.enabled) {
                        videos.add(
                            AerialMedia(
                                asset.uriAtQuality(quality),
                                type = AerialMediaType.VIDEO,
                                source = AerialMediaSource.CUSTOM,
                                metadata =
                                    AerialMediaMetadata(
                                        timeOfDay = TimeOfDay.UNKNOWN,
                                        scene = SceneType.UNKNOWN,
                                    ),
                                audioUri = asset.audioUri(),
                            ),
                        )
                    }

                    val data =
                        Pair(
                            asset.description,
                            asset.pointsOfInterest.mapValues { poi ->
                                poi.value // No string mapping for custom videos
                            },
                        )
                    asset.allUrls().forEach { videoUrl ->
                        metadata[videoUrl] = data
                    }
                }

                customVideos.photos?.forEach { photo ->
                    if (prefs.enabled) {
                        videos.add(
                            AerialMedia(
                                photo.uriAtQuality(quality),
                                type = AerialMediaType.IMAGE,
                                source = AerialMediaSource.CUSTOM,
                                metadata =
                                    AerialMediaMetadata(
                                        shortDescription = photo.title,
                                        // Photos have no per-timestamp POI/short-description overlay option
                                        // (that path is video-only), so surface the feed title via the EXIF
                                        // "description" field, which the default photo overlay already displays.
                                        exif = AerialExifMetadata(description = photo.title),
                                        timeOfDay = TimeOfDay.UNKNOWN,
                                        scene = SceneType.UNKNOWN,
                                    ),
                            ),
                        )
                    }
                }

                Timber.d(
                    "Processed ${customVideos.assets?.size ?: 0} videos and " +
                        "${customVideos.photos?.size ?: 0} photos from $url",
                )
            } catch (e: Exception) {
                Timber.w(e, "Failed to parse entries from URL: $url")
            }
        }
    }

    private suspend fun processCsvUrl(
        okHttpClient: OkHttpClient,
        url: String,
    ) {
        withContext(Dispatchers.IO) {
            try {
                val csvItems = fetchCsvMediaItems(okHttpClient, url)
                csvItems.forEach { item ->
                    videos.add(
                        AerialMedia(
                            item.url.toUri(),
                            type = item.type,
                            source = AerialMediaSource.CUSTOM,
                            metadata =
                                AerialMediaMetadata(
                                    shortDescription = item.description,
                                    timeOfDay = TimeOfDay.UNKNOWN,
                                    scene = SceneType.UNKNOWN,
                                ),
                        ),
                    )
                }

                Timber.d("Processed ${csvItems.size} media items from CSV $url")
            } catch (e: Exception) {
                Timber.w(e, "Failed to parse CSV from URL: $url")
            }
        }
    }

    private suspend fun fetchCsvMediaItems(
        okHttpClient: OkHttpClient,
        url: String,
    ): List<CustomFeedCsvParser.CsvMediaItem> =
        withContext(Dispatchers.IO) {
            Timber.i("Fetching custom feed CSV: $url")
            val request = Request.Builder().url(url).build()
            okHttpClient.newCall(request).execute().use { response ->
                val contentType = response.body.contentType()
                val contentLength = response.body.contentLength()
                Timber.i(
                    "Custom feed CSV response for $url: HTTP ${response.code}, " +
                        "contentType=$contentType, contentLength=$contentLength",
                )
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}")
                }
                val body = response.body.string()
                Timber.d(
                    "Custom feed CSV body received from $url: chars=${body.length}, " +
                        "lines=${body.lineSequence().count()}, preview=${body.logPreview()}",
                )
                val items = CustomFeedCsvParser.parse(body)
                Timber.i(
                    "Custom feed CSV parse result for $url: items=${items.size}, " +
                        "videos=${items.count { it.type == AerialMediaType.VIDEO }}, ",
                )
                items.take(5).forEachIndexed { index, item ->
                    Timber.d(
                        "Custom feed CSV item ${index + 1} for $url: " +
                            "type=${item.type}, mediaUrl=${item.url}, description=${item.description}",
                    )
                }
                if (items.size > 5) {
                    Timber.d("Custom feed CSV item log truncated for $url. Remaining items: ${items.size - 5}")
                }
                return@withContext items
            }
        }

    private fun String.logPreview(maxLength: Int = 300): String {
        val singleLine = replace(Regex("\\s+"), " ").trim()
        return if (singleLine.length <= maxLength) {
            singleLine
        } else {
            "${singleLine.take(maxLength)}..."
        }
    }

    private suspend fun processRtspStream(url: String) {
        withContext(Dispatchers.IO) {
            try {
                Timber.i("Processing RTSP stream: $url")

                // Add RTSP stream directly as a video
                // RTSP streams don't have time of day or scene metadata, so we add them without filtering
                val uri = url.toUri()
                videos.add(
                    AerialMedia(
                        uri,
                        type = AerialMediaType.VIDEO,
                        source = AerialMediaSource.RTSP,
                        isLive = true,
                        metadata =
                            AerialMediaMetadata(
                                shortDescription = "",
                                timeOfDay = TimeOfDay.UNKNOWN,
                                scene = SceneType.UNKNOWN,
                            ),
                    ),
                )

                // Add metadata for the RTSP stream
                val data =
                    Pair(
                        "RTSP Stream: $url",
                        emptyMap<Int, String>(),
                    )
                metadata[url] = data

                Timber.d("Added RTSP stream: $url")
            } catch (e: Exception) {
                Timber.w(e, "Failed to process RTSP stream: $url")
            }
        }
    }

    private suspend fun processHlsStream(url: String) {
        withContext(Dispatchers.IO) {
            try {
                Timber.i("Processing HLS stream: $url")

                val uri = url.toUri()
                videos.add(
                    AerialMedia(
                        uri,
                        type = AerialMediaType.VIDEO,
                        source = AerialMediaSource.HLS,
                        isLive = true,
                        metadata =
                            AerialMediaMetadata(
                                shortDescription = "",
                                timeOfDay = TimeOfDay.UNKNOWN,
                                scene = SceneType.UNKNOWN,
                            ),
                    ),
                )

                val data =
                    Pair(
                        "HLS Stream: $url",
                        emptyMap<Int, String>(),
                    )
                metadata[url] = data

                Timber.d("Added HLS stream: $url")
            } catch (e: Exception) {
                Timber.w(e, "Failed to process HLS stream: $url")
            }
        }
    }
}
