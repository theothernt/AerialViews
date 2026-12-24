package com.neilturner.aerialviews.testconfig

import android.content.Context
import com.neilturner.aerialviews.data.PlaylistCacheRepository
import com.neilturner.aerialviews.models.enums.ButtonType
import com.neilturner.aerialviews.models.enums.ImmichAuthType
import com.neilturner.aerialviews.models.enums.ImmichImageType
import com.neilturner.aerialviews.models.enums.ImmichVideoType
import com.neilturner.aerialviews.models.enums.OverlayType
import com.neilturner.aerialviews.models.enums.PhotoScale
import com.neilturner.aerialviews.models.enums.SchemeType
import com.neilturner.aerialviews.models.enums.SearchType
import com.neilturner.aerialviews.models.enums.SlotType
import com.neilturner.aerialviews.models.enums.VideoQuality
import com.neilturner.aerialviews.models.enums.VideoScale
import com.neilturner.aerialviews.models.prefs.AmazonVideoPrefs
import com.neilturner.aerialviews.models.prefs.AppleVideoPrefs
import com.neilturner.aerialviews.models.prefs.Comm1VideoPrefs
import com.neilturner.aerialviews.models.prefs.Comm2VideoPrefs
import com.neilturner.aerialviews.models.prefs.CustomFeedPrefs
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import com.neilturner.aerialviews.models.prefs.ImmichMediaPrefs
import com.neilturner.aerialviews.models.prefs.LocalMediaPrefs
import com.neilturner.aerialviews.models.prefs.NCMemoriesMediaPrefs
import com.neilturner.aerialviews.models.prefs.SambaMediaPrefs
import com.neilturner.aerialviews.models.prefs.SambaMediaPrefs2
import com.neilturner.aerialviews.models.prefs.WebDavMediaPrefs
import com.neilturner.aerialviews.models.prefs.WebDavMediaPrefs2
import com.neilturner.aerialviews.providers.custom.CustomFeedProvider
import com.neilturner.aerialviews.ui.helpers.PreferenceHelper
import timber.log.Timber

/**
 * Applies a [TestConfig] to the app preferences.
 *
 * Every provider is disabled first so that a config only ever exercises the provider it names.
 * Settings that need a companion preference are filled in automatically, for example
 * `startScreensaverOnLaunch` also needs a button mapped to `EXIT_TO_SETTINGS`.
 *
 * A `partial` config applies only the general settings, leaving providers, media selections and
 * button mappings alone.
 */
object TestConfigApplier {
    private const val NCMEMORIES_FAVORITES_NAME_KEY = "ncmemories_media_favorites_name"
    private const val NCMEMORIES_RECENT_NAME_KEY = "ncmemories_media_recent_name"

    suspend fun apply(
        context: Context,
        config: TestConfig,
        partial: Boolean = false,
    ): String {
        if (!partial) {
            disableAllProviders()
            ensureExitToSettings()
        }
        if (config.general.clearPlaylistCache == true) {
            PlaylistCacheRepository(context).clearCache()
        }
        applyGeneral(config.general)
        if (!partial) {
            applyLocal(config.providers.local)
            applyApple(config.providers.apple)
            applyCustomFeed(context, config.providers.customFeed)
            applySamba(config.providers.samba, secondAccount = false)
            applySamba(config.providers.samba2, secondAccount = true)
            applyWebDav(config.providers.webdav, secondAccount = false)
            applyWebDav(config.providers.webdav2, secondAccount = true)
            applyImmich(config.providers.immich)
            applyNCMemories(context, config.providers.ncMemories)
            applyMediaSelections(config.providers)
        }

        val summary = config.name.ifBlank { "unnamed" }
        Timber.i("TestConfigApplier: applied config '$summary'")
        return summary
    }

