package com.neilturner.aerialviews.updates

import android.os.StatFs
import com.neilturner.aerialviews.data.network.HttpLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class UpdateDownloader(
    private val client: OkHttpClient = defaultClient(),
    private val availableBytes: (File) -> Long = { StatFs(it.absolutePath).availableBytes },
) {
    suspend fun download(
        url: String,
        target: File,
        onProgress: suspend (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<File> =
        withContext(Dispatchers.IO) {
            val partial = File(target.parentFile, "${target.name}.part")

            try {
                val directory = target.parentFile
                if (directory != null && !directory.exists() && !directory.mkdirs()) {
                    return@withContext Result.failure(IOException("Unable to create ${directory.absolutePath}"))
                }
                target.delete()
                partial.delete()

                val call = client.newCall(Request.Builder().url(url).build())
                coroutineContext.job.invokeOnCompletion { call.cancel() }

                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(IOException("HTTP ${response.code}"))
                    }

                    val body = response.body
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        partial.outputStream().use { output ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            var read = 0L
                            var lastUpdate = 0L
                            while (true) {
                                coroutineContext.ensureActive()
                                val count = input.read(buffer)
                                if (count == -1) break
                                output.write(buffer, 0, count)
                                read += count

                                val now = System.currentTimeMillis()
                                if (now - lastUpdate >= PROGRESS_INTERVAL_MS) {
                                    lastUpdate = now
                                    onProgress(read, total)
                                }
                            }
                            output.flush()
                            onProgress(read, if (total > 0) total else read)
                        }
                    }
                }

                // Renaming only after a complete read keeps a truncated APK from being offered
                if (!partial.renameTo(target)) {
                    partial.delete()
                    return@withContext Result.failure(IOException("Unable to finalise ${target.absolutePath}"))
                }
                Result.success(target)
            } catch (ex: CancellationException) {
                partial.delete()
                throw ex
            } catch (ex: Exception) {
                partial.delete()
                Timber.w(ex, "Update download failed")
                Result.failure(ex)
            }
        }

    fun hasEnoughSpace(
        directory: File,
        requiredBytes: Long,
    ): Boolean =
        try {
            availableBytes(directory) >= requiredBytes * 2
        } catch (ex: Exception) {
            // StatFs throws when the path is missing or unreadable, and the cache directory can be
            // evicted underneath us. Unknown free space must not block or crash the update.
            Timber.w(ex, "Unable to read free space for ${directory.absolutePath}")
            true
        }

    companion object {
        private const val BUFFER_SIZE = 8 * 1024
        private const val PROGRESS_INTERVAL_MS = 250L

        private val ALLOWED_HOSTS =
            setOf(
                "github.com",
                "objects.githubusercontent.com",
                "release-assets.githubusercontent.com",
            )

        internal fun isAllowed(url: HttpUrl): Boolean = url.isHttps && url.host in ALLOWED_HOSTS

        private fun defaultClient(): OkHttpClient =
            OkHttpClient
                .Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                // Applied per hop, so a redirect away from GitHub is rejected too
                .addNetworkInterceptor { chain ->
                    val request = chain.request()
                    if (!isAllowed(request.url)) {
                        throw IOException("Unexpected update host: ${request.url.host}")
                    }
                    chain.proceed(request)
                }.apply { HttpLogging.interceptor()?.let { addInterceptor(it) } }
                .build()
    }
}
