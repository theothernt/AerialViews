package com.neilturner.aerialviews.updates

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

internal class UpdateRepositoryTest {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun stopServer() {
        server.shutdown()
    }

    @Test
    fun `a list of releases is parsed`() =
        runTest {
            server.enqueue(MockResponse().setBody("""[{"tag_name":"1.9.0","assets":[]}]"""))

            val result = repository().fetchReleases()

            val success = assertInstanceOf(ReleasesResult.Success::class.java, result)
            assertEquals("1.9.0", success.releases.single().tagName)
        }

    @Test
    fun `an empty list is not an error`() =
        runTest {
            server.enqueue(MockResponse().setBody("[]"))

            val success = assertInstanceOf(ReleasesResult.Success::class.java, repository().fetchReleases())

            assertTrue(success.releases.isEmpty())
        }

    @Test
    fun `the github headers are sent`() =
        runTest {
            server.enqueue(MockResponse().setBody("[]"))

            repository().fetchReleases()

            val request = server.takeRequest()
            assertEquals("application/vnd.github+json", request.getHeader("Accept"))
            assertEquals("2022-11-28", request.getHeader("X-GitHub-Api-Version"))
            assertTrue(request.getHeader("User-Agent")?.startsWith("AerialViews/") == true)
            assertNull(request.getHeader("If-None-Match"))
        }

    @Test
    fun `a stored etag is sent and a new one is kept`() =
        runTest {
            server.enqueue(MockResponse().setBody("[]").setHeader("ETag", "\"abc123\""))
            var stored: String? = null

            repository(etag = "\"old\"", onEtag = { stored = it }).fetchReleases()

            assertEquals("\"old\"", server.takeRequest().getHeader("If-None-Match"))
            assertEquals("\"abc123\"", stored)
        }

    @Test
    fun `an unchanged response is reported as not modified`() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(304))

            assertEquals(ReleasesResult.NotModified, repository().fetchReleases())
        }

    @Test
    fun `a rate limited response reports when to retry`() =
        runTest {
            server.enqueue(
                MockResponse()
                    .setResponseCode(403)
                    .setHeader("X-RateLimit-Reset", "1700000000"),
            )

            val result = repository().fetchReleases()

            assertEquals(ReleasesResult.RateLimited(1700000000000L), result)
        }

    @Test
    fun `a rate limited response without a reset header is still rate limited`() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(429))

            assertEquals(ReleasesResult.RateLimited(0L), repository().fetchReleases())
        }

    @Test
    fun `a server error is an error`() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(500))

            val result = repository().fetchReleases()

            assertInstanceOf(ReleasesResult.Error::class.java, result)
        }

    @Test
    fun `malformed json is an error`() =
        runTest {
            server.enqueue(MockResponse().setBody("not json"))

            assertInstanceOf(ReleasesResult.Error::class.java, repository().fetchReleases())
        }

    private fun repository(
        etag: String? = null,
        onEtag: (String) -> Unit = {},
    ) = UpdateRepository(
        url = server.url("/releases").toString(),
        etag = etag,
        onEtagChanged = onEtag,
    )
}
