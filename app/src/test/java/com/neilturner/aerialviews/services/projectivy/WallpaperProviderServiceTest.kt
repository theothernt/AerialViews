package com.neilturner.aerialviews.services.projectivy

import android.net.Uri
import android.os.Build
import com.neilturner.aerialviews.models.enums.AerialMediaSource
import com.neilturner.aerialviews.models.videos.AerialMedia
import com.neilturner.aerialviews.services.projectivy.proxy.AppleProxyUri
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class WallpaperProviderServiceTest {
    private val appleUrl =
        "https://sylvan.apple.com/itunes-assets/Aerials116/v4/clip_4K.mov"

    private fun media(
        url: String,
        source: AerialMediaSource,
    ): AerialMedia {
        val uri =
            mockk<Uri> {
                every { this@mockk.toString() } returns url
            }
        return AerialMedia(uri = uri, source = source)
    }

    @Test
    fun `uses proxy uri for valid apple video on API 26 and above`() {
        val resolved =
            WallpaperProviderService.resolveWallpaperUri(
                media(appleUrl, AerialMediaSource.APPLE),
                sdkInt = Build.VERSION_CODES.O,
            )
        assertEquals(AppleProxyUri.toProxyUri(appleUrl), resolved)
    }

    @Test
    fun `passes original url through below API 26`() {
        val media = media(appleUrl, AerialMediaSource.APPLE)
        assertEquals(
            appleUrl,
            WallpaperProviderService.resolveWallpaperUri(media, sdkInt = Build.VERSION_CODES.N),
        )
        assertEquals(
            appleUrl,
            WallpaperProviderService.resolveWallpaperUri(media, sdkInt = Build.VERSION_CODES.N_MR1),
        )
    }

    @Test
    fun `passes original url through for non-apple sources`() {
        for (source in listOf(
            AerialMediaSource.AMAZON,
            AerialMediaSource.COMM1,
            AerialMediaSource.COMM2,
            AerialMediaSource.LOCAL,
            AerialMediaSource.WEBDAV,
        )) {
            assertEquals(
                appleUrl,
                WallpaperProviderService.resolveWallpaperUri(
                    media(appleUrl, source),
                    sdkInt = Build.VERSION_CODES.O,
                ),
            )
        }
    }

    @Test
    fun `falls back to original url when toProxyUri rejects apple item`() {
        val nonVideoAppleUrl = "https://sylvan.apple.com/itunes-assets/Aerials221/preview.png"
        assertEquals(
            nonVideoAppleUrl,
            WallpaperProviderService.resolveWallpaperUri(
                media(nonVideoAppleUrl, AerialMediaSource.APPLE),
                sdkInt = Build.VERSION_CODES.O,
            ),
        )
    }
}
