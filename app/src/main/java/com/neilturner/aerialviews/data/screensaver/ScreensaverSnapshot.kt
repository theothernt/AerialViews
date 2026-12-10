package com.neilturner.aerialviews.data.screensaver

/**
 * The three raw setting values this feature touches, exactly as the device holds them.
 *
 * Null means the setting is unset, which is a different state from an empty value and has to be
 * restored as a delete rather than as a write.
 */
data class ScreensaverSnapshot(
    val components: String?,
    val enabled: String?,
    val timeout: String?,
)

/**
 * What this app remembers about the device's screensaver settings.
 *
 * [previous] is the state from before the app first changed anything, and is what "restore"
 * writes back. [lastWritten] is the state the app last left the device in, so a device that has
 * been changed by something else since can be recognised.
 */
data class StoredScreensaverSnapshot(
    val previous: ScreensaverSnapshot,
    val lastWritten: ScreensaverSnapshot,
)

/** Restore only puts the screensaver selection back, so the idle timeout is not part of this. */
internal fun ScreensaverSnapshot.sameScreensaverAs(other: ScreensaverSnapshot): Boolean =
    components == other.components && enabled == other.enabled
