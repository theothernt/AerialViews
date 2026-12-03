package com.neilturner.aerialviews.providers.ncmemories

import android.content.res.Resources
import android.net.Uri
import androidx.core.net.toUri
import com.neilturner.aerialviews.models.enums.NCMemoriesImageType
import com.neilturner.aerialviews.models.enums.NCMemoriesVideoType
import com.neilturner.aerialviews.models.prefs.NCMemoriesUrlPrefs

class NCMemoriesUrlBuilder(
    private val server: String,
    private val prefs: NCMemoriesUrlPrefs,
    private val screenWidth: Int = Resources.getSystem().displayMetrics.widthPixels,
    private val screenHeight: Int = Resources.getSystem().displayMetrics.heightPixels,
    private val uriFactory: (String) -> Uri = { it.toUri() },
) {
    fun getImageUri(
        fileId: Int,
        isVideo: Boolean,
        etag: String,
    ): Uri {
        val fileIdString = fileId.toString()
        val url: String =
            if (isVideo) {
                if (prefs.videoType == NCMemoriesVideoType.TRANSCODED) {
                    val client = "aerialviews"
                    val filename = "index.m3u8"
                    "$server/apps/memories/api/video/transcode/$client/$fileIdString/$filename"
                } else {
                    "$server/apps/memories/api/stream/$fileId"
                }
            } else {
                if (prefs.imageType == NCMemoriesImageType.ORIGINAL) {
                    "$server/apps/memories/api/image/decodable/$fileId?etag=$etag"
                } else {
                    // `a=1` preserves the aspect ratio: the endpoint passes `!$a` as the preview
                    // crop flag, so leaving it out crops the photo to exactly x*y on the server and
                    // the top and bottom of portrait photos never reach the app. The app applies
                    // the user's fit/crop preference instead.
                    "$server/apps/memories/api/image/preview/$fileId?x=$screenWidth&y=$screenHeight&a=1"
                }
            }
        return uriFactory(url)
    }
}
