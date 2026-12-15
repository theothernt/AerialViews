package com.neilturner.aerialviews.models.prefs

import com.neilturner.aerialviews.models.enums.ProviderMediaType
import com.neilturner.aerialviews.models.enums.SchemeType

interface WebDavProviderPreferences {
    var enabled: Boolean
    val mediaSelection: Set<String>
    val mediaType: ProviderMediaType?
    val musicEnabled: Boolean
    val includeVideos: Boolean
    val includePhotos: Boolean
    var scheme: SchemeType?
    var hostName: String
    var pathName: String
    var userName: String
    var password: String
    var searchSubfolders: Boolean

    /** Comma-separated terms; photos/videos whose filename contains a term are skipped. Empty = off. */
    var excludeFilenameTerms: String
    var validateSsl: Boolean

    fun settingsHash(): String
}
