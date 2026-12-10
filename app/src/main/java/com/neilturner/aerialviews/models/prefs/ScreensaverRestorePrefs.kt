package com.neilturner.aerialviews.models.prefs

import com.chibatching.kotpref.KotprefModel

/**
 * The device's screensaver settings from before this app changed them.
 *
 * Kept in its own preferences file rather than alongside the user's settings, because a
 * device-specific component name must not travel in an `.avsettings` export or import.
 */
object ScreensaverRestorePrefs : KotprefModel() {
    override val kotprefName = "${context.packageName}_screensaver_restore"

    var hasSnapshot by booleanPref(false, "has_snapshot")

    var previousComponents by stringPref("", "previous_components")
    var previousEnabled by stringPref("", "previous_enabled")
    var previousTimeout by stringPref("", "previous_timeout")

    var lastWrittenComponents by stringPref("", "last_written_components")
    var lastWrittenEnabled by stringPref("", "last_written_enabled")
    var lastWrittenTimeout by stringPref("", "last_written_timeout")
}