    private fun disableAllProviders() {
        CustomFeedPrefs.enabled = false
        SambaMediaPrefs.enabled = false
        SambaMediaPrefs2.enabled = false
        WebDavMediaPrefs.enabled = false
        WebDavMediaPrefs2.enabled = false
        ImmichMediaPrefs.enabled = false
        NCMemoriesMediaPrefs.enabled = false
        LocalMediaPrefs.enabled = false
        // The built in community feeds are enabled by default and would otherwise dominate the
        // playlist, so a test run would take a long time to reach the provider under test.
        Comm1VideoPrefs.enabled = false
        Comm2VideoPrefs.enabled = false
        AmazonVideoPrefs.enabled = false
        AppleVideoPrefs.enabled = false
    }

    private fun applyGeneral(general: GeneralConfig) {
        general.playlistCache?.let { GeneralPrefs.playlistCache = it }
        general.startScreensaverOnLaunch?.let { GeneralPrefs.startScreensaverOnLaunch = it }
        general.shuffleVideos?.let { GeneralPrefs.shuffleVideos = it }
        general.autoTimeOfDay?.let { GeneralPrefs.autoTimeOfDay = it }
        general.wifiOnly?.let { GeneralPrefs.wifiOnly = it }
        general.slideshowSpeed?.let { GeneralPrefs.slideshowSpeed = it }
        general.messageApiEnabled?.let { GeneralPrefs.messageApiEnabled = it }
        general.messageApiPort?.let { GeneralPrefs.messageApiPort = it }
        general.useComposeScreensaver?.let { GeneralPrefs.useComposeScreensaver = it }
        general.screensaverEngine?.let { applyScreensaverEngine(it) }
        general.removeDuplicates?.let { GeneralPrefs.removeDuplicates = it }
        general.buttonRightPress?.let { value ->
            enumOrNull<ButtonType>(value)?.let { GeneralPrefs.buttonRightPress = it }
        }
        general.photoScalePortrait?.let { value ->
            enumOrNull<PhotoScale>(value)?.let { GeneralPrefs.photoScalePortrait = it }
        }
        general.photoScaleLandscape?.let { value ->
            enumOrNull<PhotoScale>(value)?.let { GeneralPrefs.photoScaleLandscape = it }
        }
        general.videoScale?.let { value ->
            enumOrNull<VideoScale>(value)?.let { GeneralPrefs.videoScale = it }
        }
        general.portraitVideoRotationDegrees?.let { value ->
            GeneralPrefs.portraitVideoRotationDegrees = value
        }
        general.fixSidewaysPortraitVideos?.let { value ->
            GeneralPrefs.fixSidewaysPortraitVideos = value
        }
        applyOverlay(general.overlay)
    }

    private fun applyScreensaverEngine(value: String) {
        when (val engine = value.trim().uppercase()) {
            "COMPOSE", "LEGACY" -> GeneralPrefs.screensaverEngineOverride = engine
            "AUTO", "" -> GeneralPrefs.screensaverEngineOverride = ""
            else -> Timber.w("TestConfigApplier: unknown screensaver engine '$value', keeping current selection")
        }
    }

    /**
     * Overlay metadata is normally set through the settings screens, so a config that needs a
     * specific field set or the `combinePhotoFields` switch writes the slot preferences here.
     */
    private fun applyOverlay(overlay: OverlayConfig?) {
        if (overlay == null) return
        applyMetadataOverlay(overlay)
        applySlotOverlay(overlay)
    }

    private fun applyMetadataOverlay(overlay: OverlayConfig) {
        val slot = overlay.metadataSlot
        if (slot !in 1..4) {
            Timber.w("TestConfigApplier: metadata slot $slot is outside 1-4, overlay ignored")
            return
        }
        overlay.videoFields?.let { fields -> setVideoFields(slot, fields) }
        overlay.photoFields?.let { fields -> setPhotoFields(slot, fields) }
        overlay.combinePhotoFields?.let { combine -> setCombinePhotoFields(slot, combine) }
    }

