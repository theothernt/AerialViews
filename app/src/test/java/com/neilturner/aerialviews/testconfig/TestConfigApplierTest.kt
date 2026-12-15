package com.neilturner.aerialviews.testconfig

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chibatching.kotpref.Kotpref
import com.neilturner.aerialviews.models.enums.OverlayType
import com.neilturner.aerialviews.models.enums.VideoQuality
import com.neilturner.aerialviews.models.prefs.AppleVideoPrefs
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The general settings the test harness applies.
 *
 * `slideshowSpeed` was present in the local SMB config but not in [GeneralConfig], so the parser
 * silently ignored it and the run used the default 30s per photo.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TestConfigApplierTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Kotpref.init(context)
    }

    @Test
    fun `applies the slideshow speed from a general config`() {
        val config =
            TestConfig.parse(
                """
                {
                  "name": "slideshow",
                  "general": {
                    "playlistCache": false,
                    "startScreensaverOnLaunch": false,
                    "slideshowSpeed": "3"
                  }
                }
                """.trimIndent(),
            )

        runBlocking { TestConfigApplier.apply(context, config) }

        assertEquals("3", GeneralPrefs.slideshowSpeed)
        assertEquals(false, GeneralPrefs.playlistCache)
    }

    @Test
    fun `applies overlay metadata settings`() {
        val config =
            TestConfig.parse(
                """
                {
                  "name": "overlay",
                  "general": {
                    "overlay": {
                      "metadataSlot": 2,
                      "photoFields": "ALBUM_NAME,DESCRIPTION",
                      "combinePhotoFields": true
                    }
                  }
                }
                """.trimIndent(),
            )

        runBlocking { TestConfigApplier.apply(context, config, partial = true) }

        assertEquals("ALBUM_NAME,DESCRIPTION", GeneralPrefs.overlayMetadata2Photos)
        assertEquals(true, GeneralPrefs.overlayMetadata2PhotosCombine)
    }

    @Test
    fun `applies a slot overlay from a general config`() {
        val config =
            TestConfig.parse(
                """
                {
                  "name": "message-slot",
                  "general": {
                    "messageApiEnabled": true,
                    "overlay": {
                      "slot": "SLOT_TOP_LEFT2",
                      "slotOverlay": "MESSAGE1"
                    }
                  }
                }
                """.trimIndent(),
            )

        runBlocking { TestConfigApplier.apply(context, config, partial = true) }

        assertEquals(true, GeneralPrefs.messageApiEnabled)
        assertEquals(OverlayType.MESSAGE1, GeneralPrefs.slotTopLeft2)
    }

    @Test
    fun `applies an apple provider config`() {
        val config =
            TestConfig.parse(
                """
                {
                  "name": "apple-only",
                  "providers": {
                    "apple": {
                      "enabled": true,
                      "quality": "VIDEO_1080_SDR",
                      "timeOfDay": ["DAY", "NIGHT"],
                      "scene": ["NATURE"]
                    }
                  }
                }
                """.trimIndent(),
            )

        runBlocking { TestConfigApplier.apply(context, config) }

        assertEquals(true, AppleVideoPrefs.enabled)
        assertEquals(VideoQuality.VIDEO_1080_SDR, AppleVideoPrefs.quality)
        assertEquals(setOf("DAY", "NIGHT"), AppleVideoPrefs.timeOfDay)
        assertEquals(setOf("NATURE"), AppleVideoPrefs.scene)
    }
}
