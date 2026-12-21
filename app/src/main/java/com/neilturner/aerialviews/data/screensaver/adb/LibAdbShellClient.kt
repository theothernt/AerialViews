package com.neilturner.aerialviews.data.screensaver.adb

import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds

class LibAdbShellClient(
    private val identity: AdbIdentity,
    private val accessManager: AdbAccessManager,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AdbShellClient {
    override suspend fun run(command: String): String {
        val access = accessManager.requestAccess(ACCESS_TIMEOUT_MILLIS)
        if (access !is AdbAccessResult.Granted) {
            // The access manager already knows whether the device is unreachable or waiting for the
            // user to approve the key, and the remedy differs. Carrying its result keeps that
            // distinction instead of replacing it with a generic "not connected".
            throw AdbShellException.NotConnected(command, access)
        }

        return try {
            withContext(ioDispatcher) {
                withTimeout(COMMAND_TIMEOUT_MILLIS.milliseconds) { runStream(command) }
            }
        } catch (error: TimeoutCancellationException) {
            // A deadline is a failure of this command, not a cancellation of whoever asked for it,
            // so it is reported rather than propagated.
            throw AdbShellException.Timeout(command, error)
        } catch (error: CancellationException) {
            // The caller went away. A cancelled coroutine has to stay cancelled: wrapping this in
            // an AdbShellException would report a screen that closed as an ordinary write failure.
            throw error
        } catch (error: Exception) {
            if (error is AdbShellException) throw error
            Timber.e(error, "Shell command failed")
            throw AdbShellException.Failed(command, error)
        }
    }

    private suspend fun runStream(command: String): String {
        // shell: rather than exec-out: the latter separates the streams and the exit status, which
        // this client does not model.
        val stream: AdbStream = identity.openStream("shell:$command")
        return try {
            stream.readUntilQuiet()
        } finally {
            runCatching { stream.close() }
                .onFailure { Timber.w(it, "Failed to close shell stream") }
        }
    }

    private companion object {
        /**
         * Budget for this access check, covering both the connect and the probe that confirms
         * shell access. It must stay above the access manager's handshake timeout, so that an
         * unanswered "Allow USB debugging?" prompt fails there — where the socket is dropped and
         * the error is classified — rather than being cancelled here mid-transport. Once adbd
         * trusts the key the whole check costs milliseconds.
         */
        const val ACCESS_TIMEOUT_MILLIS = 60_000L
        const val COMMAND_TIMEOUT_MILLIS = 10_000L
    }
}
