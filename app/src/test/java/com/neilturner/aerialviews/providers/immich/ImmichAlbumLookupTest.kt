package com.neilturner.aerialviews.providers.immich

import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import okhttp3.ResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import retrofit2.Response
import java.io.IOException

internal class ImmichAlbumLookupTest {
    @Test
    fun `accept thumbnail and video paths with a server prefix`() {
        assertEquals("id", ImmichAlbumLookup.assetId("prefix/api/assets/id/thumbnail".split('/')))
        assertEquals("id", ImmichAlbumLookup.assetId("api/assets/id/video/playback".split('/')))
        assertEquals(null, ImmichAlbumLookup.assetId(listOf("api", "assets")))
        assertEquals(null, ImmichAlbumLookup.assetId(listOf("other", "assets", "id")))
    }

    @Test
    fun `concurrent callers share one request and a hit is cached`() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val ready = CompletableDeferred<Unit>()
            var calls = 0
            val lookup =
                ImmichAlbumLookup {
                    calls++
                    started.complete(Unit)
                    ready.await()
                    Response.success(listOf(Album(name = "Trip")))
                }
            val session = this
            val first = async { lookup.resolve("id", session) }
            started.await()
            val second = async { lookup.resolve("id", session) }
            yield()
            ready.complete(Unit)
            assertEquals("Trip", first.await())
            assertEquals("Trip", second.await())
            assertEquals("Trip", lookup.resolve("id", session))
            assertEquals(1, calls)
        }

    @Test
    fun `transient and rate limited failures are retried but successful hits are cached`() =
        runTest {
            var calls = 0
            val lookup =
                ImmichAlbumLookup {
                    when (++calls) {
                        1 -> Response.error(429, mockk<ResponseBody>(relaxed = true))
                        2 -> Response.error(500, mockk<ResponseBody>(relaxed = true))
                        else -> Response.success(listOf(Album(name = "Trip")))
                    }
                }
            assertEquals(null, lookup.resolve("id", this))
            assertEquals(null, lookup.resolve("id", this))
            assertEquals("Trip", lookup.resolve("id", this))
            assertEquals("Trip", lookup.resolve("id", this))
            assertEquals(3, calls)
        }

    @Test
    fun `blank album names are treated as missing and cached`() =
        runTest {
            var calls = 0
            val lookup =
                ImmichAlbumLookup {
                    calls++
                    Response.success(listOf(Album(name = "   ")))
                }
            assertEquals(null, lookup.resolve("id", this))
            assertEquals(null, lookup.resolve("id", this))
            assertEquals(1, calls)
        }

    @Test
    fun `cache keeps at most 512 entries and evicts the least recently used`() =
        runTest {
            var calls = 0
            val lookup =
                ImmichAlbumLookup { id ->
                    calls++
                    Response.success(listOf(Album(name = id)))
                }
            repeat(513) { lookup.resolve("id-$it", this) }
            assertEquals(513, calls)
            assertEquals("id-0", lookup.resolve("id-0", this))
            assertEquals(514, calls)
            assertEquals("id-512", lookup.resolve("id-512", this))
            assertEquals(514, calls)
        }

    @Test
    fun `a cancelled slot does not cancel the shared request`() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val ready = CompletableDeferred<Unit>()
            var calls = 0
            val lookup =
                ImmichAlbumLookup {
                    calls++
                    started.complete(Unit)
                    ready.await()
                    Response.success(listOf(Album(name = "Trip")))
                }
            val session = this
            val first = async { lookup.resolve("id", session) }
            started.await()
            first.cancelAndJoin()
            val second = async { lookup.resolve("id", session) }
            ready.complete(Unit)
            assertEquals("Trip", second.await())
            assertEquals(1, calls)
        }

    @Test
    fun `retry after timeout or network failure and propagate cancellation`() =
        runTest {
            var calls = 0
            val lookup =
                ImmichAlbumLookup {
                    when (++calls) {
                        1 -> delay(2000)
                        2 -> throw IOException()
                        3 -> throw CancellationException()
                    }
                    Response.success(listOf(Album(name = "Trip")))
                }
            repeat(2) { assertEquals(null, lookup.resolve("id", this)) }
            try {
                lookup.resolve("id", this)
                error("Expected cancellation")
            } catch (_: CancellationException) {
                // Only the failed request was cancelled, not the session.
            }
            assertEquals("Trip", lookup.resolve("id", this))
        }
}
