package com.neilturner.aerialviews.data.screensaver.adb

import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.delay
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds

/**
 * Reads an ADB `shell:` stream until it goes quiet or closes.
 *
 * libadb never calls `setSoTimeout` on the socket, so a plain blocking read can hang forever.
 * Polling `available()` with `delay()` instead keeps the loop cancellable and bounds it by a
 * wall-clock deadline, which a cycle counter does not: a slow command is bounded by how long it
 * stays silent, not by how many times we happened to poll.
 *
 * A command that prints nothing — `settings put`, for one — leaves `adbd` with nothing to send, and
 * it closes the stream as soon as the command finishes. That surfaces as an IOException from
 * `available()`, so it is treated as the end of the output rather than a failure.
 */
internal suspend fun AdbStream.readUntilQuiet(
    quietTimeoutMillis: Long = DEFAULT_QUIET_TIMEOUT_MILLIS,
    pollIntervalMillis: Long = DEFAULT_POLL_INTERVAL_MILLIS,
): String {
    val buffer = ByteArray(READ_BUFFER_SIZE_BYTES)
    val output = StringBuilder()
    var deadline = System.nanoTime() + quietTimeoutMillis * NANOS_PER_MILLI

    while (true) {
        val available =
            try {
                available()
            } catch (_: IOException) {
                break
            }

        when {
            available > 0 -> {
                val read =
                    try {
                        read(buffer, 0, minOf(available, buffer.size))
                    } catch (_: IOException) {
                        break
                    }
                if (read <= 0) break
                output.append(String(buffer, 0, read, Charsets.UTF_8))
                // Output is still arriving, so give the command another window.
                deadline = System.nanoTime() + quietTimeoutMillis * NANOS_PER_MILLI
            }

            System.nanoTime() >= deadline -> {
                break
            }

            else -> {
                delay(pollIntervalMillis.milliseconds)
            }
        }
    }

    return output.toString().trim()
}

internal const val DEFAULT_QUIET_TIMEOUT_MILLIS = 3_000L
private const val DEFAULT_POLL_INTERVAL_MILLIS = 25L
private const val READ_BUFFER_SIZE_BYTES = 4_096
private const val NANOS_PER_MILLI = 1_000_000L
