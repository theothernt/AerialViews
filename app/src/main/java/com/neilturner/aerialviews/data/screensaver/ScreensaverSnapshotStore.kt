package com.neilturner.aerialviews.data.screensaver

import com.neilturner.aerialviews.models.prefs.ScreensaverRestorePrefs

interface ScreensaverSnapshotStore {
    fun read(): StoredScreensaverSnapshot?

    fun write(entry: StoredScreensaverSnapshot)

    fun clear()
}

class KotprefScreensaverSnapshotStore : ScreensaverSnapshotStore {
    override fun read(): StoredScreensaverSnapshot? {
        if (!ScreensaverRestorePrefs.hasSnapshot) return null

        return StoredScreensaverSnapshot(
            previous =
                ScreensaverSnapshot(
                    components = ScreensaverRestorePrefs.previousComponents.decode(),
                    enabled = ScreensaverRestorePrefs.previousEnabled.decode(),
                    timeout = ScreensaverRestorePrefs.previousTimeout.decode(),
                ),
            lastWritten =
                ScreensaverSnapshot(
                    components = ScreensaverRestorePrefs.lastWrittenComponents.decode(),
                    enabled = ScreensaverRestorePrefs.lastWrittenEnabled.decode(),
                    timeout = ScreensaverRestorePrefs.lastWrittenTimeout.decode(),
                ),
        )
    }

    override fun write(entry: StoredScreensaverSnapshot) {
        ScreensaverRestorePrefs.previousComponents = entry.previous.components.encode()
        ScreensaverRestorePrefs.previousEnabled = entry.previous.enabled.encode()
        ScreensaverRestorePrefs.previousTimeout = entry.previous.timeout.encode()
        ScreensaverRestorePrefs.lastWrittenComponents = entry.lastWritten.components.encode()
        ScreensaverRestorePrefs.lastWrittenEnabled = entry.lastWritten.enabled.encode()
        ScreensaverRestorePrefs.lastWrittenTimeout = entry.lastWritten.timeout.encode()
        ScreensaverRestorePrefs.hasSnapshot = true
    }

    override fun clear() {
        ScreensaverRestorePrefs.hasSnapshot = false
    }
}

/**
 * Stands in for an unset setting, which has to survive a round trip through a string preference.
 *
 * A NUL cannot appear in any of these three values, so it cannot collide with a real one. An empty
 * string would collide: `screensaver_components` can legitimately be empty, and turning that into
 * "unset" would make a restore fail its own read-back check.
 */
private const val UNSET = "\u0000"

private fun String?.encode(): String = this ?: UNSET

private fun String.decode(): String? = takeIf { it != UNSET }
