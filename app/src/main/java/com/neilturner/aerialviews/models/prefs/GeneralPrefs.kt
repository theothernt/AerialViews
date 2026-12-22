package com.neilturner.aerialviews.models.prefs

import com.chibatching.kotpref.KotprefModel
import com.chibatching.kotpref.enumpref.nullableEnumValuePref
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.models.enums.ButtonType
import com.neilturner.aerialviews.models.enums.ClockType
import com.neilturner.aerialviews.models.enums.DateType
import com.neilturner.aerialviews.models.enums.LimitLongerVideos
import com.neilturner.aerialviews.models.enums.LocationType
import com.neilturner.aerialviews.models.enums.NowPlayingFormat
import com.neilturner.aerialviews.models.enums.OverlayType
import com.neilturner.aerialviews.models.enums.PhotoScale
import com.neilturner.aerialviews.models.enums.PlaylistAudioMode
import com.neilturner.aerialviews.models.enums.ProgressBarLocation
import com.neilturner.aerialviews.models.enums.ProgressBarType
import com.neilturner.aerialviews.models.enums.VideoScale
import com.neilturner.aerialviews.services.weather.TemperatureUnit

object GeneralPrefs : KotprefModel() {
    override val kotprefName = "${context.packageName}_preferences"

    // Overlays - Top
    var slotTopLeft1 by nullableEnumValuePref(OverlayType.EMPTY, "slot_top_left1")
    var slotTopLeft2 by nullableEnumValuePref(OverlayType.EMPTY, "slot_top_left2")
    var slotTopRight1 by nullableEnumValuePref(OverlayType.EMPTY, "slot_top_right1")
    var slotTopRight2 by nullableEnumValuePref(OverlayType.EMPTY, "slot_top_right2")

    // Overlays - Bottom
    var slotBottomLeft1 by nullableEnumValuePref(OverlayType.CLOCK, "slot_bottom_left1")
    var slotBottomLeft2 by nullableEnumValuePref(OverlayType.EMPTY, "slot_bottom_left2")
    var slotBottomRight1 by nullableEnumValuePref(OverlayType.METADATA1, "slot_bottom_right1")
    var slotBottomRight2 by nullableEnumValuePref(OverlayType.EMPTY, "slot_bottom_right2")

    // Clock
    var clockFormat by nullableEnumValuePref(ClockType.DEFAULT, "clock_format")
    var clockSize by stringPref("18", "clock_size")
    var clockWeight by stringPref("300", "clock_weight")
    var clockForceLatinDigits by booleanPref(false, "clock_force_latin_digits")

    // Music
    var nowPlayingLine1 by nullableEnumValuePref(NowPlayingFormat.SONG_ARTIST, "nowplaying_line1")
    var nowPlayingLine2 by nullableEnumValuePref(NowPlayingFormat.DISABLED, "nowplaying_line2")
    var nowPlayingSize1 by stringPref("18", "nowplaying_size1")
    var nowPlayingWeight1 by stringPref("300", "nowplaying_weight1")
    var nowPlayingSize2 by stringPref("18", "nowplaying_size2")
    var nowPlayingWeight2 by stringPref("300", "nowplaying_weight2")
    var nowPlayingShortenTrackName by booleanPref(false, "nowplaying_shorten_track_name")

    // Date
    var dateFormat by nullableEnumValuePref(DateType.COMPACT, "date_format")
    var dateCustom by stringPref("yyyy-MM-dd", "date_custom")
    var dateWeight by stringPref("300", "date_weight")
    var dateSize by stringPref("18", "date_size")

    // Weather
    var weatherLocationName by stringPref("", "weather_location_name")
    var weatherLocationCustomName by stringPref("", "weather_location_custom_name")
    var weatherLocationLat by stringPref("", "weather_location_lat")
    var weatherLocationLon by stringPref("", "weather_location_lon")

    var weatherTemperatureUnits by nullableEnumValuePref(TemperatureUnit.METRIC, "weather_temperature_units")

    var weatherLine1Layout by stringPref("TEMPERATURE,ICON,SUMMARY", "weather_forecast") // FIX
    var weatherLine1Size by stringPref("18", "weather_line1_size")
    var weatherLine1Weight by stringPref("300", "weather_line1_weight")

