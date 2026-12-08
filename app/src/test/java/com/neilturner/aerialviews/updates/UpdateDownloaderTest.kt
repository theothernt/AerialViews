package com.neilturner.aerialviews.updates

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

internal class UpdateDownloaderTest {
    private lateinit var server: MockWebServer
    private lateinit var directory: File

    private val downloader = UpdateDownloader(client = OkHttpClient(), availableBytes = { Long.MAX_VALUE })

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        directory = Files.createTempDirectory("update-download").toFile()
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
        directory.deleteRecursively()
    }

    @Test
    fun `the file is downloaded and progress is reported`() =
        runTest {
            val body = ByteArray(2 * 1024 * 1024) { (it % 251).toByte() }
            server.enqueue(MockResponse().setBody(Buffer().write(body)))
            val target = File(directory, "aerial-views-1.9.2.apk")
            val progress = mutableListOf<Pair<Long, Long>>()

            val result =
                downloader.download(server.url("/apk").toString(), target) { read, total ->
                    progress += read to total
                }

            assertTrue(result.isSuccess)
            assertEquals(body.size.toLong(), target.length())
            assertFalse(partialFile(target).exists())
            assertTrue(progress.isNotEmpty())
            assertEquals(body.size.toLong() to body.size.toLong(), progress.last())
            assertTrue(progress.zipWithNext().all { (earlier, later) -> later.first >= earlier.first })
        }

    @Test
    fun `a redirect is followed`() =
        runTest {
            val body = ByteArray(1024)
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/final.apk"))
            server.enqueue(MockResponse().setBody(Buffer().write(body)))
            val target = File(directory, "update.apk")

            val result = downloader.download(server.url("/start.apk").toString(), target)

            assertTrue(result.isSuccess)
            assertEquals(body.size.toLong(), target.length())
        }

    @Test
    fun `a failed response leaves nothing behind`() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(404))
            val target = File(directory, "update.apk")

            val result = downloader.download(server.url("/apk").toString(), target)

            assertTrue(result.isFailure)
            assertFalse(target.exists())
            assertFalse(partialFile(target).exists())
        }

    @Test
    fun `cancelling removes the partial file`() =
        runTest {
            val body = ByteArray(512 * 1024)
            server.enqueue(
                MockResponse()
                    .setBody(Buffer().write(body))
                    .throttleBody(1024, 50, TimeUnit.MILLISECONDS),
            )
            val target = File(directory, "update.apk")
            val started = CompletableDeferred<Unit>()

            val job =
                launch {
                    downloader.download(server.url("/apk").toString(), target) { _, _ ->
                        started.complete(Unit)
                    }
                }
            started.await()
            job.cancel()
            job.join()

            assertFalse(target.exists())
            assertFalse(partialFile(target).exists())
        }

    @Test
    fun `only https github hosts are allowed`() {
        assertTrue(UpdateDownloader.isAllowed("https://github.com/theothernt/AerialViews/releases/download/1.9.0/a.apk".toHttpUrl()))
        assertTrue(UpdateDownloader.isAllowed("https://objects.githubusercontent.com/a".toHttpUrl()))
        assertTrue(UpdateDownloader.isAllowed("https://release-assets.githubusercontent.com/a".toHttpUrl()))
        assertFalse(UpdateDownloader.isAllowed("http://github.com/a".toHttpUrl()))
        assertFalse(UpdateDownloader.isAllowed("https://example.com/a".toHttpUrl()))
    }

    @Test
    fun `twice the download size must be free`() {
        val small = UpdateDownloader(client = OkHttpClient(), availableBytes = { 100L })

        assertTrue(small.hasEnoughSpace(directory, 40L))
        assertFalse(small.hasEnoughSpace(directory, 60L))
    }

    @Test
    fun `an unreadable path does not block or crash the update`() {
        val broken = UpdateDownloader(client = OkHttpClient(), availableBytes = { throw IllegalArgumentException("Invalid path") })

        assertTrue(broken.hasEnoughSpace(File(directory, "missing"), 1024L))
    }

    private fun partialFile(target: File) = File(target.parentFile, "${target.name}.part")
}
