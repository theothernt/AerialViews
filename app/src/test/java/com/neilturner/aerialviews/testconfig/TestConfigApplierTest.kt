package com.neilturner.aerialviews.testconfig

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chibatching.kotpref.Kotpref
import com.neilturner.aerialviews.models.enums.ButtonType
import com.neilturner.aerialviews.models.enums.OverlayType
import com.neilturner.aerialviews.models.enums.SearchType
import com.neilturner.aerialviews.models.enums.VideoQuality
import com.neilturner.aerialviews.models.prefs.AppleVideoPrefs
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import com.neilturner.aerialviews.models.prefs.LocalMediaPrefs
import kotlinx.coroutines.runBlocking
import org.junit.After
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

    @After
    fun tearDown() {
        // Kotpref state lives for the whole Robolectric suite; do not leak values into screensaver
        // tests that expect the default slots and normal engine selection.
        GeneralPrefs.screensaverEngineOverride = ""
        GeneralPrefs.useComposeScreensaver = false
        GeneralPrefs.messageApiEnabled = false
        GeneralPrefs.slotTopLeft2 = OverlayType.EMPTY
        GeneralPrefs.buttonRightPress = ButtonType.SKIP_NEXT
        GeneralPrefs.overlayMetadata2Videos = "POI"
        LocalMediaPrefs.enabled = false
        LocalMediaPrefs.filterEnabled = false
        LocalMediaPrefs.filterFolder = ""
        LocalMediaPrefs.excludeFilenameTerms = ""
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
                      "videoFields": "DESC",
                      "photoFields": "ALBUM_NAME,DESCRIPTION",
                      "combinePhotoFields": true
                    }
                  }
                }
                """.trimIndent(),
            )

        runBlocking { TestConfigApplier.apply(context, config, partial = true) }

        assertEquals("DESC", GeneralPrefs.overlayMetadata2Videos)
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
    fun `applies a local provider config and pins the legacy overlay engine`() {
        val config =
            TestConfig.parse(
                """
                {
                  "name": "local-bench",
                  "general": {
                    "useComposeScreensaver": false,
                    "screensaverEngine": "LEGACY",
                    "clearPlaylistCache": false,
                    "buttonRightPress": "SKIP_NEXT"
                  },
                  "providers": {
                    "local": {
                      "enabled": true,
                      "searchType": "MEDIA_STORE",
                      "mediaSelection": ["PHOTOS"],
                      "filterEnabled": true,
                      "filterFolder": "/Movies/AerialViewsBench",
                      "excludeFilenameTerms": "ignore"
                    }
                  }
                }
                """.trimIndent(),
            )

        runBlocking { TestConfigApplier.apply(context, config) }

        assertEquals(true, LocalMediaPrefs.enabled)
        assertEquals(SearchType.MEDIA_STORE, LocalMediaPrefs.searchType)
        assertEquals(setOf("PHOTOS"), LocalMediaPrefs.mediaSelection.toSet())
        assertEquals(true, LocalMediaPrefs.filterEnabled)
        assertEquals("/Movies/AerialViewsBench", LocalMediaPrefs.filterFolder)
        assertEquals("ignore", LocalMediaPrefs.excludeFilenameTerms)
        assertEquals("LEGACY", GeneralPrefs.screensaverEngineOverride)
        assertEquals(false, GeneralPrefs.useComposeScreensaver)
        assertEquals(ButtonType.SKIP_NEXT, GeneralPrefs.buttonRightPress)
    }

    @Test
    fun `screensaverEngine AUTO restores the normal engine selection`() {
        GeneralPrefs.screensaverEngineOverride = "COMPOSE"

        val config = TestConfig.parse("""{"general":{"screensaverEngine":"AUTO"}}""")
        runBlocking { TestConfigApplier.apply(context, config, partial = true) }

        assertEquals("", GeneralPrefs.screensaverEngineOverride)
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
