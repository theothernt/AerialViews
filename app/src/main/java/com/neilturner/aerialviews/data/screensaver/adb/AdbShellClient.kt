package com.neilturner.aerialviews.data.screensaver.adb

import io.github.muntashirakon.adb.AdbStream

fun interface AdbShellClient {
    /**
     * Runs [command] in a shell on the device and returns its combined output.
     *
     * Empty output is not a failure. `settings put` prints nothing whether it succeeds or is
     * rejected, and the `shell:` service merges stderr into stdout and discards the exit status, so
     * the return value carries no verdict. Callers that need to know whether the command took
     * effect must read the resulting state back.
     *
     * Implementations take the command verbatim, so callers must build it with [shellCommand] or
     * otherwise keep every interpolated value quoted.
     */
    suspend fun run(command: String): String
}

sealed class AdbShellException(
    val command: String,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /**
     * No usable connection. The access manager's own result is carried through so a pending
     * approval prompt is not flattened back into "no connection".
     */
    class NotConnected(
        command: String,
        val access: AdbAccessResult,
    ) : AdbShellException(command, "No ADB connection")

    /** The command was sent but the device did not answer in time. */
    class Timeout(
        command: String,
        cause: Throwable?,
    ) : AdbShellException(command, "The device did not answer in time.", cause)

    class Failed(
        command: String,
        cause: Throwable?,
    ) : AdbShellException(command, cause?.message ?: "ADB command failed", cause)
}

/**
 * Builds one shell command line from a trusted [command] and untrusted [arguments], quoting every
 * argument.
 *
 * Interpolation straight into a command string is how a value containing a space or a semicolon
 * turns into a second command. `settings put secure screensaver_components <component>` is exactly
 * that shape, and the component name comes from another app, so it gets quoted rather than trusted.
 */
internal fun shellCommand(
    command: String,
    vararg arguments: String,
): String =
    if (arguments.isEmpty()) {
        command
    } else {
        command + arguments.joinToString(separator = " ", prefix = " ") { shellQuote(it) }
    }

/**
 * POSIX single-quote escaping: wrap in quotes, then close/escape/reopen the quotes around each
 * embedded `'`. Control characters are rejected because they have no safe representation and never
 * belong in a component name.
 */
internal fun shellQuote(value: String): String {
    require(value.none { it.code in 0..0x1F || it.code == 0x7F }) {
        "Refusing to quote control characters for a shell command"
    }
    return "'" + value.replace("'", "'\\''") + "'"
}
