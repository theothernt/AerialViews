package com.neilturner.aerialviews.data.screensaver.adb

import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import timber.log.Timber
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

class LibAdbAccessManager(
    private val identity: AdbIdentity,
    private val packageName: String,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AdbAccessManager {
    /**
     * libadb's connection is not safe to use concurrently, and it is a process singleton, so a
     * status refresh racing a settings write would otherwise interleave on the same socket.
     */
    private val mutex = Mutex()

    private val mutableAccessState = MutableStateFlow<AdbAccessResult?>(null)
    override val accessState: StateFlow<AdbAccessResult?> = mutableAccessState.asStateFlow()

    override suspend fun requestAccess(timeoutMillis: Long): AdbAccessResult =
        mutex
            .withLock {
                withContext(ioDispatcher) {
                    withTimeout(timeoutMillis.milliseconds) {
                        try {
                            connect()
                            verifyShellAccess()
                            AdbAccessResult.Granted
                        } catch (error: Throwable) {
                            // The library's timeout covers connect; this covers the probe and,
                            // together, guarantee the caller's deadline is honoured.
                            if (error is CancellationException) {
                                // Still drop the transport. A cancelled request can still have
                                // completed its handshake, and AdbIdentity is a process-wide
                                // singleton, so leaving the socket open would let the next request
                                // reuse it via the isConnected early-return in connect.
                                disconnectQuietly()
                                throw error
                            }
                            Timber.w(error, "ADB access request failed")
                            // A half-handshaked connection reports itself as connected, so drop it
                            // rather than reuse it on the next attempt.
                            disconnectQuietly()
                            classifyAdbFailure(error)
                        }
                    }
                }
                // Published for whoever is watching, not just this caller: the shell client also calls
                // in, before every command it sends.
            }.also { mutableAccessState.value = it }

    override suspend fun grantPermissions(): Boolean =
        mutex.withLock {
            withContext(ioDispatcher) {
                runCatching {
                    val secureOutput = grantViaPmGrant(WRITE_SECURE_SETTINGS)
                    val systemOutput = grantViaAppOps()
                    Timber.d("pm grant WRITE_SECURE_SETTINGS output: '%s'", secureOutput)
                    Timber.d("appops set WRITE_SETTINGS output: '%s'", systemOutput)
                    // pm and appops report failures in their text rather than an exit status, so
                    // treat any such output as a failed grant rather than silently trusting a
                    // command that did nothing.
                    !secureOutput.looksLikeFailure() && !systemOutput.looksLikeFailure()
                }.getOrElse { error ->
                    // runCatching catches cancellation too; a cancelled shell stream is not a
                    // failed grant, and swallowing it would leave the caller's scope unable to
                    // unwind.
                    if (error is CancellationException) throw error
                    Timber.w(error, "Failed to grant direct-write permissions")
                    false
                }
            }
        }

    private suspend fun grantViaPmGrant(permission: String): String {
        val stream = identity.openStream("shell:pm grant $packageName $permission")
        return try {
            stream.readUntilQuiet()
        } finally {
            closeQuietly(stream)
        }
    }

    /**
     * Grants WRITE_SETTINGS via `appops set`, which is required on Android 12+ because
     * WRITE_SETTINGS is managed by the ROLE_CHANGE_SYSTEM_SETTINGS role and cannot be granted
     * via `pm grant`.
     */
    private suspend fun grantViaAppOps(): String {
        val stream = identity.openStream("shell:appops set $packageName WRITE_SETTINGS allow")
        return try {
            stream.readUntilQuiet()
        } finally {
            closeQuietly(stream)
        }
    }

    private fun connect() {
        // Must exceed human reaction time: when adbd does not yet trust this app's key it holds the
        // socket open until the system "Allow USB debugging?" dialog is answered, so the connect
        // cannot complete before then. This bounds the blocking call itself, which the caller's
        // withTimeout cannot do — that only takes effect at a suspension point, and this connect
        // has none.
        identity.setTimeout(HANDSHAKE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)

        if (identity.isConnected) return

        Timber.d("Connecting to ADB at %s:%d", ADB_HOST, ADB_PORT)
        if (!identity.connect(ADB_HOST, ADB_PORT)) {
            // A false return is not a refused socket. The library has already opened the connection
            // and sent CNXN by this point, so adbd was reached; it simply did not complete the
            // handshake in time, which in practice means it is waiting on the user to approve the
            // key. Reporting this as "ADB unreachable" would send the user to fix device setup
            // that is already correct.
            throw AdbApprovalPendingException("This device is waiting for you to approve the key.")
        }
        Timber.d("ADB transport connected, probing shell access")
    }

    /**
     * Confirms real shell access rather than trusting a successful handshake. Re-probed on every
     * request, so a socket that connected once and has since gone stale is reported as a failure
     * instead of silently passing.
     */
    private suspend fun verifyShellAccess() {
        val stream = identity.openStream("shell:echo $PROBE_TOKEN")
        try {
            val output = stream.readUntilQuiet()
            if (!output.contains(PROBE_TOKEN)) {
                throw AdbShellUnusableException("Connected to ADB but shell access did not respond.")
            }
            Timber.d("ADB shell probe succeeded")
        } finally {
            closeQuietly(stream)
        }
    }

    private fun disconnectQuietly() {
        runCatching { identity.disconnect() }
            .onFailure { Timber.w(it, "Failed to drop ADB connection") }
    }

    private fun closeQuietly(stream: AdbStream) {
        runCatching { stream.close() }
            .onFailure { Timber.w(it, "Failed to close ADB stream") }
    }

    private companion object {
        const val WRITE_SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS"

        /**
         * Budget for the blocking connect, and the only deadline that actually bounds it.
         * Deliberately shorter than every caller's budget (the shell client's access timeout and
         * the screen's request timeout) so an unanswered prompt surfaces as a classified failure
         * that has already dropped its socket, rather than as a cancellation that interrupts a
         * live transport.
         */
        const val HANDSHAKE_TIMEOUT_MILLIS = 45_000L
        const val PROBE_TOKEN = "aerialviews_probe_ok"
    }
}

/** `pm`/`appops` report failures in their text, since shell exit status is discarded. */
private fun String.looksLikeFailure(): Boolean {
    val lower = lowercase()
    return "exception" in lower || "error" in lower || "denied" in lower || "unknown" in lower
}
