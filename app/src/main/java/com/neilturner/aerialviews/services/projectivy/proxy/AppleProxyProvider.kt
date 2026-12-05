package com.neilturner.aerialviews.services.projectivy.proxy

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import okhttp3.HttpUrl
import timber.log.Timber
import java.io.FileNotFoundException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class AppleProxyProvider : ContentProvider() {
    internal var proxyOpener: ((Context, Int, ProxyFileDescriptorCallback, Handler) -> ParcelFileDescriptor)? = null

    override fun onCreate(): Boolean = true

    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            throw FileNotFoundException("Proxy file descriptors require API 26+")
        }
        if (mode != READ_ONLY_MODE) {
            throw FileNotFoundException("Unsupported mode '$mode' for $uri")
        }
        val upstreamUrl =
            AppleProxyUri.toUpstreamUrl(uri)
                ?: throw FileNotFoundException("Invalid Apple proxy URI: $uri")

        val ctx = context ?: throw FileNotFoundException("Missing provider context")
        return openProxyDescriptor(ctx, uri, upstreamUrl)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun openProxyDescriptor(
        ctx: Context,
        uri: Uri,
        upstreamUrl: HttpUrl,
    ): ParcelFileDescriptor {
        val urlKey = upstreamUrl.toString()
        val handlerThread = HandlerThread("apple-proxy-${threadCounter.incrementAndGet()}")
        var reader: RangeReader? = null
        var opened = false
        try {
            handlerThread.start()
            val looper =
                handlerThread.looper
                    ?: throw FileNotFoundException("Failed to initialize proxy handler thread")
            val handler = Handler(looper)
            val newReader = RangeReader(RangeReader.sharedClient, upstreamUrl)
            reader = newReader
            val callback =
                AppleProxyCallback(
                    reader = newReader,
                    handlerThread = handlerThread,
                    urlForLog = urlKey,
                    onSizeKnown = { size -> cacheKnownSize(urlKey, size) },
                )
            val opener = proxyOpener ?: ::openWithStorageManager
            val descriptor =
                opener(
                    ctx,
                    ParcelFileDescriptor.MODE_READ_ONLY,
                    callback,
                    handler,
                )
            opened = true
            Timber.i("Apple proxy opened: %s", urlKey)
            return descriptor
        } catch (e: FileNotFoundException) {
            Timber.w(e, "Apple proxy open failed for %s", urlKey)
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Apple proxy open failed for %s", urlKey)
            throw FileNotFoundException("Failed to open Apple proxy descriptor for $uri").apply {
                initCause(e)
            }
        } finally {
            if (!opened) {
                try {
                    reader?.close()
                } catch (_: Exception) {
                }
                handlerThread.quitSafely()
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun openWithStorageManager(
        ctx: Context,
        modeFlags: Int,
        callback: ProxyFileDescriptorCallback,
        handler: Handler,
    ): ParcelFileDescriptor {
        val storageManager =
            ctx.getSystemService(StorageManager::class.java)
                ?: throw FileNotFoundException("StorageManager unavailable")
        return storageManager.openProxyFileDescriptor(modeFlags, callback, handler)
    }

    override fun getType(uri: Uri): String? =
        if (AppleProxyUri.toUpstreamUrl(uri) != null) {
            MIME_TYPE_QUICKTIME
        } else {
            null
        }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val upstreamUrl = AppleProxyUri.toUpstreamUrl(uri) ?: return null
        val columns = projection ?: DEFAULT_PROJECTION
        val displayName = upstreamUrl.pathSegments.lastOrNull()
        val knownSize = knownSizes[upstreamUrl.toString()]

        return MatrixCursor(columns, 1).apply {
            val row = newRow()
            for (column in columns) {
                when (column) {
                    OpenableColumns.DISPLAY_NAME -> row.add(displayName)
                    OpenableColumns.SIZE -> row.add(knownSize)
                    else -> row.add(null)
                }
            }
        }
    }

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = throw UnsupportedOperationException("Insert is not supported")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("Update is not supported")

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("Delete is not supported")

    internal companion object {
        private const val READ_ONLY_MODE = "r"
        private const val MIME_TYPE_QUICKTIME = "video/quicktime"
        private const val MAX_CACHED_SIZES = 256
        private val DEFAULT_PROJECTION = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)

        private val threadCounter = AtomicInteger(0)

        private val knownSizes =
            Collections.synchronizedMap(
                object : LinkedHashMap<String, Long>(64, 0.75f, true) {
                    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>): Boolean = size > MAX_CACHED_SIZES
                },
            )

        internal fun cacheKnownSize(
            urlKey: String,
            size: Long,
        ) {
            if (size >= 0L) {
                knownSizes[urlKey] = size
            }
        }

        internal fun clearKnownSizes() {
            knownSizes.clear()
        }
    }
}
