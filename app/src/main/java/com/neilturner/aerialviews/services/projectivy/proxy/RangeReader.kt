package com.neilturner.aerialviews.services.projectivy.proxy

import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.math.min

class RangeReader(
    private val callFactory: Call.Factory,
    private val url: HttpUrl,
    private val maxSkipBytes: Long = DEFAULT_MAX_SKIP_BYTES,
) : Closeable {
    private val stateLock = Any()

    @Volatile
    private var closed = false

    private var activeCall: Call? = null
    private var activeResponse: Response? = null
    private var activeStream: InputStream? = null

    private var streamOffset: Long = 0L
    private var streamEndOffset: Long = -1L
    private var cachedSize: Long = -1L

    fun size(): Long {
        if (closed) throw IOException("RangeReader is closed")
        val known = cachedSize
        if (known >= 0L) return known

        val headSize = tryHeadSize()
        if (headSize != null) {
            cachedSize = headSize
            return headSize
        }

        val rangeSize = fetchSizeViaRangeFallback()
        cachedSize = rangeSize
        return rangeSize
    }

    fun read(
        offset: Long,
        length: Int,
        buffer: ByteArray,
    ): Int {
        require(offset >= 0L) { "offset must be non-negative: $offset" }
        require(length >= 0) { "length must be non-negative: $length" }
        require(length <= buffer.size) { "length ($length) exceeds buffer size (${buffer.size})" }

        if (closed) throw IOException("RangeReader is closed")
        if (length == 0) return 0

        val knownSize = cachedSize
        if (knownSize >= 0L && offset >= knownSize) return 0

        var totalRead = 0
        var retried = false

        while (true) {
            if (closed) throw IOException("RangeReader is closed")

            val targetLength =
                if (cachedSize >= 0L) {
                    min(length.toLong(), cachedSize - offset).toInt()
                } else {
                    length
                }
            if (targetLength <= totalRead) {
                return totalRead
            }

            val currentOffset = offset + totalRead
            try {
                val hasData = ensureStreamAt(currentOffset)
                if (!hasData) {
                    return totalRead
                }

                val stream = activeStream ?: throw IOException("Stream unexpectedly null at $currentOffset")
                val bytesRead = stream.read(buffer, totalRead, targetLength - totalRead)
                if (bytesRead > 0) {
                    totalRead += bytesRead
                    streamOffset += bytesRead
                    if (totalRead >= targetLength) {
                        return totalRead
                    }
                } else if (bytesRead == -1) {
                    if (isAtTrueEndOfFile()) {
                        if (cachedSize < 0L && streamEndOffset < 0L) {
                            cachedSize = streamOffset
                        }
                        closeStream()
                        return totalRead
                    }
                    throw EOFException("Unexpected end of stream at $streamOffset")
                }
            } catch (e: InvalidResponseException) {
                closeStream()
                throw e
            } catch (e: IOException) {
                closeStream()
                if (closed || retried) {
                    throw e
                }
                retried = true
            }
        }
    }

    override fun close() {
        val callToCancel: Call?
        val responseToClose: Response?
        synchronized(stateLock) {
            if (closed) return
            closed = true
            callToCancel = activeCall
            responseToClose = activeResponse
            activeCall = null
            activeResponse = null
            activeStream = null
        }
        callToCancel?.cancel()
        closeQuietly(responseToClose)
    }

    private fun tryHeadSize(): Long? {
        val request =
            Request
                .Builder()
                .url(url)
                .head()
                .header(HEADER_ACCEPT_ENCODING, IDENTITY_ENCODING)
                .build()

        executeTracked(request).use { response ->
            val code = response.code
            if (code in 300..399 || code == 404) {
                throw HttpStatusException(code, 0L, "HEAD failed with HTTP $code")
            }
            if (!response.isSuccessful) {
                return null
            }
            val contentLength = response.header(HEADER_CONTENT_LENGTH)?.trim()?.toLongOrNull()
            return contentLength?.takeIf { it >= 0L }
        }
    }

    private fun fetchSizeViaRangeFallback(): Long {
        val request =
            Request
                .Builder()
                .url(url)
                .get()
                .header(HEADER_RANGE, "bytes=0-0")
                .header(HEADER_ACCEPT_ENCODING, IDENTITY_ENCODING)
                .build()

        executeTracked(request).use { response ->
            val code = response.code
            val contentRangeHeader = response.header(HEADER_CONTENT_RANGE)
            val parsed = parseContentRange(contentRangeHeader)

            if (code == 416 && parsed != null && parsed.isUnsatisfied && parsed.total == 0L) {
                return 0L
            }
            if (code != 206) {
                throw HttpStatusException(code, 0L, "Size fallback expected HTTP 206, got $code")
            }
            if (parsed == null || parsed.isUnsatisfied || parsed.start != 0L || parsed.total == null) {
                throw InvalidResponseException(
                    code,
                    0L,
                    "Invalid Content-Range '$contentRangeHeader' in size fallback",
                )
            }
            return parsed.total
        }
    }

    private fun ensureStreamAt(requestedOffset: Long): Boolean {
        val existingStream = activeStream
        if (existingStream != null) {
            if (requestedOffset == streamOffset) {
                if (streamEndOffset < 0L || requestedOffset < streamEndOffset) {
                    return true
                }
                closeStream()
            } else if (requestedOffset > streamOffset && requestedOffset - streamOffset <= maxSkipBytes) {
                val reachedTarget = discardFromStream(existingStream, requestedOffset)
                if (reachedTarget) {
                    if (streamEndOffset < 0L || requestedOffset < streamEndOffset) {
                        return true
                    }
                    closeStream()
                } else {
                    return false
                }
            } else {
                closeStream()
            }
        }

        return openStreamAt(requestedOffset)
    }

    private fun discardFromStream(
        stream: InputStream,
        targetOffset: Long,
    ): Boolean {
        val scratch = ByteArray(SKIP_BUFFER_SIZE)
        while (streamOffset < targetOffset) {
            if (closed) throw IOException("RangeReader is closed")
            val remaining = (targetOffset - streamOffset).toInt().coerceAtMost(scratch.size)
            val n = stream.read(scratch, 0, remaining)
            if (n > 0) {
                streamOffset += n
            } else if (n == -1) {
                if (isAtTrueEndOfFile()) {
                    if (cachedSize < 0L && streamEndOffset < 0L) {
                        cachedSize = streamOffset
                    }
                    closeStream()
                    return false
                }
                throw EOFException("Unexpected end of stream while skipping at $streamOffset")
            }
        }
        return true
    }

    private fun openStreamAt(requestedOffset: Long): Boolean {
        val request =
            Request
                .Builder()
                .url(url)
                .get()
                .header(HEADER_RANGE, "bytes=$requestedOffset-")
                .header(HEADER_ACCEPT_ENCODING, IDENTITY_ENCODING)
                .build()

        val call = createTrackedCall(request)
        val response =
            try {
                call.execute()
            } catch (e: IOException) {
                clearTrackedCall(call)
                throw e
            }

        try {
            val code = response.code
            when (code) {
                206 -> {
                    val header = response.header(HEADER_CONTENT_RANGE)
                    val parsed = parseContentRange(header)
                    if (parsed == null || parsed.isUnsatisfied || parsed.start != requestedOffset) {
                        throw InvalidResponseException(
                            code,
                            requestedOffset,
                            "Invalid Content-Range '$header' for requested offset $requestedOffset",
                        )
                    }
                    if (parsed.total != null) {
                        if (cachedSize >= 0L && cachedSize != parsed.total) {
                            throw InvalidResponseException(
                                code,
                                requestedOffset,
                                "Content-Range total ${parsed.total} mismatches cached size $cachedSize",
                            )
                        }
                        cachedSize = parsed.total
                    }
                    streamEndOffset = parsed.end + 1L
                }

                200 -> {
                    if (requestedOffset != 0L) {
                        throw InvalidResponseException(
                            code,
                            requestedOffset,
                            "Expected HTTP 206 for offset $requestedOffset, got 200",
                        )
                    }
                    val contentLength = response.header(HEADER_CONTENT_LENGTH)?.trim()?.toLongOrNull()
                    if (contentLength != null && contentLength >= 0L) {
                        if (cachedSize >= 0L && cachedSize != contentLength) {
                            throw InvalidResponseException(
                                code,
                                requestedOffset,
                                "Content-Length $contentLength mismatches cached size $cachedSize",
                            )
                        }
                        cachedSize = contentLength
                        streamEndOffset = contentLength
                    } else {
                        streamEndOffset = -1L
                    }
                    if (cachedSize == 0L) {
                        response.close()
                        clearTrackedCall(call)
                        return false
                    }
                }

                416 -> {
                    val parsed = parseContentRange(response.header(HEADER_CONTENT_RANGE))
                    if (parsed != null && parsed.isUnsatisfied && parsed.total != null && requestedOffset >= parsed.total) {
                        cachedSize = parsed.total
                        response.close()
                        clearTrackedCall(call)
                        return false
                    }
                    throw HttpStatusException(code, requestedOffset, "Unexpected HTTP 416 at offset $requestedOffset")
                }

                else -> {
                    throw HttpStatusException(code, requestedOffset, "Unexpected HTTP $code at offset $requestedOffset")
                }
            }

            val stream = response.body.byteStream()
            synchronized(stateLock) {
                if (closed) {
                    response.close()
                    activeCall = null
                    throw IOException("RangeReader is closed")
                }
                activeCall = call
                activeResponse = response
                activeStream = stream
                streamOffset = requestedOffset
            }
            return true
        } catch (t: Throwable) {
            closeQuietly(response)
            clearTrackedCall(call)
            throw t
        }
    }

    private fun isAtTrueEndOfFile(): Boolean {
        val knownSize = cachedSize
        if (knownSize >= 0L) {
            return streamOffset >= knownSize
        }
        return streamEndOffset < 0L
    }

    private fun createTrackedCall(request: Request): Call {
        val call = callFactory.newCall(request)
        synchronized(stateLock) {
            if (closed) {
                call.cancel()
                throw IOException("RangeReader is closed")
            }
            activeCall = call
        }
        return call
    }

    private fun clearTrackedCall(call: Call) {
        synchronized(stateLock) {
            if (activeCall === call) {
                activeCall = null
            }
        }
    }

    private fun executeTracked(request: Request): Response {
        val call = createTrackedCall(request)
        return try {
            val response = call.execute()
            synchronized(stateLock) {
                if (closed) {
                    response.close()
                    if (activeCall === call) activeCall = null
                    throw IOException("RangeReader is closed")
                }
            }
            response
        } finally {
            clearTrackedCall(call)
        }
    }

    private fun closeStream() {
        val callToCancel: Call?
        val responseToClose: Response?
        synchronized(stateLock) {
            callToCancel = activeCall
            responseToClose = activeResponse
            activeCall = null
            activeResponse = null
            activeStream = null
            streamOffset = 0L
            streamEndOffset = -1L
        }
        callToCancel?.cancel()
        closeQuietly(responseToClose)
    }

    private fun closeQuietly(response: Response?) {
        try {
            response?.close()
        } catch (_: Exception) {
        }
    }

    open class InvalidResponseException(
        val statusCode: Int,
        val offset: Long,
        message: String,
    ) : IOException(message)

    class HttpStatusException(
        statusCode: Int,
        offset: Long,
        message: String,
    ) : InvalidResponseException(statusCode, offset, message)

    internal data class ContentRange(
        val start: Long,
        val end: Long,
        val total: Long?,
        val isUnsatisfied: Boolean = false,
    )

    companion object {
        const val DEFAULT_MAX_SKIP_BYTES = 128L * 1024L

        private const val CONNECT_TIMEOUT_SECONDS = 15L
        private const val READ_TIMEOUT_SECONDS = 30L
        private const val SKIP_BUFFER_SIZE = 8192

        private const val HEADER_ACCEPT_ENCODING = "Accept-Encoding"
        private const val HEADER_CONTENT_LENGTH = "Content-Length"
        private const val HEADER_CONTENT_RANGE = "Content-Range"
        private const val HEADER_RANGE = "Range"
        private const val IDENTITY_ENCODING = "identity"

        val sharedClient: OkHttpClient by lazy {
            OkHttpClient
                .Builder()
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(0L, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }

        internal fun parseContentRange(header: String?): ContentRange? {
            if (header.isNullOrBlank()) return null
            val trimmed = header.trim()
            if (!trimmed.startsWith("bytes ", ignoreCase = true)) return null
            val spec = trimmed.substring(6).trim()
            val slashIndex = spec.indexOf('/')
            if (slashIndex <= 0 || slashIndex != spec.lastIndexOf('/')) return null

            val rangePart = spec.substring(0, slashIndex).trim()
            val totalPart = spec.substring(slashIndex + 1).trim()
            if (rangePart.isEmpty() || totalPart.isEmpty()) return null

            if (rangePart == "*") {
                val total = totalPart.toLongOrNull()?.takeIf { it >= 0L } ?: return null
                return ContentRange(start = -1L, end = -1L, total = total, isUnsatisfied = true)
            }

            val dashIndex = rangePart.indexOf('-')
            if (dashIndex <= 0 || dashIndex != rangePart.lastIndexOf('-')) return null

            val start = rangePart.substring(0, dashIndex).trim().toLongOrNull() ?: return null
            val end = rangePart.substring(dashIndex + 1).trim().toLongOrNull() ?: return null
            if (start < 0L || end < start) return null

            val total =
                if (totalPart == "*") {
                    null
                } else {
                    totalPart.toLongOrNull()?.takeIf { it > end } ?: return null
                }

            return ContentRange(start = start, end = end, total = total, isUnsatisfied = false)
        }
    }
}
