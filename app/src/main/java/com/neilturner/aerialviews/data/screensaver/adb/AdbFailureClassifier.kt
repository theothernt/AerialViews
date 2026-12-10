package com.neilturner.aerialviews.data.screensaver.adb

import io.github.muntashirakon.adb.AdbAuthenticationFailedException
import io.github.muntashirakon.adb.AdbPairingRequiredException
import java.net.ConnectException
import java.net.SocketTimeoutException

/**
 * Maps a failure from the ADB library onto an [AdbAccessResult].
 *
 * A pure function so the mapping can be unit tested without a socket. It keys off exception types
 * only: matching on message text is how a message containing the word "repair" ends up being
 * reported as needing pairing.
 */
internal fun classifyAdbFailure(error: Throwable): AdbAccessResult {
    // The library wraps socket failures in a bare IOException, so the type that actually explains
    // the problem is usually a cause, not the top exception.
    val causes =
        generateSequence<Throwable>(error) { it.cause }
            .take(MAX_CAUSE_DEPTH)
            .toList()

    causes
        .firstOrNull { it is AdbPairingRequiredException }
        ?.let { return AdbAccessResult.NeedsApproval(ApprovalReason.PAIRING_REQUIRED) }

    // Reached adbd, but it has not finished authorising this key. Checked before the "unreachable"
    // cases because these are raised from a live socket that adbd is deliberately holding open.
    causes
        .firstOrNull { it is AdbApprovalPendingException }
        ?.let { return AdbAccessResult.NeedsApproval(ApprovalReason.PROMPT_PENDING) }

    causes
        .firstOrNull { it is AdbAuthenticationFailedException || it is SecurityException }
        ?.let { return AdbAccessResult.NeedsApproval(ApprovalReason.KEY_REJECTED) }

    // Nothing is listening, or the socket was refused. This is device setup rather than something
    // the user approves in a dialog.
    causes
        .firstOrNull { it is ConnectException || it is SocketTimeoutException }
        ?.let { return AdbAccessResult.Unavailable(UnavailableReason.NO_LISTENER, error) }

    causes
        .firstOrNull { it is AdbShellUnusableException }
        ?.let { return AdbAccessResult.Unavailable(UnavailableReason.SHELL_UNUSABLE, error) }

    return AdbAccessResult.Unavailable(UnavailableReason.UNKNOWN, error)
}

/** Guards against a self-referential cause chain. */
private const val MAX_CAUSE_DEPTH = 10

/**
 * adbd was reached but is still waiting on the user to approve this app's key. Distinct from
 * [AdbShellUnusableException] because the remedy is a tap on a dialog, not a change to device setup.
 */
internal class AdbApprovalPendingException(
    message: String,
) : Exception(message)

/** Connected, but a shell command did not round-trip. */
internal class AdbShellUnusableException(
    message: String,
) : Exception(message)
