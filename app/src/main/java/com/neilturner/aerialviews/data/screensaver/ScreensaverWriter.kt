package com.neilturner.aerialviews.data.screensaver

import com.neilturner.aerialviews.data.screensaver.adb.AdbAccessResult
import com.neilturner.aerialviews.data.screensaver.adb.AdbShellException
import kotlinx.coroutines.CancellationException
import timber.log.Timber

/**
 * Changes the device's screensaver settings.
 *
 * Separate from reading them because writing needs ADB or a granted permission and reading does
 * not, so the two have different dependencies and different failure modes.
 */
interface ScreensaverWriter {
    /**
     * Selects [component] as the device's screensaver, where [component] is a flattened
     * `package/class` name.
     *
     * Returns [ScreensaverUpdateResult.Applied] only after reading the setting back, so a command
     * that reported nothing and did nothing is not mistaken for success.
     */
    suspend fun setActive(component: String): ScreensaverUpdateResult

    /**
     * Sets how long the device waits before starting the screensaver, in milliseconds.
     *
     * Separate from [setActive] because it changes a different setting and needs no component.
     * Like [setActive] it reads the value back before reporting success.
     */
    suspend fun setTimeoutMillis(millis: Int): ScreensaverUpdateResult

    /**
     * Puts the screensaver selection back to [snapshot], deleting either setting that was unset.
     *
     * The idle timeout is deliberately left as the device holds it, so restoring never undoes a
     * timeout the user chose separately.
     *
     * Refused when a component in the snapshot is no longer installed, since writing it would
     * leave the device with no working screensaver and no in-app way out.
     */
    suspend fun restore(snapshot: ScreensaverSnapshot): ScreensaverUpdateResult
}

sealed interface ScreensaverUpdateResult {
    /**
     * The device already had what was asked for, so nothing was written.
     *
     * Distinct from [Applied] because the difference is visible: Applied means something changed
     * and the screen is worth refreshing, while this means the press asked for the state the device
     * was already in. Reporting it as Applied would flash progress around a no-op.
     */
    data object Unchanged : ScreensaverUpdateResult

    /** The settings were written and read back as asked. */
    data object Applied : ScreensaverUpdateResult

    /** What was asked for is not usable, so nothing was written. */
    data class Rejected(
        val reason: RejectionReason,
    ) : ScreensaverUpdateResult

    /** ADB is not usable, so the write could not be attempted. */
    data class AdbUnavailable(
        val access: AdbAccessResult,
    ) : ScreensaverUpdateResult

    /** The write was attempted but did not take effect. */
    data class Failed(
        val reason: FailureReason,
        val detail: String? = null,
    ) : ScreensaverUpdateResult
}

enum class RejectionReason {
    /** The component name is malformed. */
    INVALID_COMPONENT,

    /** The component is not an installed and enabled dream on this device. */
    NOT_INSTALLED,

    /** A zero or negative idle time is not "no delay" in any documented sense. */
    INVALID_TIMEOUT,

    /** There is nothing to restore. */
    NO_SNAPSHOT,

    /** A component in the snapshot is no longer installed, so restoring it would break the device. */
    SNAPSHOT_UNINSTALLED,
}

enum class FailureReason {
    /** The device accepted the change but the read-back does not match. */
    WRITE_REJECTED,

    /** The direct-write permission was revoked between the capability check and the write. */
    PERMISSION_DENIED,

    /** The write could not be sent to the device. */
    TRANSPORT_ERROR,
}

/**
 * The one implementation of [ScreensaverWriter], working against whichever [SettingsTransport] it
 * is given.
 *
 * Direct and ADB writes differ only in how a value reaches the settings store, so both share this
 * validation, ordering and read-back verification rather than duplicating it.
 */