    var weatherLine2Days by stringPref("3", "weather_line2_days")
    var weatherLine2Size by stringPref("18", "weather_line2_size")
    var weatherLine2Weight by stringPref("300", "weather_line2_weight")

    // var weatherWind by stringPref("", "weather_wind")
    // var weatherWindUnits by nullableEnumValuePref(WindSpeedUnit.METERS, "weather_temperature_units")
    // var weatherHumidity by stringPref("", "weather_humidity")

    // Metadata
    var overlayMetadata1Videos by stringPref("POI", "overlay_metadata1_videos")
    var overlayMetadata1VideosFolderLevel by stringPref("1", "overlay_metadata1_video_folder_levels")
    var overlayMetadata1VideosLocationType by nullableEnumValuePref(LocationType.CITY_COUNTRY, "overlay_metadata1_video_location_type")

    var overlayMetadata1PhotosCombine by booleanPref(false, "overlay_metadata1_photo_combine")
    var overlayMetadata1Photos by stringPref("DESCRIPTION,LOCATION,DATE_TAKEN", "overlay_metadata1_photos")
    var overlayMetadata1PhotosFolderLevel by stringPref("1", "overlay_metadata1_photo_folder_levels")
    var overlayMetadata1PhotosLocationType by nullableEnumValuePref(LocationType.CITY_COUNTRY, "overlay_metadata1_photo_location_type")
    var overlayMetadata1PhotosDateType by nullableEnumValuePref(DateType.COMPACT, "overlay_metadata1_photo_date_type")
    var overlayMetadata1PhotosDateCustom by stringPref("yyyy-MM-dd HH:mm", "overlay_metadata1_photo_date_custom")

    var overlayMetadata1Size by stringPref("18", "overlay_metadata1_size")
    var overlayMetadata1Weight by stringPref("300", "overlay_metadata1_weight") // Message

    var overlayMetadata2Videos by stringPref("POI", "overlay_metadata2_videos")
    var overlayMetadata2VideosFolderLevel by stringPref("1", "overlay_metadata2_video_folder_levels")
    var overlayMetadata2VideosLocationType by nullableEnumValuePref(LocationType.CITY_COUNTRY, "overlay_metadata2_video_location_type")

    var overlayMetadata2PhotosCombine by booleanPref(false, "overlay_metadata2_photo_combine")
    var overlayMetadata2Photos by stringPref("DESCRIPTION,LOCATION,DATE_TAKEN", "overlay_metadata2_photos")
    var overlayMetadata2PhotosFolderLevel by stringPref("1", "overlay_metadata2_photo_folder_levels")
    var overlayMetadata2PhotosLocationType by nullableEnumValuePref(LocationType.CITY_COUNTRY, "overlay_metadata2_photo_location_type")
    var overlayMetadata2PhotosDateType by nullableEnumValuePref(DateType.COMPACT, "overlay_metadata2_photo_date_type")
    var overlayMetadata2PhotosDateCustom by stringPref("yyyy-MM-dd HH:mm", "overlay_metadata2_photo_date_custom")

    var overlayMetadata2Size by stringPref("18", "overlay_metadata2_size")
    var overlayMetadata2Weight by stringPref("300", "overlay_metadata2_weight") // Message

    var overlayMetadata3Videos by stringPref("POI", "overlay_metadata3_videos")
    var overlayMetadata3VideosFolderLevel by stringPref("1", "overlay_metadata3_video_folder_levels")
    var overlayMetadata3VideosLocationType by nullableEnumValuePref(LocationType.CITY_COUNTRY, "overlay_metadata3_video_location_type")

    var overlayMetadata3PhotosCombine by booleanPref(false, "overlay_metadata3_photo_combine")
    var overlayMetadata3Photos by stringPref("DESCRIPTION,LOCATION,DATE_TAKEN", "overlay_metadata3_photos")
    var overlayMetadata3PhotosFolderLevel by stringPref("1", "overlay_metadata3_photo_folder_levels")
    var overlayMetadata3PhotosLocationType by nullableEnumValuePref(LocationType.CITY_COUNTRY, "overlay_metadata3_photo_location_type")
    var overlayMetadata3PhotosDateType by nullableEnumValuePref(DateType.COMPACT, "overlay_metadata3_photo_date_type")
    var overlayMetadata3PhotosDateCustom by stringPref("yyyy-MM-dd HH:mm", "overlay_metadata3_photo_date_custom")

