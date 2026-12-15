package com.neilturner.aerialviews.models.prefs

import com.chibatching.kotpref.KotprefModel
import com.chibatching.kotpref.enumpref.nullableEnumValuePref
import com.neilturner.aerialviews.models.enums.SchemeType

object WebDavMediaPrefs : KotprefModel(), WebDavProviderPreferences {
    override val kotprefName = "${context.packageName}_preferences"

    override var enabled by booleanPref(false, "webdav_media_enabled")
    override val mediaSelection by stringSetPref("webdav_media_selection") {
        MediaSelection.defaultSelection
    }
    override val mediaType
        get() = MediaSelection.toMediaType(mediaSelection)
    override val musicEnabled: Boolean
        get() = MediaSelection.includesMusic(mediaSelection)
    override val includeVideos: Boolean
        get() = MediaSelection.includesVideos(mediaSelection)
    override val includePhotos: Boolean
        get() = MediaSelection.includesPhotos(mediaSelection)
    override var scheme by nullableEnumValuePref(SchemeType.HTTP, "webdav_media_scheme")
    override var hostName by stringPref("", "webdav_media_hostname")
    override var pathName by stringPref("", "webdav_media_pathname")
    override var userName by stringPref("", "webdav_media_username")
    override var password by stringPref("", "webdav_media_password")
    override var searchSubfolders by booleanPref(false, "webdav_media_search_subfolders")
    override var excludeFilenameTerms by stringPref("", "webdav_media_exclude_filename_terms")
    override var validateSsl by booleanPref(true, "webdav_media_validate_ssl")

    override fun settingsHash(): String = settingsHashWithPrefix("webdav_media_")
}

object WebDavMediaPrefs2 : KotprefModel(), WebDavProviderPreferences {
    override val kotprefName = "${context.packageName}_preferences"

    private var schemeRaw by stringPref("", "webdav_media2_scheme")
    private var hostNameRaw by stringPref("", "webdav_media2_hostname")
    private var pathNameRaw by stringPref("", "webdav_media2_pathname")
    private var userNameRaw by stringPref("", "webdav_media2_username")
    private var passwordRaw by stringPref("", "webdav_media2_password")
    private var validateSslRaw by booleanPref(true, "webdav_media2_validate_ssl")

    override var enabled by booleanPref(false, "webdav_media2_enabled")
    override val mediaSelection: Set<String>
        get() = WebDavMediaPrefs.mediaSelection
    override val mediaType
        get() = MediaSelection.toMediaType(mediaSelection)
    override val musicEnabled: Boolean
        get() = MediaSelection.includesMusic(mediaSelection)
    override val includeVideos: Boolean
        get() = MediaSelection.includesVideos(mediaSelection)
    override val includePhotos: Boolean
        get() = MediaSelection.includesPhotos(mediaSelection)
    override var scheme: SchemeType?
        get() =
            schemeRaw
                .takeIf { it.isNotBlank() }
                ?.let { runCatching { SchemeType.valueOf(it) }.getOrNull() }
                ?: WebDavMediaPrefs.scheme
        set(value) {
            schemeRaw = value?.name.orEmpty()
        }
    override var hostName: String
        get() = hostNameRaw.ifBlank { WebDavMediaPrefs.hostName }
        set(value) {
            hostNameRaw = value
        }
    override var pathName: String
        get() = pathNameRaw.ifBlank { WebDavMediaPrefs.pathName }
        set(value) {
            pathNameRaw = value
        }
    override var userName: String
        get() = userNameRaw.ifBlank { WebDavMediaPrefs.userName }
        set(value) {
            userNameRaw = value
        }
    override var password: String
        get() = passwordRaw.ifBlank { WebDavMediaPrefs.password }
        set(value) {
            passwordRaw = value
        }
    override var searchSubfolders: Boolean
        get() = WebDavMediaPrefs.searchSubfolders
        set(value) {
            WebDavMediaPrefs.searchSubfolders = value
        }
    override var excludeFilenameTerms by stringPref("", "webdav_media2_exclude_filename_terms")
    override var validateSsl: Boolean
        get() = validateSslRaw
        set(value) {
            validateSslRaw = value
        }

    override fun settingsHash(): String = settingsHashWithPrefix("webdav_media2_", "webdav_media_")
}
