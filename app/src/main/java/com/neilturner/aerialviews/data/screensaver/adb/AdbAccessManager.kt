package com.neilturner.aerialviews.data.screensaver.adb

import kotlinx.coroutines.flow.StateFlow

/** The device's own adbd. Hard-coded because there is nowhere to configure it from. */
internal const val ADB_HOST = "127.0.0.1"
internal const val ADB_PORT = 5555

/**
 * Outcome of asking for ADB access.
 *
 * A sealed result rather than an exception because the outcomes lead to different things on screen,
 * and a caller cannot forget one. The reasons are mapped to user-facing text by the UI, so nothing
 * here is localised.
 */
sealed interface AdbAccessResult {
    /** ADB is connected and a shell command round-tripped successfully. */
    data object Granted : AdbAccessResult

    /** `adbd` reached, but this app's key still needs the user's approval. */
    data class NeedsApproval(
        val reason: ApprovalReason,
    ) : AdbAccessResult

    /** ADB could not be used at all, usually because `adbd` is not listening. */
    data class Unavailable(
        val reason: UnavailableReason,
        val cause: Throwable? = null,
    ) : AdbAccessResult
}

enum class ApprovalReason {
    /** Wireless debugging has never been paired with this device. */
    PAIRING_REQUIRED,

    /** The system "Allow USB debugging?" dialog is waiting for an answer. */
    PROMPT_PENDING,

    /** The key was refused, or the shell refused the command. */
    KEY_REJECTED,
}

enum class UnavailableReason {
    /** Nothing is listening on the ADB port. */
    NO_LISTENER,

    /** Connected, but a shell command did not round-trip. */
    SHELL_UNUSABLE,

    UNKNOWN,
}

interface AdbAccessManager {
    /**
     * Outcome of the most recent [requestAccess], or null before the first one.
     *
     * Published rather than only returned because access is also requested implicitly: the shell
     * client calls [requestAccess] before every command it sends.
     */
    val accessState: StateFlow<AdbAccessResult?>

    /**
     * Ensures ADB is connected and usable, returning [AdbAccessResult.Granted] only after a shell
     * command has actually round-tripped. Implementations must apply [timeoutMillis] to the whole
     * attempt and publish the outcome to [accessState].
     */
    suspend fun requestAccess(timeoutMillis: Long): AdbAccessResult

    /**
     * Grants this app `WRITE_SECURE_SETTINGS` and `WRITE_SETTINGS` from an ADB shell, so it can
     * write the screensaver settings directly afterwards.
     *
     * The shell runs as the `shell` UID, which holds `GRANT_RUNTIME_PERMISSIONS`, so the grant
     * succeeds where the app process itself cannot. It persists across app restarts and ADB
     * disconnects, until the app is reinstalled or the permission is revoked.
     *
     * Returns true only if both grants succeeded. A false return means the device does not allow
     * the grant, and the caller should keep falling back to ADB shell writes.
     */
    suspend fun grantPermissions(): Boolean
}
