package com.neilturner.aerialviews.ui.core

import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.chibatching.kotpref.Kotpref
import com.neilturner.aerialviews.models.enums.AerialMediaSource
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * An HLS live playlist reports the length of its current window as the player duration. Using that
 * as the end of the item made the screensaver fade to black and reload the same URL every window.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VideoPlayerHelperStreamTest {
    private val player = mockk<ExoPlayer>(relaxed = true)

    @Before
    fun setUp() {
        Kotpref.init(ApplicationProvider.getApplicationContext())
        GeneralPrefs.maxVideoLength = "0"
        GeneralPrefs.randomStartPosition = false
        GeneralPrefs.loopShortVideos = false
        every { player.duration } returns ONE_MINUTE
    }

    @Test
    fun `an HLS stream has no end position`() {
        val parameters =
            VideoPlayerHelper.calculatePlaybackParameters(player, GeneralPrefs, AerialMediaSource.HLS)

        assertEquals(0L to 0L, parameters)
    }

    @Test
    fun `an HLS stream has no end position even with a video length limit`() {
        GeneralPrefs.maxVideoLength = "300"

        val parameters =
            VideoPlayerHelper.calculatePlaybackParameters(player, GeneralPrefs, AerialMediaSource.HLS)

        assertEquals(0L to 0L, parameters)
    }

    @Test
    fun `a normal video still ends at its duration`() {
        val parameters =
            VideoPlayerHelper.calculatePlaybackParameters(player, GeneralPrefs, AerialMediaSource.CUSTOM)

        assertEquals(0L to ONE_MINUTE, parameters)
    }

    private companion object {
        const val ONE_MINUTE = 60_000L
    }
}
