package com.neilturner.aerialviews.providers.immich

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.chibatching.kotpref.Kotpref
import com.neilturner.aerialviews.models.enums.AerialMediaSource
import com.neilturner.aerialviews.models.enums.AerialMediaType
import com.neilturner.aerialviews.models.enums.ImmichAuthType
import com.neilturner.aerialviews.models.prefs.ImmichMediaPrefs
import com.neilturner.aerialviews.models.videos.AerialMedia
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ImmichMediaProviderAlbumTest {
    private lateinit var provider: ImmichMediaProvider

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Kotpref.init(context)
        ImmichMediaPrefs.authType = ImmichAuthType.API_KEY
        provider = ImmichMediaProvider(context, ImmichMediaPrefs)
    }

    @Test
    fun `album lookup is skipped for shared links and keyed asset urls`() =
        runBlocking {
            val shared = media("http://server/api/assets/id/thumbnail?key=share")
            ImmichMediaPrefs.authType = ImmichAuthType.SHARED_LINK
            assertNull(provider.lookupAlbum(shared, this))

            ImmichMediaPrefs.authType = ImmichAuthType.API_KEY
            assertNull(provider.lookupAlbum(shared, this))
        }

    @Test
    fun `album lookup ignores urls without an api assets id`() =
        runBlocking {
            for (
            url in
            listOf(
                "http://server/api/albums/id/thumbnail",
                "http://server/api/assets/",
                "http://server/other/assets/id",
            )
            ) {
                assertNull(provider.lookupAlbum(media(url), this))
            }
        }

    private fun media(url: String): AerialMedia =
        AerialMedia(
            uri = Uri.parse(url),
            type = AerialMediaType.IMAGE,
            source = AerialMediaSource.IMMICH,
        )
}