    /**
     * Places an overlay in a slot. This lets a config enable MESSAGE1-4, which the message API
     * enablement gate in ScreenController checks before it starts the server.
     */
    private fun applySlotOverlay(overlay: OverlayConfig) {
        val slotName = overlay.slot ?: return
        val overlayName = overlay.slotOverlay ?: return
        val slot = enumOrNull<SlotType>(slotName)
        val type = enumOrNull<OverlayType>(overlayName)
        if (slot == null || type == null) {
            Timber.w("TestConfigApplier: invalid slot '$slotName' or overlay '$overlayName'")
            return
        }
        when (slot) {
            SlotType.SLOT_BOTTOM_LEFT1 -> GeneralPrefs.slotBottomLeft1 = type
            SlotType.SLOT_BOTTOM_LEFT2 -> GeneralPrefs.slotBottomLeft2 = type
            SlotType.SLOT_BOTTOM_RIGHT1 -> GeneralPrefs.slotBottomRight1 = type
            SlotType.SLOT_BOTTOM_RIGHT2 -> GeneralPrefs.slotBottomRight2 = type
            SlotType.SLOT_TOP_LEFT1 -> GeneralPrefs.slotTopLeft1 = type
            SlotType.SLOT_TOP_LEFT2 -> GeneralPrefs.slotTopLeft2 = type
            SlotType.SLOT_TOP_RIGHT1 -> GeneralPrefs.slotTopRight1 = type
            SlotType.SLOT_TOP_RIGHT2 -> GeneralPrefs.slotTopRight2 = type
        }
    }

    private fun setVideoFields(
        slot: Int,
        fields: String,
    ) {
        when (slot) {
            1 -> GeneralPrefs.overlayMetadata1Videos = fields
            2 -> GeneralPrefs.overlayMetadata2Videos = fields
            3 -> GeneralPrefs.overlayMetadata3Videos = fields
            4 -> GeneralPrefs.overlayMetadata4Videos = fields
        }
    }

    private fun setPhotoFields(
        slot: Int,
        fields: String,
    ) {
        when (slot) {
            1 -> GeneralPrefs.overlayMetadata1Photos = fields
            2 -> GeneralPrefs.overlayMetadata2Photos = fields
            3 -> GeneralPrefs.overlayMetadata3Photos = fields
            4 -> GeneralPrefs.overlayMetadata4Photos = fields
        }
    }

    private fun setCombinePhotoFields(
        slot: Int,
        combine: Boolean,
    ) {
        when (slot) {
            1 -> GeneralPrefs.overlayMetadata1PhotosCombine = combine
            2 -> GeneralPrefs.overlayMetadata2PhotosCombine = combine
            3 -> GeneralPrefs.overlayMetadata3PhotosCombine = combine
            4 -> GeneralPrefs.overlayMetadata4PhotosCombine = combine
        }
    }

    /**
     * MainActivity only starts the screensaver on launch when a button is mapped to
     * [ButtonType.EXIT_TO_SETTINGS], so a test config that enables that option needs a way out.
     * OK press is unused by default, so map that rather than overwriting a common action.
     */
    private fun ensureExitToSettings() {
        if (!GeneralPrefs.startScreensaverOnLaunch || PreferenceHelper.isExitToSettingSet()) return
        GeneralPrefs.buttonOkPress = ButtonType.EXIT_TO_SETTINGS
        Timber.i("TestConfigApplier: mapped OK press to EXIT_TO_SETTINGS for start on launch")
    }

    private fun applyLocal(config: LocalConfig?) {
        if (config == null) return
        LocalMediaPrefs.enabled = config.enabled
        config.searchType?.let { value ->
            enumOrNull<SearchType>(value)?.let { LocalMediaPrefs.searchType = it }
        }
        config.mediaSelection?.let { replaceStringSet(LocalMediaPrefs.mediaSelection, it) }
        config.filterEnabled?.let { LocalMediaPrefs.filterEnabled = it }
        config.filterFolder?.let { LocalMediaPrefs.filterFolder = it }
        config.excludeFilenameTerms?.let { LocalMediaPrefs.excludeFilenameTerms = it }
        config.legacyVolume?.let { LocalMediaPrefs.legacyVolume = it }
        config.legacyFolder?.let { LocalMediaPrefs.legacyFolder = it }
        config.legacySearchSubfolders?.let { LocalMediaPrefs.legacySearchSubfolders = it }
    }

