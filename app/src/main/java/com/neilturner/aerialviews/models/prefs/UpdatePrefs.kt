package com.neilturner.aerialviews.models.prefs

import com.chibatching.kotpref.KotprefModel

object UpdatePrefs : KotprefModel() {
    override val kotprefName = "${context.packageName}_preferences"

    var allowPreReleases by booleanPref(false, "update_allow_prereleases")
    var autoCheckEnabled by booleanPref(true, "update_auto_check_enabled")

    var lastCheckedAt by longPref(0L, "update_last_checked_at")
    var rateLimitedUntil by longPref(0L, "update_rate_limited_until")
    var lastETag by stringPref("", "update_last_etag")

    var updateAvailable by booleanPref(false, "update_available")
    var pendingVersion by stringPref("", "update_pending_version")
    var pendingAssetUrl by stringPref("", "update_pending_asset_url")
    var pendingAssetSha256 by stringPref("", "update_pending_asset_sha256")
    var pendingAssetSize by longPref(0L, "update_pending_asset_size")
    var snoozedVersion by stringPref("", "update_snoozed_version")
    var snoozedUntil by longPref(0L, "update_snoozed_until")
}
