package com.neilturner.aerialviews.services.projectivy.proxy

import android.os.HandlerThread
import android.system.ErrnoException
import android.system.OsConstants
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppleProxyCallbackTest {
    private val testUrl = "https://sylvan.apple.com/itunes-assets/clip.mov".toHttpUrl()

    @Test
    fun `onGetSize delegates to RangeReader and reports size`() {
        val reader =
            RangeReader(
                callFactory =
                    fakeCallFactory { request ->
                        Response
                            .Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("Content-Length", "4096")
                            .body(ByteArray(0).toResponseBody("video/quicktime".toMediaType()))
                            .build()
                    },
                url = testUrl,
            )
        val thread = HandlerThread("apple-proxy-test-size").apply { start() }
        var reportedSize = -1L

        val callback =
            AppleProxyCallback(
                reader = reader,
                handlerThread = thread,
                urlForLog = testUrl.toString(),
                onSizeKnown = { reportedSize = it },
            )

        try {
            assertEquals(4096L, callback.onGetSize())
            assertEquals(4096L, reportedSize)
        } finally {
            callback.onRelease()
            thread.join(2000)
        }
    }

    @Test
    fun `onGetSize converts exceptions to ErrnoException EIO`() {
        val thread = HandlerThread("apple-proxy-test-size-err").apply { start() }
        try {
            val http404Reader =
                RangeReader(
                    callFactory =
                        fakeCallFactory { request ->
                            Response
                                .Builder()
                                .request(request)
                                .protocol(Protocol.HTTP_1_1)
                                .code(404)
                                .message("Not Found")
                                .body(ByteArray(0).toResponseBody(null))
                                .build()
                        },
                    url = testUrl,
                )
            val httpCallback = AppleProxyCallback(http404Reader, thread, testUrl.toString())
            val httpError =
                assertThrows(ErrnoException::class.java) {
                    httpCallback.onGetSize()
                }
            assertEquals(OsConstants.EIO, httpError.errno)

            val runtimeReader =
                RangeReader(
                    callFactory = Call.Factory { throw IllegalStateException("unexpected") },
                    url = testUrl,
                )
            val runtimeCallback = AppleProxyCallback(runtimeReader, thread, testUrl.toString())
            val runtimeError =
                assertThrows(ErrnoException::class.java) {
                    runtimeCallback.onGetSize()
                }
            assertEquals(OsConstants.EIO, runtimeError.errno)
        } finally {
            thread.quitSafely()
            thread.join(2000)
        }
    }

    @Test
    fun `onRead delegates to RangeReader and converts failures to ErrnoException EIO`() {
        val thread = HandlerThread("apple-proxy-test-read").apply { start() }
        try {
            val payload = "0123456789ABCDEF".toByteArray()
            val okReader =
                RangeReader(
                    callFactory =
                        fakeCallFactory { request ->
                            Response
                                .Builder()
                                .request(request)
                                .protocol(Protocol.HTTP_1_1)
                                .code(206)
                                .message("Partial Content")
                                .header("Content-Range", "bytes 0-15/16")
                                .body(payload.toResponseBody("video/quicktime".toMediaType()))
                                .build()
                        },
                    url = testUrl,
                )
            val okCallback = AppleProxyCallback(okReader, thread, testUrl.toString())
            val buffer = ByteArray(8)
            assertEquals(8, okCallback.onRead(0L, 8, buffer))
            assertArrayEquals("01234567".toByteArray(), buffer)
            okReader.close()

            val ioReader =
                RangeReader(
                    callFactory = fakeCallFactory { throw IOException("socket closed") },
                    url = testUrl,
                )
            val ioCallback = AppleProxyCallback(ioReader, thread, testUrl.toString())
            val ioError =
                assertThrows(ErrnoException::class.java) {
                    ioCallback.onRead(20L, 8, buffer)
                }
            assertEquals(OsConstants.EIO, ioError.errno)

            val runtimeReader =
                RangeReader(
                    callFactory = Call.Factory { throw RuntimeException("boom") },
                    url = testUrl,
                )
            val runtimeCallback = AppleProxyCallback(runtimeReader, thread, testUrl.toString())
            val runtimeError =
                assertThrows(ErrnoException::class.java) {
                    runtimeCallback.onRead(30L, 8, buffer)
                }
            assertEquals(OsConstants.EIO, runtimeError.errno)
        } finally {
            thread.quitSafely()
            thread.join(2000)
        }
    }

    @Test
    fun `onRelease closes reader and quits HandlerThread`() {
        val reader =
            RangeReader(
                callFactory = Call.Factory { throw AssertionError("Should not execute") },
                url = testUrl,
            )
        val thread = HandlerThread("apple-proxy-test-release").apply { start() }

        val callback = AppleProxyCallback(reader, thread, testUrl.toString())
        callback.onRelease()
        thread.join(2000)

        assertFalse(thread.isAlive)
        assertThrows(IOException::class.java) {
            reader.read(0L, 4, ByteArray(4))
        }
    }

    private fun fakeCallFactory(executeBlock: (Request) -> Response): Call.Factory =
        OkHttpClient
            .Builder()
            .addInterceptor { chain -> executeBlock(chain.request()) }
            .build()
}
