package com.neilturner.aerialviews.providers.immich

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import retrofit2.Response
import kotlin.time.Duration.Companion.milliseconds

internal class ImmichAlbumLookup(
    private val fetch: suspend (String) -> Response<List<Album>>,
) {
    private val cache = LinkedHashMap<String, String?>(512, 0.75f, true)
    private val pending = mutableMapOf<String, Deferred<String?>>()

    // Slot jobs are replaced when the image loads. Share work for the lifetime of the screensaver.
    suspend fun resolve(
        id: String,
        scope: CoroutineScope,
    ): String? {
        val request =
            synchronized(cache) {
                if (id in cache) return cache[id]
                pending.getOrPut(id) {
                    scope.async(start = CoroutineStart.LAZY) { load(id) }
                }
            }
        request.invokeOnCompletion { synchronized(cache) { pending.remove(id, request) } }
        return request.await()
    }

    private suspend fun load(id: String): String? {
        val response =
            try {
                withTimeoutOrNull(1500L.milliseconds) { fetch(id) } ?: return null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return null
            }
        // Retry transient failures, including rate limits, on the next display.
        if (!response.isSuccessful && response.code() !in listOf(403, 404)) return null
        val name =
            response
                .body()
                ?.singleOrNull()
                ?.name
                ?.takeIf { it.isNotBlank() }
        synchronized(cache) {
            cache[id] = name
            if (cache.size > 512) cache.remove(cache.keys.first())
        }
        return name
    }

    companion object {
        fun assetId(path: List<String>): String? {
            val index = path.indexOfLast { it == "assets" }
            if (index < 1 || path[index - 1] != "api") return null
            return path.getOrNull(index + 1)?.takeIf { it.isNotBlank() }
        }
    }
}
