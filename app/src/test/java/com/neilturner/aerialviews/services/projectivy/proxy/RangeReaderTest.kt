package com.neilturner.aerialviews.services.projectivy.proxy

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class RangeReaderTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        client =
            OkHttpClient
                .Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun reader(maxSkipBytes: Long = RangeReader.DEFAULT_MAX_SKIP_BYTES) =
        RangeReader(client, server.url("/itunes-assets/video.mov"), maxSkipBytes)

    @Test
    fun `shared client uses required timeouts and disables redirects`() {
        val shared = RangeReader.sharedClient
        assertEquals(15_000, shared.connectTimeoutMillis)
        assertEquals(30_000, shared.readTimeoutMillis)
        assertEquals(0, shared.callTimeoutMillis)
        assertFalse(shared.followRedirects)
        assertFalse(shared.followSslRedirects)
    }

    @Test
    fun `size reads Content-Length from HEAD and caches it`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Length", "12345"),
        )

        reader().use { r ->
            assertEquals(12_345L, r.size())
            assertEquals(12_345L, r.size())
        }

        assertEquals(1, server.requestCount)
        val req = server.takeRequest()
        assertEquals("HEAD", req.method)
        assertEquals("identity", req.getHeader("Accept-Encoding"))
    }

    @Test
    fun `size falls back to Range 0-0 when HEAD has no Content-Length`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .removeHeader("Content-Length"),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-0/98765")
                .setBody("x"),
        )

        reader().use { r ->
            assertEquals(98_765L, r.size())
            assertEquals(98_765L, r.size())
        }

        assertEquals(2, server.requestCount)
        val headReq = server.takeRequest()
        assertEquals("HEAD", headReq.method)
        assertEquals("identity", headReq.getHeader("Accept-Encoding"))

        val rangeReq = server.takeRequest()
        assertEquals("GET", rangeReq.method)
        assertEquals("bytes=0-0", rangeReq.getHeader("Range"))
        assertEquals("identity", rangeReq.getHeader("Accept-Encoding"))
    }

    @Test
    fun `size falls back to Range 0-0 when HEAD returns 405`() {
        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-0/42")
                .setBody("a"),
        )

        reader().use { r ->
            assertEquals(42L, r.size())
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `sequential reads reuse open response and fill across small chunks`() {
        val payload = "0123456789ABCDEF".toByteArray()
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-15/16")
                .setBody(Buffer().write(payload))
                .throttleBody(2, 10, TimeUnit.MILLISECONDS),
        )

        reader().use { r ->
            val first = ByteArray(6)
            assertEquals(6, r.read(0L, 6, first))
            assertArrayEquals("012345".toByteArray(), first)

            val second = ByteArray(6)
            assertEquals(6, r.read(6L, 6, second))
            assertArrayEquals("6789AB".toByteArray(), second)

            val third = ByteArray(8)
            assertEquals(4, r.read(12L, 8, third))
            assertArrayEquals("CDEF".toByteArray(), third.copyOf(4))
        }

        assertEquals(1, server.requestCount)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("bytes=0-", req.getHeader("Range"))
        assertEquals("identity", req.getHeader("Accept-Encoding"))
    }

    @Test
    fun `small forward skip reuses open response and discards gap`() {
        val payload = "ABCDEFGHIJKLMNOPQRSTUVWXYZ".toByteArray()
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-25/26")
                .setBody(Buffer().write(payload)),
        )

        reader().use { r ->
            val first = ByteArray(4)
            assertEquals(4, r.read(0L, 4, first))
            assertArrayEquals("ABCD".toByteArray(), first)

            val skipped = ByteArray(4)
            assertEquals(4, r.read(20L, 4, skipped))
            assertArrayEquals("UVWX".toByteArray(), skipped)
        }

        assertEquals(1, server.requestCount)
    }

    @Test
    fun `large forward skip beyond threshold opens new range request`() {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-${data.lastIndex}/${data.size}")
                .setBody(Buffer().write(data)),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 150000-${data.lastIndex}/${data.size}")
                .setBody(Buffer().write(data, 150_000, data.size - 150_000)),
        )

        reader().use { r ->
            val head = ByteArray(8)
            assertEquals(8, r.read(0L, 8, head))
            assertArrayEquals(data.copyOfRange(0, 8), head)

            val tail = ByteArray(8)
            assertEquals(8, r.read(150_000L, 8, tail))
            assertArrayEquals(data.copyOfRange(150_000, 150_008), tail)
        }

        assertEquals(2, server.requestCount)
        assertEquals("bytes=0-", server.takeRequest().getHeader("Range"))
        assertEquals("bytes=150000-", server.takeRequest().getHeader("Range"))
    }

    @Test
    fun `backward seek closes current stream and opens new range request`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 10-19/20")
                .setBody("KLMNOPQRST"),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 2-19/20")
                .setBody("CDEFGHIJKLMNOPQRST"),
        )

        reader().use { r ->
            val first = ByteArray(4)
            assertEquals(4, r.read(10L, 4, first))
            assertArrayEquals("KLMN".toByteArray(), first)

            val back = ByteArray(4)
            assertEquals(4, r.read(2L, 4, back))
            assertArrayEquals("CDEF".toByteArray(), back)
        }

        assertEquals(2, server.requestCount)
        assertEquals("bytes=10-", server.takeRequest().getHeader("Range"))
        assertEquals("bytes=2-", server.takeRequest().getHeader("Range"))
    }

    @Test
    fun `read at or past end of file returns zero`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Length", "5"),
        )

        reader().use { r ->
            assertEquals(5L, r.size())
            val buf = ByteArray(4)
            assertEquals(0, r.read(5L, 4, buf))
            assertEquals(0, r.read(100L, 4, buf))
        }

        assertEquals(1, server.requestCount)
    }

    @Test
    fun `wrong Content-Range fails without retry`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-9/20")
                .setBody("0123456789"),
        )

        reader().use { r ->
            val buf = ByteArray(4)
            assertThrows(IOException::class.java) {
                r.read(5L, 4, buf)
            }
        }

        assertEquals(1, server.requestCount)
    }

    @Test
    fun `200 status is accepted at offset 0 and rejected at non-zero offset`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("0123456789"),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("0123456789"),
        )

        reader().use { r ->
            val first = ByteArray(4)
            assertEquals(4, r.read(0L, 4, first))
            assertArrayEquals("0123".toByteArray(), first)
        }

        reader().use { r ->
            val buf = ByteArray(4)
            assertThrows(IOException::class.java) {
                r.read(2L, 4, buf)
            }
        }
    }

    @Test
    fun `dropped connection mid-stream retries once from current position`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-9/10")
                .setBody("0123")
                .setHeader("Content-Length", "10")
                .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 4-9/10")
                .setBody("456789"),
        )

        reader().use { r ->
            val buf = ByteArray(10)
            assertEquals(10, r.read(0L, 10, buf))
            assertArrayEquals("0123456789".toByteArray(), buf)
        }

        assertEquals(2, server.requestCount)
        assertEquals("bytes=0-", server.takeRequest().getHeader("Range"))
        assertEquals("bytes=4-", server.takeRequest().getHeader("Range"))
    }

    @Test
    fun `302 and 404 fail without retry`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "https://example.com/other.mov"),
        )
        reader().use { r ->
            val ex =
                assertThrows(RangeReader.HttpStatusException::class.java) {
                    r.read(0L, 4, ByteArray(4))
                }
            assertEquals(302, ex.statusCode)
        }
        assertEquals(1, server.requestCount)

        server.enqueue(MockResponse().setResponseCode(404))
        reader().use { r ->
            val ex =
                assertThrows(RangeReader.HttpStatusException::class.java) {
                    r.read(0L, 4, ByteArray(4))
                }
            assertEquals(404, ex.statusCode)
        }
        assertEquals(2, server.requestCount)

        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "https://example.com/other.mov"),
        )
        reader().use { r ->
            val ex =
                assertThrows(RangeReader.HttpStatusException::class.java) {
                    r.size()
                }
            assertEquals(302, ex.statusCode)
        }
        assertEquals(3, server.requestCount)

        server.enqueue(MockResponse().setResponseCode(404))
        reader().use { r ->
            val ex =
                assertThrows(RangeReader.HttpStatusException::class.java) {
                    r.size()
                }
            assertEquals(404, ex.statusCode)
        }
        assertEquals(4, server.requestCount)
    }

    @Test
    fun `second consecutive IOException fails after single retry`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-9/10")
                .setBody("0123")
                .setHeader("Content-Length", "10")
                .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 4-9/10")
                .setBody("45")
                .setHeader("Content-Length", "6")
                .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END),
        )

        reader().use { r ->
            assertThrows(IOException::class.java) {
                r.read(0L, 10, ByteArray(10))
            }
        }

        assertEquals(2, server.requestCount)
    }

    @Test
    fun `close is idempotent and prevents further reads`() {
        val r = reader()
        r.close()
        r.close()

        assertThrows(IOException::class.java) {
            r.read(0L, 4, ByteArray(4))
        }
        assertThrows(IOException::class.java) {
            r.size()
        }
    }
}
