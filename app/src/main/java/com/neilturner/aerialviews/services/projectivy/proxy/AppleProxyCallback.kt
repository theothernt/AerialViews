package com.neilturner.aerialviews.services.projectivy.proxy

import android.os.Build
import android.os.HandlerThread
import android.os.ProxyFileDescriptorCallback
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.RequiresApi
import timber.log.Timber

@RequiresApi(Build.VERSION_CODES.O)
internal class AppleProxyCallback(
    private val reader: RangeReader,
    private val handlerThread: HandlerThread,
    private val urlForLog: String,
    private val onSizeKnown: ((Long) -> Unit)? = null,
) : ProxyFileDescriptorCallback() {
    override fun onGetSize(): Long =
        try {
            val size = reader.size()
            onSizeKnown?.invoke(size)
            size
        } catch (e: RangeReader.InvalidResponseException) {
            Timber.w(e, "Apple proxy size failed: status=%d offset=%d url=%s", e.statusCode, e.offset, urlForLog)
            throw ErrnoException("onGetSize", OsConstants.EIO, e)
        } catch (e: Exception) {
            Timber.w(e, "Apple proxy size failed: offset=0 url=%s", urlForLog)
            throw ErrnoException("onGetSize", OsConstants.EIO, e)
        }

    override fun onRead(
        offset: Long,
        size: Int,
        data: ByteArray,
    ): Int =
        try {
            reader.read(offset, size, data)
        } catch (e: RangeReader.InvalidResponseException) {
            Timber.w(e, "Apple proxy read failed: status=%d offset=%d url=%s", e.statusCode, e.offset, urlForLog)
            throw ErrnoException("onRead", OsConstants.EIO, e)
        } catch (e: Exception) {
            Timber.w(e, "Apple proxy read failed: offset=%d url=%s", offset, urlForLog)
            throw ErrnoException("onRead", OsConstants.EIO, e)
        }

    override fun onRelease() {
        Timber.i("Apple proxy released: %s", urlForLog)
        try {
            reader.close()
        } catch (e: Exception) {
            Timber.w(e, "Error closing Apple proxy reader for %s", urlForLog)
        } finally {
            handlerThread.quitSafely()
        }
    }
}
