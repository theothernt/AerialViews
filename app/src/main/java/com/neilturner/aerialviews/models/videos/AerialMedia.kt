package com.neilturner.aerialviews.models.videos

import android.net.Uri
import com.neilturner.aerialviews.models.enums.AerialMediaSource
import com.neilturner.aerialviews.models.enums.AerialMediaType
import com.neilturner.aerialviews.models.enums.SceneType
import com.neilturner.aerialviews.models.enums.TimeOfDay

data class AerialMedia(
    val uri: Uri,
    var type: AerialMediaType = AerialMediaType.VIDEO,
    var source: AerialMediaSource = AerialMediaSource.UNKNOWN,
    var metadata: AerialMediaMetadata = AerialMediaMetadata(),
    var audioUri: Uri? = null,
    /**
     * True for a stream without an end (HLS or RTSP), so playback is never treated as a clip that
     * finishes and needs replacing.
     */
    var isLive: Boolean = false,
)

data class AerialMediaMetadata(
    var shortDescription: String = "",
    var pointsOfInterest: Map<Int, String> = emptyMap(),
    var timeOfDay: TimeOfDay = TimeOfDay.UNKNOWN,
    var scene: SceneType = SceneType.UNKNOWN,
    var exif: AerialExifMetadata = AerialExifMetadata(),
    var albumName: String = "",
    var title: String = "",
)

data class AerialExifMetadata(
    var date: String? = null,
    var offset: String? = null,
    var latitude: Double? = null,
    var longitude: Double? = null,
    var city: String? = null,
    var state: String? = null,
    var country: String? = null,
    var description: String? = null,
)