    var overlayMetadata3Size by stringPref("18", "overlay_metadata3_size")
    var overlayMetadata3Weight by stringPref("300", "overlay_metadata3_weight") // Message

    var overlayMetadata4Videos by stringPref("POI", "overlay_metadata4_videos")
    var overlayMetadata4VideosFolderLevel by stringPref("1", "overlay_metadata4_video_folder_levels")
    var overlayMetadata4VideosLocationType by nullableEnumValuePref(LocationType.CITY_COUNTRY, "overlay_metadata4_video_location_type")

    var overlayMetadata4PhotosCombine by booleanPref(false, "overlay_metadata4_photo_combine")
    var overlayMetadata4Photos by stringPref("DESCRIPTION,LOCATION,DATE_TAKEN", "overlay_metadata4_photos")
    var overlayMetadata4PhotosFolderLevel by stringPref("1", "overlay_metadata4_photo_folder_levels")
    var overlayMetadata4PhotosLocationType by nullableEnumValuePref(LocationType.CITY_COUNTRY, "overlay_metadata4_photo_location_type")
    var overlayMetadata4PhotosDateType by nullableEnumValuePref(DateType.COMPACT, "overlay_metadata4_photo_date_type")
    var overlayMetadata4PhotosDateCustom by stringPref("yyyy-MM-dd HH:mm", "overlay_metadata4_photo_date_custom")

    var overlayMetadata4Size by stringPref("18", "overlay_metadata4_size")
    var overlayMetadata4Weight by stringPref("300", "overlay_metadata4_weight") // Message

    var messageLine1 by stringPref("", "message_line1")
    var messageLine2 by stringPref("", "message_line2")
    var messageLine3 by stringPref("", "message_line3")
    var messageLine4 by stringPref("", "message_line4")

    var messageSize by stringPref("18", "message_size")
    var messageWeight by stringPref("300", "message_weight")
    var messageAnimateChanges by booleanPref(false, "message_animate_changes")

    var messageApiEnabled by booleanPref(false, "message_api_enabled")
    var messageApiPort by stringPref("8081", "message_api_port")

    // Countdown
    var countdownTargetTime by stringPref("", "countdown_target_time")
    var countdownTargetMessage by stringPref("", "countdown_target_message")
    var countdownLabel by stringPref("", "countdown_label")
    var countdownSize by stringPref("18", "countdown_size")
    var countdownWeight by stringPref("300", "countdown_weight")

    // Other
    var alternateTextPosition by booleanPref(true, "alt_text_position")

    // Screensaver UI engine
    var useComposeScreensaver by booleanPref(false, "use_compose_screensaver")

    // Test harness override for the overlay engine: "COMPOSE", "LEGACY" or empty for normal
    // selection (the opt-in setting plus the 10% Compose roll-out).
    var screensaverEngineOverride by stringPref("", "screensaver_engine_override")

    // Startup + Shutdown
    var showLoadingText by booleanPref(true, "startup_show_loading")
    var startScreensaverOnLaunch by booleanPref(false, "startup_screensaver_on_launch")
    var loadingTextSize by stringPref("18", "startup_size")
    var loadingTextWeight by stringPref("300", "startup_weight")

    // Animation
    var overlayFadeInDuration by stringPref("600", "overlay_fade_in_duration")
    var overlayFadeOutDuration by stringPref("600", "overlay_fade_out_duration")
    var mediaFadeInDuration by stringPref("600", "media_fade_in_duration")
    var mediaFadeOutDuration by stringPref("800", "media_fade_out_duration")

    // Overlay Auto hide/reveal
    var overlayVisibility by stringPref("ALWAYS_VISIBLE", "overlay_visibility")
    var overlayVisibilityDelay by stringPref("4", "overlay_visibility_delay")
    var overlayRevealTimeout by stringPref("4", "overlay_reveal_timeout")

    // Per-corner fade settings (which corners should fade when auto-hide is enabled)
    val overlayFadeCornersSelection by stringSetPref("overlay_fade_corners_selection") {
        context.resources.getStringArray(R.array.overlay_fade_corners_default).toSet()
    }

