package com.neilturner.aerialviews.data.screensaver

/**
 * Everything the screen decides from, derived in one place so row visibility is a pure function of
 * the device's state rather than something scattered across click handlers.
 */
data class ScreensaverStatus(
    val isDefault: Boolean,
    val isScreensaverEnabled: Boolean,
    val isServiceAvailable: Boolean,
    val canWriteDirectly: Boolean,
    val timeoutMillis: Int?,
    val restore: RestoreAvailability,
    val isSnapshotStale: Boolean,
) {
    /** Authorising is only worth offering while the app cannot already write directly. */
    val showAuthorise: Boolean get() = !canWriteDirectly

    /** Hidden once there is nothing to change, rather than shown as a no-op. */
    val showSetAsDefault: Boolean get() = !(isDefault && isScreensaverEnabled)

    /**
     * Changing the timeout writes `screen_off_timeout` directly, with no authorise step in
     * between, so the row stays disabled until the app holds the direct-write permissions.
     */
    val canChangeTimeout: Boolean get() = canWriteDirectly

    val showRestore: Boolean get() = restore == RestoreAvailability.AVAILABLE
}

enum class RestoreAvailability {
    AVAILABLE,
    NO_SNAPSHOT,

    /** The device already matches the snapshot, so there is nothing to put back. */
    ALREADY_RESTORED,

    /** Restoring would write a component that is no longer installed. */
    SNAPSHOT_UNINSTALLED,
}

internal fun deriveStatus(
    ownComponent: DreamComponent,
    device: ScreensaverDevice,
    capability: SettingsWriteCapability,
    stored: StoredScreensaverSnapshot?,
): ScreensaverStatus {
    val raw = device.rawSettings()
    val installed = device.enabledDreamComponents()

    val restore =
        when {
            stored == null -> {
                RestoreAvailability.NO_SNAPSHOT
            }

            parseDreamComponents(stored.previous.components).any { it !in installed } -> {
                RestoreAvailability.SNAPSHOT_UNINSTALLED
            }

            raw.sameScreensaverAs(stored.previous) -> {
                RestoreAvailability.ALREADY_RESTORED
            }

            else -> {
                RestoreAvailability.AVAILABLE
            }
        }

    return ScreensaverStatus(
        isDefault = parseDreamComponents(raw.components).firstOrNull() == ownComponent,
        isScreensaverEnabled = raw.enabled?.toIntOrNull()?.let { it != 0 } ?: false,
        isServiceAvailable = ownComponent in installed,
        canWriteDirectly = capability.canWriteDirectly(),
        timeoutMillis = raw.timeout?.toIntOrNull()?.takeIf { it > 0 },
        restore = restore,
        isSnapshotStale = stored != null && !raw.sameScreensaverAs(stored.lastWritten),
    )
}
