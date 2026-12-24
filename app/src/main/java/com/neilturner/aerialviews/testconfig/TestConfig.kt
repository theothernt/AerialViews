package com.neilturner.aerialviews.testconfig

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Runtime test configuration.
 *
 * Each file describes the complete state of the app for one test run. The applier disables
 * every provider before applying a config, so a run only ever talks to the server under test.
 */
@Serializable
data class TestConfig(
    val name: String = "",
    val description: String = "",
    val general: GeneralConfig = GeneralConfig(),
    val providers: ProviderConfigs = ProviderConfigs(),
) {
    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        fun parse(json: String): TestConfig = JSON.decodeFromString(json)
    }
}

/** Overrides for [com.neilturner.aerialviews.models.prefs.GeneralPrefs]. */
@Serializable
data class GeneralConfig(
    val playlistCache: Boolean? = null,
    val startScreensaverOnLaunch: Boolean? = null,
    val shuffleVideos: Boolean? = null,
    val autoTimeOfDay: Boolean? = null,
    val wifiOnly: Boolean? = null,
    val slideshowSpeed: String? = null,
    val messageApiEnabled: Boolean? = null,
    val messageApiPort: String? = null,
    val useComposeScreensaver: Boolean? = null,
    /** `AUTO`, `COMPOSE` or `LEGACY`. Pins the overlay engine, including bypassing the rollout roll. */
    val screensaverEngine: String? = null,
    val removeDuplicates: Boolean? = null,
    /** Clears the playlist cache before the rest of the config is applied. */
    val clearPlaylistCache: Boolean? = null,
    /** Optional D-pad right mapping, for example `SKIP_NEXT`. */
    val buttonRightPress: String? = null,
    /** `CENTER_CROP` or `FIT_CENTER`, the same values as the photo scaling settings. */
    val photoScalePortrait: String? = null,
    /** `CENTER_CROP` or `FIT_CENTER`, the same values as the photo scaling settings. */
    val photoScaleLandscape: String? = null,
    /** `SCALE_TO_FIT` or `SCALE_TO_FIT_WITH_CROPPING`, the same values as the video scaling setting. */
    val videoScale: String? = null,
    /** Portrait video rotation fix in degrees, for example `"0"`, `"90"` or `"270"`. */
    val portraitVideoRotationDegrees: String? = null,
    /** Use GPU rendering for quarter-turn rotated portrait videos. */
    val fixSidewaysPortraitVideos: Boolean? = null,
    /** Overlay metadata settings, for testing overlay changes without touching the device UI. */
    val overlay: OverlayConfig? = null,
)

/** Overlay metadata settings for one metadata slot. */
@Serializable
data class OverlayConfig(
    /** Metadata overlay slot to configure, 1 to 4. */
    val metadataSlot: Int = 1,
    /** Comma separated video fields, for example `DESC` or `POI,LOCATION`. */
    val videoFields: String? = null,
    /** Comma separated photo fields, for example `DESCRIPTION,LOCATION,DATE_TAKEN`. */
    val photoFields: String? = null,
    /** Show every photo field that has a value, joined by `·`, instead of only the first one. */
    val combinePhotoFields: Boolean? = null,
    /** Optional slot to assign, for example `SLOT_TOP_LEFT1`; needs [slotOverlay]. */
    val slot: String? = null,
    /** Overlay type for [slot], for example `MESSAGE1` or `EMPTY`. */
    val slotOverlay: String? = null,
)

/** Provider blocks. Any provider that is missing is disabled before the config is applied. */
@Serializable
data class ProviderConfigs(
    val local: LocalConfig? = null,
    val apple: AppleConfig? = null,
    val customFeed: CustomFeedConfig? = null,
    val samba: SambaConfig? = null,
    val samba2: SambaConfig? = null,
    val webdav: WebDavConfig? = null,
    val webdav2: WebDavConfig? = null,
    val immich: ImmichConfig? = null,
    val ncMemories: NcMemoriesConfig? = null,
)

@Serializable
data class LocalConfig(
    val enabled: Boolean = false,
    /** `MEDIA_STORE` or `FOLDER_ACCESS`. */
    val searchType: String? = null,
    /** `VIDEOS`, `PHOTOS` and optionally `MUSIC`. */
    val mediaSelection: List<String>? = null,
    val filterEnabled: Boolean? = null,
    /** Only media whose path contains this folder is included, for example `/Movies/AerialViewsBench`. */
    val filterFolder: String? = null,
    val excludeFilenameTerms: String? = null,
    val legacyVolume: String? = null,
    val legacyFolder: String? = null,
    val legacySearchSubfolders: Boolean? = null,
)

@Serializable
data class AppleConfig(
    val enabled: Boolean = false,
    val quality: String? = null,
    /** `TimeOfDay` enum names, e.g. `DAY`, `NIGHT`. */
    val timeOfDay: List<String>? = null,
    /** `SceneType` enum names, e.g. `NATURE`, `CITY`. */
    val scene: List<String>? = null,
)

@Serializable
data class CustomFeedConfig(
    val enabled: Boolean = false,
    val urls: String? = null,
    val quality: String? = null,
)

@Serializable
data class SambaConfig(
    val enabled: Boolean = false,
    val hostName: String? = null,
    val domainName: String? = null,
    val shareName: String? = null,
    val userName: String? = null,
    val password: String? = null,
    val searchSubfolders: Boolean? = null,
    val enableEncryption: Boolean? = null,
    val mediaSelection: List<String>? = null,
)

@Serializable
data class WebDavConfig(
    val enabled: Boolean = false,
    val scheme: String? = null,
    val hostName: String? = null,
    val pathName: String? = null,
    val userName: String? = null,
    val password: String? = null,
    val searchSubfolders: Boolean? = null,
    val validateSsl: Boolean? = null,
    val mediaSelection: List<String>? = null,
)

@Serializable
data class ImmichConfig(
    val enabled: Boolean = false,
    val url: String? = null,
    val pathName: String? = null,
    val apiKey: String? = null,
    val authType: String? = null,
    val validateSsl: Boolean? = null,
    val imageType: String? = null,
    val videoType: String? = null,
    val mediaSelection: List<String>? = null,
    /** Album IDs to fetch from, as returned by the server's album list. */
    val albumIds: List<String>? = null,
    /** `DISABLED` or a count of 100/200/300/400 assets. */
    val includeFavorites: String? = null,
    /** `DISABLED` or a count of 100/200/300/400 assets. */
    val includeRandom: String? = null,
    /** `DISABLED` or a count of 100/200/300/400 assets. */
    val includeRecent: String? = null,
    /** Star ratings to include, each between 1 and 5. */
    val includeRatings: List<String>? = null,
)

@Serializable
data class NcMemoriesConfig(
    val enabled: Boolean = false,
    val url: String? = null,
    val username: String? = null,
    val password: String? = null,
    val validateSsl: Boolean? = null,
    val favoritesName: String? = null,
    val recentName: String? = null,
    val mediaSelection: List<String>? = null,
    /** `DISABLED` or a count of 100/200/300/400 assets. */
    val includeFavorites: String? = null,
    /** `DISABLED` or a count of 100/200/300/400 assets. */
    val includeRecent: String? = null,
)