    // Background Colour
    var backgroundLoading by stringPref("BLACK", "background_colour_loading")
    var backgroundVideos by stringPref("BLACK", "background_colour_videos")
    var backgroundPhotos by stringPref("BLACK", "background_colour_photos")

    // Brightness / Dimness
    var videoBrightness by stringPref("100", "video_brightness")

    // Gradients
    var showTopGradient by booleanPref(false, "gradient_top_show")
    var showBottomGradient by booleanPref(true, "gradient_bottom_show")

    // Typeface (for whole app)
    var fontTypeface by stringPref("google-sans", "font_typeface")

    // Overlay opacity (visible alpha for all overlays)
    var overlayOpacity by stringPref("100", "overlay_opacity")

    // Overlay text/icon colour
    var overlayColour by stringPref("#FFFFFF", "overlay_colour")

    // Overlay screen edge padding (dp)
    var overlayPaddingHorizontal by stringPref("32", "overlay_padding_horizontal")
    var overlayPaddingVertical by stringPref("26", "overlay_padding_vertical")

    // Progress Bar
    var progressBarLocation by nullableEnumValuePref(ProgressBarLocation.DISABLED, "progress_bar_location")
    var progressBarType by nullableEnumValuePref(ProgressBarType.BOTH, "progress_bar_type")
    var progressBarOpacity by stringPref("100", "progress_bar_opacity")

    // Ignore system animation override
    var ignoreAnimationScale by booleanPref(true, "ignore_animation_scale")

    // WiFi-only mode
    var wifiOnly by booleanPref(false, "wifi_only")

    // Locale
    var localeMenu by stringPref("default", "locale_menu")
    var localeScreensaver by stringPref("default", "locale_screensaver")

    // Playlist
    var removeDuplicates by booleanPref(true, "remove_duplicates") // photos & videos?
    var shuffleVideos by booleanPref(true, "shuffle_videos") // rename to media
    var sleepTimer by stringPref("0", "sleep_timer")
    var scheduledBlackoutEnabled by booleanPref(false, "scheduled_blackout_enabled")
    var scheduledBlackoutStart by stringPref("22:00", "scheduled_blackout_start")
    var scheduledBlackoutEnd by stringPref("08:00", "scheduled_blackout_end")
    var autoTimeOfDay by booleanPref(false, "playlist_auto_time_of_day")
    val playlistTimeOfDayDayIncludes by stringSetPref("playlist_time_of_day_day_includes") {
        setOf("SUNRISE")
    }
    val playlistTimeOfDayNightIncludes by stringSetPref("playlist_time_of_day_night_includes") {
        setOf("SUNSET")
    }

    // Playlist Cache
    var playlistCache by booleanPref(true, "playlist_cache")
    var playlistCacheRefresh by stringPref("-1", "playlist_cache_refresh")
    var playlistCacheResumeBehaviour by stringPref("next", "playlist_cache_resume_behaviour")

    // Playlist - Videos
    var playlistAudioMode by nullableEnumValuePref(PlaylistAudioMode.VIDEO_MUTED, "playlist_audio_mode")
    var videoVolume by stringPref("100", "video_volume")
    var videoScale by nullableEnumValuePref(VideoScale.SCALE_TO_FIT_WITH_CROPPING, "video_scale")
    var playbackSpeed by stringPref("1", "playback_speed")
    var ignoreNonManifestVideos by booleanPref(false, "any_videos_ignore_non_manifest_videos")

    val playsVideoAudio: Boolean
        get() = playlistAudioMode == PlaylistAudioMode.VIDEO_AUDIO

    val playsBackgroundMusic: Boolean
        get() = playlistAudioMode == PlaylistAudioMode.BACKGROUND_MUSIC

    // Playlist - Videos Advanced
    var maxVideoLength by stringPref("0", "playback_max_video_length")
    var loopUntilSkipped by booleanPref(false, "loop_until_skipped")
    var loopShortVideos by booleanPref(false, "loop_short_videos")
    var limitLongerVideos by nullableEnumValuePref(LimitLongerVideos.LIMIT, "limit_longer_videos")
    var randomStartPosition by booleanPref(false, "random_start_position")
    var randomStartPositionRange by stringPref("50", "random_start_position_range")

