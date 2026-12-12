package com.neilturner.aerialviews.data.screensaver

import com.neilturner.aerialviews.data.screensaver.adb.AdbAccessManager
import com.neilturner.aerialviews.data.screensaver.adb.AdbAccessResult

/**
 * Ties the reads, writes and the restore snapshot together for the settings screen.
 *
 * The snapshot is captured once, from before the first write that actually changed something, so
 * "restore" always means "put the device back how it was before this app touched it" no matter how
 * many times the user has changed things since.
 */
class ScreensaverSettingsManager(
    private val ownComponent: DreamComponent,
    private val device: ScreensaverDevice,
    private val writer: ScreensaverWriter,
    private val capability: SettingsWriteCapability,
    private val snapshotStore: ScreensaverSnapshotStore,
    private val accessManager: AdbAccessManager,
) {
    /** Cheap enough to run on every resume: only settings and package manager reads. */
    fun status(): ScreensaverStatus = deriveStatus(ownComponent, device, capability, snapshotStore.read())

    /**
     * Connects to the device's own ADB and grants this app the direct-write permissions.
     *
     * A granted connection is not the same as a successful grant: on a device that refuses it the
     * app keeps working through ADB shell writes, so the caller re-reads [status] rather than
     * trusting this result alone.
     */
    suspend fun authorise(): AdbAccessResult {
        val access = accessManager.requestAccess(REQUEST_TIMEOUT_MILLIS)
        if (access is AdbAccessResult.Granted) {
            accessManager.grantPermissions()
        }
        return access
    }

    suspend fun setAsDefault(): ScreensaverUpdateResult = capturing { writer.setActive(ownComponent.flatten()) }

    suspend fun setTimeout(millis: Int): ScreensaverUpdateResult = capturing { writer.setTimeoutMillis(millis) }

    suspend fun restore(): ScreensaverUpdateResult {
        val stored =
            snapshotStore.read()
                ?: return ScreensaverUpdateResult.Rejected(RejectionReason.NO_SNAPSHOT)

        val result = writer.restore(stored.previous)
        // Cleared only after a verified restore. A failed one may have left the device half
        // restored, and the snapshot is the only way back from that.
        if (result is ScreensaverUpdateResult.Applied) {
            snapshotStore.clear()
        }
        return result
    }

    private suspend fun capturing(block: suspend () -> ScreensaverUpdateResult): ScreensaverUpdateResult {
        val before = device.rawSettings()
        val result = block()
        if (result !is ScreensaverUpdateResult.Applied) return result

        val existing = snapshotStore.read()
        snapshotStore.write(
            StoredScreensaverSnapshot(
                previous = existing?.previous ?: before,
                lastWritten = device.rawSettings(),
            ),
        )
        return result
    }

    private companion object {
        const val REQUEST_TIMEOUT_MILLIS = 60_000L
    }
}
