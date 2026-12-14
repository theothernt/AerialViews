package com.neilturner.aerialviews.providers.immich

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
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