    // Playlist - Photos
    var slideshowSpeed by stringPref("30", "slideshow_speed")
    var photoScalePortrait by nullableEnumValuePref(PhotoScale.FIT_CENTER, "photo_scale_portrait")
    var photoScaleLandscape by nullableEnumValuePref(PhotoScale.CENTER_CROP, "photo_scale_landscape")
    var photoBackgroundBlurEnabled by booleanPref(true, "photo_background_blur_enabled")
    var photoBackgroundBlurOpacity by stringPref("40", "photo_background_blur_opacity")
    var photoBackgroundBlurIntensity by stringPref("80", "photo_background_blur_intensity")

    // D-pad
    var buttonLeftPress by nullableEnumValuePref(ButtonType.SKIP_PREVIOUS, "button_left_press")
    var buttonRightPress by nullableEnumValuePref(ButtonType.SKIP_NEXT, "button_right_press")
    var buttonUpPress by nullableEnumValuePref(ButtonType.IGNORE, "button_up_press")
    var buttonDownPress by nullableEnumValuePref(ButtonType.IGNORE, "button_down_press")
    var buttonOkPress by nullableEnumValuePref(ButtonType.IGNORE, "button_ok_press")

    var buttonLeftHold by nullableEnumValuePref(ButtonType.IGNORE, "button_left_hold")
    var buttonRightHold by nullableEnumValuePref(ButtonType.IGNORE, "button_right_hold")
    var buttonUpHold by nullableEnumValuePref(ButtonType.IGNORE, "button_up_hold")
    var buttonDownHold by nullableEnumValuePref(ButtonType.IGNORE, "button_down_hold")
    var buttonOkHold by nullableEnumValuePref(ButtonType.IGNORE, "button_ok_hold")

    var gestureLeft by nullableEnumValuePref(ButtonType.IGNORE, "gesture_swipe_left")
    var gestureRight by nullableEnumValuePref(ButtonType.IGNORE, "gesture_swipe_right")
    var gestureUp by nullableEnumValuePref(ButtonType.IGNORE, "gesture_swipe_up")
    var gestureDown by nullableEnumValuePref(ButtonType.IGNORE, "gesture_swipe_down")
    var gestureTap by nullableEnumValuePref(ButtonType.IGNORE, "gesture_tap")
    var gestureDoubleTap by nullableEnumValuePref(ButtonType.IGNORE, "gesture_double_tap")
    var gestureTapHold by nullableEnumValuePref(ButtonType.IGNORE, "gesture_tap_hold")

    var enableMediaButtonPassthrough by booleanPref(true, "enable_media_button_passthrough")
    var wakeOnAnyButtonPress by booleanPref(true, "wake_on_any_button_press")
    var exitOnMouseMovement by booleanPref(false, "exit_on_mouse_movement")
    var seekInterval by stringPref("30", "seek_interval")
    var enableTunneling by booleanPref(true, "enable_tunneling")
    var refreshRateSwitching by booleanPref(false, "refresh_rate_switching")
    var allowFallbackDecoders by booleanPref(false, "allow_fallback_decoders")
    var philipsDolbyVisionFix by booleanPref(false, "philips_dolby_vision_fix")
    var tclDecoderRecovery by booleanPref(false, "tcl_decoder_recovery")
    var reduceBufferMemory by booleanPref(false, "reduce_buffer_memory")
    var muteDisablesAudioTrack by booleanPref(true, "mute_disables_audio_track")
    var alwaysProvideAudioTrack by booleanPref(false, "always_provide_audio_track")
    var runAsActivity by booleanPref(false, "run_as_activity")
    var portraitVideoRotationDegrees by stringPref("0", "portrait_video_rotation_degrees")
    var fixSidewaysPortraitVideos by booleanPref(true, "sideways_portrait_video_fix")

    // Tunneling needs a video and an audio track selected together, so there is no point
    // merging in a silent track if muting then disables it again
    val muteRemovesAudioTrack: Boolean
        get() = muteDisablesAudioTrack && !alwaysProvideAudioTrack

    // Advanced
    var enableLogCapture by booleanPref(false, "enable_log_capture")

    // Old devices
    var checkForHevcSupport by booleanPref(false, "check_for_hevc_support")
}