    private fun applyApple(config: AppleConfig?) {
        if (config == null) return
        AppleVideoPrefs.enabled = config.enabled
        config.quality?.let { value ->
            enumOrNull<VideoQuality>(value)?.let { AppleVideoPrefs.quality = it }
        }
        // Values are the enum names the provider filter compares against.
        config.timeOfDay?.let { replaceStringSet(AppleVideoPrefs.timeOfDay, it) }
        config.scene?.let { replaceStringSet(AppleVideoPrefs.scene, it) }
    }

    private suspend fun applyCustomFeed(
        context: Context,
        config: CustomFeedConfig?,
    ) {
        if (config == null) return
        CustomFeedPrefs.enabled = config.enabled
        config.urls?.let { CustomFeedPrefs.urls = it }
        config.quality?.let { value ->
            enumOrNull<VideoQuality>(value)?.let { CustomFeedPrefs.quality = it }
        }
        if (config.enabled && config.urls != null) {
            // The provider only reads urlsCache, which the settings screen normally fills by
            // validating the URL. Run the same validation so a config is ready to play without
            // anyone opening the UI first.
            val message = CustomFeedProvider(context, CustomFeedPrefs).fetchTest()
            Timber.i("TestConfigApplier: custom feed validation: $message")
        }
    }

    private fun applySamba(
        config: SambaConfig?,
        secondAccount: Boolean,
    ) {
        if (config == null) return
        if (secondAccount) {
            SambaMediaPrefs2.enabled = config.enabled
            config.hostName?.let { SambaMediaPrefs2.hostName = it }
            config.domainName?.let { SambaMediaPrefs2.domainName = it }
            config.shareName?.let { SambaMediaPrefs2.shareName = it }
            config.userName?.let { SambaMediaPrefs2.userName = it }
            config.password?.let { SambaMediaPrefs2.password = it }
            config.searchSubfolders?.let { SambaMediaPrefs2.searchSubfolders = it }
            config.enableEncryption?.let { SambaMediaPrefs2.enableEncryption = it }
        } else {
            SambaMediaPrefs.enabled = config.enabled
            config.hostName?.let { SambaMediaPrefs.hostName = it }
            config.domainName?.let { SambaMediaPrefs.domainName = it }
            config.shareName?.let { SambaMediaPrefs.shareName = it }
            config.userName?.let { SambaMediaPrefs.userName = it }
            config.password?.let { SambaMediaPrefs.password = it }
            config.searchSubfolders?.let { SambaMediaPrefs.searchSubfolders = it }
            config.enableEncryption?.let { SambaMediaPrefs.enableEncryption = it }
        }
    }

    private fun applyWebDav(
        config: WebDavConfig?,
        secondAccount: Boolean,
    ) {
        if (config == null) return
        if (secondAccount) {
            WebDavMediaPrefs2.enabled = config.enabled
            config.scheme?.let { value -> enumOrNull<SchemeType>(value)?.let { WebDavMediaPrefs2.scheme = it } }
            config.hostName?.let { WebDavMediaPrefs2.hostName = it }
            config.pathName?.let { WebDavMediaPrefs2.pathName = it }
            config.userName?.let { WebDavMediaPrefs2.userName = it }
            config.password?.let { WebDavMediaPrefs2.password = it }
            config.searchSubfolders?.let { WebDavMediaPrefs2.searchSubfolders = it }
            config.validateSsl?.let { WebDavMediaPrefs2.validateSsl = it }
        } else {
            WebDavMediaPrefs.enabled = config.enabled
            config.scheme?.let { value -> enumOrNull<SchemeType>(value)?.let { WebDavMediaPrefs.scheme = it } }
            config.hostName?.let { WebDavMediaPrefs.hostName = it }
            config.pathName?.let { WebDavMediaPrefs.pathName = it }
            config.userName?.let { WebDavMediaPrefs.userName = it }
            config.password?.let { WebDavMediaPrefs.password = it }
            config.searchSubfolders?.let { WebDavMediaPrefs.searchSubfolders = it }
            config.validateSsl?.let { WebDavMediaPrefs.validateSsl = it }
        }
    }

