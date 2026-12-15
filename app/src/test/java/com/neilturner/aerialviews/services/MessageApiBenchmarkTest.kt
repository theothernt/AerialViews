package com.neilturner.aerialviews.services

import com.neilturner.aerialviews.data.network.JsonHelper
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.server.testing.testApplication
import kotlinx.serialization.decodeFromString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.util.Locale

private const val WARMUP_ITERATIONS = 50
private const val MEASURED_ITERATIONS = 500
private const val SAMPLE_MESSAGE = """{"text":"Now boarding at gate 12","duration":5,"textSize":24,"textWeight":400}"""

/**
 * Timing benchmark for the message API request path, run as a normal JVM unit test so the numbers
 * appear in the test log. It uses Ktor's in-process test engine, not the CIO socket, so it measures
 * the route work (JSON decode, validation, callback, JSON response) without TCP overhead. There is
 * no pass/fail threshold because shared CI machines are not stable enough for one.
 */
internal class MessageApiBenchmarkTest {
    @Test
    @DisplayName("benchmark: POST /message/1 through the Ktor test engine")
    fun `benchmark message request path`() =
        testApplication {
            var received = 0
            application { messageApiModule(onMessageReceived = { received++ }) }
            val client = createClient {}

            suspend fun postOnce() {
                val response =
                    client.post("/message/1") {
                        setBody(TextContent(SAMPLE_MESSAGE, ContentType.Application.Json))
                    }
                assertEquals(HttpStatusCode.OK, response.status)
                response.bodyAsText()
            }

            repeat(WARMUP_ITERATIONS) { postOnce() }
            received = 0

            val nanos = LongArray(MEASURED_ITERATIONS)
            repeat(MEASURED_ITERATIONS) { index ->
                val start = System.nanoTime()
                postOnce()
                nanos[index] = System.nanoTime() - start
            }
            assertEquals(MEASURED_ITERATIONS, received)

            nanos.sort()
            val totalMs = nanos.sumOf { it } / 1_000_000.0
            val averageUs = nanos.average() / 1_000.0
            val p95Us = nanos[(MEASURED_ITERATIONS * 95) / 100] / 1_000.0
            val maxUs = nanos.last() / 1_000.0
            println(
                String.format(
                    Locale.US,
                    "BENCHMARK message API route (test engine): %d requests in %.2f ms, avg %.1f us, p95 %.1f us, max %.1f us",
                    MEASURED_ITERATIONS,
                    totalMs,
                    averageUs,
                    p95Us,
                    maxUs,
                ),
            )
        }

    @Test
    @DisplayName("benchmark: JSON decode of a message request")
    fun `benchmark message decode`() {
        val decoded = JsonHelper.json.decodeFromString<MessageRequest>(SAMPLE_MESSAGE)
        assertEquals("Now boarding at gate 12", decoded.text)

        repeat(WARMUP_ITERATIONS * 10) {
            val request = JsonHelper.json.decodeFromString<MessageRequest>(SAMPLE_MESSAGE)
            if (request.text == null) error("warmup decode failed")
        }

        val iterations = MEASURED_ITERATIONS * 10
        val nanos = LongArray(iterations)
        var last: MessageRequest? = null
        repeat(iterations) { index ->
            val start = System.nanoTime()
            last = JsonHelper.json.decodeFromString<MessageRequest>(SAMPLE_MESSAGE)
            nanos[index] = System.nanoTime() - start
        }
        assertEquals("Now boarding at gate 12", last?.text)

        nanos.sort()
        val averageUs = nanos.average() / 1_000.0
        val p95Us = nanos[(iterations * 95) / 100] / 1_000.0
        val maxUs = nanos.last() / 1_000.0
        println(
            String.format(
                Locale.US,
                "BENCHMARK message API JSON decode: %d decodes, avg %.2f us, p95 %.2f us, max %.2f us",
                iterations,
                averageUs,
                p95Us,
                maxUs,
            ),
        )
    }
}
