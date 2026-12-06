package com.neilturner.aerialviews.services.projectivy.proxy

import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.FileNotFoundException
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppleProxyProviderTest {
    private lateinit var context: Context
    private lateinit var provider: AppleProxyProvider

    private val validUrl = "https://sylvan.apple.com/itunes-assets/Aerials116/v4/clip_4K.mov"
    private val validUri: Uri by lazy { AppleProxyUri.toProxyUri(validUrl)!!.toUri() }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AppleProxyProvider.clearKnownSizes()
        provider = createProvider(context)
    }

    @After
    fun tearDown() {
        AppleProxyProvider.clearKnownSizes()
    }

    private fun createProvider(ctx: Context): AppleProxyProvider {
        val info =
            ProviderInfo().apply {
                authority = AppleProxyUri.AUTHORITY
                exported = true
            }
        return AppleProxyProvider().apply {
            attachInfo(ctx, info)
        }
    }

    @Test
    fun `onCreate succeeds with no initialization work`() {
        assertTrue(AppleProxyProvider().onCreate())
    }

    @Test
    fun `getType returns video quicktime for valid URI and null for invalid URIs`() {
        assertEquals("video/quicktime", provider.getType(validUri))
        assertNull(provider.getType("content://other.authority/itunes-assets/clip.mov".toUri()))
        assertNull(provider.getType("content://${AppleProxyUri.AUTHORITY}/itunes-assets/preview.png".toUri()))
        assertNull(provider.getType("content://${AppleProxyUri.AUTHORITY}/itunes-assets/../clip.mov".toUri()))
    }

    @Test
    fun `query returns display name and null size when unknown without network calls`() {
        provider.query(validUri, null, null, null, null).use { cursor ->
            assertNotNull(cursor)
            assertTrue(cursor!!.moveToFirst())
            val nameIdx = cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)
            assertEquals("clip_4K.mov", cursor.getString(nameIdx))
            assertTrue(cursor.isNull(sizeIdx))
        }
    }

    @Test
    fun `query returns cached size once known and honors custom projection`() {
        AppleProxyProvider.cacheKnownSize(validUrl, 99_887_766L)

        provider.query(validUri, arrayOf(OpenableColumns.SIZE), null, null, null).use { cursor ->
            assertNotNull(cursor)
            assertEquals(1, cursor!!.columnCount)
            assertTrue(cursor.moveToFirst())
            assertEquals(99_887_766L, cursor.getLong(0))
        }

        assertNull(provider.query("content://${AppleProxyUri.AUTHORITY}/other/clip.mov".toUri(), null, null, null, null))
    }

    @Test
    fun `insert update and delete throw UnsupportedOperationException`() {
        assertThrows(UnsupportedOperationException::class.java) {
            provider.insert(validUri, ContentValues())
        }
        assertThrows(UnsupportedOperationException::class.java) {
            provider.update(validUri, ContentValues(), null, null)
        }
        assertThrows(UnsupportedOperationException::class.java) {
            provider.delete(validUri, null, null)
        }
    }

    @Test
    fun `openFile rejects non-read modes and invalid URIs`() {
        for (mode in listOf("w", "rw", "wt", "wa", "")) {
            assertThrows(FileNotFoundException::class.java) {
                provider.openFile(validUri, mode)
            }
        }

        val invalidUri = "content://${AppleProxyUri.AUTHORITY}/other/clip.mov".toUri()
        assertThrows(FileNotFoundException::class.java) {
            provider.openFile(invalidUri, "r")
        }
    }

    @Test
    @Config(sdk = [25])
    fun `openFile throws FileNotFoundException below API 26`() {
        assertThrows(FileNotFoundException::class.java) {
            provider.openFile(validUri, "r")
        }
    }

    @Test
    fun `openFile uses non-main HandlerThread and quits it on failure`() {
        val pipe = ParcelFileDescriptor.createPipe()
        pipe[1].close()
        val pfd = pipe[0]

        var capturedMode = -1
        var capturedCallback: ProxyFileDescriptorCallback? = null
        var capturedHandler: Handler? = null

        provider.proxyOpener = { _, modeFlags, callback, handler ->
            capturedMode = modeFlags
            capturedCallback = callback
            capturedHandler = handler
            pfd
        }

        val result = provider.openFile(validUri, "r")
        try {
            assertEquals(pfd, result)
            assertEquals(ParcelFileDescriptor.MODE_READ_ONLY, capturedMode)
            val handler = requireNotNull(capturedHandler)
            assertNotEquals(Looper.getMainLooper(), handler.looper)
            assertTrue(handler.looper.thread.isAlive)
        } finally {
            capturedCallback?.onRelease()
            capturedHandler?.looper?.thread?.join(2000)
            pfd.close()
        }
        assertFalse(requireNotNull(capturedHandler).looper.thread.isAlive)

        var failingHandler: Handler? = null
        provider.proxyOpener = { _, _, _, handler ->
            failingHandler = handler
            throw IOException("StorageManager rejected")
        }

        assertThrows(FileNotFoundException::class.java) {
            provider.openFile(validUri, "r")
        }
        val failedHandler = requireNotNull(failingHandler)
        failedHandler.looper.thread.join(2000)
        assertFalse(failedHandler.looper.thread.isAlive)
    }
}