internal class TransportScreensaverWriter(
    private val transport: SettingsTransport,
    private val device: ScreensaverDevice,
) : ScreensaverWriter {
    override suspend fun setActive(component: String): ScreensaverUpdateResult {
        val target =
            DreamComponent.parse(component)
                ?: return ScreensaverUpdateResult.Rejected(RejectionReason.INVALID_COMPONENT)

        // Re-checked here rather than trusted from the screen. Between the query and the press the
        // dream may have been uninstalled or disabled, and writing an unusable component leaves the
        // device with a broken screensaver setting and nothing to show for it.
        if (target !in device.enabledDreamComponents()) {
            return ScreensaverUpdateResult.Rejected(RejectionReason.NOT_INSTALLED)
        }

        // Each write is skipped when the device already reflects it, so a repeat press costs
        // nothing and a half-applied state can be corrected.
        val active = device.activeDreamComponents()
        // The setting is ordered and the platform starts its first entry, so a dream further down
        // the list still has to be moved to the front.
        val needsComponents = active.firstOrNull() != target
        val needsEnabled = !device.isScreensaverEnabled()

        if (!needsComponents && !needsEnabled) {
            return ScreensaverUpdateResult.Unchanged
        }

        return writing {
            if (needsComponents) {
                transport.writeSecure(
                    SCREENSAVER_COMPONENTS_SETTING,
                    formatDreamComponents(orderedSelection(target, active)),
                )
            }
            if (needsEnabled) {
                transport.writeSecure(SCREENSAVER_ENABLED_SETTING, ENABLED_VALUE)
            }

            // Verified rather than assumed: `settings put` prints nothing on success and nothing on
            // failure, and the shell service discards the exit status.
            if (device.activeDreamComponents().firstOrNull() != target ||
                !device.isScreensaverEnabled()
            ) {
                ScreensaverUpdateResult.Failed(FailureReason.WRITE_REJECTED)
            } else {
                ScreensaverUpdateResult.Applied
            }
        }
    }

    override suspend fun setTimeoutMillis(millis: Int): ScreensaverUpdateResult {
        // Guarded rather than passed through: a zero or negative idle time is not "no delay" in any
        // documented sense, so it is refused instead of written and left to mean whatever the
        // platform decides.
        if (millis <= 0) {
            return ScreensaverUpdateResult.Rejected(RejectionReason.INVALID_TIMEOUT)
        }

        if (device.screensaverTimeoutMillis() == millis) {
            return ScreensaverUpdateResult.Unchanged
        }

        return writing {
            transport.writeSystem(SCREENSAVER_TIMEOUT_SETTING, millis.toString())

            if (device.screensaverTimeoutMillis() != millis) {
                ScreensaverUpdateResult.Failed(FailureReason.WRITE_REJECTED)
            } else {
                ScreensaverUpdateResult.Applied
            }
        }
    }

    override suspend fun restore(snapshot: ScreensaverSnapshot): ScreensaverUpdateResult {
        val installed = device.enabledDreamComponents()
        if (parseDreamComponents(snapshot.components).any { it !in installed }) {
            return ScreensaverUpdateResult.Rejected(RejectionReason.SNAPSHOT_UNINSTALLED)
        }

        return writing {
            transport.writeSecure(SCREENSAVER_COMPONENTS_SETTING, snapshot.components)
            transport.writeSecure(SCREENSAVER_ENABLED_SETTING, snapshot.enabled)

            if (!device.rawSettings().sameScreensaverAs(snapshot)) {
                ScreensaverUpdateResult.Failed(FailureReason.WRITE_REJECTED)
            } else {
                ScreensaverUpdateResult.Applied
            }
        }
    }

    /**
     * The value to write: the chosen dream first, then the rest of the user's existing selection,
     * unchanged. The setting is ordered and the platform starts the first entry, so this activates
     * [target] without discarding the other dreams the user picked in system settings.
     */
    private fun orderedSelection(
        target: DreamComponent,
        active: List<DreamComponent>,
    ): List<DreamComponent> = listOf(target) + active.filter { it != target }

    private suspend fun writing(block: suspend () -> ScreensaverUpdateResult): ScreensaverUpdateResult =
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: AdbShellException.NotConnected) {
            ScreensaverUpdateResult.AdbUnavailable(error.access)
        } catch (error: SecurityException) {
            ScreensaverUpdateResult.Failed(FailureReason.PERMISSION_DENIED, error.message)
        } catch (error: Exception) {
            Timber.w(error, "Failed to write screensaver settings")
            ScreensaverUpdateResult.Failed(FailureReason.TRANSPORT_ERROR, error.message)
        }

    private companion object {
        const val ENABLED_VALUE = "1"
    }
}