    private fun applyImmich(config: ImmichConfig?) {
        if (config == null) return
        ImmichMediaPrefs.enabled = config.enabled
        config.url?.let { ImmichMediaPrefs.url = it }
        config.pathName?.let { ImmichMediaPrefs.pathName = it }
        config.apiKey?.let { ImmichMediaPrefs.apiKey = it }
        config.authType?.let { value -> enumOrNull<ImmichAuthType>(value)?.let { ImmichMediaPrefs.authType = it } }
        config.validateSsl?.let { ImmichMediaPrefs.validateSsl = it }
        config.imageType?.let { value -> enumOrNull<ImmichImageType>(value)?.let { ImmichMediaPrefs.imageType = it } }
        config.videoType?.let { value -> enumOrNull<ImmichVideoType>(value)?.let { ImmichMediaPrefs.videoType = it } }
        // Without at least one of these the provider has nothing to fetch and quietly returns
        // "No files found", so a config that only sets the connection details tests nothing.
        config.includeFavorites?.let { ImmichMediaPrefs.includeFavorites = it }
        config.includeRandom?.let { ImmichMediaPrefs.includeRandom = it }
        config.includeRecent?.let { ImmichMediaPrefs.includeRecent = it }
        config.includeRatings?.let { replaceStringSet(ImmichMediaPrefs.includeRatings, it) }
        // Albums are normally picked in the settings UI; naming them here keeps a run reproducible
        // without touching the device, and an empty list clears any previous selection.
        config.albumIds?.let { replaceStringSet(ImmichMediaPrefs.selectedAlbumIds, it) }
    }

    private fun applyNCMemories(
        context: Context,
        config: NcMemoriesConfig?,
    ) {
        if (config == null) return
        NCMemoriesMediaPrefs.enabled = config.enabled
        config.url?.let { NCMemoriesMediaPrefs.url = it }
        config.username?.let { NCMemoriesMediaPrefs.username = it }
        config.password?.let { NCMemoriesMediaPrefs.password = it }
        config.validateSsl?.let { NCMemoriesMediaPrefs.validateSsl = it }
        config.favoritesName?.let { writePref(context, NCMEMORIES_FAVORITES_NAME_KEY, it) }
        config.recentName?.let { writePref(context, NCMEMORIES_RECENT_NAME_KEY, it) }
        config.includeFavorites?.let { NCMemoriesMediaPrefs.includeFavorites = it }
        config.includeRecent?.let { NCMemoriesMediaPrefs.includeRecent = it }
    }

    private fun applyMediaSelections(providers: ProviderConfigs) {
        (providers.samba?.mediaSelection ?: providers.samba2?.mediaSelection)?.let {
            replaceStringSet(SambaMediaPrefs.mediaSelection, it)
        }
        (providers.webdav?.mediaSelection ?: providers.webdav2?.mediaSelection)?.let {
            replaceStringSet(WebDavMediaPrefs.mediaSelection, it)
        }
        providers.immich?.mediaSelection?.let { replaceStringSet(ImmichMediaPrefs.mediaSelection, it) }
        providers.ncMemories?.mediaSelection?.let { replaceStringSet(NCMemoriesMediaPrefs.mediaSelection, it) }
    }

    /**
     * Read-only string-set prefs still return Kotpref's mutable set. Mutating it updates both the
     * preference and the delegate's cached value; writing the SharedPreferences file directly
     * leaves the delegate serving a stale set until the next Kotpref write.
     */
    @Suppress("UNCHECKED_CAST")
    private fun replaceStringSet(
        current: Set<String>,
        values: Collection<String>,
    ) {
        val mutable = current as? MutableSet<String> ?: return
        mutable.clear()
        mutable.addAll(values)
    }

    /** Writes a preference that is exposed as a read only property. */
    private fun writePref(
        context: Context,
        key: String,
        value: String,
    ) {
        val prefs = context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)
        prefs.edit().putString(key, value).apply()
    }

    private inline fun <reified T : Enum<T>> enumOrNull(value: String): T? =
        runCatching { enumValueOf<T>(value.trim().uppercase()) }.getOrNull()
}
